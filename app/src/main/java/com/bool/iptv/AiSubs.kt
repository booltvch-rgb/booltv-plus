package com.bool.iptv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * כתוביות AI: תרגום קובץ כתוביות קיים (אנגלית או שפה אחרת) לעברית בעזרת Claude.
 * הזמנים נשמרים כמו במקור, כך שהסנכרון זהה לכתוביות שתורגמו.
 */
object AiSubs {
    data class Cue(val time: String, val text: String)

    fun parse(srt: String): List<Cue> =
        srt.replace("\r\n", "\n").split(Regex("\\n\\s*\\n")).mapNotNull { block ->
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotEmpty() }
            val t = lines.indexOfFirst { it.contains("-->") }
            if (t < 0) null else Cue(lines[t].trim(), lines.drop(t + 1).joinToString("\n").replace(Regex("<[^>]+>"), "").trim())
        }.filter { it.text.isNotEmpty() }

    fun write(cues: List<Cue>, he: List<String?>): String {
        val sb = StringBuilder()
        var n = 1
        cues.forEachIndexed { i, c ->
            val t = he.getOrNull(i)?.trim().orEmpty()
            if (t.isNotEmpty()) sb.append(n++).append('\n').append(c.time).append('\n').append(t).append("\n\n")
        }
        return sb.toString()
    }

    private fun prompt(title: String, sourceLanguage: String, lines: JSONArray) = """You are a professional Israeli subtitle translator.
Translate these subtitle lines from "$title" into natural, concise Hebrew, the way subtitles are written in Israel.
The source language is ${sourceLanguage.ifBlank { "unspecified" }}. Preserve grammatical gender of speakers and addressees when explicit in the source
or established by neighboring lines. When it is unclear, use a natural neutral phrasing where possible.
Keep the meaning and tone, keep names, keep line breaks (\n) only where they help reading, and translate sound
descriptions briefly in brackets. Never merge, split, skip or reorder items. Reply with JSON only:
{"he":[{"i":0,"t":"..."}]}
Lines:
$lines"""

    /**
     * מתרגם בקבוצות של 70 שורות, עד 4 בקשות במקביל. הקבוצה הראשונה מתורגמת לבד וראשונה,
     * כדי שהכתוביות יופיעו מהר מתחילת הסרט; onProgress נקרא אחרי כל קבוצה.
     */
    /** תרגום במכשיר (ML Kit), כשאין מפתח Anthropic. */
    /** בלי מפתח: Google Translate בקבוצות של 100 שורות. */
    suspend fun translateFree(
        cues: List<Cue>, target: String, sourceLanguage: String, onProgress: suspend (done: Int, total: Int, he: List<String?>) -> Unit,
    ): List<String?> = withContext(Dispatchers.IO) {
        val he = MutableList<String?>(cues.size) { null }
        val chunks = cues.indices.chunked(100)
        chunks.forEachIndexed { n, idx ->
            val res = runCatching { FreeAi.translate(idx.map { cues[it].text }, target, source = sourceLanguage.ifBlank { "auto" }) }.getOrDefault(emptyList())
            idx.forEachIndexed { k, i -> he[i] = res.getOrNull(k) }
            onProgress(n + 1, chunks.size, he.toList())
        }
        he
    }

    suspend fun translate(
        cfg: Config, title: String, cues: List<Cue>, target: String, sourceLanguage: String = "",
        onProgress: suspend (done: Int, total: Int, he: List<String?>) -> Unit,
    ): List<String?> = if (cfg.anthropicKey.isBlank() || target != "he") translateFree(cues, target, sourceLanguage, onProgress) else withContext(Dispatchers.IO) {
        val he = MutableList<String?>(cues.size) { null }
        val chunks = cues.indices.chunked(70)
        var done = 0
        suspend fun run(idx: List<Int>) {
            val arr = JSONArray()
            idx.forEachIndexed { k, i -> arr.put(JSONObject().put("i", k).put("t", cues[i].text)) }
            var res: JSONArray? = null
            repeat(2) { if (res == null) res = runCatching { Claude.json(cfg, prompt(title, sourceLanguage, arr), 8000).optJSONArray("he") }.getOrNull() }
            val r = res ?: return
            for (j in 0 until r.length()) {
                val o = r.optJSONObject(j) ?: continue
                val k = o.optInt("i", -1)
                if (k in idx.indices) synchronized(he) { he[idx[k]] = o.str("t") }
            }
        }
        if (chunks.isNotEmpty()) { run(chunks.first()); done = 1; onProgress(done, chunks.size, he.toList()) }
        val sem = Semaphore(4)
        coroutineScope {
            chunks.drop(1).map { c ->
                async {
                    sem.withPermit { run(c) }
                    val snapshot = synchronized(he) { done++; done to he.toList() }
                    onProgress(snapshot.first, chunks.size, snapshot.second)
                }
            }.awaitAll()
        }
        he
    }
}
