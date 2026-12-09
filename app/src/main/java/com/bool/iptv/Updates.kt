package com.bool.iptv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal object Updates {
    private const val FEED = "https://api.github.com/repos/"
    private val versionTag = Regex("""v?(\d+)\.(\d+)(?:\.(\d+))?""")
    private const val MAX_APK = 160L * 1024 * 1024
    data class Release(val version: String, val url: String, val sha256: String?, val bytes: Long)
    private val repo get() = BuildConfig.UPDATE_REPOSITORY

    fun check(): Release? {
        val request = Request.Builder().url("$FEED$repo/releases/latest")
            .header("Accept", "application/vnd.github+json").build()
        Net.client.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            if (!response.isSuccessful) throw IOException("GitHub ${response.code}")
            val data = JSONObject(response.body?.string().orEmpty())
            val tag = data.getString("tag_name")
            val version = tag.removePrefix("v")
            if (!isNewer(version, BuildConfig.VERSION_NAME)) return null
            val assets = data.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name") != "bool-iptv-$version.apk") continue
                val url = asset.getString("browser_download_url")
                if (url != "https://github.com/$repo/releases/download/$tag/bool-iptv-$version.apk") continue
                val size = asset.optLong("size")
                if (size !in 1..MAX_APK) throw IOException("Invalid APK size")
                val digest = asset.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
                return Release(version, url, digest, size)
            }
        }
        return null
    }

    internal fun isNewer(next: String, current: String): Boolean {
        val a = versionTag.matchEntire(next)?.groupValues?.drop(1)?.map { it.ifEmpty { "0" }.toIntOrNull() ?: return false } ?: return false
        val b = versionTag.matchEntire(current)?.groupValues?.drop(1)?.map { it.ifEmpty { "0" }.toIntOrNull() ?: return false } ?: return false
        val first = a.zip(b).firstOrNull { (left, right) -> left != right } ?: return false
        return first.first > first.second
    }

    @Suppress("DEPRECATION")
    fun downloadAndVerify(context: Context, release: Release, transfer: UpdateTransfer): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val destination = File(dir, "bool-iptv-${release.version}.apk")
        val temporary = File.createTempFile("download-", ".apk", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            Net.stream(release.url) { input ->
                temporary.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        total += count
                        if (total > release.bytes) throw IOException("Invalid APK size")
                        digest.update(buffer, 0, count)
                        out.write(buffer, 0, count)
                        transfer.reportBytes(total)
                    }
                    if (total != release.bytes) throw IOException("Incomplete APK")
                }
            }
            transfer.beginVerification()
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (release.sha256 != null && !hash.equals(release.sha256, true)) throw IOException("Invalid checksum")
            val manager = context.packageManager
            val new = manager.getPackageArchiveInfo(temporary.path, PackageManager.GET_SIGNATURES)
            val installed = manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            val next = new?.signatures?.toSet().orEmpty()
            if (new == null || new.packageName != context.packageName || new.versionCode <= installed.versionCode ||
                new.versionName != release.version || next.isEmpty() || next != installed.signatures?.toSet().orEmpty()
            ) throw IOException("APK identity or signature mismatch")
            if (!temporary.renameTo(destination)) throw IOException("Could not store update")
            dir.listFiles()?.filter { it.extension == "apk" && it != destination }?.forEach(File::delete)
            return destination
        } finally {
            temporary.delete()
        }
    }

    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun allowInstallation(context: Context) = context.startActivity(
        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}
