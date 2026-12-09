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

    internal fun apkName(version: String) = "booltv-plus-$version.apk"
    private val plusTag = Regex("""v?(\d+\.\d+(?:\.\d+)?)(?:-debug)?""")
    class SignatureMismatch : IOException("APK signing certificate mismatch")

    fun check(): Release? {
        require(repo == "booltvch-rgb/booltv-plus") { "Invalid update repository" }
        // /latest omits prereleases, which are the current test distribution channel.
        val request = Request.Builder().url("$FEED$repo/releases?per_page=30")
            .header("Accept", "application/vnd.github+json").header("Cache-Control","no-cache").build()
        val client = Net.client.newBuilder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub ${response.code}")
            return selectRelease(org.json.JSONArray(response.body?.string().orEmpty()), BuildConfig.VERSION_NAME, repo)
        }
    }

    internal fun selectRelease(releases: org.json.JSONArray, installed: String, repository: String): Release? {
        var best: Release? = null
        for (i in 0 until releases.length()) {
            val data = releases.optJSONObject(i) ?: continue
            if (data.optBoolean("draft")) continue
            val tag = data.optString("tag_name")
            val version = plusTag.matchEntire(tag)?.groupValues?.get(1) ?: continue
            if (!isNewer(version, installed) || best?.let { !isNewer(version, it.version) } == true) continue
            val names = listOf(apkName(version), "booltv-plus-$version-debug.apk")
            val assets = data.optJSONArray("assets") ?: continue
            for (name in names) {
                for (a in 0 until assets.length()) {
                    val asset = assets.optJSONObject(a) ?: continue
                    if (asset.optString("name") != name || asset.optString("state","uploaded") != "uploaded") continue
                    val url = asset.optString("browser_download_url")
                    if (url != "https://github.com/$repository/releases/download/$tag/$name") continue
                    val size = asset.optLong("size")
                    if (size !in 1..MAX_APK) continue
                    val digest = asset.optString("digest").takeIf { it.matches(Regex("sha256:[0-9a-fA-F]{64}")) }?.removePrefix("sha256:")
                    best = Release(version,url,digest,size)
                    break
                }
                if (best?.version == version) break
            }
        }
        return best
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
        val destination = File(dir, apkName(release.version))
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
            if (new == null || new.packageName != context.packageName || new.versionCode <= installed.versionCode || new.versionName != release.version)
                throw IOException("APK package or version mismatch")
            if (next.isEmpty() || next != installed.signatures?.toSet().orEmpty()) throw SignatureMismatch()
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
