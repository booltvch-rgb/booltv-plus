package com.bool.iptv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class TelegramConnection(val endpoint: String, val token: String) {
    companion object {
        fun validEndpoint(value: String): Boolean = runCatching {
            val uri = URI(value)
            uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.userInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null
        }.getOrDefault(false)
        fun validToken(value: String) = value.matches(Regex("[A-Za-z0-9_-]{32,256}"))
    }
    fun headers() = mapOf("Authorization" to "Bearer $token")
    override fun toString() = "TelegramConnection(configured)"
}

/** This connection is device-local, never included in settings sync/export or in catalog caches. */
internal class TelegramConnectionStore(context: Context) {
    private val prefs = context.getSharedPreferences("telegram_private_v1", Context.MODE_PRIVATE)
    private val alias = "booltvplus.telegram.aes.v1"
    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun load(): TelegramConnection? = runCatching {
        val text = prefs.getString("data", null) ?: return null
        val iv = Base64.decode(prefs.getString("iv", ""), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, iv))
        val obj = JSONObject(String(cipher.doFinal(Base64.decode(text, Base64.NO_WRAP)), Charsets.UTF_8))
        TelegramConnection(obj.getString("endpoint"), obj.getString("token")).takeIf {
            TelegramConnection.validEndpoint(it.endpoint) && TelegramConnection.validToken(it.token)
        }
    }.getOrNull()
    fun save(connection: TelegramConnection?): Boolean = runCatching {
        if (connection == null) return prefs.edit().clear().commit()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        val data = JSONObject().put("endpoint", connection.endpoint).put("token", connection.token).toString().toByteArray(Charsets.UTF_8)
        prefs.edit().putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("data", Base64.encodeToString(cipher.doFinal(data), Base64.NO_WRAP)).commit()
    }.getOrDefault(false)
}

internal data class TelegramVideo(val id: String, val document: String, val title: String, val series: String,
    val season: Int, val episode: Int, val height: Int, val duration: Int)

internal class TelegramLibrary {
    companion object {
        const val MOVIES = "telegram:movies"
        const val SERIES = "telegram:series"
        fun category(id: String) = id == MOVIES || id == SERIES
        private val validId = Regex("[0-9a-f]{32}")
        private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(16)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        private fun normalized(s: String) = s.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        internal fun parse(data: JSONObject): List<TelegramVideo> {
            require(data.optInt("version") == 1)
            val a = data.optJSONArray("items") ?: throw IOException("Invalid Telegram catalog")
            return (0 until minOf(a.length(), 10000)).mapNotNull { i ->
                val r = a.optJSONObject(i) ?: return@mapNotNull null
                val id = r.str("id"); val doc = r.str("document"); val title = r.str("title").trim().take(240)
                if (!id.matches(validId) || doc.isBlank() || title.isBlank() || !r.str("mime").startsWith("video/") || r.optLong("size") <= 0) return@mapNotNull null
                val season = r.optInt("season"); val ep = r.optInt("episode")
                val series = r.str("series").take(160).trim().takeIf { season >= 0 && ep > 0 }.orEmpty()
                TelegramVideo(id, doc, title, series, season, ep, r.optInt("height"), r.optInt("duration"))
            }.distinctBy { it.id }
        }
    }
    private val client = Net.client.newBuilder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).callTimeout(150, TimeUnit.SECONDS).build()
    @Volatile private var items: Map<String, List<TelegramVideo>> = emptyMap()
    @Volatile private var connection: TelegramConnection? = null
    fun clear() { items = emptyMap(); connection = null }
    fun load(c: TelegramConnection): M3u.Result {
        val endpoint = c.endpoint.trimEnd('/')
        val data = client.newCall(Request.Builder().url("$endpoint/v1/catalog").header("Authorization", c.headers().getValue("Authorization")).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Telegram bridge HTTP ${response.code}")
            val out = ByteArrayOutputStream(); val buffer = ByteArray(16384)
            (response.body?.byteStream() ?: throw IOException("No catalog")).use { stream ->
                while (true) { val n = stream.read(buffer); if (n < 0) break; if (out.size() + n > 8_000_000) throw IOException("Catalog too large"); out.write(buffer, 0, n) }
            }
            JSONObject(out.toString("UTF-8"))
        }
        val videos = parse(data)
        val grouped = videos.groupBy { if (it.series.isNotBlank()) "s:${normalized(it.series)}" else "m:${it.document}" }
        val indexed = grouped.mapKeys { (k, _) -> "plusvod:tg:${hash(endpoint + k)}" }
        connection = c; items = indexed
        val movies = mutableListOf<VodItem>(); val series = mutableListOf<VodItem>()
        indexed.forEach { (id, list) ->
            val first = list.first(); val isSeries = first.series.isNotBlank()
            val item = VodItem(id, if (isSeries) first.series else first.title, "", "", "", "", isSeries, src = "telegram")
            if (isSeries) series += item else movies += item
        }
        val groups = linkedMapOf(MOVIES to movies, SERIES to series)
        return M3u.Result(emptyList(), emptyMap(), listOf(
            Category(MOVIES, tr("הספרייה שלי · Telegram", "My library · Telegram")),
            Category(SERIES, tr("הסדרות שלי · Telegram", "My series · Telegram"))), groups, null)
    }
    fun detail(item: VodItem): DetailState {
        val rows = items[item.id].orEmpty()
        if (rows.isEmpty()) return DetailState(item, false, error = tr("לא זמין. רענן את Telegram בהגדרות.", "Unavailable. Refresh Telegram in Settings."))
        val seasons = if (!item.series) emptyMap() else rows.groupBy { it.season }.toSortedMap().mapKeys { it.key.toString() }.mapValues { (_, videos) ->
            videos.groupBy { it.episode }.toSortedMap().map { (number, alternatives) ->
                val first = alternatives.first(); Episode("${item.id}:${first.season}:$number", number.toString(), first.title, "", "", "")
            }
        }
        return DetailState(item, false, title = item.name, movie = if (!item.series) resolve(item) else null, seasons = seasons)
    }
    fun resolve(item: VodItem, season: String = "", episode: String = ""): VodMeta? {
        val c = connection ?: return null
        val candidates = items[item.id].orEmpty().filter { !item.series || (it.season.toString() == season && it.episode.toString() == episode) }
        if (candidates.isEmpty()) return null
        // Same video document is a safe backup. Don't swap in a different cut merely because its name matches.
        val best = candidates.maxByOrNull { it.height } ?: return null
        val rows = listOf(best) + candidates.filter { it.id != best.id && it.document == best.document }
        val urls = rows.map { "${c.endpoint.trimEnd('/')}/v1/video/${it.id}" }
        val headers = urls.associateWith { c.headers() }
        return VodMeta(if (item.series) "series" else "direct", item.id, "", if (item.series) best.title else item.name,
            "", "", season, episode, query = item.name, src = "telegram", url = urls.first(), headers = c.headers(), alts = urls.drop(1), sourceHeaders = headers)
    }
}
