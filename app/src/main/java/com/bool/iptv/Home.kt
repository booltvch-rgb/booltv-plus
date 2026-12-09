package com.bool.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState

private val rowPadding = PaddingValues(horizontal = 32.dp, vertical = 10.dp)

@Composable
fun HomeScreen(vm: AppVm) {
    val miniFr = remember { FocusRequester() }
    val searchFr = remember { FocusRequester() }
    val scroll = rememberScrollState()
    var toolsActive by remember { mutableStateOf(false) }
    var toolsRequest by remember { mutableStateOf(0) }
    val covered = vm.searchOpen || vm.recordingsOpen || vm.guide != null || vm.grid != null || vm.detail != null
    LaunchedEffect(covered) {
        if (AppVm.isTv && !covered) {
            toolsActive = false
            withFrameNanos { }
            scroll.scrollTo(0)
            miniFr.requestFocus()
        }
    }
    LaunchedEffect(toolsRequest) {
        if (toolsRequest > 0) {
            withFrameNanos { }
            searchFr.requestFocus()
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(scroll)) {
        TopBar(vm, searchFr, toolsActive) {
            toolsActive = false
            miniFr.requestFocus()
        }
        val miniNavigation = Modifier.onPreviewKeyEvent { event ->
            if (!AppVm.isTv || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionLeft, Key.DirectionRight -> {
                    toolsActive = true
                    toolsRequest++
                    true
                }
                Key.DirectionUp -> true
                else -> false
            }
        }
        Hero(vm, Modifier.focusRequester(miniFr).then(miniNavigation))
        // TV: channels of the chosen category, then the categories
        vm.rowCat?.let { cat ->
            val title = if (cat.id == AppVm.FAV_ID) vm.favCat.name else Names.cleanCat(cat.name)
            val count = tr("{0} ערוצים", "{0} channels", vm.byCat[cat.id]?.size ?: 0)
            if (AppVm.isTv) Text("$title   $count", fontSize = 17.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 4.dp, bottom = 2.dp))
            else SectionTitle(title, count)
        }
        ChannelStrip(vm, miniFr)
        if (vm.liveCats.isNotEmpty()) { SectionTitle(tr("ערוצי טלוויזיה", "TV channels"), tr("{0} קטגוריות", "{0} categories", vm.liveCats.size)); LiveCatRow(vm) }
        // radio under the TV rows: stations, then radio categories
        vm.radioCat?.let { SectionTitle(it.name, if (vm.radioLoading == it.id) tr("טוען…", "Loading…") else tr("{0} תחנות", "{0} stations", vm.radioList.size)) }
        RadioRow(vm)
        SectionTitle(tr("קטגוריות רדיו", "Radio categories"), "Radio Browser"); RadioCatRow(vm)
        if (vm.vodCats.isNotEmpty()) { SectionTitle(tr("סרטים", "Movies")); CatRow(vm, CatKind.VOD, vm.vodCats) }
        val israeliVod = vm.seriesCats.filter { PlusCatalog.isIsraelVodCategory(it.id) }
        val series = vm.seriesCats.filterNot { PlusCatalog.isIsraelVodCategory(it.id) }
        if (israeliVod.isNotEmpty()) { SectionTitle(tr("VOD ישראלי", "Israeli VOD")); CatRow(vm, CatKind.SERIES, israeliVod) }
        if (series.isNotEmpty()) { SectionTitle(tr("סדרות", "Series")); CatRow(vm, CatKind.SERIES, series) }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun TopBar(vm: AppVm, searchFocus: FocusRequester, toolsActive: Boolean, returnToPlayer: () -> Unit) {
    val tool = Modifier.focusProperties { canFocus = !AppVm.isTv || toolsActive }
    val navigation = Modifier.onPreviewKeyEvent { event ->
        if (!AppVm.isTv || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionUp, Key.DirectionDown, Key.Back -> { returnToPlayer(); true }
            else -> false
        }
    }
    val bar = Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 14.dp, bottom = 6.dp)
    BoxWithConstraints(bar) {
        val actionWidth = (maxWidth - 388.dp).coerceIn(82.dp, 348.dp)
        Row(Modifier.fillMaxWidth().then(navigation).focusGroup(), verticalAlignment = Alignment.CenterVertically) {
            BrandMark()
            val playerChannel = vm.current?.takeIf { AppVm.isTv }
            Spacer(Modifier.weight(1f))
            // round icon buttons: they fit on a narrow phone screen too
            MicButton(tool) { vm.voiceOnOpen = true; vm.openSearch() }
            Spacer(Modifier.width(10.dp))
            IconButtonCard(androidx.compose.material.icons.Icons.Filled.Search, tr("חיפוש", "Search"), modifier = tool.focusRequester(searchFocus)) { vm.openSearch() }
            if (AppVm.isTv) {
                Spacer(Modifier.width(10.dp))
                IconButtonCard(androidx.compose.material.icons.Icons.Filled.Star, tr("מועדפים", "Favorites"), modifier = tool) {
                    if (vm.liveCats.any { it.id == AppVm.FAV_ID }) {
                        vm.selectRowCat(vm.favCat)
                        vm.focusStripOnce = vm.visibleChannels(vm.favCat).isNotEmpty()
                    }
                    returnToPlayer()
                }
            }
            Spacer(Modifier.width(10.dp))
            IconButtonCard(androidx.compose.material.icons.Icons.Filled.FiberManualRecord, tr("הקלטות", "Recordings"), tint = Tally, modifier = tool) { vm.recordingsOpen = true }
            Spacer(Modifier.width(10.dp))
            IconButtonCard(androidx.compose.material.icons.Icons.Filled.Settings, tr("הגדרות", "Settings"), modifier = tool) { vm.showSettings = true }
            if (playerChannel != null) {
                Spacer(Modifier.width(10.dp))
                TvPlayerActions(vm, playerChannel, tool, Modifier.width(actionWidth), iconsOnly = actionWidth < 220.dp)
            }
        }
    }
}

@Composable
private fun Hero(vm: AppVm, miniModifier: Modifier) {
    val tv = AppVm.isTv
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = if (tv) 32.dp else 12.dp,
        vertical = if (tv) 4.dp else 8.dp)) {
        val w = maxWidth
        if (tv || w > 720.dp) {
            val playerW = minOf(w * 0.36f, 480.dp)
            val tileW = minOf(w * 0.22f, 270.dp)
            val mediaWidth = playerW + tileW + 16.dp
            val media = @Composable {
                Column(Modifier.width(mediaWidth), verticalArrangement = Arrangement.spacedBy(if (tv) 6.dp else 12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        MiniPlayer(vm, miniModifier.width(playerW))
                        InfoTile(vm, Modifier.width(tileW).height(playerW * 9f / 16f), compact = true)
                    }
                    NewsTicker(vm, Modifier)
                }
            }
            if (tv) {
                // The player column determines the height. Long EPG text cannot push the channel strip down.
                Box(Modifier.fillMaxWidth()) {
                    media()
                    Row(Modifier.matchParentSize().clipToBounds(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Spacer(Modifier.width(mediaWidth))
                        NowInfo(vm, Modifier.weight(1f).fillMaxHeight(), compact = true)
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    media()
                    NowInfo(vm, Modifier.weight(1f))
                }
            }
        } else {
            // phone: player and info tile side by side, the news under both
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val gap = 8.dp
                val playerWidth = (w - gap).coerceAtLeast(1.dp) * 0.73f
                Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Top) {
                    MiniPlayer(vm, miniModifier.width(playerWidth))
                    InfoTile(vm, Modifier.weight(1f).height(playerWidth * 9f / 16f), compact = true, phone = true)
                }
                NewsTicker(vm, Modifier)
                NowInfo(vm, Modifier.fillMaxWidth())
            }
        }
    }
}

