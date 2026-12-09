package com.bool.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

@Composable
fun GridScreen(vm: AppVm, g: GridState) {
    BackHandler { vm.grid = null }
    var q by remember(g.cat.id) { mutableStateOf("") }
    val source = g.items
    val locale = VodLocale.from(I18n.code, vm.config.place?.cc)
    val query = rememberSearchKey(q)
    val aliases = rememberVodAliases(vm, q, query, locale, source != null)
    val matches = rememberVodSearch(vm, source, query, locale, aliases, limit = Int.MAX_VALUE)
    val modern = PlusCatalog.modernCategory(g.cat.id)
    val remote = rememberModernSearch(vm, q, query, aliases, g.cat.id == PlusCatalog.SERIES, modern)
    val items = if (q.isBlank() || query != null && query.length < 2) source else combineVodResults(matches, if (modern) remote else null)
    val fr = remember { FocusRequester() }
    val backFr = remember { FocusRequester() }
    val gridState = rememberLazyGridState()
    Column(Modifier.fillMaxSize().background(Bg).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Pill(tr("חזרה", "Back"), modifier = Modifier.focusRequester(backFr)) { vm.grid = null }
            Text(Names.cleanCat(g.cat.name), fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            OutlinedTextField(q, { q = it }, placeholder = { Text(tr("חיפוש בקטגוריה", "Search in category")) }, singleLine = true, modifier = Modifier.width(280.dp))
        }
        if (modern) Text(tr("קטלוג עולמי · חיפוש מקוון · הצפייה לפי זמינות אצל ספקים מורשים", "Worldwide catalog · online search · playback depends on authorized providers"), color = Muted, modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp))
        if (q.isNotBlank() && query != null && query.length < 2) {
            Text(tr("הקלידו לפחות שתי אותיות", "Type at least two letters"), color = Muted, modifier = Modifier.padding(horizontal = 32.dp))
        }
        when {
            g.error != null -> Text(tr("הקטגוריה לא נטענה: {0}", "The category did not load: {0}", g.error), color = Muted, modifier = Modifier.padding(32.dp))
            source == null -> Text(tr("טוען…", "Loading…"), color = Muted, modifier = Modifier.padding(32.dp))
            items == null -> Text(tr("מחפש…", "Searching…"), color = Muted, modifier = Modifier.padding(32.dp))
            items.isEmpty() -> Text(if (query.orEmpty().length < 2) tr("הקטגוריה ריקה", "This category is empty") else tr("לא נמצאו תוצאות", "No results"), color = Muted, modifier = Modifier.padding(32.dp))
            else -> LazyVerticalGrid(
                GridCells.Adaptive(150.dp), state = gridState, contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 8.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                itemsIndexed(items) { i, it -> PosterTile(vm, it, if (i == 0) Modifier.focusRequester(fr) else Modifier) { vm.openDetail(it) } }
            }
        }
    }
    LaunchedEffect(g.cat.id, source == null) {
        if (AppVm.isTv && q.isBlank()) {
            delay(150)
            if (q.isBlank()) runCatching { if (source.isNullOrEmpty()) backFr.requestFocus() else fr.requestFocus() }
        }
    }
}

