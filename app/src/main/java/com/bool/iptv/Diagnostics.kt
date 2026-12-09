package com.bool.iptv

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * אבחון תקלות בלי מחשב:
 *  - קריסת Java: נשמרת לקובץ (crash.txt).
 *  - תקיעה (האפליקציה לא מגיבה לשלט): שומר-זמן בודק כל שנייה שהתהליכון הראשי חי; אם הוא תקוע 5 שניות,
 *    נשמר מה הוא עושה באותו רגע (hang.txt).
 *  - קריסה מקומית (בנגן/בפענוח הווידאו), תקיעה שהמערכת סגרה, או סגירה בגלל זיכרון: מאנדרואיד 11
 *    המערכת עצמה שומרת את סיבת הסגירה, ואנחנו קוראים אותה בהפעלה הבאה.
 *  - סימון "האפליקציה רצה": אם הוא נשאר בהפעלה הבאה, האפליקציה נסגרה בכוח באמצע שימוש.
 */
object Diagnostics {
    private lateinit var dir: File
    @Volatile private var hangSaved = false

    fun install(ctx: Context) {
        dir = ctx.filesDir
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { File(dir, "crash.txt").writeText(header(ctx) + "קריסה בתהליכון ${t.name}\n\n" + e.stackTraceToString().take(12000)) }
            prev?.uncaughtException(t, e)
        }
        // שומר-זמן לתקיעות של התהליכון הראשי
        val main = Handler(Looper.getMainLooper())
        Thread({
            while (true) {
                val ok = java.util.concurrent.atomic.AtomicBoolean(false)
                main.post { ok.set(true) }
                Thread.sleep(5000)
                if (!ok.get() && !hangSaved) {
                    hangSaved = true
                    val st = Looper.getMainLooper().thread.stackTrace.joinToString("\n") { "  at $it" }
                    runCatching { File(dir, "hang.txt").writeText(header(ctx) + "האפליקציה הפסיקה להגיב (התהליכון הראשי תקוע 5 שניות):\n\n" + st.take(8000)) }
                } else if (ok.get()) hangSaved = false
            }
        }, "bool-watchdog").apply { isDaemon = true }.start()
    }

    fun header(ctx: Context): String {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return "booltv plus $v | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
            " | ${if (isTv(ctx)) "טלוויזיה" else "טלפון"} | זיכרון ${mem.totalMem / 1048576}MB, זמין ${mem.availMem / 1048576}MB," +
            " ערימה ${am.largeMemoryClass}MB\n"
    }

    fun isTv(ctx: Context): Boolean =
        (ctx.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            ctx.packageManager.hasSystemFeature("android.software.leanback")

    fun markRunning(running: Boolean) {
        if (!::dir.isInitialized) return
        val f = File(dir, "running.flag")
        if (running) runCatching { f.writeText("1") } else f.delete()
    }

    /** דוח על התקלה האחרונה, אם הייתה. */
    fun lastIssue(ctx: Context): String? {
        val parts = mutableListOf<String>()
        listOf("crash.txt", "hang.txt").forEach { n -> File(dir, n).takeIf { it.exists() }?.let { parts += it.readText() } }
        val unclean = File(dir, "running.flag").exists()
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 1).firstOrNull()
            val seen = File(dir, "exit.seen").takeIf { it.exists() }?.readText()?.toLongOrNull() ?: 0L
            if (info != null && info.timestamp != seen) {
                File(dir, "exit.seen").writeText(info.timestamp.toString())
                val reason = when (info.reason) {
                    ApplicationExitInfo.REASON_ANR -> "המערכת סגרה את האפליקציה כי היא לא הגיבה (ANR)"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "קריסה ברכיב מקומי (בדרך כלל בנגן או בפענוח הווידאו)"
                    ApplicationExitInfo.REASON_CRASH -> "קריסת Java"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> if (unclean) "המערכת סגרה את האפליקציה בגלל מחסור בזיכרון" else null
                    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "המערכת סגרה את האפליקציה בגלל שימוש חריג במשאבים"
                    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "כשל באתחול"
                    // אות 9 בלי שהאפליקציה הייתה פתוחה: התקנת עדכון, החלקה מהאפליקציות האחרונות או "עצירה בכוח" - לא תקלה
                    ApplicationExitInfo.REASON_SIGNALED -> if (unclean && info.status != 9) "התהליך נסגר באות מערכת (${info.status})" else null
                    else -> null
                }
                if (reason != null) {
                    var text = header(ctx) + "סיבת הסגירה לפי המערכת: $reason\n${info.description.orEmpty()}\n" +
                        "זיכרון בזמן הסגירה: ${info.pss / 1024}MB"
                    if (info.reason == ApplicationExitInfo.REASON_ANR) runCatching {
                        info.traceInputStream?.bufferedReader()?.use { r -> text += "\n\n" + r.readText().take(9000) }
                    }
                    parts += text
                }
            }
        }
        if (parts.isEmpty() && unclean) parts += header(ctx) + "האפליקציה נסגרה באמצע שימוש בלי הודעת שגיאה " +
            "(בדרך כלל קריסה ברכיב הווידאו של הטלוויזיה, או סגירה בגלל זיכרון). " +
            if (Build.VERSION.SDK_INT < 30) "בגרסת האנדרואיד הזו המערכת לא שומרת את הסיבה." else ""
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n\n----------\n\n")
    }

    fun clear() {
        listOf("crash.txt", "hang.txt", "running.flag").forEach { File(dir, it).delete() }
    }
}
