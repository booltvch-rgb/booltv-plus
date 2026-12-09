package com.bool.iptv

import android.app.Activity
import android.view.LayoutInflater
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import kotlinx.coroutines.delay

/** משטח הווידאו. ה-PlayerView מצייר תמונה וכתוביות בלבד; כל הפקדים בנויים ב-Compose. */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(player: Player, texture: Boolean, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            (LayoutInflater.from(ctx).inflate(if (texture) R.layout.player_texture else R.layout.player_surface, null) as PlayerView).apply {
                this.player = player
                useController = false
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                subtitleView?.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.2f)
            }
        },
        update = { v -> if (v.player !== player) v.player = player },
        onRelease = { it.player = null },
        // משטח הווידאו לא מקבל פוקוס מהשלט (אחרת הפוקוס "נתקע" בתוכו בטלוויזיה)
        modifier = modifier.focusProperties { canFocus = false },
    )
}

/** התמונה: ExoPlayer, או VLC כשנגן הגיבוי פעיל. */
@Composable
fun Stage(vm: AppVm, texture: Boolean, modifier: Modifier = Modifier) {
    if (vm.vlcActive) VlcSurface(vm.vlc, modifier) else VideoSurface(vm.player, texture, modifier)
}

@Composable
fun VlcSurface(vlc: VlcEngine, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx -> org.videolan.libvlc.util.VLCVideoLayout(ctx).apply {
            isFocusable = false; descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        } },
        update = { v -> vlc.attach(v) },
        onRelease = { vlc.detach() },
        modifier = modifier.focusProperties { canFocus = false },
    )
}