/** A round button with an icon (top bar). */
@Composable
fun IconButtonCard(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color = TextC, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusCard(onClick, modifier.size(48.dp), CircleShape) {
        Box(Modifier.fillMaxSize().background(Surface2), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun MiniPlayer(vm: AppVm, modifier: Modifier) {
    val cur = vm.current?.let { vm.epg.now(it.id, vm.clock).first }
    // סביב הווידאו אין הגדלה וחיתוך פינות: בטלוויזיות זה מאלץ את משטח הווידאו להתעדכן בכל פריים
    FocusCard({ vm.onMiniClick() }, modifier.aspectRatio(16f / 9f), RoundedCornerShape(12.dp), animate = false, clipContent = !AppVm.isTv) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        // בטלוויזיה: SurfaceView (חומרה) במקום TextureView, שבחלק מהמעבדים של הטלוויזיות גורם לקריסות
        if (!vm.full && vm.current?.kids != true) Stage(vm, texture = !AppVm.isTv, modifier = Modifier.fillMaxSize())
        if (vm.current?.kids == true) {
            vm.current?.let { LogoPlate(vm.logosOf(it),vm.titleOf(it),Modifier.fillMaxSize().padding(18.dp)) }
            Text(tr("פתח לצפייה ב־YouTube", "Open to watch on YouTube"), color = Color.White, modifier=Modifier.align(Alignment.BottomCenter).padding(bottom=12.dp))
        }
        vm.current?.takeIf { it.radio }?.let { RadioArt(vm, it, Modifier.fillMaxSize()) }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) { ProgressTrack(progressOf(cur, vm.clock), Modifier.fillMaxWidth()) }
        Row(
            Modifier.align(Alignment.TopStart).padding(10.dp).background(Color(0xB3060A12), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).background(Tally, CircleShape))
            Text(if (vm.radioOnly || vm.current?.radio == true) tr("רדיו", "Radio") else tr("חי", "Live"), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
        }
        vm.stageError?.let {
            Box(Modifier.fillMaxSize().background(Color(0xC8060A12)).padding(20.dp), contentAlignment = Alignment.Center) {
                Text(it, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun NowInfo(vm: AppVm, modifier: Modifier, compact: Boolean = false) {
    val ch = vm.current ?: return
    val (cur, next) = vm.epg.now(ch.id, vm.clock)
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LogoPlate(vm.logosOf(ch), vm.titleOf(ch), Modifier.size(96.dp, 54.dp)) { vm.findLogo(ch) }
            Column {
                Text(vm.titleOf(ch), fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Names.cleanCat(vm.playCat?.name.orEmpty()), color = Muted, fontSize = 14.sp, maxLines = 1)
            }
        }
        Text(
            cur?.title ?: vm.titleOf(ch), fontSize = if (compact) 24.sp else 28.sp, lineHeight = if (compact) 28.sp else 34.sp,
            fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = if (compact) 8.dp else 18.dp, bottom = if (compact) 6.dp else 10.dp),
        )
        if (cur != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${hhmm(cur.start)}–${hhmm(cur.end)}", color = Muted)
                ProgressTrack(progressOf(cur, vm.clock), Modifier.width(240.dp))
            }
            if (cur.desc.isNotBlank()) Text(
                cur.desc, color = Soft, maxLines = if (compact) 2 else 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = if (compact) 6.dp else 12.dp).widthIn(max = 640.dp),
            )
        } else if (ch.desc.isNotBlank()) {
            Text(ch.desc, color = Soft, maxLines = if (compact) 2 else 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 640.dp))
        } else if (vm.epg.loaded(ch.id) && !ch.radio) {
            Text(tr("אין לוח שידורים לערוץ הזה", "No TV guide for this channel"), color = Muted)
        }
        next?.let { Text(tr("אחר כך, {0}: {1}", "Next, {0}: {1}", hhmm(it.start), it.title), color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp)) }
        if (!compact) PlayerActions(vm, ch)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PlayerActions(vm: AppVm, ch: Channel) {
    androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Pill(tr("מסך מלא", "Full screen"), primary = true) { vm.full = true }
        if (!ch.radio) Pill(guideLabel(ch)) { vm.openGuide(ch) }
        Pill(favoriteLabel(vm, ch)) { vm.toggleFavorite(ch) }
    }
}

