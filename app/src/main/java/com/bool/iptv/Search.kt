package com.bool.iptv

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material.icons.filled.Mic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val pad = PaddingValues(horizontal = 32.dp, vertical = 10.dp)

/** חיפוש אחד על פני הערוצים, הסרטים והסדרות. */
@Composable
fun SearchScreen(vm: AppVm) {
    BackHandler { vm.searchOpen = false }
    var q by rememberSaveable { mutableStateOf("") }
    // חיפוש קולי: מזהה הדיבור של המכשיר (Google), בעברית
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { q = it }
    }
    fun listen() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, I18n.locale.toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_PROMPT, tr("מה לחפש?", "What should I look for?"))
        try {
            voice.launch(i)
        } catch (_: ActivityNotFoundException) {
            vm.message = tr("אין במכשיר שירות זיהוי דיבור", "No speech recognition on this device")
        } catch (_: SecurityException) {
            vm.message = tr("הגישה לחיפוש קולי חסומה. אפשר להקליד בחיפוש.", "Voice search is blocked. You can type your search.")
        }
    }
    LaunchedEffect(Unit) { if (vm.voiceOnOpen) { vm.voiceOnOpen = false; delay(200); listen() } }
    val fr = remember { FocusRequester() }
    val channelLibrary = vm.allChannels
    val movieLibrary = vm.allVod
    val seriesLibrary = vm.allSeries
    val hiddenCategories = vm.hidden
    val hiddenChannels = vm.hiddenChannels
    val favorites = vm.favorites
    val channelAliases = vm.ident.map.toMap()
    val locale = VodLocale.from(I18n.code, vm.config.place?.cc)
    val query = rememberSearchKey(q)
    var channelHits by remember(query) { mutableStateOf<List<Channel>?>(null) }
    val aliases = rememberVodAliases(vm, q, query, locale, movieLibrary != null || seriesLibrary != null)
    val movieHits = rememberVodSearch(vm, movieLibrary, query, locale, aliases)
    val seriesHits = rememberVodSearch(vm, seriesLibrary, query, locale, aliases)
    val onlineMovies = rememberModernSearch(vm, q, query, aliases, false, "VOD:${PlusCatalog.MOVIES}" !in hiddenCategories)
    val onlineSeries = rememberModernSearch(vm, q, query, aliases, true, "SERIES:${PlusCatalog.SERIES}" !in hiddenCategories)
    LaunchedEffect(query, channelLibrary, hiddenCategories, hiddenChannels, favorites, channelAliases) {
        channelHits = null
        if (query.isNullOrEmpty() || query.length < 2) return@LaunchedEffect
        channelHits = withContext(Dispatchers.Default) {
            val favoriteIds = favorites.toHashSet()
            searchMatches(channelLibrary) { channel ->
                channel.id !in hiddenChannels &&
                    (channel.id in favoriteIds || channel.categoryIds.isEmpty() ||
                        channel.categoryIds.any { "LIVE:$it" !in hiddenCategories }) &&
                    (Names.key(channel.name).contains(query) ||
                        channelAliases[channel.name]?.title?.let { Names.key(it).contains(query) } == true)
            }
        }
    }
    Column(Modifier.fillMaxSize().background(Bg).safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Pill(tr("חזרה", "Back")) { vm.searchOpen = false }
            OutlinedTextField(
                q, { q = it }, singleLine = true, placeholder = { Text(tr("חיפוש ערוצים, סרטים וסדרות", "Search channels, movies and series")) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.weight(1f).focusRequester(fr),
            )
            MicButton { listen() }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (query == null) {
                SearchingText()
            } else if (query.length < 2) {
                Text(tr("הקלידו לפחות שתי אותיות", "Type at least two letters"), color = Muted, modifier = Modifier.padding(pad))
            } else {
                val channels = channelHits
                SectionTitle(tr("ערוצים", "Channels"), channels?.size?.toString().orEmpty())
                when {
                    channels == null -> SearchingText()
                    channels.isEmpty() -> Text(tr("אין ערוצים תואמים", "No matching channels"), color = Muted, modifier = Modifier.padding(pad))
                    else -> LazyRow(contentPadding = pad, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(channels) { ch -> ChannelTile(vm, ch, ch.id == vm.current?.id, Modifier) { vm.playFromSearch(ch) } }
                    }
                }
                VodResults(vm, tr("סרטים", "Movies"), movieLibrary ?: onlineMovies, combineVodResults(movieHits, onlineMovies))
                VodResults(vm, tr("סדרות", "Series"), seriesLibrary ?: onlineSeries, combineVodResults(seriesHits, onlineSeries))
            }
            Spacer(Modifier.height(32.dp))
        }
    }
    LaunchedEffect(Unit) { delay(150); runCatching { fr.requestFocus() } }
}

