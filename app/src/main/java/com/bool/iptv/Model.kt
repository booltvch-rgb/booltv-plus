package com.bool.iptv

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Category(val id: String, val name: String)

/** An additional playlist: an M3U address, or another Xtream account (read through its M3U output). */
data class Playlist(
    val name: String, val kind: String, val url: String = "", val epg: String = "",
    val server: String = "", val user: String = "", val pass: String = "",
) {
    val xtream get() = kind == "xtream"
    fun m3uUrl(): String = if (!xtream) url.trim() else {
        val b = server.trim().trimEnd('/').let { if (it.startsWith("http", true)) it else "http://$it" }
        "$b/get.php?username=${android.net.Uri.encode(user)}&password=${android.net.Uri.encode(pass)}&type=m3u_plus&output=ts"
    }
    fun epgUrl(): String = epg.trim().ifEmpty {
        if (!xtream) "" else {
            val b = server.trim().trimEnd('/').let { if (it.startsWith("http", true)) it else "http://$it" }
            "$b/xmltv.php?username=${android.net.Uri.encode(user)}&password=${android.net.Uri.encode(pass)}"
        }
    }
    val valid get() = if (xtream) server.isNotBlank() && user.isNotBlank() && pass.isNotBlank() else url.startsWith("http", true)

    companion object {
        fun json(p: Playlist) = JSONObject().put("name", p.name).put("kind", p.kind).put("url", p.url).put("epg", p.epg)
            .put("server", p.server).put("user", p.user).put("pass", p.pass)
        fun from(o: JSONObject) = Playlist(o.str("name"), o.str("kind").ifEmpty { "m3u" }, o.str("url"), o.str("epg"),
            o.str("server"), o.str("user"), o.str("pass"))
        fun listJson(l: List<Playlist>) = org.json.JSONArray().apply { l.forEach { put(json(it)) } }
        fun listFrom(s: String): List<Playlist> = runCatching {
            val a = org.json.JSONArray(s); (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::from) }
        }.getOrDefault(emptyList())
    }
}
data class Channel(
    val id: String, val name: String, val icon: String, val epgId: String, val categoryIds: List<String>, val num: Int,
    /** Direct addresses (internet radio); empty = a channel of the Xtream provider */
    val urls: List<String> = emptyList(), val headers: Map<String, String> = emptyMap(),
    val radio: Boolean = false, val desc: String = "", val group: String = "",
    /** Days of catch-up (tv_archive) the provider keeps for this channel; 0 = none */
    val archiveDays: Int = 0,
    val sourceHeaders: Map<String, Map<String, String>> = emptyMap(),
) {
    val kids get() = id.startsWith("kids:")
    val direct get() = urls.isNotEmpty()
    fun headersFor(url: String) = sourceHeaders[url] ?: headers
}

data class VodItem(
    val id: String, val name: String, val image: String, val ext: String, val rating: String, val year: String, val series: Boolean,
    val src: String = "xt", val url: String = "", val desc: String = "",
    val tmdb: String = "", val imdb: String = "",
    val refs: List<PlusVodRef> = emptyList(),
)
data class Prog(val title: String, val desc: String, val start: Long, val end: Long, val archive: Boolean = false, val startText: String = "")
data class Ident(val title: String, val logo: String?)
data class Episode(val id: String, val num: String, val title: String, val ext: String, val image: String, val duration: String,
    val refs: List<PlusVodRef> = emptyList())
data class VodMeta(
    val kind: String, val id: String, val ext: String, val title: String, val tmdb: String,
    val year: String, val season: String = "", val episode: String = "", val query: String,
    val imdb: String = "", val src: String = "xt", val url: String = "", val headers: Map<String, String> = emptyMap(),
    val subUrl: String = "",
    /** Other addresses for the same item (catch-up has several URL formats) */
    val alts: List<String> = emptyList(),
    /** Catch-up and recordings: no online subtitle search */
    val live: Boolean = false,
    val sourceHeaders: Map<String, Map<String, String>> = emptyMap(),
) { fun headersFor(url: String) = sourceHeaders[url] ?: headers }
enum class CatKind { LIVE, VOD, SERIES, RADIO }