@Composable
private fun TvPlayerActions(vm: AppVm, ch: Channel, tool: Modifier, modifier: Modifier, iconsOnly: Boolean) {
    Row(modifier.testTag("tv-player-actions").focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TvPlayerAction(tr("מסך מלא", "Full screen"), androidx.compose.material.icons.Icons.Filled.Fullscreen,
            Modifier.weight(1f).then(tool), iconsOnly, primary = true) {
            vm.full = true
        }
        if (!ch.radio) TvPlayerAction(guideLabel(ch), androidx.compose.material.icons.Icons.Filled.LiveTv,
            Modifier.weight(if (iconsOnly) 1f else 1.65f).then(tool), iconsOnly) { vm.openGuide(ch) }
        TvPlayerAction(favoriteLabel(vm, ch), androidx.compose.material.icons.Icons.Filled.Star,
            Modifier.weight(1f).then(tool), iconsOnly) { vm.toggleFavorite(ch) }
    }
}

@Composable
private fun TvPlayerAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier,
    iconsOnly: Boolean, primary: Boolean = false, onClick: () -> Unit) {
    FocusCard(onClick, modifier.height(38.dp), RoundedCornerShape(50), animate = false) {
        val color = if (primary) Bg else TextC
        Box(Modifier.fillMaxSize().background(if (primary) TextC else Surface2).padding(horizontal = if (iconsOnly) 2.dp else 6.dp),
            contentAlignment = Alignment.Center) {
            if (iconsOnly) Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(20.dp))
            else Text(label, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun guideLabel(ch: Channel) = if (ch.archiveDays > 0) tr("לוח שידורים וצפייה לאחור", "Guide & catch-up")
    else tr("לוח שידורים", "TV guide")

private fun favoriteLabel(vm: AppVm, ch: Channel) = if (vm.isFavorite(ch)) tr("★ במועדפים", "★ Favorite")
    else tr("☆ למועדפים", "☆ Favorite")

/**
 * שורה מעגלית: רשימה רגילה (לא רשימה של מיליארדי פריטים), וכשמגיעים לקצה בשלט קופצים לצד השני.
 * רשימה ענקית גרמה למנגנון הפוקוס של אנדרואיד למדוד פריטים בלי סוף בכל לחיצה, והמסך נתקע בטלוויזיה.
 * בכיוון ימין-לשמאל הפריט הראשון בצד ימין, ולכן "קדימה" הוא חץ שמאלה.
 */
@Composable
fun <T> WrapRow(
    items: List<T>,
    state: LazyListState,
    startFr: FocusRequester? = null,
    startIndex: Int = 0,
    key: ((T) -> Any)? = null,
    spacing: androidx.compose.ui.unit.Dp = 14.dp,
    itemContent: @Composable (index: Int, item: T, modifier: Modifier) -> Unit,
) {
    val n = items.size
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    var pending by remember { mutableIntStateOf(-1) }
    val pendingFocus = remember { FocusRequester() }
    LaunchedEffect(pending, n) {
        val target = pending
        if (target !in items.indices) return@LaunchedEffect
        if (state.layoutInfo.visibleItemsInfo.none { it.index == target }) state.scrollToItem(target)
        withFrameNanos { }
        runCatching { pendingFocus.requestFocus() }
        if (pending == target) pending = -1
    }
    LazyRow(state = state, contentPadding = rowPadding, horizontalArrangement = Arrangement.spacedBy(spacing)) {
        itemsIndexed(items, key = key?.let { k -> { _: Int, item: T -> k(item) } }) { index, item ->
            var card: Modifier = Modifier
            if (index == pending) card = card.focusRequester(pendingFocus)
            if (startFr != null && index == startIndex) card = card.focusRequester(startFr)
            card = card.onPreviewKeyEvent { event ->
                val step = when (event.key) {
                    Key.DirectionLeft -> if (rtl) 1 else -1
                    Key.DirectionRight -> if (rtl) -1 else 1
                    else -> 0
                }
                if (step == 0) {
                    if (event.type == KeyEventType.KeyDown) pending = -1
                    return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown && n > 1) {
                    val from = pending.takeIf { it in items.indices } ?: index
                    pending = Math.floorMod(from + step, n)
                }
                true
            }
            itemContent(index, item, card)
        }
    }
}

@Composable
private fun ChannelStrip(vm: AppVm, upFocus: FocusRequester) {
    val cat = vm.rowCat ?: return
    key(cat.id) {
        val list = remember(vm.allChannels, vm.hiddenChannels, vm.favorites) { vm.visibleChannels(cat) }
        val groupEnabled = vm.groupChannels
        var grouped by remember { mutableStateOf<List<List<Channel>>>(emptyList()) }
        LaunchedEffect(list, groupEnabled) {
            if (groupEnabled) grouped = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { ChannelGroups.build(list, true) }
        }
        val groups = if (groupEnabled) grouped else remember(list) { list.map(::listOf) }
        LaunchedEffect(list) { vm.ident.process(list.filterNot { it.kids }, vm.catArt.art(CatKind.LIVE, cat.name).country) }
        // channels still without a guide after a few seconds: match them with the AI
        LaunchedEffect(cat.id, vm.epgVersion) { delay(8000); vm.aiMatchGuides(cat) }
        if (list.isEmpty()) {
            Text(if (cat.id in KidsCatalog.categoryIds && vm.kidsCatalogStatus.isNotBlank()) vm.kidsCatalogStatus else tr("אין ערוצים בקטגוריה הזאת", "No channels in this category"), color = Muted, modifier = Modifier.padding(rowPadding))
        } else {
            val ci = groups.indexOfFirst { group -> group.any { it.id == vm.current?.id } }.coerceAtLeast(0)
            val state = rememberLazyListState(initialFirstVisibleItemIndex = ci)
            val fr = remember { FocusRequester() }
            WrapRow(groups, state, fr, ci, key = { it.first().id }, spacing = 10.dp) { _, group, m ->
                val playing = group.firstOrNull { it.id == vm.current?.id }
                val ch = playing ?: group.first()
                ChannelTile(vm, ch, playing != null, m.focusProperties { if (AppVm.isTv) up = upFocus }, group = group) {
                    if (group.size == 1) vm.onChannelClick(ch) else vm.playGroup(group)
                }
            }
            LaunchedEffect(groups.isNotEmpty(), vm.focusStripOnce) {
                if (groups.isNotEmpty() && vm.focusStripOnce) {
                    withFrameNanos { }
                    fr.requestFocus()
                    vm.focusStripOnce = false
                }
            }
            LaunchedEffect(vm.current?.id, groups) {
                val target = groups.indexOfFirst { group -> group.any { it.id == vm.current?.id } }
                if (target < 0) return@LaunchedEffect
                if (state.layoutInfo.visibleItemsInfo.none { it.index == target }) {
                    state.scrollToItem(target)
                }
            }
        }
    }
}

@Composable
internal fun ChannelTile(vm: AppVm, ch: Channel, playing: Boolean, modifier: Modifier, group: List<Channel> = listOf(ch), onClick: () -> Unit = { vm.onChannelClick(ch) }) {
    LaunchedEffect(ch.id) { vm.epg.fetch(ch) }
    val (cur,next) = vm.epg.now(ch.id, vm.clock)
    val title = remember(ch.name) { vm.titleOf(ch) }
    FocusCard(onClick, modifier.size(216.dp), animate = !AppVm.isTv, onLongClick = { vm.channelOptions(ch, group) }) {
        Column(Modifier.fillMaxSize().background(Surface1).padding(8.dp)) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                LogoPlate(vm.logosOf(ch), title, Modifier.fillMaxSize()) { vm.findLogo(ch) }
                if (playing) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Tally))
                if (vm.isFavorite(ch)) Text("★", color = FocusC, fontSize = 18.sp, modifier = Modifier.align(Alignment.TopEnd).padding(3.dp))
                if (group.size > 1) Text("×${group.size}", color = Bg, fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.BottomEnd).background(FocusC, RoundedCornerShape(4.dp)).padding(horizontal = 3.dp))
                if (ch.archiveDays > 0) Text("⟲", color = Bg, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopStart).padding(3.dp).background(FocusC, RoundedCornerShape(4.dp)).padding(horizontal = 3.dp))
            }
            Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (playing) Tally else TextC, modifier = Modifier.padding(top = 5.dp))
            Text(cur?.title ?: " ", color = Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
            if (ch.kids) Text(next?.let { tr("הבא: {0}", "Next: {0}", it.title) } ?: " ", color = Muted, fontSize=12.sp, maxLines=1, overflow=TextOverflow.Ellipsis)
        }
    }
}

