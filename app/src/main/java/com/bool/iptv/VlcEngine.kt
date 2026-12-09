package com.bool.iptv

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File

// Keep the live delay lower than VOD and leave local files on VLC's local cache.
internal fun vlcNetworkCacheMs(uri: Uri, live: Boolean): Int? =
    if (uri.scheme?.lowercase() in setOf("http", "https", "rtsp", "rtmp", "udp", "rtp")) {
        if (live) 4_000 else 7_000
    } else null

internal data class VlcAudioTrack(val id: Int, val name: String, val selected: Boolean)

/**
 * נגן גיבוי מבוסס VLC. נכנס לפעולה רק כש-ExoPlayer נכשל בכל הדרכים (פורמט/קודק שאינו נתמך, שרת עקשן).
 * VLC מנגן כמעט כל מכולה וקודק (MKV, AVI, FLV, HEVC בתוכנה, AC3/DTS ועוד).
 * הספרייה נטענת רק בפעם הראשונה שצריך אותה, כדי לא להאט את פתיחת האפליקציה.
 */
class VlcEngine(private val ctx: Context) {
    interface Listener {
        fun onVlcPlaying(playing: Boolean)
        fun onVlcBuffering(buffering: Boolean)
        fun onVlcError()
        fun onVlcEnded()
    }

    var listener: Listener? = null
    private var lib: LibVLC? = null
    private var mp: MediaPlayer? = null
    private var layout: VLCVideoLayout? = null
    private var gotPicture = false
    internal var audioTracks by mutableStateOf<List<VlcAudioTrack>>(emptyList())
        private set

    private fun refreshAudio(p: MediaPlayer, selectIfMissing: Boolean) {
        val tracks = p.audioTracks.orEmpty().filter { it.id != -1 }
        val selected = p.audioTrack
        if (selectIfMissing && p.isPlaying && tracks.isNotEmpty() && tracks.none { it.id == selected }) {
            p.setAudioTrack(tracks.first().id)
        }
        val active = p.audioTrack
        audioTracks = tracks.map { VlcAudioTrack(it.id, it.name.orEmpty(), it.id == active) }
    }

    private fun ensure(): MediaPlayer {
        mp?.let { return it }
        val l = LibVLC(ctx, arrayListOf("--http-reconnect", "--no-stats", "--no-spdif", "--no-audio-time-stretch",
            "--avcodec-skiploopfilter=1", "--subsdec-encoding=UTF-8"))
        val p = MediaPlayer(l)
        if (p.setAudioOutput("audiotrack")) p.setAudioDigitalOutputEnabled(false)
        p.setEventListener { ev ->
            when (ev.type) {
                MediaPlayer.Event.Playing -> {
                    gotPicture = true
                    refreshAudio(p, selectIfMissing = true)
                    listener?.onVlcPlaying(true)
                    listener?.onVlcBuffering(false)
                }
                MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted, MediaPlayer.Event.ESSelected ->
                    if (ev.esChangedType == IMedia.Track.Type.Audio) {
                        refreshAudio(p, selectIfMissing = ev.type != MediaPlayer.Event.ESSelected)
                    }
                MediaPlayer.Event.Paused, MediaPlayer.Event.Stopped -> listener?.onVlcPlaying(false)
                MediaPlayer.Event.Buffering -> listener?.onVlcBuffering(ev.buffering < 100f)
                MediaPlayer.Event.EncounteredError -> listener?.onVlcError()
                MediaPlayer.Event.EndReached -> if (gotPicture) listener?.onVlcEnded() else listener?.onVlcError()
            }
        }
        lib = l; mp = p
        layout?.let { runCatching { p.attachViews(it, null, true, false) } }
        return p
    }

    fun attach(v: VLCVideoLayout) {
        if (layout === v) return
        detach()
        layout = v
        mp?.let { runCatching { it.attachViews(v, null, true, false) } }
    }

    fun detach() {
        runCatching { mp?.detachViews() }
        layout = null
    }

    fun play(url: String, headers: Map<String, String>, subtitle: File? = null, startMs: Long = 0, live: Boolean = false) = runCatching {
        val p = ensure()
        gotPicture = false
        audioTracks = emptyList()
        val uri = Uri.parse(url)
        val m = Media(lib, uri)
        try {
            m.setHWDecoderEnabled(true, false)
            vlcNetworkCacheMs(uri, live)?.let { m.addOption(":network-caching=$it") }
            val userAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: Net.PLAYER_UA
            m.addOption(":http-user-agent=$userAgent")
            headers.entries.firstOrNull { it.key.equals("Referer", true) }?.let { m.addOption(":http-referrer=${it.value}") }
            if (startMs > 1000) m.addOption(":start-time=${startMs / 1000}")
            p.media = m
        } finally {
            m.release()
        }
        subtitle?.let { p.addSlave(IMedia.Slave.Type.Subtitle, Uri.fromFile(it), true) }
        p.play()
    }.onFailure { Log.w("Bool", "VLC play failed", it); listener?.onVlcError() }.isSuccess

    fun stop() {
        runCatching { mp?.stop() }
        audioTracks = emptyList()
    }

    internal fun chooseAudio(id: Int) {
        val p = mp ?: return
        if (audioTracks.any { it.id == id } && p.setAudioTrack(id)) refreshAudio(p, selectIfMissing = false)
    }
    fun pause() { runCatching { mp?.pause() } }
    fun resume() { runCatching { mp?.play() } }
    val isSeekable get() = runCatching { mp?.isSeekable == true }.getOrDefault(false)
    val isPlaying get() = runCatching { mp?.isPlaying == true }.getOrDefault(false)
    var time: Long
        get() = runCatching { mp?.time ?: 0L }.getOrDefault(0L)
        set(v) { runCatching { mp?.time = v.coerceAtLeast(0) } }
    val length get() = runCatching { mp?.length ?: 0L }.getOrDefault(0L)

    fun release() {
        runCatching { mp?.setEventListener(null); mp?.stop(); mp?.detachViews(); mp?.release() }
        runCatching { lib?.release() }
        audioTracks = emptyList()
        mp = null; lib = null
    }
}