enum class SubscriptionNotice { RENEWAL, EXPIRED }

data class AccountInfo(val status: String, val exp: Long?, val maxCons: String, val activeCons: String, val created: Long?, val trial: Boolean) {
    val reportedExpired get() = status.trim().equals("expired", ignoreCase = true)

    fun isExpired(now: Long): Boolean =
        reportedExpired || (exp != null && exp <= now)

    fun renewalDue(now: Long): Boolean =
        !isExpired(now) && (exp != null && exp - now <= 7 * 24 * 60 * 60)

    companion object {
        fun from(user: JSONObject) = AccountInfo(
            user.str("status"), user.str("exp_date").toLongOrNull()?.takeIf { it > 0 },
            user.str("max_connections"), user.str("active_cons"), user.str("created_at").toLongOrNull(),
            user.str("is_trial") == "1",
        )
    }
}

data class GridState(
    val kind: CatKind, val cat: Category, val items: List<VodItem>? = null, val error: String? = null,
)
data class DetailState(
    val item: VodItem, val loading: Boolean = true, val error: String? = null,
    val title: String = item.name, val image: String = item.image, val meta: List<String> = emptyList(),
    val plot: String = "", val movie: VodMeta? = null, val seasons: Map<String, List<Episode>> = emptyMap(),
    val tmdb: String = "", val imdb: String = "", val origTitle: String = "",
    val webPage: String = "",
    val watchOptions: List<WatchOption>? = null,
    val watchLoading: Boolean = false,
    val watchSelection: String = "",
)