/** כל הקטגוריות בשורה מעגלית, כשהקטגוריה הנצפית ושכנותיה במרכז. */
@Composable
private fun LiveCatRow(vm: AppVm) {
    val cats = vm.liveCats
    LaunchedEffect(cats) { vm.catArt.refine(CatKind.LIVE, cats); vm.tileImages.ensure(CatKind.LIVE, cats) }
    val opening = cats.indexOfFirst { it.id == vm.openingLiveCategoryId }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (opening - 1).coerceAtLeast(0))
    WrapRow(cats, state, key = { it.id }) { _, c, m ->
        CatTile(vm, CatKind.LIVE, c, c.id == vm.playCat?.id, c.id == vm.rowCat?.id, m, onLong = { vm.categoryOptions(CatKind.LIVE, c) }) { vm.selectRowCat(c) }
    }
}

@Composable
private fun CatRow(vm: AppVm, kind: CatKind, cats: List<Category>) {
    LaunchedEffect(cats) { vm.catArt.refine(kind, cats); vm.tileImages.ensure(kind, cats) }
    WrapRow(cats, rememberLazyListState(), key = { it.id }) { _, c, modifier ->
        CatTile(vm, kind, c, modifier = modifier, onLong = { vm.categoryOptions(kind, c) }) { vm.openGrid(kind, c) }
    }
}

