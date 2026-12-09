package com.bool.iptv

import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.options.IFramePlayerOptions
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView
import kotlinx.coroutines.delay

/** Live-first layer, independent of the ordinary IPTV player. Never record kids sources.
 * Direct HLS uses the provider URL unchanged. No spoofing, DRM bypass, or ad filtering.
 * A YouTube live source uses only the official IFrame API and its live-edge default.
 */
@Composable
internal fun KidsLiveScreen(vm: AppVm, channel: Channel, source: KidsCatalog.LiveSource, onFailure: () -> Unit) {
    val focus=remember { FocusRequester() }
    var iframe by remember { mutableStateOf<YouTubePlayerView?>(null) }
    var playing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val failLatest by rememberUpdatedState(onFailure)
    fun fail() { if(!failed) { failed=true; failLatest() } }
    BackHandler { vm.exitFull() }
    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(horizontal=8.dp,vertical=4.dp)
        .onPreviewKeyEvent { e ->
            val d=when(e.key) { Key.ChannelUp,Key.PageUp -> -1; Key.ChannelDown,Key.PageDown -> 1; Key.DirectionUp -> if(iframe?.hasFocus()==true) 0 else -1; Key.DirectionDown -> if(iframe?.hasFocus()==true) 0 else 1; else -> 0 }
            if(d!=0) { if(e.type==KeyEventType.KeyDown) vm.zap(d); true }
            else if((e.key==Key.Guide || e.key==Key.Info) && e.type==KeyEventType.KeyDown) { vm.exitFull(); vm.openGuide(channel); true }
            else false
        },verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            LogoPlate(vm.logosOf(channel),channel.name,Modifier.size(56.dp,32.dp))
            Column(Modifier.weight(1f)) {
                Text(channel.name,color=Color.White,fontSize=18.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(tr("שידור חי · {0}","Live · {0}",source.provider),color=Muted,fontSize=12.sp)
            }
            Pill(tr("חזרה","Back"),modifier=Modifier.focusRequester(focus)) { vm.exitFull() }
        }
        Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
            if(source.kind=="hls") KidsHls(source.url, {playing=it}, {fail()})
            else KidsYoutubeLive(source.videoId,{iframe=it},{playing=it},{fail()})
        }
        if(!playing) Text(tr("מתחבר לשידור החי…","Connecting to live broadcast…"),color=Muted,fontSize=12.sp)
        Text(source.title.ifBlank { channel.name },color=Color.White,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        Text(tr("לוח השידורים הווירטואלי מיועד לגיבוי בלבד","Virtual programme guide is for fallback only"),color=Muted,fontSize=12.sp)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Pill(tr("הקודם","Previous")) { vm.zap(-1) }
            Pill(tr("הבא","Next")) { vm.zap(1) }
            Pill(tr("לוח הגיבוי","Fallback guide")) { vm.exitFull(); vm.openGuide(channel) }
            Pill(tr("מקור גיבוי","Use backup")) { fail() }
        }
    }
    if(AppVm.isTv) LaunchedEffect(Unit) { focus.requestFocus() }
}

