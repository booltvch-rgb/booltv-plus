package com.bool.iptv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Languages. The interface is written in Hebrew and English; every other language is translated
 * automatically from the English text (free Google Translate) on first use and cached on the device.
 */
object I18n {
    data class Lang(
        val code: String, val native: String, val rtl: Boolean,
        /** Google News edition: (hl, gl) */
        val newsHl: String, val newsGl: String,
        /** countries where this language is the main TV language (to jump to the right category) */
        val countries: List<String>,
        /** words that identify provider categories in this language */
        val words: List<String>,
    )

    val LANGS = listOf(
        Lang("he", "עברית", true, "he", "IL", listOf("IL"), listOf("hebrew", "israel", "עברית", "ישראל")),
        Lang("en", "English", false, "en-US", "US", listOf("US", "GB", "CA", "AU", "IE", "NZ"), listOf("english", "usa", "united states", "uk", "united kingdom", "england")),
        Lang("ar", "العربية", true, "ar", "EG", listOf("SA", "AE", "EG", "MA", "DZ", "TN", "LB", "JO", "IQ", "KW", "QA"), listOf("arabic", "arab", "عربي", "العربية")),
        Lang("ru", "Русский", false, "ru", "RU", listOf("RU", "BY", "KZ"), listOf("russian", "russia", "русск")),
        Lang("fr", "Français", false, "fr", "FR", listOf("FR", "BE", "CH", "CA"), listOf("french", "france", "français", "francais")),
        Lang("es", "Español", false, "es", "ES", listOf("ES", "MX", "AR", "CO", "CL", "PE"), listOf("spanish", "spain", "españa", "espana", "latino", "mexico")),
        Lang("de", "Deutsch", false, "de", "DE", listOf("DE", "AT", "CH"), listOf("german", "germany", "deutsch", "deutschland")),
        Lang("it", "Italiano", false, "it", "IT", listOf("IT"), listOf("italian", "italy", "italia")),
        Lang("pt", "Português", false, "pt-419", "BR", listOf("PT", "BR"), listOf("portuguese", "portugal", "brazil", "brasil")),
        Lang("tr", "Türkçe", false, "tr", "TR", listOf("TR"), listOf("turkish", "turkey", "türk", "turk")),
        Lang("uk", "Українська", false, "uk", "UA", listOf("UA"), listOf("ukrain", "україн")),
        Lang("pl", "Polski", false, "pl", "PL", listOf("PL"), listOf("polish", "poland", "polska")),
        Lang("nl", "Nederlands", false, "nl", "NL", listOf("NL", "BE"), listOf("dutch", "netherlands", "nederland")),
        Lang("ro", "Română", false, "ro", "RO", listOf("RO"), listOf("romania", "românia")),
        Lang("el", "Ελληνικά", false, "el", "GR", listOf("GR", "CY"), listOf("greek", "greece", "ελλ")),
        Lang("hu", "Magyar", false, "hu", "HU", listOf("HU"), listOf("hungar", "magyar")),
        Lang("cs", "Čeština", false, "cs", "CZ", listOf("CZ"), listOf("czech", "česk")),
        Lang("sv", "Svenska", false, "sv", "SE", listOf("SE"), listOf("swed", "sverige")),
        Lang("hi", "हिन्दी", false, "hi", "IN", listOf("IN"), listOf("india", "hindi")),
        Lang("zh", "中文", false, "zh-Hans", "CN", listOf("CN", "TW", "HK"), listOf("chinese", "china", "中文")),
        Lang("ja", "日本語", false, "ja", "JP", listOf("JP"), listOf("japan", "日本")),
        Lang("ko", "한국어", false, "ko", "KR", listOf("KR"), listOf("korea", "한국")),
    )

    fun lang(code: String) = LANGS.firstOrNull { it.code == code } ?: LANGS[1]

    /** The device language, mapped to a supported one (Android reports Hebrew as "iw"). */
    fun deviceLang(): String {
        val l = Locale.getDefault().language.let { if (it == "iw") "he" else if (it == "in") "id" else it }
        return LANGS.firstOrNull { it.code == l }?.code ?: "en"
    }

    var code by mutableStateOf("en"); private set
    val current get() = lang(code)
    val rtl get() = current.rtl
    val locale: Locale get() = Locale.forLanguageTag(code)
    /** Changes whenever new machine translations arrive, so the screen redraws with them. */
    var version by mutableIntStateOf(0); private set

    private var dir: File? = null
    private val cache = HashMap<String, String>()
    private val pending = LinkedHashSet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile var autoTranslate = true

    fun init(ctx: Context) { dir = File(ctx.filesDir, "i18n").apply { mkdirs() } }

    fun set(c: String) {
        val n = LANGS.firstOrNull { it.code == c }?.code ?: "en"
        if (n == code && (n == "he" || n == "en" || cache.isNotEmpty())) return
        code = n
        synchronized(cache) {
            cache.clear(); pending.clear()
            if (n != "he" && n != "en") runCatching {
                val o = JSONObject(File(dir, "ui_$n.json").readText())
                o.keys().forEach { k -> cache[k] = o.getString(k) }
            }
        }
        version++
    }

    fun tr(he: String, en: String, vararg args: Any?): String {
        val tpl = when (code) {
            "he" -> he
            "en" -> en
            else -> {
                @Suppress("UNUSED_VARIABLE") val v = version // read the state, so new translations redraw the screen
                synchronized(cache) { cache[en] } ?: en.also { enqueue(en) }
            }
        }
        if (args.isEmpty()) return tpl
        var out = tpl
        args.forEachIndexed { i, a -> out = out.replace("{$i}", a?.toString().orEmpty()) }
        return out
    }

    private fun enqueue(en: String) {
        if (!autoTranslate || en.isBlank()) return
        synchronized(cache) { if (!pending.add(en)) return }
        if (job?.isActive == true) return
        job = scope.launch {
            delay(350)
            while (true) {
                val target = code
                val batch = synchronized(cache) { pending.take(40) }
                if (batch.isEmpty()) break
                val res = runCatching { FreeAi.translate(batch, target) }.getOrNull()
                synchronized(cache) {
                    pending.removeAll(batch.toSet())
                    if (target != code) return@synchronized
                    batch.forEachIndexed { i, s ->
                        val t = res?.getOrNull(i)
                        // A translation that lost its placeholders is not usable
                        val ok = t != null && Regex("\\{\\d}").findAll(s).all { m -> t.contains(m.value) }
                        cache[s] = if (ok) t!! else s
                    }
                    runCatching { File(dir, "ui_$target.json").writeText(JSONObject(cache as Map<*, *>).toString()) }
                }
                if (res == null) break
                version++
            }
        }
    }
}

/** A UI string: Hebrew, English, and placeholders {0}, {1}… */
fun tr(he: String, en: String, vararg args: Any?) = I18n.tr(he, en, *args)
