package com.bool.iptv

import android.net.Uri
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone

/** The user's location: weather, clock, date, temperature units and local news. */
data class Place(
    val city: String, val region: String, val country: String, val cc: String,
    val lat: Double, val lon: Double, val tz: String,
) {
    val label get() = listOf(city, region.takeIf { it != city }, country).filter { !it.isNullOrBlank() }.joinToString(", ")
}

object Geo {
    /** Countries that use Fahrenheit. */
    private val FAHRENHEIT = setOf("US", "LR", "MM", "BS", "BZ", "KY", "PW", "FM", "MH", "PR", "GU", "VI", "AS", "MP")
    fun fahrenheit(cc: String) = cc.uppercase() in FAHRENHEIT

    fun zone(tz: String): TimeZone = runCatching { TimeZone.getTimeZone(ZoneId.of(tz)) }.getOrDefault(TimeZone.getDefault())

    /** Network address only (no GPS or location permission). HTTPS and bounded timeouts. */
    private val locationClient = Net.client.newBuilder()
        .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .followSslRedirects(false).build()

    private fun locationJson(url: String): JSONObject {
        require(url.startsWith("https://"))
        val request = okhttp3.Request.Builder().url(url).header("Accept", "application/json").build()
        return locationClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("Location HTTP ${response.code}")
            JSONObject(response.body?.string().orEmpty())
        }
    }

    internal fun networkPlace(o: JSONObject, lang: String, fallback: Boolean = false): Place {
        require(if (fallback) !o.optBoolean("error", false) else o.optBoolean("success", false))
        val cc = o.str("country_code").uppercase(Locale.ROOT)
        val city = o.str("city").trim()
        val region = o.str("region").trim()
        val lat = o.optDouble("latitude")
        val lon = o.optDouble("longitude")
        require(cc in Locale.getISOCountries().toSet() && (city.isNotBlank() || region.isNotBlank()))
        require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0)
        val rawTz = if (fallback) o.str("timezone") else o.optJSONObject("timezone")?.str("id").orEmpty()
        val tz = runCatching { ZoneId.of(rawTz).id }.getOrDefault(TimeZone.getDefault().id)
        return Place(city.ifBlank { region }, region, countryName(cc, lang), cc, lat, lon, tz)
    }

    fun detect(lang: String): Place {
        // The services infer the public IP from the request. No account data or GPS is sent.
        runCatching { networkPlace(locationJson("https://ipwho.is/?lang=${if (lang == "he") "en" else lang}"), lang) }
            .getOrNull()?.let { return it }
        return networkPlace(locationJson("https://ipapi.co/json/"), lang, fallback = true)
    }

    fun countryName(cc: String, lang: String) = Locale("", cc).getDisplayCountry(Locale.forLanguageTag(lang)).ifEmpty { cc }

    /** City search (Open-Meteo geocoding, names in the chosen language). */
    fun search(q: String, lang: String): List<Place> {
        val u = Uri.parse("https://geocoding-api.open-meteo.com/v1/search").buildUpon()
            .appendQueryParameter("name", q.trim()).appendQueryParameter("count", "10")
            .appendQueryParameter("language", lang).build().toString()
        val a = Net.json(u).optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { r ->
            Place(r.str("name"), r.str("admin1"), r.str("country"), r.str("country_code"),
                r.optDouble("latitude"), r.optDouble("longitude"), r.str("timezone").ifEmpty { TimeZone.getDefault().id })
        }
    }
}

// ================================================================ weather
data class DayForecast(val day: String, val max: Double, val min: Double, val code: Int)
data class Weather(val place: String, val temp: Double, val code: Int, val wind: Double, val days: List<DayForecast>, val fahrenheit: Boolean)

object WeatherApi {
    fun load(p: Place, lang: String): Weather {
        val f = Geo.fahrenheit(p.cc)
        val u = "https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}" +
            "&current=temperature_2m,weather_code,wind_speed_10m&daily=temperature_2m_max,temperature_2m_min,weather_code" +
            "&timezone=${Uri.encode(p.tz.ifEmpty { "auto" })}&forecast_days=3" + (if (f) "&temperature_unit=fahrenheit&wind_speed_unit=mph" else "")
        val j = Net.json(u)
        val cur = j.optJSONObject("current") ?: JSONObject()
        val d = j.optJSONObject("daily") ?: JSONObject()
        val times = d.optJSONArray("time") ?: JSONArray()
        val dayFmt = SimpleDateFormat("EEEE", Locale.forLanguageTag(lang))
        val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val days = (0 until times.length()).map { i ->
            val name = runCatching { dayFmt.format(inFmt.parse(times.optString(i))!!) }.getOrDefault("")
            DayForecast(name, d.optJSONArray("temperature_2m_max")?.optDouble(i) ?: 0.0,
                d.optJSONArray("temperature_2m_min")?.optDouble(i) ?: 0.0, d.optJSONArray("weather_code")?.optInt(i) ?: 0)
        }
        return Weather(p.city, cur.optDouble("temperature_2m"), cur.optInt("weather_code"), cur.optDouble("wind_speed_10m"), days, f)
    }

    fun describe(code: Int) = when (code) {
        0 -> tr("בהיר", "Clear"); 1 -> tr("בהיר ברובו", "Mostly clear"); 2 -> tr("מעונן חלקית", "Partly cloudy"); 3 -> tr("מעונן", "Cloudy")
        45, 48 -> tr("ערפל", "Fog"); in 51..57 -> tr("טפטוף", "Drizzle"); in 61..67 -> tr("גשם", "Rain"); in 71..77 -> tr("שלג", "Snow")
        in 80..82 -> tr("ממטרים", "Showers"); 85, 86 -> tr("ממטרי שלג", "Snow showers"); in 95..99 -> tr("סופות רעמים", "Thunderstorms"); else -> ""
    }
}