@Composable
fun FullPlayer(vm: AppVm) {
    if (!vm.vodMode && vm.current?.kids == true) { KidsPlayerScreen(vm); return }
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window
        val c = window?.let { WindowCompat.getInsetsController(it, view) }
        c?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { c?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Stage(vm, texture = false, modifier = Modifier.fillMaxSize())
        vm.current?.takeIf { it.radio && !vm.vodMode }?.let { RadioArt(vm, it, Modifier.fillMaxSize()) }
        vm.stageError?.let {
            Box(Modifier.fillMaxSize().background(Color(0xC8060A12)).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(it, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
        }
        if (vm.vodMode) VodControls(vm) else if (AppVm.isTv) TvLiveControls(vm) else LiveControls(vm)
    }
}

// ---------------------------------------------------------------- live
private enum class LivePanel { Info, Channels, Playback }

@Composable
internal fun TvLiveControls(vm: AppVm) {
    val current = vm.current ?: return
    var panel by remember { mutableStateOf(LivePanel.Info) }
    var activeId by remember(current.id) { mutableStateOf(current.id) }
    var infoTick by remember { mutableIntStateOf(0) }
    var showInfo by remember { mutableStateOf(true) }
    val surfaceFocus = remember { FocusRequester() }
    val channelFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val channels = if (panel == LivePanel.Channels) {
        remember(vm.playCat, current.id, vm.allChannels, vm.radioList, vm.hiddenChannels) { vm.fullScreenChannels() }
    } else emptyList()
    val optionsOpen = vm.options != null
    fun selectChannel(channel: Channel) {
        if (channel.id != current.id) vm.playLive(channel, vm.playCat)
        infoTick++
        panel = LivePanel.Info
    }

    BackHandler {
        when (panel) {
            LivePanel.Info -> vm.exitFull()
            LivePanel.Channels -> panel = LivePanel.Info
            LivePanel.Playback -> panel = LivePanel.Channels
        }
    }
    LaunchedEffect(panel, current.id, infoTick) {
        showInfo = true
        delay(4500)
        showInfo = false
    }
    LaunchedEffect(panel, optionsOpen) {
        if (!optionsOpen) {
            when (panel) {
                LivePanel.Info -> surfaceFocus.requestFocus()
                LivePanel.Channels -> Unit
                LivePanel.Playback -> playFocus.requestFocus()
            }
        }
    }

    Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        val key = event.key
        val down = event.type == KeyEventType.KeyDown
        if (key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter) {
            val press = event.nativeKeyEvent
            val released = event.type == KeyEventType.KeyUp && !press.isCanceled
            val longPress = released && press.eventTime - press.downTime >= ViewConfiguration.getLongPressTimeout()
            if (longPress) {
                vm.channelOptions(current)
            } else if (panel == LivePanel.Playback) {
                return@onPreviewKeyEvent false
            } else if (released) {
                if (panel == LivePanel.Info) {
                    activeId = current.id
                    panel = LivePanel.Channels
                } else {
                    channels.firstOrNull { it.id == activeId }?.let(::selectChannel)
                }
            }
            return@onPreviewKeyEvent true
        }
        when (key) {
            Key.ChannelUp, Key.PageUp, Key.ChannelDown, Key.PageDown -> {
                if (down) {
                    panel = LivePanel.Info
                    vm.zap(if (key == Key.ChannelUp || key == Key.PageUp) -1 else 1)
                }
                true
            }
            Key.DirectionDown, Key.DirectionUp -> {
                if (down && (panel == LivePanel.Info || event.nativeKeyEvent.repeatCount == 0)) {
                    when (panel) {
                        LivePanel.Info -> vm.zap(if (key == Key.DirectionUp) -1 else 1)
                        LivePanel.Channels -> panel = if (key == Key.DirectionDown) LivePanel.Playback else LivePanel.Info
                        LivePanel.Playback -> if (key == Key.DirectionUp) panel = LivePanel.Channels
                    }
                }
                true
            }
            Key.DirectionLeft, Key.DirectionRight -> {
                if (panel != LivePanel.Info) return@onPreviewKeyEvent false
                if (down) infoTick++
                true
            }
            Key.Guide, Key.Info -> {
                if (down && !current.radio) {
                    vm.exitFull()
                    vm.openGuide(current)
                }
                true
            }
            else -> false
        }
    }) {
        when (panel) {
            LivePanel.Info -> {
                Box(Modifier.fillMaxSize().focusRequester(surfaceFocus).focusable())
                if (showInfo) LiveInfo(vm, Modifier.align(Alignment.BottomCenter))
            }
            LivePanel.Channels -> LiveChannelStrip(
                vm, channels, activeId, channelFocus, optionsOpen, Modifier.align(Alignment.BottomCenter),
                onFocus = { activeId = it.id },
                onSelect = ::selectChannel,
            )
            LivePanel.Playback -> Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xEB060A12))
                    .safeDrawingPadding().padding(horizontal = 28.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundButton(Icons.Filled.Replay10, tr("10 שניות אחורה", "Back 10 seconds"), enabled = vm.canSeekLive()) {
                    if (vm.canSeekLive()) vm.seekBy(-10_000)
                }
                RoundButton(if (vm.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    tr("ניגון או השהיה", "Play or pause"), Modifier.focusRequester(playFocus)) { vm.toggleLivePlayback() }
                RoundButton(Icons.Filled.Stop, tr("עצירת ניגון", "Stop playback")) { vm.stopLivePlayback() }
                RoundButton(Icons.Filled.Forward10, tr("10 שניות קדימה", "Forward 10 seconds"), enabled = vm.canSeekLive()) {
                    if (vm.canSeekLive()) vm.seekBy(10_000)
                }
            }
        }
    }
}