@Composable
private fun CatTile(vm: AppVm, kind: CatKind, c: Category, current: Boolean = false, open: Boolean = false, modifier: Modifier = Modifier,
                    onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val art = vm.catArt.art(kind, c.name)
    val fav = c.id == AppVm.FAV_ID
    val img = if (fav) null else vm.tileImages.map[vm.tileImages.key(kind, c.name)] ?: vm.tileImages.get(kind, c.name)
    val shape = RoundedCornerShape(10.dp)
    var failed by remember(img?.url) { mutableStateOf(false) }
    val has = img != null && img.url.isNotEmpty() && !failed
    // תמונה כללית (צילום נושא) פחות מדויקת מהתוכן עצמו: לוגואים של הערוצים שבקטגוריה, או פוסטרים מתוכה
    val generic = !has || img!!.kind == "photo"
    val provider = !fav
    if (generic && provider && (kind == CatKind.VOD || kind == CatKind.SERIES)) LaunchedEffect(c.id) { vm.loadCatPosters(kind, c) }
    val logos = if (generic && kind == CatKind.LIVE) remember(c.id, vm.byCat[c.id]?.size, TvLogos.ready) {
        vm.byCat[c.id].orEmpty().asSequence().take(24).mapNotNull { vm.logosOf(it).firstOrNull() }.distinct().take(4).toList()
    } else emptyList()
    val posters = if (generic && provider && kind != CatKind.LIVE) vm.catPosters["${kind.name}:${c.id}"].orEmpty() else emptyList()
    FocusCard(onClick, modifier.width(220.dp).aspectRatio(16f / 9f), shape, onLongClick = onLong) {
        Box(Modifier.fillMaxSize().background(CatArt.brush(art.genre, c.name)))
        if (fav) Text("★", fontSize = 64.sp, color = FocusC, modifier = Modifier.align(Alignment.Center).padding(bottom = 18.dp))
        when {
            posters.isNotEmpty() -> Row(Modifier.fillMaxSize()) {
                posters.forEach { p -> AsyncImage(p, null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxSize()) }
            }
            logos.size >= 2 -> Column(
                Modifier.fillMaxSize().padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                logos.chunked(2).forEach { rowL ->
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowL.forEach { u -> LogoPlate(listOf(u), "", Modifier.weight(1f).fillMaxSize()) }
                        if (rowL.size == 1) Box(Modifier.weight(1f))
                    }
                }
            }
            has && img!!.kind == "logo" -> Box(Modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 34.dp),
                contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(PlateC), contentAlignment = Alignment.Center) {
                    AsyncImage(img.url, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(0.8f), onError = { failed = true })
                }
            }
            has -> AsyncImage(img!!.url, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), onError = { failed = true })
            fav -> {}
            else -> Icon(
                art.genre.icon, contentDescription = null, tint = Color.White.copy(alpha = 0.92f),
                modifier = Modifier.align(Alignment.Center).padding(bottom = 18.dp).size(56.dp),
            )
        }
        if (art.country != null && !(has && img!!.kind == "flag")) Text(
            CatArt.flag(art.country), fontSize = 22.sp, modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xE6080C14))))
        Text(
            if (fav) vm.favCat.name else Names.cleanCat(c.name), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 8.dp),
        )
        if (current) Box(Modifier.matchParentSize().border(3.dp, Tally, shape))
        else if (open) Box(Modifier.matchParentSize().border(2.dp, TextC, shape))
    }
}

