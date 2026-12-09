package com.bool.iptv

import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.CompletableDeferred
import java.io.File
import java.io.InputStreamReader
import kotlin.math.abs
import kotlin.math.max

/** מאגר הערוצים הפתוח של iptv-org: שמות רשמיים, שמות חלופיים ולוגואים. */
class Directory(private val dir: File) {
    data class Rec(val name: String, val country: String?, val logo: String?)

    private val idx = HashMap<String, MutableList<Rec>>()
    private val buckets = HashMap<String, MutableList<String>>()
    val ready = CompletableDeferred<Boolean>()

    fun load() {
        try {
            val chFile = cached("https://iptv-org.github.io/api/channels.json", "iptv_channels.json")
            val logos = HashMap<String, Pair<Int, String>>()
            try {
                readArray(cached("https://iptv-org.github.io/api/logos.json", "iptv_logos.json")) { o ->
                    val cid = o["channel"] ?: return@readArray
                    val url = o["url"] ?: return@readArray
                    val score = (if (o["feed"].isNullOrEmpty()) 4 else 0) +
                        (if ((o["width"]?.toDoubleOrNull() ?: 0.0) >= 200) 2 else 0) +
                        (if (o["format"]?.lowercase() in setOf("png", "svg")) 1 else 0)
                    val prev = logos[cid]
                    if (prev == null || score > prev.first) logos[cid] = score to url
                }
            } catch (_: Exception) { }
            readArray(chFile) { o ->
                if (!o["closed"].isNullOrEmpty() || !o["replaced_by"].isNullOrEmpty()) return@readArray
                val id = o["id"].orEmpty()
                val rec = Rec(o["name"].orEmpty(), o["country"], o["logo"]?.ifEmpty { null } ?: logos[id]?.second)
                val names = listOf(o["name"].orEmpty(), id.substringBefore('.')) + o["alt_names"].orEmpty().split("\u0001")
                for (n in names) {
                    val k = Names.key(n)
                    if (k.length >= 2) idx.getOrPut(k) { mutableListOf() }.add(rec)
                }
            }
            for (k in idx.keys) buckets.getOrPut(k.take(2)) { mutableListOf() }.add(k)
            ready.complete(true)
        } catch (e: Exception) {
            ready.complete(false)
        }
    }

    private fun cached(url: String, name: String): File {
        val f = File(dir, name)
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 7 * 86_400_000L) {
            val tmp = File(dir, "$name.tmp")
            try {
                Net.download(url, tmp)
                tmp.renameTo(f)
            } catch (e: Exception) {
                if (!f.exists()) throw e
            }
        }
        return f
    }

    private fun readArray(f: File, each: (Map<String, String>) -> Unit) {
        JsonReader(InputStreamReader(f.inputStream().buffered(), Charsets.UTF_8)).use { r ->
            r.beginArray()
            while (r.hasNext()) {
                if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                each(Net.readObject(r, null))
            }
            r.endArray()
        }
    }

    /** מועמדים לפי השם, מהמתאים ביותר. התאמה מקורבת רק לשמות ארוכים ובדמיון גבוה מאוד. */
    fun candidates(name: String?, country: String?): List<Rec> {
        if (name.isNullOrBlank() || !ready.isCompleted) return emptyList()
        val k = Names.key(name)
        if (k.length < 2) return emptyList()
        var c: List<Rec>? = idx[k]
        if (c == null && k.length >= 5) {
            var best = 0.0
            var bk: String? = null
            for (cand in buckets[k.take(2)].orEmpty()) {
                if (abs(cand.length - k.length) > 2) continue
                val s = similarity(k, cand)
                if (s > best) { best = s; bk = cand }
            }
            if (best >= 0.92) c = bk?.let { idx[it] }
        }
        return c.orEmpty().sortedWith(compareBy<Rec>({ country != null && it.country != country }, { it.logo == null }))
    }

    private fun similarity(a: String, b: String): Double {
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return 1.0 - prev[b.length].toDouble() / max(a.length, b.length)
    }
}