// ================================================================ news (direct Hebrew breaking-news feeds; other languages use Google News)
data class Flash(val title: String, val time: Long, val link: String, val source: String = "")

object NewsApi {
    /** Editions that Google News publishes (country:language). */
    private val EDITIONS = setOf(
        "US:en", "GB:en", "AU:en", "CA:en", "IN:en", "IE:en", "NZ:en", "ZA:en", "SG:en", "IL:en", "PH:en", "NG:en", "KE:en", "PK:en", "MY:en",
        "IL:he", "FR:fr", "CA:fr", "BE:fr", "CH:fr", "MA:fr", "SN:fr", "DE:de", "AT:de", "CH:de", "ES:es", "MX:es-419", "AR:es-419",
        "CO:es-419", "CL:es-419", "PE:es-419", "VE:es-419", "US:es-419", "CU:es-419", "IT:it", "BR:pt-419", "PT:pt-150", "RU:ru", "UA:ru",
        "UA:uk", "TR:tr", "PL:pl", "NL:nl", "BE:nl", "RO:ro", "GR:el", "EG:ar", "SA:ar", "AE:ar", "LB:ar", "IN:hi", "CN:zh-Hans", "TW:zh-Hant",
        "HK:zh-Hant", "JP:ja", "KR:ko", "SE:sv", "NO:no", "HU:hu", "CZ:cs", "SK:sk",
    )

    private const val YNET = "https://www.ynet.co.il/Integration/StoryRss1854.xml"
    private const val WALLA = "https://www.walla.co.il/rss/feed/news/breaking-news"
    private val newsClient = Net.client.newBuilder().connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS).readTimeout(10, java.util.concurrent.TimeUnit.SECONDS).callTimeout(14, java.util.concurrent.TimeUnit.SECONDS).build()

    fun url(lang: String, cc: String): String {
        if (lang == "he") return YNET
        val l = I18n.lang(lang)
        val base = l.newsHl.substringBefore('-').let { if (it == "es" || it == "pt" || it == "zh") l.newsHl else it }
        val local = EDITIONS.firstOrNull { it.startsWith("${cc.uppercase()}:") && it.substringAfter(':').substringBefore('-') == lang }
        val (gl, hl) = if (local != null) local.substringBefore(':') to local.substringAfter(':') else l.newsGl to base
        return "https://news.google.com/rss?hl=$hl&gl=$gl&ceid=$gl:$hl"
    }

    fun flashes(lang: String, cc: String): List<Flash> {
        if (lang != "he") return fetch(url(lang, cc), "", false)
        // Use publisher breaking-news feeds, not an aggregator of teaser headlines.
        // Fall back to the second publisher if the first returns nothing fresh or fails.
        val feeds = listOf(YNET to "ynet", WALLA to "וואלה")
        for ((address, name) in feeds) {
            val rows = runCatching { fetch(address, name, true) }.getOrDefault(emptyList())
            if (rows.isNotEmpty()) return rows
        }
        return emptyList()
    }

    private fun fetch(address: String, source: String, hebrew: Boolean): List<Flash> {
        val request = okhttp3.Request.Builder().url(address).header("User-Agent", "Mozilla/5.0 (Linux; Android) BoolTVPlus").build()
        return newsClient.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("News HTTP ${r.code}")
            (r.body?.byteStream() ?: throw java.io.IOException("Empty news feed")).use { parse(it, source, hebrew) }
        }
    }

    internal fun parse(ins: java.io.InputStream, source: String, hebrew: Boolean, now: Long = System.currentTimeMillis()): List<Flash> {
        val xp = Xml.newPullParser()
        xp.setInput(ins, null)
        val out = ArrayList<Flash>()
        var itemDepth = -1
        var fieldDepth = -1
        var field = ""
        val fields = linkedMapOf<String, StringBuilder>()
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).apply { isLenient = false }
        var ev = xp.eventType
        while (ev != XmlPullParser.END_DOCUMENT && out.size < 150) {
            when (ev) {
                XmlPullParser.START_TAG -> when {
                    xp.name == "item" -> { itemDepth = xp.depth; fieldDepth = -1; fields.clear() }
                    itemDepth >= 0 && xp.depth == itemDepth + 1 && xp.name in setOf("title", "link", "pubDate", "description") -> {
                        field = xp.name; fieldDepth = xp.depth; fields[field] = StringBuilder()
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> if (fieldDepth >= 0) {
                    val b = fields[field]; if (b != null && b.length < 16000) b.append(xp.text.orEmpty().take(16000 - b.length))
                }
                XmlPullParser.END_TAG -> {
                    if (xp.depth == fieldDepth) fieldDepth = -1
                    if (xp.depth == itemDepth && xp.name == "item") {
                        fun value(key: String) = fields[key]?.toString().orEmpty().trim()
                        fun plain(key: String) = android.text.Html.fromHtml(value(key), android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
                        val t = runCatching { fmt.parse(value("pubDate"))!!.time }.getOrDefault(0L)
                        val text = if (hebrew) NewsText.compose(plain("title"), plain("description")) else plain("title")
                        if (text.isNotBlank() && (!hebrew || t in (now - 24 * 60 * 60_000L)..(now + 5 * 60_000L))) out += Flash(text, t, value("link"), source)
                        itemDepth = -1; fieldDepth = -1
                    }
                }
            }
            ev = xp.nextToken()
        }
        return out.sortedByDescending { it.time }.distinctBy { it.title }.take(30)
    }
}
