package com.bool.iptv

import android.net.Uri
import android.util.Base64
import org.json.JSONObject

class Xtream(private val cfg: Config) {
    val base: String = cfg.server.trim().trimEnd('/').let {
        if (it.isNotEmpty() && !it.startsWith("http://", true) && !it.startsWith("https://", true)) "http://$it" else it
    }
    private val ua = mapOf("User-Agent" to Net.PLAYER_UA)

    private fun url(params: Map<String, String>): String {
        val b = Uri.parse("$base/player_api.php").buildUpon()
            .appendQueryParameter("username", cfg.username).appendQueryParameter("password", cfg.password)
        params.forEach { (k, v) -> if (v.isNotEmpty()) b.appendQueryParameter(k, v) }
        return b.build().toString()
    }

    private fun list(m: Map<String, String>, k: String) = m[k].orEmpty().split("\u0001").filter { it.isNotBlank() }

    fun account(): JSONObject = JSONObject(Net.text(url(emptyMap()), ua))

    fun categories(action: String) = Net.objects(url(mapOf("action" to action)), setOf("category_id", "category_name"), ua)
        .map { Category(it["category_id"].orEmpty(), it["category_name"].orEmpty()) }

    fun liveStreams() = Net.objects(
        url(mapOf("action" to "get_live_streams")),
        setOf("stream_id", "name", "stream_icon", "epg_channel_id", "category_id", "category_ids", "num", "tv_archive", "tv_archive_duration"), ua,
    ).map { m ->
        Channel(
            m["stream_id"].orEmpty(), m["name"].orEmpty(), m["stream_icon"].orEmpty(), m["epg_channel_id"].orEmpty(),
            list(m, "category_ids").ifEmpty { listOf(m["category_id"].orEmpty()) },
            m["num"]?.toDoubleOrNull()?.toInt() ?: 0,
            archiveDays = if (m["tv_archive"]?.toDoubleOrNull()?.toInt() == 1) (m["tv_archive_duration"]?.toDoubleOrNull()?.toInt() ?: 1).coerceAtLeast(1) else 0,
        )
    }

    fun vodStreams(cat: String) = Net.objects(
        url(mapOf("action" to "get_vod_streams", "category_id" to cat)),
        setOf("stream_id", "name", "stream_icon", "container_extension", "rating", "year", "release_date", "releasedate", "tmdb", "tmdb_id", "imdb", "imdb_id"), ua,
    ).map {
        VodItem(it["stream_id"].orEmpty(), it["name"].orEmpty(), it["stream_icon"].orEmpty(),
            it["container_extension"].orEmpty().ifEmpty { "mp4" }, it["rating"].orEmpty(), vodYear(it["year"] ?: it["release_date"] ?: it["releasedate"].orEmpty()), false,
            tmdb = it["tmdb_id"] ?: it["tmdb"].orEmpty(), imdb = it["imdb_id"] ?: it["imdb"].orEmpty())
    }

    fun series(cat: String) = Net.objects(
        url(mapOf("action" to "get_series", "category_id" to cat)),
        setOf("series_id", "name", "cover", "rating", "releaseDate", "release_date", "year", "tmdb", "tmdb_id", "imdb", "imdb_id"), ua,
    ).map {
        VodItem(it["series_id"].orEmpty(), it["name"].orEmpty(), it["cover"].orEmpty(), "", it["rating"].orEmpty(),
            vodYear(it["releaseDate"] ?: it["release_date"] ?: it["year"].orEmpty()), true,
            tmdb = it["tmdb_id"] ?: it["tmdb"].orEmpty(), imdb = it["imdb_id"] ?: it["imdb"].orEmpty())
    }

    fun vodInfo(id: String) = JSONObject(Net.text(url(mapOf("action" to "get_vod_info", "vod_id" to id)), ua))
    fun seriesInfo(id: String) = JSONObject(Net.text(url(mapOf("action" to "get_series_info", "series_id" to id)), ua))

    fun shortEpg(id: String): List<Prog> {
        val o = try {
            JSONObject(Net.text(url(mapOf("action" to "get_short_epg", "stream_id" to id, "limit" to "6")), ua))
        } catch (e: Exception) { return emptyList() }
        val a = o.optJSONArray("epg_listings") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val p = a.optJSONObject(i) ?: return@mapNotNull null
            val s = p.str("start_timestamp").toLongOrNull() ?: 0L
            val e = p.str("stop_timestamp").toLongOrNull() ?: 0L
            if (s == 0L || e == 0L) null else Prog(b64(p.str("title")), b64(p.str("description")), s, e)
        }
    }

    /**
     * The full guide of a channel, including past programs (get_simple_data_table).
     * "start" is kept as the provider writes it (server time), because catch-up addresses use it as is.
     */
    fun fullEpg(id: String): List<Prog> {
        val o = JSONObject(Net.text(url(mapOf("action" to "get_simple_data_table", "stream_id" to id)), ua))
        val a = o.optJSONArray("epg_listings") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val p = a.optJSONObject(i) ?: return@mapNotNull null
            val s = p.str("start_timestamp").toLongOrNull() ?: 0L
            val e = p.str("stop_timestamp").toLongOrNull() ?: 0L
            if (s == 0L || e == 0L) null
            else Prog(b64(p.str("title")), b64(p.str("description")), s, e, p.str("has_archive") == "1", p.str("start"))
        }.distinctBy { it.start }.sortedBy { it.start }
    }

    /**
     * Catch-up addresses for a past program, in the formats providers use:
     * /timeshift/user/pass/minutes/YYYY-MM-DD:HH-MM/id.ts, the same as HLS, and streaming/timeshift.php.
     */
    fun catchupUrls(id: String, p: Prog): List<String> {
        val minutes = ((p.end - p.start) / 60).coerceAtLeast(1)
        val start = p.startText.takeIf { it.length >= 16 }?.let { it.substring(0, 10) + ":" + it.substring(11, 16).replace(':', '-') }
            ?: java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.US).format(java.util.Date(p.start * 1000))
        val u = Uri.encode(cfg.username); val pw = Uri.encode(cfg.password)
        return listOf(
            "$base/timeshift/$u/$pw/$minutes/$start/$id.ts",
            "$base/timeshift/$u/$pw/$minutes/$start/$id.m3u8",
            "$base/streaming/timeshift.php?username=$u&password=$pw&stream=$id&start=$start&duration=$minutes",
        )
    }

    private fun b64(s: String) = try { String(Base64.decode(s, Base64.DEFAULT), Charsets.UTF_8) } catch (e: Exception) { s }

    fun streamUrl(kind: String, id: String, ext: String) =
        "$base/$kind/${Uri.encode(cfg.username)}/${Uri.encode(cfg.password)}/$id.$ext"

    fun xmltvUrl() = Uri.parse("$base/xmltv.php").buildUpon()
        .appendQueryParameter("username", cfg.username).appendQueryParameter("password", cfg.password).build().toString()
}
