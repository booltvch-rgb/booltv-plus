package com.bool.iptv

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * תחליפים חינמיים ל-Anthropic, בלי מפתח ובלי חשבון:
 *  - Google Translate (הממשק הציבורי של translate.googleapis.com): תרגום כתוביות ותקצירים. מהיר (120 שורות בשנייה).
 *  - Pollinations (text.pollinations.ai): מודל שפה חינמי לשירות הציבור, למשימות שדורשות הבנה:
 *    זיהוי ערוצים, סיווג קטגוריות ושמות רשמיים של סרטים בעברית.
 * כשיש מפתח Anthropic בהגדרות, Claude משמש במקומם (איכות גבוהה יותר).
 */
object FreeAi {
    private fun gtUrl(target: String, source: String) = "https://translate.googleapis.com/translate_a/t?client=gtx&sl=" +
        (if (source == "he") "iw" else source) + "&tl=" +
        (if (target == "he") "iw" else target) + "&dt=t"
    private const val POLL = "https://text.pollinations.ai/openai"
    private val pollLock = Mutex()

    /** תרגום רשימת טקסטים לעברית. מחזיר null לטקסט שלא תורגם. */
    fun translate(texts: List<String>, target: String = "he", client: OkHttpClient = Net.client, source: String = "auto"): List<String?> {
        val out = MutableList<String?>(texts.size) { null }
        var i = 0
        while (i < texts.size) {
            // עד 100 שורות או כ-4000 תווים בבקשה
            var j = i; var chars = 0
            while (j < texts.size && j - i < 100 && chars + texts[j].length < 4000) { chars += texts[j].length; j++ }
            if (j == i) j = i + 1
            val part = texts.subList(i, j)
            val res = runCatching { gt(part, target, client, source) }.recoverCatching { Thread.sleep(800); gt(part, target, client, source) }.getOrNull()
            res?.forEachIndexed { k, t -> out[i + k] = t }
            i = j
        }
        return out
    }

    private fun gt(texts: List<String>, target: String, client: OkHttpClient, source: String): List<String?> {
        val body = FormBody.Builder().apply { texts.forEach { add("q", it) } }.build()
        val rq = Request.Builder().url(gtUrl(target, source)).post(body).header("User-Agent", "Mozilla/5.0 (Linux; Android 14)").build()
        val text = client.newCall(rq).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Google Translate: ${r.code}")
            r.body?.string().orEmpty()
        }
        val arr = JSONArray(text)
        // שורה אחת: ["תרגום","en"] או "תרגום"; כמה שורות: [["תרגום","en"], ...]
        if (texts.size == 1 && arr.length() > 0 && arr.opt(0) is String) return listOf(arr.optString(0))
        return (0 until texts.size).map { k ->
            when (val v = arr.opt(k)) { is JSONArray -> v.optString(0).ifEmpty { null }; is String -> v; else -> null }
        }
    }

    /** מודל שפה חינמי. מחזיר אובייקט JSON מתוך התשובה. הבקשות עוברות אחת-אחת, עם המתנה אם השירות עמוס. */
    suspend fun json(prompt: String): JSONObject = pollLock.withLock {
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                val body = JSONObject().put("model", "openai").put("referrer", "BoolIPTV")
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                val rq = Request.Builder().url(POLL).post(body.toString().toRequestBody("application/json".toMediaType())).build()
                val text = Net.client.newCall(rq).execute().use { r ->
                    if (r.code == 429) throw IOException("busy")
                    if (!r.isSuccessful) throw IOException("Pollinations: ${r.code}")
                    r.body?.string().orEmpty()
                }
                val content = JSONObject(text).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.str("content").orEmpty()
                    .replace(Regex("```(?:json)?"), "")
                val s = content.indexOf('{'); val e = content.lastIndexOf('}')
                if (s < 0 || e <= s) throw IOException("תשובה לא תקינה")
                return@withLock JSONObject(content.substring(s, e + 1))
            } catch (e: Exception) {
                last = e
                delay(3000L * (attempt + 1))
            }
        }
        throw last ?: IOException("Pollinations לא זמין")
    }
}

/** נקודת כניסה אחת למשימות AI: Claude כשיש מפתח, אחרת המודל החינמי. */
object Ai {
    suspend fun json(cfg: Config, prompt: String, maxTokens: Int = 4000): JSONObject =
        if (cfg.anthropicKey.isNotBlank()) Claude.json(cfg, prompt, maxTokens) else FreeAi.json(prompt)

    fun engine(cfg: Config) = if (cfg.anthropicKey.isNotBlank()) "Claude" else "Google Translate"
}