/** פס מבזקים שנע ברצף ובלי הפסקה, משמאל לימין כמו כתוביות חדשות בעברית. אין צורך ללחוץ על כלום. */
@Composable
internal fun NewsTicker(vm: AppVm, modifier: Modifier) {
    if (!vm.config.newsOn) return
    val text = remember(vm.flashes) {
        vm.flashes.joinToString("          \u25C6          ") { f -> (if (f.time > 0) hhmm(f.time / 1000) + "  " else "") + f.title + (if (f.source.isBlank()) "" else "  [${f.source}]") }
    }
    Row(
        modifier.fillMaxWidth().testTag("news-ticker").clip(RoundedCornerShape(10.dp)).background(Surface1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.background(Tally).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(7.dp).background(Color.White, CircleShape))
            Text(tr("חדשות", "News"), fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, softWrap = false)
        }
        Ticker(text.ifEmpty { tr("אין מבזקים עדכניים כרגע", "No current news flashes") }, I18n.rtl, Modifier.weight(1f).padding(horizontal = 10.dp))
    }
}

/**
 * טקסט רץ. נמדד ברוחב בלתי מוגבל, נחתך לגבולות הפס, וזז בכל פריים.
 * בעברית תחילת המשפט נמצאת בקצה הימני של הטקסט, ולכן הוא נכנס משמאל וזז ימינה: המילים הראשונות נראות ראשונות.
 */