@OptIn(UnstableApi::class)
@Composable
private fun BoxScope.KidsHls(url:String,onPlaying:(Boolean)->Unit,onFailure:()->Unit) {
    val ctx=LocalContext.current
    val owner=LocalLifecycleOwner.current
    val active=remember { mutableStateOf(true) }
    val fail by rememberUpdatedState(onFailure)
    val play by rememberUpdatedState(onPlaying)
    var state by remember { mutableIntStateOf(Player.STATE_IDLE) }
    var foreground by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val p=remember(url) { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(p,owner) {
        active.value=true
        val listener=object:Player.Listener {
            override fun onPlaybackStateChanged(playbackState:Int) { state=playbackState; if(active.value && playbackState==Player.STATE_ENDED) fail() }
            override fun onIsPlayingChanged(isPlaying:Boolean) { if(active.value) play(isPlaying) }
            override fun onPlayerError(error:PlaybackException) { if(active.value) fail() }
        }
        val lifecycle=LifecycleEventObserver { _,e -> when(e) {
            Lifecycle.Event.ON_RESUME -> { foreground=true;p.play() }
            Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP -> {foreground=false;p.pause()}
            else -> Unit
        } }
        p.addListener(listener);owner.lifecycle.addObserver(lifecycle)
        p.setMediaItem(MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8).build());p.prepare();p.playWhenReady=foreground
        onDispose { active.value=false; owner.lifecycle.removeObserver(lifecycle);p.removeListener(listener);p.release() }
    }
    LaunchedEffect(p,state,foreground) {
        if(foreground && (state==Player.STATE_BUFFERING || state==Player.STATE_IDLE)) { delay(15_000); if(active.value && state!=Player.STATE_READY) fail() }
    }
    VideoSurface(p,false,Modifier.fillMaxSize())
}

@Composable
private fun BoxScope.KidsYoutubeLive(videoId:String,onView:(YouTubePlayerView?)->Unit,onPlaying:(Boolean)->Unit,onFailure:()->Unit) {
    val owner=LocalLifecycleOwner.current
    val ready=remember { mutableStateOf(false) }
    val handler=remember { Handler(Looper.getMainLooper()) }
    var viewport by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<YouTubePlayerView?>(null) }
    var player by remember { mutableStateOf<YouTubePlayer?>(null) }
    var foreground by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val fail by rememberUpdatedState(onFailure);val play by rememberUpdatedState(onPlaying);val sendView by rememberUpdatedState(onView)
    DisposableEffect(owner) {
        val observer=LifecycleEventObserver { _,e -> when(e) {
            Lifecycle.Event.ON_RESUME -> foreground=true
            Lifecycle.Event.ON_PAUSE,Lifecycle.Event.ON_STOP -> {foreground=false;player?.pause()}
            else -> Unit
        } }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(player,foreground) { if(foreground) player?.loadVideo(videoId,0f) }
    Box(Modifier.fillMaxSize().onSizeChanged { viewport=it.width>=200 && it.height>=200 },contentAlignment=Alignment.Center) {
        if(viewport) AndroidView(factory={ ctx ->
            (LayoutInflater.from(ctx).inflate(R.layout.kids_youtube,null,false) as YouTubePlayerView).apply {
                val self=this;view=this;sendView(this);owner.lifecycle.addObserver(this)
                val opts=IFramePlayerOptions.Builder(ctx).controls(1).rel(0).fullscreen(0).build()
                initialize(object:AbstractYouTubePlayerListener(){
                    override fun onReady(youTubePlayer:YouTubePlayer) { handler.post { if(view===self) { ready.value=true; player=youTubePlayer } } }
                    override fun onStateChange(youTubePlayer:YouTubePlayer,state:PlayerConstants.PlayerState) { handler.post { if(view===self) {
                        if(state==PlayerConstants.PlayerState.PLAYING) play(true)
                        if(state==PlayerConstants.PlayerState.ENDED) fail()
                    } } }
                    override fun onError(youTubePlayer:YouTubePlayer,error:PlayerConstants.PlayerError) { handler.post { if(view===self) fail() } }
                },opts)
            }
        },modifier=Modifier.fillMaxSize(),onRelease={ v -> owner.lifecycle.removeObserver(v);if(view===v) {view=null;player=null;ready.value=false;sendView(null)};v.release() })
        else Text(tr("הגדל את חלון הנגן לצפייה","Enlarge the player to watch"),color=Color.White)
    }
    // No playback timeout once initialized: it could be a legitimate YouTube ad or gesture requirement.
    LaunchedEffect(viewport,ready.value,foreground) { if(viewport && foreground && !ready.value) { delay(25_000);if(!ready.value) fail() } }
}