@Composable
private fun LiveChannelStrip(
    vm: AppVm,
    channels: List<Channel>,
    activeId: String,
    focus: FocusRequester,
    optionsOpen: Boolean,
    modifier: Modifier,
    onFocus: (Channel) -> Unit,
    onSelect: (Channel) -> Unit,
) {
    val initialIndex = remember(channels) { channels.indexOfFirst { it.id == activeId }.coerceAtLeast(0) }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (initialIndex - 1).coerceAtLeast(0))
    LaunchedEffect(optionsOpen) {
        if (!optionsOpen) {
            val index = channels.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
            state.scrollToItem((index - 1).coerceAtLeast(0))
            focus.requestFocus()
        }
    }
    Column(
        modifier.fillMaxWidth().background(Color(0xEB060A12)).safeDrawingPadding().padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(tr("ערוצים סמוכים  ·  ↓ פקדי נגן", "Nearby channels  ·  ↓ Player controls"),
            color = Muted, modifier = Modifier.padding(horizontal = 26.dp))
        WrapRow(channels, state, focus, channels.indexOfFirst { it.id == activeId }, spacing = 10.dp) { _, channel, card ->
            val tile = card.width(140.dp).onFocusChanged { if (it.isFocused) onFocus(channel) }
            val title = remember(channel.name) { vm.titleOf(channel) }
            FocusCard({ onSelect(channel) }, tile, animate = false) {
                Column(
                    Modifier.fillMaxWidth().background(if (channel.id == vm.current?.id) Surface2 else Surface1)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LogoPlate(vm.logosOf(channel), title, Modifier.size(86.dp, 45.dp))
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun LiveControls(vm: AppVm) {
    BackHandler { vm.exitFull() }
    var tick by remember { mutableIntStateOf(0) }
    var showInfo by remember { mutableStateOf(true) }
    LaunchedEffect(tick, vm.current?.id) { showInfo = true; delay(4500); showInfo = false }
    val fr = remember { FocusRequester() }
    Box(
        Modifier.fillMaxSize()
            .focusRequester(fr)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionUp, Key.ChannelUp, Key.PageUp -> { vm.zap(-1); true }
                    Key.DirectionDown, Key.ChannelDown, Key.PageDown -> { vm.zap(1); true }
                    Key.DirectionLeft, Key.DirectionRight -> { tick++; true }
                    // OK or Menu: favorites, TV guide, catch-up and recording for this channel
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Menu -> { vm.current?.let { vm.channelOptions(it) }; true }
                    Key.Guide, Key.Info -> { vm.current?.takeIf { !it.radio }?.let { vm.openGuide(it) }; true }
                    else -> false
                }
            }
            .focusable()
            .pointerInput(Unit) { detectTapGestures { tick++ } },
    ) {
        if (showInfo) LiveInfo(vm, Modifier.align(Alignment.BottomCenter))
    }
    LaunchedEffect(Unit) { delay(100); runCatching { fr.requestFocus() } }
}

@Composable
private fun LiveInfo(vm: AppVm, modifier: Modifier) {
    val ch = vm.current ?: return
    val (cur, next) = vm.epg.now(ch.id, vm.clock)
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEB060A12))))
            .padding(start = 32.dp, end = 32.dp, top = 56.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        LogoPlate(vm.logosOf(ch), vm.titleOf(ch), Modifier.size(128.dp, 72.dp))
        Column(Modifier.weight(1f)) {
            Text("${vm.titleOf(ch)}   ${Names.cleanCat(vm.playCat?.name.orEmpty())}", color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(cur?.title ?: vm.titleOf(ch), fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (cur != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${hhmm(cur.start)}–${hhmm(cur.end)}", color = Muted)
                ProgressTrack(progressOf(cur, vm.clock), Modifier.width(260.dp))
            }
            next?.let { Text(tr("אחר כך, {0}: {1}", "Next, {0}: {1}", hhmm(it.start), it.title), color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (AppVm.isTv) Text(tr("אישור קצר: ערוצים  ·  לחיצה ארוכה: אפשרויות", "OK: channels  ·  Hold OK: options"), color = Muted, fontSize = 13.sp)
        }
        if (!AppVm.isTv) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TouchChip(tr("ערוץ קודם", "Previous")) { vm.zap(-1) }
            TouchChip(tr("ערוץ הבא", "Next")) { vm.zap(1) }
            TouchChip(tr("אפשרויות", "Options")) { vm.channelOptions(ch) }
        }
    }
}

@Composable
private fun TouchChip(text: String, onClick: () -> Unit) {
    Text(
        text, fontWeight = FontWeight.Bold,
        modifier = Modifier.focusProperties { canFocus = false }.background(Color(0x3DFFFFFF), RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

// ---------------------------------------------------------------- VOD
private fun fmt(ms: Long): String {
    if (ms <= 0 || ms == C.TIME_UNSET) return "0:00"
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun VodControls(vm: AppVm) {
    var ui by remember { mutableStateOf(true) }
    var tick by remember { mutableIntStateOf(0) }
    var panel by remember { mutableStateOf<String?>(null) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    val rootFr = remember { FocusRequester() }
    val playFr = remember { FocusRequester() }

    BackHandler { if (panel != null) panel = null else vm.exitFull() }
    LaunchedEffect(tick, vm.isPlaying, panel, ui) {
        if (ui && panel == null && vm.isPlaying) { delay(5000); ui = false }
    }
    LaunchedEffect(ui) {
        while (true) {
            if (vm.vlcActive) { pos = vm.vlcTime(); dur = vm.vlcLength().takeIf { it > 0 } ?: androidx.media3.common.C.TIME_UNSET }
            else { pos = vm.player.currentPosition; dur = vm.player.duration }
            delay(500)
        }
    }
    LaunchedEffect(ui, panel) {
        delay(80)
        runCatching { if (!ui) rootFr.requestFocus() else if (panel == null) playFr.requestFocus() }
    }
    fun show() { ui = true; tick++ }

    Box(
        Modifier.fillMaxSize()
            .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) tick++; false }
            .focusRequester(rootFr)
            .onKeyEvent { e ->
                if (ui || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionCenter, Key.Enter, Key.MediaPlayPause, Key.Spacebar -> { vm.togglePlay(); show(); true }
                    Key.DirectionLeft, Key.MediaRewind -> { vm.seekBy(-10_000); show(); true }
                    Key.DirectionRight, Key.MediaFastForward -> { vm.seekBy(10_000); show(); true }
                    Key.DirectionUp, Key.DirectionDown, Key.Menu -> { show(); true }
                    else -> false
                }
            }
            .focusable()
            .pointerInput(Unit) { detectTapGestures { if (ui) { ui = false; panel = null } else show() } },
    ) {
        if (vm.buffering) Text(tr("טוען…", "Loading…"), color = Muted, modifier = Modifier.align(Alignment.Center))
        // חיווי קבוע לחיפוש ולתרגום כתוביות, גם כשהפקדים מוסתרים
        if ((vm.subBusy || vm.aiBusy) && vm.subStatus.isNotEmpty()) Row(
            Modifier.align(Alignment.TopEnd).padding(16.dp).background(Color(0xCC060A12), RoundedCornerShape(50))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.Subtitles, contentDescription = null, tint = FocusC, modifier = Modifier.size(18.dp))
            Text(vm.subStatus.lineSequence().first(), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (ui) {
            Text(
                vm.vodMeta?.title.orEmpty(), fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xE0060A12), Color.Transparent))).padding(24.dp),
            )
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEB060A12))))
                    .padding(start = 32.dp, end = 32.dp, top = 48.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(fmt(pos), color = Soft)
                    ProgressTrack(if (dur > 0) pos.toFloat() / dur else 0f, Modifier.weight(1f))
                    Text(fmt(dur), color = Soft)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RoundButton(Icons.Filled.Replay10, tr("10 שניות אחורה", "Back 10 seconds")) { vm.seekBy(-10_000); tick++ }
                    RoundButton(if (vm.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, tr("ניגון או השהיה", "Play or pause"), Modifier.focusRequester(playFr)) { vm.togglePlay(); tick++ }
                    RoundButton(Icons.Filled.Forward10, tr("10 שניות קדימה", "Forward 10 seconds")) { vm.seekBy(10_000); tick++ }
                    Spacer(Modifier.weight(1f))
                    IconPill(Icons.Filled.Subtitles, tr("כתוביות", "Subtitles")) { panel = "subs" }
                    IconPill(Icons.Filled.Audiotrack, tr("שמע", "Audio")) { panel = "audio" }
                }
                if (vm.subStatus.isNotEmpty()) Text(vm.subStatus.lineSequence().first(), color = Muted, fontSize = 14.sp)
            }
        }
        when (panel) {
            "subs" -> SidePanel(tr("כתוביות", "Subtitles"), Modifier.align(Alignment.CenterEnd)) { SubsList(vm) { panel = null } }
            "audio" -> SidePanel(tr("שמע", "Audio"), Modifier.align(Alignment.CenterEnd)) { AudioList(vm) { panel = null } }
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    if (!enabled) {
        Box(modifier.size(56.dp).background(Color(0x18FFFFFF), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = Muted, modifier = Modifier.size(32.dp))
        }
        return
    }
    FocusCard(onClick, modifier.size(56.dp), CircleShape) {
        Box(Modifier.fillMaxSize().background(Color(0x33FFFFFF)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
private fun IconPill(icon: ImageVector, text: String, onClick: () -> Unit) {
    FocusCard(onClick, shape = RoundedCornerShape(50)) {
        Row(
            Modifier.background(Color(0x33FFFFFF)).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
            Text(text, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SidePanel(title: String, modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxHeight().width(420.dp).background(Color(0xF2172133)).padding(top = 28.dp),
    ) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 24.dp))
        content()
    }
}

@Composable
private fun PanelRow(title: String, sub: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusCard(onClick, modifier.fillMaxWidth(), RoundedCornerShape(10.dp)) {
        Row(
            Modifier.fillMaxWidth().background(if (active) Surface2 else Color.Transparent).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(9.dp).background(if (active) Tally else Color.Transparent, CircleShape))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub.isNotEmpty()) Text(sub, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun trackName(g: Tracks.Group, i: Int, n: Int): String {
    val f = g.getTrackFormat(i)
    return f.label ?: f.language?.let { langName(it.substringBefore('-').lowercase()) } ?: tr("רצועה {0}", "Track {0}", n)
}

@Composable
private fun SubsList(vm: AppVm, close: () -> Unit) {
    val fr = remember { FocusRequester() }
    val embedded = vm.tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        .flatMap { g -> (0 until g.length).filter { g.getTrackFormat(it).id?.contains("ext-") != true }.map { g to it } }
    val textOn = vm.tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Text(vm.subStatus.ifEmpty { tr("חיפוש כתוביות ברשת לא הופעל", "Online subtitle search was not run") }, color = Muted, fontSize = 14.sp, modifier = Modifier.padding(8.dp)) }
        item { PanelRow(tr("בלי כתוביות", "Off"), "", vm.activeSub == "off" || !textOn, Modifier.focusRequester(fr)) { vm.subsOff(); close() } }
        if (embedded.isNotEmpty()) item { Text(tr("מתוך הקובץ", "In the file"), color = Muted, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, start = 8.dp)) }
        items(embedded.size) { k ->
            val (g, i) = embedded[k]
            PanelRow(trackName(g, i, k + 1), "", g.isTrackSelected(i)) { vm.chooseEmbedded(g, i); close() }
        }
        item { Text(tr("מהרשת", "Online"), color = Muted, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, start = 8.dp)) }
        if (vm.subBusy && vm.onlineSubs.isEmpty()) item { Text(tr("מחפש…", "Searching…"), color = Muted, modifier = Modifier.padding(8.dp)) }
        items(vm.onlineSubs) { s ->
            PanelRow("${langName(s.lang)}, ${s.sourceName}", s.name, vm.activeSub == "ext:${s.key}") { vm.chooseOnline(s); close() }
        }
    }
    LaunchedEffect(Unit) { delay(80); runCatching { fr.requestFocus() } }
}

@Composable
private fun AudioList(vm: AppVm, close: () -> Unit) {
    val fr = remember { FocusRequester() }
    val vlcAudio = if (vm.vlcActive) vm.vlc.audioTracks else emptyList()
    val audio = if (vm.vlcActive) emptyList() else
        vm.tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMap { g -> (0 until g.length).map { g to it } }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (audio.isEmpty() && vlcAudio.isEmpty()) item { Text(tr("אין רצועות שמע לבחירה", "No audio tracks to choose"), color = Muted, modifier = Modifier.padding(8.dp)) }
        items(vlcAudio.size) { k ->
            val track = vlcAudio[k]
            PanelRow(track.name.ifBlank { tr("רצועה {0}", "Track {0}", k + 1) }, "", track.selected,
                if (k == 0) Modifier.focusRequester(fr) else Modifier) {
                vm.vlc.chooseAudio(track.id)
                close()
            }
        }
        items(audio.size) { k ->
            val (g, i) = audio[k]
            val f = g.getTrackFormat(i)
            val extra = listOfNotNull(f.codecs ?: f.sampleMimeType?.substringAfter('/'), if (f.channelCount > 0) tr("{0} ערוצים", "{0} channels", f.channelCount) else null)
            PanelRow(trackName(g, i, k + 1), extra.joinToString(", "), g.isTrackSelected(i), if (k == 0) Modifier.focusRequester(fr) else Modifier) {
                vm.chooseAudio(g, i); close()
            }
        }
    }
    LaunchedEffect(audio.isNotEmpty() || vlcAudio.isNotEmpty()) { delay(80); runCatching { fr.requestFocus() } }
}