@Composable
private fun Ticker(text: String, rtl: Boolean, modifier: Modifier, speedDp: Float = 62f) {
    val speed = with(LocalDensity.current) { speedDp.dp.toPx() }
    val size = remember { floatArrayOf(0f, 0f) } // רוחב הפס, רוחב הטקסט
    // ההזזה נעשית בשכבת הציור בלבד (בלי מדידה ופריסה מחדש בכל פריים), כדי לא להעמיס על מעבד חלש של טלוויזיה
    val x = remember(text) { mutableFloatStateOf(Float.NaN) }
    if (!AppVm.testMode) LaunchedEffect(text) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val (box, w) = size[0] to size[1]
                if (box > 0f) {
                    val cur = x.floatValue
                    // right-to-left languages: the text enters from the left and moves right; others the opposite way
                    x.floatValue = when {
                        cur.isNaN() -> if (rtl) box - w else 0f
                        last == 0L -> cur
                        rtl -> (cur + speed * (now - last) / 1e9f).let { if (it > box) -w else it }
                        else -> (cur - speed * (now - last) / 1e9f).let { if (it < -w) box else it }
                    }
                }
                last = now
            }
        }
    }
    Box(modifier.clipToBounds()) {
        Text(
            text, maxLines = 1, softWrap = false, fontSize = 17.sp,
            style = LocalTextStyle.current.copy(textDirection = if (rtl) TextDirection.Rtl else TextDirection.Ltr),
            modifier = Modifier
                .layout { m, c ->
                    val p = m.measure(c.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                    size[0] = c.maxWidth.toFloat(); size[1] = p.width.toFloat()
                    layout(c.maxWidth, p.height) { p.place(0, 0) }
                }
                .graphicsLayer {
                    val v = x.floatValue
                    translationX = if (v.isNaN()) (if (rtl) size[0] - size[1] else 0f) else v
                },
        )
    }
}