@Composable
internal fun PosterTile(vm: AppVm, it: VodItem, modifier: Modifier, onClick: () -> Unit) {
    val locale = VodLocale.from(I18n.code, vm.config.place?.cc)
    var match by remember(it, locale) { mutableStateOf<VodMatch?>(null) }
    LaunchedEffect(it, locale) {
        // Lazy rows can compose briefly while scrolling, so only look up cards that stay visible.
        delay(225)
        match = vm.findVod(it, locale)
    }
    val title = match?.title ?: vm.titleOfVod(it)
    FocusCard(onClick, modifier.fillMaxWidth()) {
        Column(Modifier.padding(4.dp)) {
            VodPoster(title, match?.posters(it.image) ?: listOf(it.image), Modifier.fillMaxWidth())
            Text(title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            val rating = it.rating.toDoubleOrNull()?.takeIf { r -> r > 0 }?.let { r -> tr("דירוג {0}", "Rating {0}", "%.1f".format(r)) }
            Text(listOfNotNull((match?.year ?: it.year).ifEmpty { null }, rating).joinToString("   "), color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun VodPoster(title: String, urls: List<String>, modifier: Modifier) {
    val sources = remember(urls) { urls.filter(::isPosterUrl).distinct() }
    var index by remember(sources) { mutableStateOf(0) }
    val active = index
    Box(modifier.aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(gradientFor(title))) {
        val url = sources.getOrNull(active)
        if (url == null) Monogram(title, Modifier.fillMaxSize())
        else AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            onError = { if (index == active) index = active + 1 })
    }
}

@Composable
fun DetailScreen(vm: AppVm, d: DetailState) {
    BackHandler { vm.cancelNativeTelegramPlay(); vm.detail = null }
    val telegramProgress by vm.nativeTelegram.progress.collectAsState()
    val locale = VodLocale.from(I18n.code, vm.config.place?.cc)
    var match by remember(d.item, locale) { mutableStateOf<VodMatch?>(null) }
    var summary by remember(d.item, locale) { mutableStateOf<VodSummary?>(null) }
    val plot = d.plot.ifBlank { d.item.desc }
    LaunchedEffect(d.item, locale, d.title, d.imdb, d.tmdb, d.meta.firstOrNull()) {
        match = vm.findVod(d.item, locale, d)
    }
    LaunchedEffect(d.item, locale, plot) {
        if (plot.isNotBlank()) summary = vm.summarizeVod(d.item, VodMatch(d.title), plot, locale)
    }
    LaunchedEffect(match, plot, d.loading) {
        val found = match
        if (plot.isBlank() && found != null && (!d.loading || found.imdb.isNotBlank())) {
            summary = vm.summarizeVod(d.item, found, "", locale)
        }
    }
    val title = match?.title ?: d.title
    val sourceTitle = match?.original.orEmpty().ifBlank { d.origTitle.ifBlank { d.title } }
    val media = d.copy(title = title, origTitle = sourceTitle, imdb = match?.imdb.orEmpty().ifBlank { d.imdb })
    val posters = match?.posters(d.image) ?: listOf(d.image)
    val uriHandler = LocalUriHandler.current
    var season by remember(d.seasons) { mutableStateOf(d.seasons.keys.firstOrNull()) }
    val fr = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color(0xEB060A12)).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 940.dp).fillMaxWidth().padding(20.dp).background(Surface1, RoundedCornerShape(16.dp)),
            contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                BoxWithConstraints {
                    val wide = maxWidth > 560.dp
                    val poster = @Composable { m: Modifier ->
                        VodPoster(title, posters, m)
                    }
                    val text = @Composable { m: Modifier ->
                        Column(m, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(title, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
                            if (sourceTitle != title) Text(sourceTitle, color = Muted)
                            if (d.meta.isNotEmpty()) Text(d.meta.joinToString("   "), color = Muted)
                            (summary?.text ?: d.plot).takeIf { it.isNotBlank() }?.let { Text(it, color = Soft) }
                            summary?.wikipedia?.takeIf { it.isNotBlank() }?.let { url ->
                                Pill(tr("מקור התקציר: ויקיפדיה", "Synopsis source: Wikipedia")) {
                                    runCatching { uriHandler.openUri(url) }
                                }
                            }
                            if (d.loading) Text(tr("טוען פרטים…", "Loading details…"), color = Muted)
                            if (d.item.src == TG_NATIVE) telegramProgress?.let { pct ->
                                Text(tr("מכין וידאו מ־Telegram: {0}%", "Preparing Telegram video: {0}%", pct), color = Soft)
                                Pill(tr("בטל ניגון", "Cancel playback")) { vm.cancelNativeTelegramPlay() }
                            }
                            d.error?.let { Text(tr("הפרטים לא נטענו: {0}", "Details did not load: {0}", it), color = Muted) }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (d.item.src == "plus" && !d.item.series && !d.loading) {
                                    Pill(tr("ניגון", "Play"), primary = true, modifier = Modifier.focusRequester(fr)) { vm.playPlus(media) }
                                }
                                d.movie?.let { m -> Pill(tr("ניגון", "Play"), primary = true, modifier = Modifier.focusRequester(fr)) {
                                    vm.playVod(m.copy(title = title, query = sourceTitle,
                                        imdb = media.imdb.ifBlank { m.imdb }, year = match?.year.orEmpty().ifBlank { m.year }))
                                } }
                                Pill(tr("סגירה", "Close")) { vm.cancelNativeTelegramPlay(); vm.detail = null }
                            }
                            if (d.webPage.isNotBlank()) {
                                val focus = if (d.seasons.isEmpty() && d.item.series) Modifier.focusRequester(fr) else Modifier
                                Pill(tr("פתיחה באתר השידור", "Open broadcaster website"), modifier = focus) { runCatching { uriHandler.openUri(d.webPage) } }
                            }
                        }
                    }
                    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { poster(Modifier.width(190.dp)); text(Modifier.weight(1f)) }
                    else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { poster(Modifier.width(160.dp)); text(Modifier.fillMaxWidth()) }
                }
            }
            if (PlusCatalog.isModern(d.item)) {
                item {
                    Text(tr("ניגון אוטומטי כשקיים מקור ישיר. אם אין מקור ישיר, מוצג רק שירות חינמי שסומן במפורש כך; ייתכנו מגבלות אזוריות.", "Automatic playback when a direct source exists. Otherwise only explicitly free external services are shown; regional limits may apply."), color = Muted)
                    if (d.watchLoading) Text(tr("מאתר שירותי צפייה…", "Finding viewing services…"), color = Muted)
                    d.watchOptions?.let { options ->
                        Text(d.watchSelection, fontWeight = FontWeight.Bold)
                        if (options.isEmpty()) Text(tr("לא נמצא מקור צפייה חינמי מאומת כרגע.", "No verified free viewing source was found."), color = Muted)
                    }
                    if (d.item.imdb.matches(Regex("tt[0-9]+"))) Pill(tr("מידע על הכותר ב־IMDb", "Title information on IMDb")) {
                        runCatching { uriHandler.openUri("https://www.imdb.com/title/${d.item.imdb}/") }
                    }
                }
                items(d.watchOptions.orEmpty().take(1)) { option ->
                    FocusCard({ runCatching { uriHandler.openUri(option.url) } }, Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(option.name, fontWeight = FontWeight.Bold)
                            if (option.detail.isNotBlank()) Text(option.detail, color = Muted)
                            Text(tr("פתיחה בשירות הצפייה", "Open viewing service"), color = Soft)
                        }
                    }
                }
            }
            if (d.seasons.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(d.seasons.keys.toList()) { s ->
                            val sel = s == season
                            FocusCard({ season = s }, if (s == d.seasons.keys.first()) Modifier.focusRequester(fr) else Modifier, RoundedCornerShape(50)) {
                                Text(if (s.all { it.isDigit() }) tr("עונה {0}", "Season {0}", s) else s, fontWeight = FontWeight.Bold, color = if (sel) Bg else TextC,
                                    modifier = Modifier.background(if (sel) TextC else Surface2).padding(horizontal = 16.dp, vertical = 8.dp))
                            }
                        }
                    }
                }
                if (PlusCatalog.isModern(d.item)) item { Text(tr("בחרו פרק לאיתור אפשרויות הצפייה", "Select an episode to find viewing options"), color = Muted) }
                items(d.seasons[season].orEmpty()) { ep -> EpisodeRow(ep) { vm.playEpisode(media, ep, season.orEmpty()) } }
            }
        }
    }
    LaunchedEffect(d.loading) { if (!d.loading) { delay(150); runCatching { fr.requestFocus() } } }
}

@Composable
private fun EpisodeRow(ep: Episode, onClick: () -> Unit) {
    FocusCard(onClick, Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().background(Bg).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(132.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp)).background(Surface2)) {
                if (ep.image.isNotEmpty()) AsyncImage(ep.image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f)) {
                Text(if (ep.num.isEmpty()) ep.title else tr("פרק {0}: {1}", "Episode {0}: {1}", ep.num, ep.title), fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (ep.duration.isNotEmpty()) Text(ep.duration, color = Muted, fontSize = 13.sp)
            }
        }
    }
}
