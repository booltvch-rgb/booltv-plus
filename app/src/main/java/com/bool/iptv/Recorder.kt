package com.bool.iptv

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Scheduled recordings. The provider's live stream (MPEG-TS) is saved to a file for the program's time.
 * An exact alarm wakes the app a minute before; a foreground service records and stops on its own at the end.
 */
data class Rec(
    val id: String, val channelId: String, val channelName: String, val title: String,
    val start: Long, val end: Long, var status: String = "scheduled", var file: String = "", var bytes: Long = 0, var note: String = "",
    /** Direct address (channels from additional playlists); empty = the main provider */
    val url: String = "",
) {
    val active get() = status == "scheduled" || status == "recording"
}

object Recorder {
    private const val PAD_BEFORE = 60_000L
    private const val PAD_AFTER = 120_000L
    var version by mutableIntStateOf(0); private set

    private fun store(ctx: Context) = File(ctx.filesDir, "recordings.json")

    @Synchronized fun all(ctx: Context): List<Rec> = runCatching {
        val a = JSONArray(store(ctx).readText())
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            Rec(it.str("id"), it.str("ch"), it.str("cn"), it.str("t"), it.optLong("s"), it.optLong("e"),
                it.str("st"), it.str("f"), it.optLong("b"), it.str("n"), it.str("u"))
        }
    }.getOrDefault(emptyList())

    @Synchronized private fun save(ctx: Context, list: List<Rec>) {
        val a = JSONArray()
        list.forEach { r ->
            a.put(JSONObject().put("id", r.id).put("ch", r.channelId).put("cn", r.channelName).put("t", r.title).put("s", r.start)
                .put("e", r.end).put("st", r.status).put("f", r.file).put("b", r.bytes).put("n", r.note).put("u", r.url))
        }
        store(ctx).writeText(a.toString())
        version++
    }

    @Synchronized fun update(ctx: Context, id: String, f: (Rec) -> Unit) {
        val list = all(ctx).toMutableList()
        list.firstOrNull { it.id == id }?.let(f)
        save(ctx, list)
    }

    fun dir(ctx: Context): File = (ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(ctx.filesDir, "rec")).apply { mkdirs() }

    /** Can the alarm be exact (Android 12+ asks the user for this). */
    fun canExact(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
    }

    @Synchronized fun schedule(ctx: Context, ch: Channel, title: String, start: Long, end: Long): Rec {
        val r = Rec("r" + System.currentTimeMillis(), ch.id, ch.name, title, start, end, url = ch.urls.firstOrNull().orEmpty())
        save(ctx, all(ctx) + r)
        arm(ctx, r)
        return r
    }

    fun arm(ctx: Context, r: Rec) {
        val at = r.start - PAD_BEFORE
        if (at <= System.currentTimeMillis()) { startService(ctx, r.id); return }
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(ctx, r.id.hashCode(), Intent(ctx, RecordAlarm::class.java).putExtra("id", r.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (canExact(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    fun cancel(ctx: Context, id: String) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(PendingIntent.getBroadcast(ctx, id.hashCode(), Intent(ctx, RecordAlarm::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        val r = all(ctx).firstOrNull { it.id == id } ?: return
        if (r.status == "recording") ctx.startService(Intent(ctx, RecordService::class.java).setAction("stop").putExtra("id", id))
        update(ctx, id) { it.status = if (it.status == "recording") "done" else "cancelled" }
    }

    fun delete(ctx: Context, id: String) {
        cancel(ctx, id)
        all(ctx).firstOrNull { it.id == id }?.file?.takeIf { it.isNotEmpty() }?.let { File(it).delete() }
        save(ctx, all(ctx).filterNot { it.id == id })
    }

    /** After a restart of the device: arm everything that is still ahead. */
    fun rearm(ctx: Context) {
        val now = System.currentTimeMillis()
        for (r in all(ctx)) {
            if (r.status == "recording") update(ctx, r.id) { it.status = "failed"; it.note = "interrupted" }
            else if (r.status == "scheduled" && r.end > now) arm(ctx, r)
            else if (r.status == "scheduled") update(ctx, r.id) { it.status = "missed" }
        }
    }

    fun startService(ctx: Context, id: String) {
        val i = Intent(ctx, RecordService::class.java).setAction("start").putExtra("id", id)
        runCatching { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) }
            .onFailure { e -> update(ctx, id) { it.status = "failed"; it.note = e.javaClass.simpleName } }
    }

    fun padAfter() = PAD_AFTER
}

class RecordAlarm : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, "android.intent.action.QUICKBOOT_POWERON" -> Recorder.rearm(ctx)
            else -> intent.getStringExtra("id")?.let { Recorder.startService(ctx, it) }
        }
    }
}

class RecordService : Service() {
    private val jobs = HashMap<String, Thread>()
    private val stopFlags = HashMap<String, Boolean>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra("id")
        foreground()
        if (intent?.action == "stop" && id != null) { synchronized(stopFlags) { stopFlags[id] = true } }
        else if (id != null && id !in jobs) {
            val r = Recorder.all(this).firstOrNull { it.id == id }
            if (r == null || r.status != "scheduled") stopIfIdle()
            else jobs[id] = Thread({ record(r) }, "rec-$id").also { it.start() }
        }
        return START_NOT_STICKY
    }

    private fun foreground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel("rec", tr("הקלטות", "Recordings"), NotificationManager.IMPORTANCE_LOW))
        val names = Recorder.all(this).filter { it.status == "recording" }.joinToString(", ") { it.title }
        val n: Notification = Notification.Builder(this, "rec")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle(tr("מקליט", "Recording"))
            .setContentText(names.ifEmpty { tr("מתכונן להקלטה", "Preparing a recording") })
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(42, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(42, n)
    }

    private fun record(r: Rec) {
        val wl = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bool:rec")
        val stopAt = r.end + Recorder.padAfter()
        wl.acquire(stopAt - System.currentTimeMillis() + 60_000)
        val cfg = Prefs(this).load()
        val x = Xtream(cfg)
        val safe = r.title.replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").trim().take(60).ifEmpty { "recording" }
        val file = File(Recorder.dir(this), "${java.text.SimpleDateFormat("yyyy-MM-dd HH-mm", java.util.Locale.US).format(r.start)} $safe.ts")
        Recorder.update(this, r.id) { it.status = "recording"; it.file = file.path }
        foreground()
        val client = Net.client.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
        var total = 0L
        var failures = 0
        FileOutputStream(file, true).use { out ->
            // reconnect if the stream drops, until the end time
            while (System.currentTimeMillis() < stopAt && synchronized(stopFlags) { stopFlags[r.id] != true }) {
                try {
                    val rq = Request.Builder().url(r.url.ifEmpty { x.streamUrl("live", r.channelId, "ts") }).header("User-Agent", Net.PLAYER_UA).build()
                    client.newCall(rq).execute().use { resp ->
                        if (!resp.isSuccessful) throw java.io.IOException("HTTP ${resp.code}")
                        val ins = resp.body!!.byteStream()
                        val buf = ByteArray(64 * 1024)
                        var lastSave = System.currentTimeMillis()
                        while (System.currentTimeMillis() < stopAt && synchronized(stopFlags) { stopFlags[r.id] != true }) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            total += n
                            if (System.currentTimeMillis() - lastSave > 15_000) {
                                lastSave = System.currentTimeMillis()
                                Recorder.update(this, r.id) { it.bytes = total }
                            }
                        }
                    }
                } catch (e: Exception) {
                    failures++
                    Recorder.update(this, r.id) { it.note = e.message.orEmpty().take(80) }
                    Thread.sleep(if (failures < 5) 3000 else 15_000)
                }
            }
        }
        Recorder.update(this, r.id) {
            it.bytes = total
            it.status = if (total > 512 * 1024) "done" else "failed"
            if (total > 512 * 1024) it.note = ""
        }
        if (total <= 512 * 1024) file.delete()
        runCatching { wl.release() }
        synchronized(jobs) { jobs.remove(r.id) }
        stopIfIdle()
    }

    private fun stopIfIdle() {
        if (synchronized(jobs) { jobs.isEmpty() }) {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
            stopSelf()
        }
    }
}
