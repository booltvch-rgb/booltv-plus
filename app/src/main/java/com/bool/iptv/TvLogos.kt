package com.bool.iptv

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * מאגר הלוגואים tv-logo/tv-logos: כ-10,700 לוגואים של ערוצי טלוויזיה ושירותי VOD, מסודרים לפי מדינה
 * (למשל countries/israel/channel14-il.png). רשימת הקבצים מגיעה עם האפליקציה ומתעדכנת פעם בשבוע מ-GitHub.
 */
object TvLogos {
    private const val RAW = "https://raw.githubusercontent.com/tv-logo/tv-logos/main/"
    private const val TREE = "https://api.github.com/repos/tv-logo/tv-logos/git/trees/main?recursive=1"
    private data class Entry(val path: String, val cc: String?)

    private val idx = HashMap<String, MutableList<Entry>>()
    @Volatile var ready = false; private set

    /** שם תיקיית מדינה ("united-kingdom") לקוד ISO ("GB"). */
    private val folderCc: Map<String, String> by lazy {
        val m = HashMap<String, String>()
        for (cc in Locale.getISOCountries()) {
            val n = Locale("", cc).getDisplayCountry(Locale.ENGLISH).lowercase().replace(Regex("[^a-z]+"), "-").trim('-')
            m[n] = cc
        }
        m["united-kingdom"] = "GB"; m["united-states"] = "US"; m["russia"] = "RU"; m["south-korea"] = "KR"
        m["czech-republic"] = "CZ"; m["bosnia-and-herzegovina"] = "BA"; m["north-macedonia"] = "MK"
        m
    }

    fun load(ctx: Context) {
        if (ready) return
        val cache = File(ctx.filesDir, "tvlogos.txt")
        val lines = runCatching { if (cache.exists()) cache.readLines() else null }.getOrNull()
            ?: runCatching { ctx.assets.open("tvlogos.txt").bufferedReader().readLines() }.getOrDefault(emptyList())
        build(lines)
        // עדכון שבועי ברקע
        if (!cache.exists() || System.currentTimeMillis() - cache.lastModified() > 7 * 86_400_000L) runCatching {
            val tree = JSONObject(Net.text(TREE)).optJSONArray("tree")
            if (tree != null && tree.length() > 5000) {
                val fresh = (0 until tree.length()).mapNotNull { tree.optJSONObject(it) }
                    .filter { it.str("type") == "blob" }.map { it.str("path") }
                    .filter { Regex("\\.(png|svg|jpg)$").containsMatchIn(it) && !it.contains("mosaic") }
                cache.writeText(fresh.joinToString("\n"))
                synchronized(idx) { idx.clear() }
                build(fresh)
            }
        }
    }

    private fun build(lines: List<String>) {
        val m = HashMap<String, MutableList<Entry>>()
        for (p in lines) {
            val parts = p.split('/')
            if (parts.size < 2) continue
            val cc = if (parts[0] == "countries") folderCc[parts[1]] else null
            val stem = parts.last().substringBeforeLast('.')
                .replace(Regex("-(${cc?.lowercase() ?: "[a-z]{2}"}|int|eu)$"), "")
            for (variant in listOf(stem, stem.replace(Regex("-(hd|uhd|4k|fhd|sd)$"), ""))) {
                val k = Names.key(variant.replace('-', ' '))
                if (k.length >= 2) m.getOrPut(k) { mutableListOf() }.add(Entry(p, cc))
            }
        }
        synchronized(idx) { idx.putAll(m) }
        ready = m.isNotEmpty()
    }

    /** לוגו לפי שם, עדיפות למדינה הנכונה. מספרים בשם חייבים להיות זהים (ערוץ 11 לא יקבל לוגו של ערוץ 12). */
    fun match(name: String?, country: String?): String? {
        if (name.isNullOrBlank() || !ready) return null
        val k = Names.key(Names.cleanTitle(Names.splitPrefix(name).second))
        if (k.length < 2) return null
        // התאמה מדויקת של השם המנורמל בלבד (כולל המספרים שבו)
        val c = synchronized(idx) { idx[k]?.toList() } ?: return null
        val pick = c.sortedWith(compareBy({ country != null && it.cc != country }, { it.cc == null && !it.path.startsWith("misc") }))
            .firstOrNull() ?: return null
        return RAW + pick.path.split('/').joinToString("/") { android.net.Uri.encode(it) }
    }
}