@Composable
fun RadioArt(vm: AppVm, st: Channel, modifier: Modifier) {
    Box(modifier.background(CatArt.brush(Genre.RADIO, st.name)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LogoPlate(vm.logosOf(st), vm.titleOf(st), Modifier.size(160.dp, 96.dp))
            Text(vm.titleOf(st), fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (vm.isPlaying) tr("משודר עכשיו", "On air") else if (vm.buffering) tr("מתחבר…", "Connecting…") else "", color = Soft, fontSize = 13.sp)
        }
    }
}

/** Radio categories: the user's country and language first, then countries and styles. */
@Composable
private fun RadioCatRow(vm: AppVm) {
    LazyRow(contentPadding = rowPadding, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(vm.radioCats, key = { it.id }) { c ->
            val wc = remember(c.id) { WorldRadio.find(c.id) }
            val shape = RoundedCornerShape(10.dp)
            FocusCard({ vm.openRadioCategory(c) }, Modifier.width(180.dp).aspectRatio(16f / 9f), shape) {
                Box(Modifier.fillMaxSize().background(CatArt.brush(Genre.RADIO, c.name)))
                if (wc?.cc != null) AsyncImage(TileImages.flagUrl(wc.cc), null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(), alpha = 0.85f)
                else Icon(Genre.RADIO.icon, null, tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.align(Alignment.Center).padding(bottom = 18.dp).size(44.dp))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xE6080C14))))
                Text(c.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 7.dp))
                if (vm.radioLoading == c.id) CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), color = Color.White, strokeWidth = 3.dp)
                if (vm.radioCat?.id == c.id) Box(Modifier.matchParentSize().border(2.dp, TextC, shape))
            }
        }
    }
}

/** Stations of the chosen radio category. */
@Composable
private fun RadioRow(vm: AppVm) {
    val list = vm.radioList
    if (list.isEmpty()) {
        if (vm.radioLoading == null) Text(tr("בחרו קטגוריית רדיו", "Choose a radio category"), color = Muted, modifier = Modifier.padding(rowPadding))
        return
    }
    key(vm.radioCat?.id) {
        val state = rememberLazyListState()
        WrapRow(list, state, key = { it.id }) { _, st, m ->
            val on = vm.current?.id == st.id
            FocusCard({ if (on) vm.full = true else vm.playRadio(st) }, m.size(100.dp), onLongClick = { vm.channelOptions(st) }) {
                Column(Modifier.fillMaxSize().background(Surface1).padding(5.dp)) {
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        LogoPlate(vm.logosOf(st), vm.titleOf(st), Modifier.fillMaxSize())
                        if (on) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Tally))
                    }
                    Text(vm.titleOf(st), fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (on) Tally else TextC, modifier = Modifier.padding(top = 3.dp))
                }
            }
        }
    }
}

/** The app's name as a word mark. */
@Composable
fun BrandMark(size: Int = 26) {
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("booltv", fontSize = size.sp, fontWeight = FontWeight.Black, color = TextC)
        Text(" plus", fontSize = (size * 0.62f).sp, fontWeight = FontWeight.Bold, color = Tally)
    }
    }
}
