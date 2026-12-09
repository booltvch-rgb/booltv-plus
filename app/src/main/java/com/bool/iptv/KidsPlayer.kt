package com.bool.iptv

import android.os.Handler
import android.os.Looper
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.options.IFramePlayerOptions
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView
import kotlinx.coroutines.delay

/** A single official YouTube player. App controls and EPG are outside its bounds.
 * No stream extraction, recording, WebView injection, ad filtering, or invisible playback. */
@Composable
internal fun KidsPlayerScreen(vm: AppVm) {
    val channel=vm.current ?: return
    // A channel switch disposes the previous iframe and creates exactly one replacement.
    key(channel.id) {
        val feed=vm.kidsCatalog.feed(channel.id)
        val revision=vm.kidsRevision // observe catalogue refresh
        val sources=remember(channel.id,feed?.key) { feed?.liveSources.orEmpty() }
        var index by remember { mutableIntStateOf(0) }
        val source=sources.getOrNull(index)
        if(source!=null) key(index) { KidsLiveScreen(vm,channel,source) { index++ } }
        else KidsChannelScreen(vm,channel)
    }
}

@Composable
private fun KidsChannelScreen(vm: AppVm, channel: Channel) {
    val owner=LocalLifecycleOwner.current
    val focus=remember { FocusRequester() }
    val latestClock=vm.clock
    val revision=vm.kidsRevision
    val feed=vm.kidsCatalog.feed(channel.id)
    var player by remember { mutableStateOf<YouTubePlayer?>(null) }
    var view by remember { mutableStateOf<YouTubePlayerView?>(null) }
    var current by remember { mutableStateOf<KidsSlot?>(null) }
    var error by remember { mutableStateOf("") }
    var lifecycleReady by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var pauseAt by remember { mutableLongStateOf(0L) }
    var viewportOk by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(setOf<String>()) }
    var generation by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var consecutiveErrors by remember { mutableIntStateOf(0) }
    val handler=remember { Handler(Looper.getMainLooper()) }
    // Keep a changing feed available to callbacks on a long-running channel.
    val liveFeed by rememberUpdatedState(feed)
    fun load(slot: KidsSlot?, seek: Boolean) {
        val p=player ?: return
        if (!lifecycleReady || !viewportOk) return
        val timeline=liveFeed?.timeline ?: return
        var s=slot
        // bounded skip, including missing metadata (a video removed during a locked cycle)
        var n=0
        while (s!=null && (s.item.v in failed || !vm.kidsCatalog.playable(s.item.v)) && n++<1000) s=timeline.after(s)
        if (s==null || !vm.kidsCatalog.playable(s.item.v) || s.item.v in failed) {
            error=tr("אין כרגע פרק זמין לערוץ זה", "No playable episode is currently available"); loading=false; current=null; return
        }
        current=s; error=""; loading=true
        p.loadVideo(s.item.v, if(seek && n==0) s.offset.toFloat() else 0f)
    }
    fun sync()=load(liveFeed?.timeline?.at(System.currentTimeMillis()/1000),true)
    fun advance(block: Boolean) {
        val s=current ?: return
        if (block) { failed=failed+s.item.v; vm.kidsCatalog.block(s.item.v) }
        // A refresh may prune a finished cycle; after() handles boundary by explicit start.
        val next=liveFeed?.timeline?.after(s)
        if(next==null) { loading=false; error=tr("לוח השידורים הסתיים; יש לרענן קטלוג", "Schedule ended; refresh catalog"); return }
        load(next,false)
    }
    val readyCallback by rememberUpdatedState<(YouTubePlayer)->Unit>({ p -> player=p })
    val stateCallback by rememberUpdatedState<(PlayerConstants.PlayerState)->Unit>({ s ->
        when(s) {
            PlayerConstants.PlayerState.PLAYING -> { loading=false; consecutiveErrors=0; if(pauseAt>0 && System.currentTimeMillis()-pauseAt>60_000) { pauseAt=0;sync() } else pauseAt=0 }
            PlayerConstants.PlayerState.PAUSED -> { if(pauseAt==0L) pauseAt=System.currentTimeMillis() }
            PlayerConstants.PlayerState.ENDED -> { loading=false; advance(false) }
            PlayerConstants.PlayerState.BUFFERING -> { /* ads and slow loading are not cut off by a watchdog */ }
            else -> Unit
        }
    })
    val failureCallback by rememberUpdatedState<(PlayerConstants.PlayerError)->Unit>({ e ->
        when(e) {
            PlayerConstants.PlayerError.VIDEO_NOT_FOUND,
            PlayerConstants.PlayerError.VIDEO_NOT_PLAYABLE_IN_EMBEDDED_PLAYER -> {
                if(++consecutiveErrors<=5) advance(true) else { loading=false; error=tr("מספר סרטונים לא זמינים; נסה שוב", "Several videos unavailable; retry") }
            }
            PlayerConstants.PlayerError.REQUEST_MISSING_HTTP_REFERER -> { loading=false;error=tr("נגן YouTube לא הצליח להזדהות. יש לעדכן WebView", "YouTube player identification failed. Update WebView.") }
            else -> {
                val s=current
                if(s!=null && ++consecutiveErrors<=3) { failed=failed+s.item.v;advance(false) }
                else { loading=false;error=tr("שגיאה בנגן YouTube; ניתן לנסות שוב", "YouTube playback error; retry") }
            }
        }
    })
    DisposableEffect(owner) {
        val observer=LifecycleEventObserver { _,e ->
            when(e) {
                Lifecycle.Event.ON_RESUME -> lifecycleReady=true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> { lifecycleReady=false; pauseAt=System.currentTimeMillis(); player?.pause() }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(player,lifecycleReady,viewportOk) {
        if (player!=null && lifecycleReady && viewportOk) {
            if(current==null || pauseAt==0L || System.currentTimeMillis()-pauseAt>60_000) { pauseAt=0; sync() }
            else player?.play()
        }
    }
    // Do not force synchronization during uninterrupted viewing. Ads may cause drift.
    LaunchedEffect(player,generation) {
        if(player==null) { delay(25_000); if(player==null) { loading=false;error=tr("נגן YouTube לא אותחל. בדוק חיבור ו־WebView", "YouTube player did not initialize. Check network and WebView.") } }
    }
    BackHandler { vm.exitFull() }
    val (scheduled,next)=vm.epg.now(channel.id,latestClock)
    fun zap(d:Int) { vm.zap(d) }
    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(horizontal=8.dp,vertical=4.dp)
        .onPreviewKeyEvent { e ->
            val d=when(e.key) { Key.ChannelUp, Key.PageUp -> -1; Key.ChannelDown, Key.PageDown -> 1; Key.DirectionUp -> if(view?.hasFocus()==true) 0 else -1; Key.DirectionDown -> if(view?.hasFocus()==true) 0 else 1; else -> 0 }
            if(d!=0 && e.type==KeyEventType.KeyDown) { zap(d); true }
            else if(d!=0 && e.type==KeyEventType.KeyUp) true
            else if((e.key==Key.Guide || e.key==Key.Info) && e.type==KeyEventType.KeyDown) { vm.exitFull(); vm.openGuide(channel); true }
            else false
        }, verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            LogoPlate(vm.logosOf(channel),channel.name,Modifier.size(56.dp,32.dp))
            Column(Modifier.weight(1f)) {
                Text(listOf(channel.name,feed?.age.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "), color=Color.White,fontSize=18.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(tr("ערוץ וירטואלי · סרטונים מ־YouTube", "Virtual channel · videos from YouTube"),color=Muted,fontSize=12.sp,maxLines=1)
            }
            Pill(tr("חזרה", "Back"),modifier=Modifier.focusRequester(focus)) { vm.exitFull() }
        }
        // Real iframe is never covered by app text, logos, or controls.
        Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewportOk=it.width>=200 && it.height>=200 },contentAlignment=Alignment.Center) {
            if(viewportOk && feed!=null) {
                key(generation) {
                    AndroidView(factory={ ctx ->
                        (android.view.LayoutInflater.from(ctx).inflate(R.layout.kids_youtube,null,false) as YouTubePlayerView).apply {
                            val self=this
                            view=this
                            owner.lifecycle.addObserver(this)
                            val opts=IFramePlayerOptions.Builder(ctx).controls(1).rel(0).fullscreen(0).build()
                            initialize(object:AbstractYouTubePlayerListener(){
                                override fun onReady(youTubePlayer:YouTubePlayer) { handler.post { if(view===self) readyCallback(youTubePlayer) } }
                                override fun onStateChange(youTubePlayer:YouTubePlayer,state:PlayerConstants.PlayerState) { handler.post { if(view===self) stateCallback(state) } }
                                override fun onError(youTubePlayer:YouTubePlayer,error:PlayerConstants.PlayerError) { handler.post { if(view===self) failureCallback(error) } }
                            },opts)
                            view=this
                        }
                    },modifier=Modifier.fillMaxSize(),onRelease={ v -> owner.lifecycle.removeObserver(v);v.release(); if(view===v) {view=null;player=null} })
                }
            } else Text(if(feed==null) tr("קטלוג הערוץ אינו זמין", "Channel catalog unavailable") else tr("הגדל את חלון הנגן לצפייה", "Enlarge the player to watch"),color=Color.White)
        }
        current?.let { slot -> vm.kidsCatalog.meta(slot.item.v)?.let { m -> Text(tr("מנגן: {0}", "Playing: {0}", m.title),color=Color.White,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis) } }
        if (error.isNotBlank()) Text(error,color=Color(0xFFFFAA88),fontSize=13.sp,maxLines=2)
        else if (loading) Text(tr("טוען את נגן YouTube…", "Loading YouTube player…"), color=Muted,fontSize=12.sp)
        Text(tr("עכשיו (לפי הלוח): {0}", "Scheduled now: {0}", scheduled?.title.orEmpty()),color=Color.White,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        Text(tr("הבא: {0}", "Next: {0}", next?.let { "${hhmm(it.start)} · ${it.title}" }.orEmpty()),color=Muted,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
            Pill(tr("הקודם", "Previous")) { zap(-1) }
            Pill(tr("הבא", "Next")) { zap(1) }
            Pill(tr("לוח", "Guide")) { vm.exitFull(); vm.openGuide(channel) }
            Pill(tr("סנכרון", "Sync")) { sync() }
            if(error.isNotBlank()) Pill(tr("נסה שוב", "Retry")) { current=null;error="";loading=true;consecutiveErrors=0;player=null;generation++ }
        }
    }
    if(AppVm.isTv) LaunchedEffect(Unit) { focus.requestFocus() }
}