data class Config(
    val server: String = "", val username: String = "", val password: String = "",
    val anthropicKey: String = "", val anthropicModel: String = "claude-haiku-5-5",
    val osKey: String = "",
    /** Subtitle languages in order; empty = the app language, then English */
    val subLangs: String = "",
    val xmltvUrls: List<String> = emptyList(), val useProviderXmltv: Boolean = false,
    val osUser: String = "", val osPass: String = "",
    val newsOn: Boolean = true,
    /** Backup addresses of the Xtream server */
    val backupServers: List<String> = emptyList(),
    /** App language; empty = the device language */
    val lang: String = "",
    /** Location (weather, clock, units, local news) */
    val place: Place? = null,
    /** Additional playlists (M3U, or another Xtream account) */
    val playlists: List<Playlist> = emptyList(),
) {
    val hasMain get() = server.isNotBlank() && username.isNotBlank() && password.isNotBlank()
    val configured get() = hasMain || playlists.any { it.valid }
    val appLang get() = lang.ifBlank { I18n.deviceLang() }
    val langOrder get() = subLangs.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        .ifEmpty { listOf(appLang, "en").distinct() }
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("bool", Context.MODE_PRIVATE)
    private fun s(k: String, d: String = "") = sp.getString(k, d) ?: d

    fun load() = Config(
        server = s("server"), username = s("username"), password = s("password"),
        anthropicKey = s("anthropic_key"), anthropicModel = s("anthropic_model", "claude-haiku-5-5"),
        osKey = s("os_key"), subLangs = s("sub_langs"),
        xmltvUrls = s("xmltv").lines().map { it.trim() }.filter { it.isNotEmpty() },
        useProviderXmltv = sp.getBoolean("prov_xmltv", false), osUser = s("os_user"), osPass = s("os_pass"),
        newsOn = sp.getBoolean("news_on", true),
        backupServers = s("backup_servers").lines().map { it.trim() }.filter { it.isNotEmpty() },
        lang = s("lang"), place = placeFrom(s("place")), playlists = Playlist.listFrom(s("playlists")),
    )

    fun save(c: Config) = sp.edit()
        .putString("server", c.server).putString("username", c.username).putString("password", c.password)
        .putString("anthropic_key", c.anthropicKey).putString("anthropic_model", c.anthropicModel)
        .putString("os_key", c.osKey).putString("sub_langs", c.subLangs)
        .putString("xmltv", c.xmltvUrls.joinToString("\n")).putBoolean("prov_xmltv", c.useProviderXmltv)
        .putString("os_user", c.osUser).putString("os_pass", c.osPass)
        .putBoolean("news_on", c.newsOn)
        .putString("backup_servers", c.backupServers.joinToString("\n"))
        .putString("lang", c.lang).putString("place", c.place?.let { placeJson(it).toString() } ?: "")
        .putString("playlists", Playlist.listJson(c.playlists).toString())
        .putLong("updated", System.currentTimeMillis())
        .apply()

    // Network location is local to this device; it is not part of the account snapshot.
    var autoLocation: Boolean
        get() = sp.getBoolean("auto_location", s("place").isBlank())
        set(v) { sp.edit().putBoolean("auto_location", v).apply() }
    var networkPlace: Place?
        get() = placeFrom(s("network_place"))
        set(v) { sp.edit().putString("network_place", v?.let { placeJson(it).toString() }.orEmpty()).apply() }

    /** When the settings were last changed on this device (for sync between devices). */
    val updated get() = sp.getLong("updated", 0L)
    fun touch() = sp.edit().putLong("updated", System.currentTimeMillis()).apply()

    var lastStream: String?
        get() = sp.getString("last_stream", null)
        set(v) = sp.edit().putString("last_stream", v).apply()
    var lastCategory: String?
        get() = sp.getString("last_category", null)
        set(v) = sp.edit().putString("last_category", v).apply()
    var lastRadioCat: String?
        get() = sp.getString("last_radio_cat", null)
        set(v) = sp.edit().putString("last_radio_cat", v).apply()
    var lastRenewalReminder: String
        get() = s("last_renewal_reminder")
        set(v) = sp.edit().putString("last_renewal_reminder", v).apply()

    // Favorites and hidden categories
    var favorites: List<String>
        get() = s("favorites").split('\n').filter { it.isNotEmpty() }
        set(v) { sp.edit().putString("favorites", v.joinToString("\n")).apply(); touch() }
    var hidden: Set<String>
        get() = s("hidden").split('\n').filter { it.isNotEmpty() }.toSet()
        set(v) { sp.edit().putString("hidden", v.joinToString("\n")).apply(); touch() }

    var hiddenChannels: Set<String>
        get() = s("hidden_channels").lineSequence().filter(String::isNotBlank).toSet()
        set(v) { sp.edit().putString("hidden_channels", v.joinToString("\n")).apply() }
    var groupChannels: Boolean
        get() = sp.getBoolean("group_channels", false)
        set(v) { sp.edit().putBoolean("group_channels", v).apply() }
    var syncDirty: Boolean
        get() = sp.getBoolean("account_sync_dirty", false)
        set(v) { sp.edit().putBoolean("account_sync_dirty", v).apply() }

    companion object {
        fun placeJson(p: Place) = JSONObject().put("city", p.city).put("region", p.region).put("country", p.country)
            .put("cc", p.cc).put("lat", p.lat).put("lon", p.lon).put("tz", p.tz)
        fun placeFrom(s: String): Place? = runCatching {
            if (s.isBlank()) null else JSONObject(s).let {
                Place(it.str("city"), it.str("region"), it.str("country"), it.str("cc"), it.optDouble("lat"), it.optDouble("lon"), it.str("tz"))
            }
        }.getOrNull()
    }
}

class JsonStore(private val file: File) {
    fun read(): JSONObject = try { JSONObject(file.readText()) } catch (e: Exception) { JSONObject() }
    @Synchronized fun write(o: JSONObject) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file)
    }
}

fun JSONObject.str(k: String): String {
    val v = opt(k)
    if (v == null || v == JSONObject.NULL) return ""
    val t = v.toString()
    // ספקים רבים ממלאים שדות ריקים ב-"n/A"
    return if (t.trim().lowercase() in setOf("n/a", "null", "none")) "" else t
}

/** The time zone of the chosen location (the clock and the TV guide are shown in it). */
@Volatile var appZone: java.util.TimeZone = java.util.TimeZone.getDefault()

fun hhmm(sec: Long): String = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = appZone }.format(Date(sec * 1000))

/** A language name in the app language ("he" → "Hebrew" / "עברית"…). */
fun langName(l: String): String = Locale.forLanguageTag(if (l == "iw") "he" else l).getDisplayLanguage(I18n.locale)
    .replaceFirstChar { it.titlecase(I18n.locale) }.ifEmpty { l }