internal fun combineVodResults(local: List<VodItem>?, remote: List<VodItem>?): List<VodItem>? {
    if (local == null && remote == null) return null
    return (local.orEmpty() + remote.orEmpty()).distinctBy { it.id }
}

@Composable
internal fun rememberModernSearch(vm: AppVm, input: String, query: String?, aliases: List<VodSearchAlias>?, series: Boolean, enabled: Boolean): List<VodItem>? {
    var hits by remember(input, series, enabled) { mutableStateOf<List<VodItem>?>(if (enabled) null else emptyList()) }
    LaunchedEffect(input, query, aliases, series, enabled) {
        if (!enabled || query == null || query.length < 2) return@LaunchedEffect
        // Localized alias lookup may finish later; keep the initial result until the enriched search returns.
        hits = vm.searchModernVod(input, series, aliases.orEmpty())
    }
    return hits
}

@Composable
internal fun rememberSearchKey(input: String): String? {
    var key by remember(input) { mutableStateOf<String?>(if (input.isBlank()) "" else null) }
    LaunchedEffect(input) {
        if (input.isNotBlank()) {
            delay(300)
            key = withContext(Dispatchers.Default) { Names.key(input) }
        }
    }
    return key
}

@Composable
internal fun rememberVodAliases(
    vm: AppVm, input: String, query: String?, locale: VodLocale, enabled: Boolean,
): List<VodSearchAlias>? {
    var aliases by remember(input, locale, enabled) { mutableStateOf<List<VodSearchAlias>?>(null) }
    LaunchedEffect(input, query, locale, enabled) {
        if (enabled && query != null && query.length >= 2) aliases = vm.searchVodAliases(input, locale)
    }
    return aliases
}

@Composable
internal fun rememberVodSearch(
    vm: AppVm, library: List<VodItem>?, query: String?, locale: VodLocale,
    online: List<VodSearchAlias>?, limit: Int = 80,
): List<VodItem>? {
    var hits by remember(query, library, locale) { mutableStateOf<List<VodItem>?>(null) }
    LaunchedEffect(query, library, locale, online) {
        if (library == null || query == null || query.length < 2) return@LaunchedEffect
        val cached = vm.cachedVodTitles(locale)
        val found = withContext(Dispatchers.Default) {
            searchVodTitles(library, query, cached, online.orEmpty(), limit)
        }
        if (found.isNotEmpty() || online != null) hits = found
    }
    return hits
}

internal suspend fun searchVodTitles(
    library: List<VodItem>, query: String, cached: Map<String, List<String>>,
    aliases: List<VodSearchAlias>, limit: Int = 80,
): List<VodItem> {
    val originals = aliases.groupBy { it.series to it.originalKey }
    return searchMatches(library, limit) { item ->
        val raw = Names.key(item.name)
        if (raw.contains(query) || (cached.isNotEmpty() && cached[item.lookupKey()]?.any { it.contains(query) } == true)) {
            true
        } else if (aliases.none { it.series == item.series && raw.contains(it.originalKey) }) {
            false
        } else {
            val key = Names.key(vodTitle(item.name))
            originals[item.series to key]?.any {
                val year = vodYear(item.year, item.name)
                it.year.isEmpty() || year.isEmpty() || it.year == year
            } == true
        }
    }
}

internal suspend fun <T> searchMatches(library: List<T>, limit: Int = 80, matches: (T) -> Boolean): List<T> {
    val context = currentCoroutineContext()
    val hits = ArrayList<T>(80)
    for (item in library) {
        context.ensureActive()
        if (matches(item)) {
            hits.add(item)
            if (hits.size == limit) break
        }
    }
    return hits
}

@Composable
private fun SearchingText() {
    Text(tr("מחפש…", "Searching…"), color = Muted, modifier = Modifier.padding(pad))
}

@Composable
private fun VodResults(vm: AppVm, title: String, lib: List<VodItem>?, hits: List<VodItem>?) {
    SectionTitle(title, hits?.size?.toString().orEmpty())
    when {
        lib == null -> Text(vm.libStatus.ifEmpty { tr("טוען…", "Loading…") }, color = Muted, modifier = Modifier.padding(pad))
        hits == null -> SearchingText()
        hits.isEmpty() -> Text(vm.libStatus.ifEmpty { tr("אין תוצאות", "No results") }, color = Muted, modifier = Modifier.padding(pad))
        else -> LazyRow(contentPadding = pad, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(hits) { it -> PosterTile(vm, it, Modifier.width(150.dp)) { vm.openDetail(it) } }
        }
    }
}

@Composable
fun MicButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusCard(onClick, modifier.size(48.dp), androidx.compose.foundation.shape.CircleShape) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Surface2), contentAlignment = Alignment.Center) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Mic, contentDescription = tr("חיפוש קולי", "Voice search"),
                tint = TextC, modifier = Modifier.size(26.dp))
        }
    }
}
