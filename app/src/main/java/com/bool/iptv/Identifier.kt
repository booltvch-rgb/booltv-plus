package com.bool.iptv

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** מזהה ערוצים: קודם מול iptv-org, ומה שלא זוהה נשלח ל-Claude לנרמול ולהתאמה חוזרת. */
class Identifier(private val store: JsonStore, private val dir: Directory, private val cfg: () -> Config) {
    val map = mutableStateMapOf<String, Ident>()
    private val persisted: JSONObject = store.read()
    private val mutex = Mutex()

    init {
        persisted.keys().forEach { k ->
            persisted.optJSONObject(k)?.let { map[k] = Ident(it.str("t"), it.str("l").ifEmpty { null }) }
        }
    }

    private fun digits(s: String) = Regex("\\d+").findAll(Names.norm(s)).map { it.value.trimStart('0') }.toList()

    /** התאמה מקובלת רק אם המספרים בשם זהים (ערוץ 11 לא יהפוך לערוץ 14) והמדינה לא סותרת. */
    private fun accept(orig: String, rec: Directory.Rec, country: String?) =
        digits(orig) == digits(rec.name) && (country == null || rec.country == null || rec.country == country)

    private fun pick(orig: String, name: String?, country: String?) =
        dir.candidates(name, country).firstOrNull { accept(orig, it, country) }

    suspend fun process(chs: List<Channel>, countryHint: String? = null) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val names = chs.map { it.name }.distinct().filter { !map.containsKey(it) }
            if (names.isEmpty()) return@withContext
            val ok = dir.ready.await()
            val found = HashMap<String, Ident>()
            val unknown = ArrayList<String>()
            for (n in names) {
                val (cc, core) = Names.splitPrefix(n)
                val r = if (ok) pick(core, core, cc ?: countryHint) else null
                if (r != null) found[n] = Ident(r.name, r.logo) else unknown += n
            }
            publish(found, true)
            val c = cfg()
            for (batch in unknown.chunked(60)) {
                val res = try {
                    Ai.json(c, Prompts.IDENT + JSONArray(batch).toString(), 6000).optJSONArray("results")
                } catch (e: Exception) { null }
                val got = HashMap<String, JSONObject>()
                if (res != null) for (i in 0 until res.length()) res.optJSONObject(i)?.let { got[it.str("input")] = it }
                val out = HashMap<String, Ident>()
                for (n in batch) {
                    val r = got[n]
                    val (cc0, core) = Names.splitPrefix(n)
                    val cc = cc0 ?: countryHint ?: r?.str("country")?.uppercase()?.ifEmpty { null }
                    var rec: Directory.Rec? = null
                    if (r != null && ok) {
                        val alt = r.optJSONArray("alt")
                        val cands = listOf(r.str("name")) + (0 until (alt?.length() ?: 0)).map { alt!!.optString(it) }
                        for (cand in cands) { rec = pick(core, cand, cc); if (rec != null) break }
                    }
                    out[n] = Ident(rec?.name ?: r?.str("name")?.ifEmpty { null } ?: Names.cleanTitle(core), rec?.logo)
                }
                publish(out, res != null)
            }
        }
    }

    private suspend fun publish(m: Map<String, Ident>, persist: Boolean) {
        if (m.isEmpty()) return
        withContext(Dispatchers.Main) { map.putAll(m) }
        if (persist) synchronized(persisted) {
            m.forEach { (k, v) -> persisted.put(k, JSONObject().put("t", v.title).put("l", v.logo ?: "")) }
            store.write(persisted)
        }
    }
}
