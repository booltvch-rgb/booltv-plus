package com.bool.iptv

import android.app.Application
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A small menu over the screen (long press / Menu key). */
data class OptionsState(val title: String, val items: List<Pair<String, () -> Unit>>)

/** The guide of one channel: past programs (catch-up) and upcoming ones (recording). */
data class GuideState(val ch: Channel, val progs: List<Prog>? = null, val error: String? = null)

@OptIn(UnstableApi::class)
class AppVm(app: Application) : AndroidViewModel(app) {
    companion object {
        /** false after a crash, by the viewer's choice: the small window does not start playing by itself. */
        var autoplay = true
        var isTv = false
        /** In tests: no network work in the background. */
        var testMode = false
        const val FAV_ID = "fav"
    }

    private val ctx get() = getApplication<Application>()
    private val prefs = Prefs(app)
    private val plusCatalog = PlusCatalog(File(app.filesDir, "plus-catalog"))
    internal val kidsCatalog = KidsCatalog(app)
    var kidsCatalogStatus by mutableStateOf(""); private set
    var kidsRevision by mutableIntStateOf(0); private set
    internal val nativeTelegram = TelegramNative(app)
    private var nativePlayJob: Job? = null
    private val telegramStore = TelegramConnectionStore(app)
    private val telegramLibrary = TelegramLibrary()
    internal var telegramConnection by mutableStateOf(if (testMode) null else telegramStore.load()); private set
    var telegramStatus by mutableStateOf(""); private set
    internal fun saveTelegram(endpoint: String, token: String): Boolean {
        val next = if (endpoint.isBlank() && token.isBlank()) null else {
            val clean = endpoint.trim().trimEnd('/')
            val secret = token.trim().ifBlank { telegramConnection?.token.orEmpty().takeIf { telegramConnection?.endpoint == clean }.orEmpty() }
            if (!TelegramConnection.validEndpoint(clean) || !TelegramConnection.validToken(secret)) return false
            TelegramConnection(clean, secret)
        }
        if (next == telegramConnection) return true
        if (!telegramStore.save(next)) return false
        telegramLibrary.clear(); telegramConnection = next; telegramStatus = ""
        // Don't keep a previous account's videos in search or on screen.
        plVod.remove(TelegramLibrary.MOVIES); plVod.remove(TelegramLibrary.SERIES)
        allVod = null; allSeries = null
        if (detail?.item?.src == "telegram") detail = null
        if (grid?.cat?.id?.let { TelegramLibrary.category(it) } == true) grid = null
        if (vodMeta?.src == "telegram") exitFull()
        return true
    }
    private var kidsRefreshJob: Job? = null
    private var streamWatchdog: Job? = null
    private var plusResolveJob: Job? = null
    var config by mutableStateOf(prefs.load()); private set
    var autoLocation by mutableStateOf(prefs.autoLocation); private set
    private var networkPlace by mutableStateOf(prefs.networkPlace)
    val effectivePlace: Place? get() = if (autoLocation) networkPlace ?: config.place else config.place
    private var locationJob: Job? = null
    private var weatherJob: Job? = null
    private var lastLocationAttempt = -1L
    private var lastLocationNetwork: android.net.Network? = null
    var detectingLocation by mutableStateOf(false); private set
    private fun refreshNetworkLocation(force: Boolean = false) {
        if (testMode || !autoLocation || locationJob?.isActive == true) return
        val now = android.os.SystemClock.elapsedRealtime()
        val network = runCatching { (ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).activeNetwork }.getOrNull()
        if (!force && lastLocationAttempt >= 0 && now-lastLocationAttempt < 30*60_000L && network == lastLocationNetwork) return
        lastLocationAttempt = now; lastLocationNetwork = network
        detectingLocation = true
        val lang = config.appLang
        locationJob = viewModelScope.launch {
            try {
                val detected = withContext(Dispatchers.IO) { runCatching { Geo.detect(lang) } }
                if (!autoLocation) return@launch
                detected.onSuccess { adoptNetworkPlace(it) }
                    .onFailure { if (effectivePlace == null) weatherError = tr("זיהוי המיקום לא הצליח; ניתן לבחור עיר בהגדרות", "Location detection failed; choose a city in settings") }
            } finally { detectingLocation = false }
        }
    }
    private fun adoptNetworkPlace(p: Place) {
        val previous = effectivePlace
        networkPlace = p
        prefs.networkPlace = p
        applyLocale()
        if (previous != p) { weather = null; refreshNews() }
        refreshWeather()
        if (previous?.cc != p.cc) updateLocationSources(p)
    }
    fun useNetworkLocation(detected: Place? = null) {
        autoLocation = true; prefs.autoLocation = true
        locationJob?.cancel(); locationJob = null
        placeOpen = false
        if (detected != null) adoptNetworkPlace(detected)
        else {
            applyLocale()
            weather = null
            refreshNetworkLocation(force = true)
            refreshWeather()
        }
    }
    private var xt: Xtream? = null

    private val directory = Directory(app.filesDir)
    val ident = Identifier(JsonStore(File(app.filesDir, "identify2.json")), directory) { config }
    val catArt = CatArt(JsonStore(File(app.filesDir, "catart.json"))) { config }
    private val xmltv = Xmltv()
    @Volatile private var epgCategoryCountries = emptyMap<String, String>()
    private fun epgCountry(ch: Channel) = ch.categoryIds.mapNotNull { epgCategoryCountries[it] }.distinct().singleOrNull()
    val epg = EpgRepo({ xt }, xmltv, country = ::epgCountry, virtualGuide = { id, t, full -> kidsCatalog.programs(id,t,full) }) { ch -> ident.map[ch.name]?.title }
    private val subs = Subs({ config }, File(app.cacheDir, "subs").apply { mkdirs() })
    val tileImages = TileImages(JsonStore(File(app.filesDir, "tileimg.json")), catArt)
    val logoFinder = LogoFinder(JsonStore(File(app.filesDir, "wikilogos.json")))
    /** Setup from a phone (a small server on the home network, only while the settings screen is open). */
    val remoteSetup = RemoteSetup({ config }) { c ->
        viewModelScope.launch(Dispatchers.Main) { message = tr("הפרטים התקבלו מהטלפון", "Received from the phone"); saveSettings(c) }
    }
    private val subsDir = File(app.cacheDir, "subs")
    private var aiJob: Job? = null

    var account by mutableStateOf<AccountInfo?>(null); private set
    var subscriptionNotice by mutableStateOf<SubscriptionNotice?>(null); private set
    private var bootJob: Job? = null
    private var subscriptionCheck: Job? = null
    private var lastSubscriptionCheck: Long? = null
    private var activeAlternate: Playlist? = null
    var radioOnly by mutableStateOf(false); private set
    var weather by mutableStateOf<Weather?>(null); private set
    var weatherError by mutableStateOf<String?>(null); private set
    var flashes by mutableStateOf(listOf<Flash>()); private set

    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var officialVodPage by mutableStateOf<String?>(null); private set
    fun openOfficialVod(page: String) {
        if (!PlusCatalog.broadcasterPage(page)) return
        if (vodMode) exitFull()
        full = false
        streamWatchdog?.cancel(); streamWatchdog = null
        zapJob?.cancel()
        stopVlc(); player.stop()
        officialVodPage = page
    }
    fun closeOfficialVod() {
        officialVodPage = null
        if (autoplay) current?.takeUnless { it.kids }?.let(::commitLiveChannel)
    }

    // ------------------------------------------------------------ categories
    /** All live categories from the provider and the playlists (including hidden ones). */
    private var allLive = listOf<Category>()
    private var allVodCats = listOf<Category>()
    private var allSeriesCats = listOf<Category>()
    /** What is shown: favorites first, hidden categories removed. */
    var liveCats by mutableStateOf(listOf<Category>()); private set
    var vodCats by mutableStateOf(listOf<Category>()); private set
    var seriesCats by mutableStateOf(listOf<Category>()); private set
    val byCat = HashMap<String, MutableList<Channel>>()
    var allChannels by mutableStateOf(listOf<Channel>()); private set
    private val plVod = HashMap<String, List<VodItem>>()
    var favorites by mutableStateOf(prefs.favorites); private set
    var hidden by mutableStateOf(prefs.hidden); private set
    var hiddenChannels by mutableStateOf(prefs.hiddenChannels); private set
    var groupChannels by mutableStateOf(prefs.groupChannels); private set
    var manageChannelsOpen by mutableStateOf(false)
    var sourcePicker by mutableStateOf<List<Channel>?>(null)
    val favCat get() = Category(FAV_ID, tr("מועדפים", "Favorites"))

    // radio (Radio Browser): stations row and categories row, under the TV rows
    var radioCats by mutableStateOf(listOf<Category>()); private set
    var radioCat by mutableStateOf<Category?>(null); private set
    var radioList by mutableStateOf(listOf<Channel>()); private set
    var radioLoading by mutableStateOf<String?>(null); private set

    // search
    var searchOpen by mutableStateOf(false)
    var voiceOnOpen = false
    var allVod by mutableStateOf<List<VodItem>?>(null); private set
    var allSeries by mutableStateOf<List<VodItem>?>(null); private set
    var libStatus by mutableStateOf("")
    private var libLoading = false

    // screens
    var current by mutableStateOf<Channel?>(null); private set
    var openingLiveCategoryId by mutableStateOf<String?>(null); private set
    var playCat by mutableStateOf<Category?>(null); private set
    var rowCat by mutableStateOf<Category?>(null)
    var grid by mutableStateOf<GridState?>(null)
    var detail by mutableStateOf<DetailState?>(null)
    var showSettings by mutableStateOf(false)
    var options by mutableStateOf<OptionsState?>(null)
    var guide by mutableStateOf<GuideState?>(null)
    var recordingsOpen by mutableStateOf(false)
    /** Recording with a start and end time chosen by the user. */
    var recordDialog by mutableStateOf<Channel?>(null)
    var manageCatsOpen by mutableStateOf(false)
    var placeOpen by mutableStateOf(false)
    var langOpen by mutableStateOf(false)
    var clock by mutableStateOf(System.currentTimeMillis()); private set
    var focusStripOnce by mutableStateOf(false)

    private var fullState by mutableStateOf(false)
    /** Full screen. In the small window on a TV the video is capped at 720p, to spare the TV's decoder. */
    var full: Boolean
        get() = fullState
        set(v) { fullState = v; applyVideoCap() }

    private fun applyVideoCap() {
        if (!isTv) return
        val b = player.trackSelectionParameters.buildUpon()
        if (fullState || vodMode) b.clearVideoSizeConstraints() else b.setMaxVideoSize(1280, 720)
        player.trackSelectionParameters = b.build()
    }
    var vodMode by mutableStateOf(false); private set
    var vodMeta by mutableStateOf<VodMeta?>(null); private set
    var stageError by mutableStateOf<String?>(null)

    // player and subtitles state (VOD)
    var isPlaying by mutableStateOf(false); private set
    var buffering by mutableStateOf(false); private set
    var tracks by mutableStateOf(Tracks.EMPTY); private set
    var subStatus by mutableStateOf(""); private set
    var subBusy by mutableStateOf(false); private set
    var aiBusy by mutableStateOf(false); private set
    var onlineSubs by mutableStateOf(listOf<Subs.Sub>()); private set
    var activeSub by mutableStateOf("auto"); private set
    private val loadedSubs = LinkedHashMap<String, Pair<Subs.Sub, File>>()
    private var pendingSub: String? = null

    private val vodCache = HashMap<String, List<VodItem>>()
    private var allowed = listOf("m3u8", "ts")
    private var liveHls = true
    private var fallbackUsed = false

    val player: ExoPlayer
    private val http = DefaultHttpDataSource.Factory()
        .setUserAgent(Net.PLAYER_UA).setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(15_000).setReadTimeoutMs(30_000)
    private var urlIdx = 0
    private var liveUrls = emptyList<String>()
    private val health = app.getSharedPreferences("plus_source_health", android.content.Context.MODE_PRIVATE)
    private var groupBackups = java.util.ArrayDeque<Channel>()
    private fun sourceKey(url: String) = java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun sourceScore(url: String) = if (url.isBlank()) 0 else health.getInt(sourceKey(url), 0)
    private fun activePublicUrl(): String? = if (vodMode) {
        vodMeta?.takeIf { it.id.startsWith("plusvod:") && !isPrivateTelegram(it.src) }?.let { variants(it).getOrNull(vodVariant)?.first }
    } else current?.takeIf { it.direct }?.let { liveUrls.getOrNull(urlIdx) }
    private fun recordSource(working: Boolean) {
        if (testMode || zapJob?.isActive == true) return
        val url = activePublicUrl() ?: return
        if (player.currentMediaItem?.localConfiguration?.uri?.toString() != url) return
        val key = sourceKey(url)
        // Last outcome rather than a growing counter. A recovered source is immediately promoted.
        health.edit().putInt(key, if (working) 1 else -1).apply()
    }
    private fun orderUrls(urls: List<String>) = if (testMode) urls else PlaybackPriority.order(urls.distinct(), ::sourceScore, { it })
    fun playGroup(group: List<Channel>) {
        if (group.isEmpty()) return
        if (group.any { it.id == current?.id } && !vodMode) { full = true; return }
        val sorted = PlaybackPriority.order(group, { ch -> ch.urls.maxOfOrNull(::sourceScore) ?: 0 }, { it.name })
        playLive(sorted.first(), rowCat)
        groupBackups.addAll(sorted.drop(1))
    }
    private fun advanceGroup(): Boolean {
        val next = groupBackups.pollFirst() ?: return false
        current = next; stageError = null; commitLiveChannel(next); return true
    }

    private val emailSync = EmailSync(app)
    var accountEmail by mutableStateOf<String?>(null); private set
    var accountBusy by mutableStateOf(false); private set
    var syncStatus by mutableStateOf(""); private set
    val accountConfigured get() = EmailSync.configured

    /** Set by the activity: opens the system screen that allows exact alarms (recordings). */
    var exactAlarmUi: (() -> Unit)? = null

    // ------------------------------------------------------------ backup player (VLC)
    private val vlcLazy = lazy {
        VlcEngine(app).also {
            it.listener = object : VlcEngine.Listener {
                override fun onVlcPlaying(playing: Boolean) { if (vlcActive) { isPlaying = playing; if (playing) stageError = null } }
                override fun onVlcBuffering(b: Boolean) { if (vlcActive) buffering = b }
                override fun onVlcError() {
                    if (!vlcActive) return
                    stopVlc()
                    if (vodMeta?.src == TG_NATIVE) nativeTelegram.cancelDownload()
                    if (!vodMode && advanceGroup()) return
                    isPlaying = false; buffering = false
                    stageError = if (vodMode) tr("הקובץ לא מתנגן במכשיר הזה, גם לא בנגן החלופי (VLC).", "This file does not play on this device, not even in the backup player (VLC).")
                        else tr("הערוץ לא משדר כרגע (נוסה גם נגן VLC). נסו ערוץ אחר.", "This channel is not broadcasting right now (VLC was tried too). Try another channel.")
                    current?.let(::checkSubscriptionAfterPlaybackFailure)
                }
                override fun onVlcEnded() {
                    if (vlcActive) { isPlaying = false; if (vodMeta?.src == TG_NATIVE) exitFull() }
                }
            }
        }
    }
    val vlc: VlcEngine get() = vlcLazy.value
    /** When true, the picture comes from VLC and not from ExoPlayer. */
    var vlcActive by mutableStateOf(false); private set
    private var vlcTried = false

    private fun stopVlc() {
        if (!vlcActive) return
        vlcActive = false
        vlc.stop()
    }

    /** Switch to the backup player, once per channel or file. */
    private fun tryVlc(url: String, headers: Map<String, String>, sub: File? = null, pos: Long = 0): Boolean {
        if (vlcTried || testMode || url.isBlank() || headers.keys.any { it.equals("Authorization", true) }) return false
        vlcTried = true
        player.stop()
        vlcActive = true
        stageError = null
        buffering = true
        message = tr("מנגן בנגן החלופי (VLC)…", "Playing in the backup player (VLC)…")
        return vlc.play(url, headers, sub, pos, live = !vodMode)
    }

    private fun tryVlcLive(ch: Channel): Boolean {
        if (ch.kids) return false
        if (ch.direct) { val url = liveUrls.getOrNull(urlIdx) ?: return false; return tryVlc(url, ch.headersFor(url)) }
        val x = xt ?: return false
        return tryVlc(x.streamUrl("live", ch.id, "ts"), emptyMap())
    }

    fun vlcTime() = if (vlcActive) vlc.time else 0L
    fun vlcLength() = if (vlcActive) vlc.length else 0L

    init {
        I18n.init(app)
        // Persist the migrated preference before a synced settings record can change it.
        if (!testMode) prefs.autoLocation = autoLocation
        applyLocale()
        player = ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(app, http)))
            .setRenderersFactory(DefaultRenderersFactory(app).setEnableDecoderFallback(true))
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = onPlaybackError(error)
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) {
                    stageError = null
                    recordSource(true)
                    serversTried.clear()
                    pendingServer?.let { pendingServer = null; promote(it) }
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED && !vlcActive && vodMeta?.src == TG_NATIVE) {
                    // Post to avoid changing Media3 state recursively within its callback.
                    val ended = vodMeta
                    viewModelScope.launch { if (vodMeta === ended && player.playbackState == Player.STATE_ENDED) exitFull() }
                }
                if (buffering) armStreamWatchdog() else { streamWatchdog?.cancel(); streamWatchdog = null }
            }
            override fun onTracksChanged(t: Tracks) {
                tracks = t
                pendingSub?.let { id ->
                    val label = loadedSubs[id]?.first?.let { subLabel(it) }
                    if (selectText { f -> isOurs(f, id) } || (label != null && selectText { f -> f.label == label })) pendingSub = null
                }
            }
        })
        if (!testMode) {
            nativeTelegram.restore()
            viewModelScope.launch { nativeTelegram.catalog.collect { applyNativeTelegramCatalog(it) } }
            viewModelScope.launch(Dispatchers.IO) { directory.load() }
            viewModelScope.launch(Dispatchers.IO) { runCatching { TvLogos.load(app) } }
            viewModelScope.launch { while (true) { refreshNetworkLocation(); refreshWeather(); delay(30 * 60_000) } }
            viewModelScope.launch { while (true) { refreshNews(); delay(5 * 60_000) } }
            kidsRefreshJob = viewModelScope.launch {
                while (isActive) {
                    delay(6 * 3600_000L)
                    if (loading) continue
                    val k = withContext(Dispatchers.IO) { kidsCatalog.refresh() }
                    kidsCatalogStatus = kidsCatalog.status
                    for (id in KidsCatalog.categoryIds) byCat[id] = k.live[id].orEmpty().toMutableList()
                    allLive = allLive.filterNot { it.id in KidsCatalog.categoryIds } + k.liveCats
                    allChannels = allChannels.filterNot { it.kids } + k.live.values.flatten()
                    kidsRevision++
                    rebuildVisible()
                }
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(15_000)
                clock = System.currentTimeMillis()
                remindSubscription()
                current?.let { epg.want(viewModelScope, it) }
            }
        }
        if (!testMode) boot()
    }

    /** Tests only: a full app state with channels, without network. */
    @androidx.annotation.VisibleForTesting
    fun seedForTest(cats: List<Category>, channels: Map<String, List<Channel>>, radioStations: List<Channel> = emptyList()) {
        config = Config(server = "http://127.0.0.1:9", username = "u", password = "p", lang = "he",
            place = Place("Tel Aviv", "", "Israel", "IL", 32.08, 34.78, "Asia/Jerusalem"))
        applyLocale()
        xt = Xtream(config)
        showSettings = false; loading = false; error = null
        byCat.clear()
        channels.forEach { (k, v) -> byCat[k] = v.toMutableList() }
        allLive = cats
        openingLiveCategoryId = cats.firstOrNull()?.id
        allChannels = channels.values.flatten().distinctBy { it.id }
        allVodCats = listOf(Category("v1", "Action movies"), Category("v2", "Comedy"))
        allSeriesCats = listOf(Category("s1", "Drama series"))
        rebuildVisible()
        radioList = radioStations
        radioCat = radioCats.firstOrNull()
        rowCat = cats.first()
        playLive(byCat[cats.first().id]!!.first(), cats.first())
    }

    // ------------------------------------------------------------ language and location
    private fun applyLocale() {
        I18n.set(config.appLang)
        appZone = effectivePlace?.tz?.let { Geo.zone(it) } ?: java.util.TimeZone.getDefault()
        val l = WorldRadio.categories(config.appLang, effectivePlace?.cc)
        WorldRadio.setCategories(l)
        radioCats = l.map { it.cat }
    }

    val needsPlace get() = effectivePlace == null

    fun setLanguage(code: String) {
        saveConfigOnly(config.copy(lang = code))
        applyLocale()
        refreshNews()
        refreshWeather()
        if (radioCat?.id?.startsWith(WorldRadio.PREFIX + "c:") == true || radioCat == null) radioCats.firstOrNull()?.let { openRadioCategory(it) }
        langOpen = false
    }

    fun setPlace(p: Place) {
        autoLocation = false; prefs.autoLocation = false
        locationJob?.cancel(); locationJob = null; detectingLocation = false
        saveConfigOnly(config.copy(place = p))
        applyLocale()
        refreshWeather()
        refreshNews()
        placeOpen = false
        updateLocationSources(p)
    }

    private fun updateLocationSources(p: Place) {
        if (!testMode) viewModelScope.launch {
            val added = withContext(Dispatchers.IO) { runCatching { xmltv.add(Xmltv.countryGuides(p.cc)) }.getOrDefault(false) }
            if (added) { epgVersion++; epg.retryEmpty(viewModelScope) }
        }
        radioCats.firstOrNull()?.let { openRadioCategory(it) }
    }

    private fun saveConfigOnly(c: Config) {
        prefs.save(c)
        config = c
        pushSyncLater()
    }

    // ------------------------------------------------------------ loading
    private class Boot(
        val user: JSONObject?, val lc: List<Category>, val vc: List<Category>, val sc: List<Category>,
        val grouped: Map<String, MutableList<Channel>>, val all: List<Channel>,
        val pl: List<M3u.Result>, val plErrors: List<String>, val x: Xtream?,
        val expired: AccountInfo? = null, val alternate: Playlist? = null,
    )

    fun boot() = loadSources()

    private fun loadSources(expired: AccountInfo? = null) {
        bootJob?.cancel()
        subscriptionCheck?.cancel()
        lastSubscriptionCheck = null
        if (expired == null) {
            subscriptionNotice = null
            account = null
        }
        val cfg = config
        val tg = telegramConnection
        val previousAlternate = activeAlternate
        loading = true
        error = null
        bootJob = viewModelScope.launch {
            try {
                val kidsPublic = async(Dispatchers.IO) { if (testMode) null else kidsCatalog.refresh() }
                val livePublic = async(Dispatchers.IO) { if (testMode) M3u.Result(emptyList(), emptyMap(), emptyList(), emptyMap(), null) else plusCatalog.loadLive() }
                val vodPublic = async(Dispatchers.IO) { if (testMode) M3u.Result(emptyList(), emptyMap(), emptyList(), emptyMap(), null) else plusCatalog.loadVod() }
                val telegramPublic = async(Dispatchers.IO) {
                    if (testMode || tg == null) null else runCatching { telegramLibrary.load(tg) }
                }
                val provider = try { withContext(Dispatchers.IO) {
                    if (expired != null) return@withContext loadAlternate(cfg, previousAlternate)
                    var x: Xtream? = if (cfg.hasMain) Xtream(cfg) else null
                    var user: JSONObject? = null
                    var lc = emptyList<Category>(); var ls = emptyList<Channel>(); var vc = emptyList<Category>(); var sc = emptyList<Category>()
                    if (x != null) {
                        // the main server does not answer: try the backup addresses
                        val acct = try { x.account() } catch (e: Exception) {
                            val alt = cfg.backupServers.firstNotNullOfOrNull { b ->
                                runCatching { Xtream(cfg.copy(server = b)).let { xb -> xb to xb.account() } }.getOrNull()
                                    ?.takeIf { (_, a) -> a.optJSONObject("user_info")?.str("auth") == "1" }?.let { b to it }
                            }
                            if (alt == null) { if (cfg.playlists.none { it.valid }) throw e; null }
                            else {
                                val (b, pair) = alt
                                x = pair.first
                                withContext(Dispatchers.Main) { promote(b) }
                                pair.second
                            }
                        }
                        user = acct?.optJSONObject("user_info")
                        val info = user?.let(AccountInfo::from)
                        val pastExpiration = info?.isExpired(System.currentTimeMillis() / 1000) == true
                        val denied = user != null && user.str("auth") != "1"
                        if (pastExpiration && (denied || info?.reportedExpired == true)) {
                            return@withContext expiredSources(user, checkNotNull(info))
                        }
                        if (denied) throw IOException(tr("הספק לא אישר את שם המשתמש והסיסמה.", "The provider did not accept the user name and password."))
                        val xx = x
                        if (acct != null && xx != null) {
                            try {
                                lc = xx.categories("get_live_categories"); ls = xx.liveStreams()
                            } catch (e: IOException) {
                                if (!pastExpiration) throw e
                            }
                            if (pastExpiration && ls.isEmpty()) return@withContext expiredSources(user, checkNotNull(info))
                            vc = runCatching { xx.categories("get_vod_categories") }.getOrDefault(emptyList())
                            sc = runCatching { xx.categories("get_series_categories") }.getOrDefault(emptyList())
                        } else x = null
                    }
                    val plJobs = cfg.playlists.mapIndexed { i, p -> async { if (!p.valid) null else runCatching { M3u.load(i, p) } } }
                    val pls = plJobs.awaitAll()
                    // sorting and grouping tens of thousands of channels happens here, not on the screen thread
                    val g = HashMap<String, MutableList<Channel>>()
                    for (ch in ls) for (c in ch.categoryIds) g.getOrPut(c) { mutableListOf() }.add(ch)
                    g.values.forEach { l -> l.sortBy { it.num } }
                    val ok = pls.mapNotNull { it?.getOrNull() }
                    ok.forEach { r -> r.live.forEach { (k, v) -> g[k] = v } }
                    val errs = pls.mapIndexedNotNull { i, r -> r?.exceptionOrNull()?.let { "${cfg.playlists[i].name.ifBlank { "#${i + 1}" }}: ${it.message}" } }
                    Boot(user, lc + ok.flatMap { it.liveCats }, vc + ok.flatMap { it.vodCats }, sc, g,
                        (ls + ok.flatMap { it.live.values.flatten() }).distinctBy { it.id }, ok, errs, x)
                } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    Boot(null, emptyList(), emptyList(), emptyList(), emptyMap(), emptyList(), emptyList(), listOf(e.message.orEmpty()), null)
                }
                val public = livePublic.await()
                val kids = kidsPublic.await()
                kidsCatalogStatus = kidsCatalog.status
                kidsRevision++
                val d = Boot(provider.user, public.liveCats + kids?.liveCats.orEmpty() + provider.lc, provider.vc, provider.sc,
                    provider.grouped + public.live + kids?.live.orEmpty(), (public.live.values.flatten() + kids?.live.orEmpty().values.flatten() + provider.all).distinctBy { it.id },
                    provider.pl + public, provider.plErrors, provider.x, provider.expired, provider.alternate)
                xt = d.x
                val ui = d.user
                allowed = ui?.optJSONArray("allowed_output_formats")?.let { a -> (0 until a.length()).map { a.optString(it) } }
                    ?.filter { it.isNotEmpty() }?.ifEmpty { null } ?: listOf("m3u8", "ts")
                activeAlternate = d.alternate
                account = ui?.let(AccountInfo::from) ?: expired
                radioOnly = d.lc.isEmpty() && (d.expired != null || expired != null) && d.alternate == null
                if (d.expired != null && expired == null) showExpiredSubscription()
                else if (expired != null && d.alternate != null) {
                    message = tr("עברת לחשבון IPTV נוסף", "Switched to a backup IPTV account")
                }
                byCat.clear()
                byCat.putAll(d.grouped)
                allLive = d.lc.filter { byCat.containsKey(it.id) }
                epgCategoryCountries = allLive.mapNotNull { category ->
                    (if (category.id == PlusCatalog.ISRAEL) "IL" else if (category.id.startsWith("plus:world:country:")) category.id.substringAfterLast(':') else CatArt.guess(CatKind.LIVE, category.name).country)?.let { category.id to it }
                }.toMap()
                allChannels = d.all
                plVod.clear(); d.pl.forEach { r -> r.vod.forEach { (k, v) -> plVod[k] = v } }
                allVodCats = d.vc
                allSeriesCats = d.sc
                allVod = null; allSeries = null
                applyNativeTelegramCatalog(nativeTelegram.catalog.value)
                rebuildVisible()
                if (d.plErrors.isNotEmpty()) message = tr("רשימה לא נטענה: {0}", "A playlist did not load: {0}", d.plErrors.first())

                val ch0 = allChannels.firstOrNull { it.id == prefs.lastStream && it.id !in hiddenChannels }
                var ch: Channel? = ch0
                var cat: Category? = null
                if (ch0 != null) cat = liveCats.firstOrNull { it.id == prefs.lastCategory && byCat[it.id]?.contains(ch0) == true }
                    ?: liveCats.firstOrNull { byCat[it.id]?.contains(ch0) == true }
                // first run: the category in the language of the device / the user's country
                if (ch == null || cat == null) languagePick()?.let { (c, k) -> ch = c; cat = k }
                if (ch == null || cat == null) { cat = liveCats.firstOrNull { it.id != FAV_ID }; ch = cat?.let { visibleChannels(it).firstOrNull() } }
                if (ch != null && cat != null) {
                    openingLiveCategoryId = if (cat?.id == FAV_ID) {
                        liveCats.firstOrNull { it.id != FAV_ID && byCat[it.id]?.contains(ch) == true }?.id
                    } else cat?.id
                    rebuildVisible()
                    rowCat = cat
                    if (autoplay) playLive(ch!!, cat!!) else { current = ch; playCat = cat }
                }
                val rc = radioCats.firstOrNull { it.id == prefs.lastRadioCat } ?: radioCats.firstOrNull()
                rc?.let { openRadioCategory(it) }
                remindSubscription()
                guideRefreshJob?.cancel()
                guideRefreshJob = viewModelScope.launch {
                    val urls = d.pl.mapNotNull { it.epg }
                    while (true) {
                        loadGuides(urls)
                        delay(if (xmltv.hasIsraelGuide()) 6 * 3600_000L else 15 * 60_000L)
                    }
                }
                loading = false
                val vod = vodPublic.await()
                vod.vod.forEach { (k, v) -> plVod[k] = v }
                allVodCats = vod.vodCats.filter { it.id != PlusCatalog.SERIES && !PlusCatalog.isIsraelVodCategory(it.id) } + d.vc
                allSeriesCats = vod.vodCats.filter { it.id == PlusCatalog.SERIES || PlusCatalog.isIsraelVodCategory(it.id) } + d.sc
                val tgResult = telegramPublic.await()
                if (tg != null && tg == telegramConnection) {
                    val library = tgResult?.getOrNull()
                    if (library != null) {
                        library.vod.forEach { (k, v) -> plVod[k] = v }
                        allVodCats = allVodCats + library.vodCats.filter { it.id == TelegramLibrary.MOVIES }
                        allSeriesCats = allSeriesCats + library.vodCats.filter { it.id == TelegramLibrary.SERIES }
                        telegramStatus = tr("מחובר · {0} כותרים", "Connected · {0} titles", library.vod.values.sumOf { it.size })
                    } else {
                        telegramLibrary.clear()
                        telegramStatus = tr("מחבר Telegram אינו זמין. בדוק כתובת, מפתח וחיבור.", "Telegram bridge unavailable. Check address, token and connectivity.")
                    }
                }
                allVod = null; allSeries = null
                applyNativeTelegramCatalog(nativeTelegram.catalog.value)
                nativeTelegram.refreshIfIdle()
                rebuildVisible()
                if (searchOpen) openSearch()
                if (allChannels.isEmpty() && allVodCats.isEmpty() && allSeriesCats.isEmpty() && !testMode) {
                    message = tr("לא נמצאו מקורות זמינים. ניתן לרענן בהגדרות.", "No sources available. Refresh in Settings.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                if (isActive) loading = false
            }
        }
    }

    private fun applyNativeTelegramCatalog(result: M3u.Result?) {
        plVod.remove(TelegramNative.MOVIES); plVod.remove(TelegramNative.SERIES)
        allVodCats = allVodCats.filterNot { TelegramNative.category(it.id) }
        allSeriesCats = allSeriesCats.filterNot { TelegramNative.category(it.id) }
        result?.let { library ->
            library.vod.forEach { (k, v) -> plVod[k] = v }
            allVodCats = allVodCats + library.vodCats.filter { it.id == TelegramNative.MOVIES }
            allSeriesCats = allSeriesCats + library.vodCats.filter { it.id == TelegramNative.SERIES }
        }
        if (result == null) {
            cancelNativeTelegramPlay()
            if (detail?.item?.src == TG_NATIVE) detail = null
            if (grid?.cat?.id?.let { TelegramNative.category(it) } == true) grid = null
            if (vodMeta?.src == TG_NATIVE) exitFull()
        }
        allVod = allVod?.filterNot { it.src == TG_NATIVE }?.plus(result?.vod?.get(TelegramNative.MOVIES).orEmpty())
        allSeries = allSeries?.filterNot { it.src == TG_NATIVE }?.plus(result?.vod?.get(TelegramNative.SERIES).orEmpty())
        rebuildVisible()
    }

    internal fun cancelNativeTelegramPlay() {
        nativePlayJob?.cancel(); nativePlayJob = null
        if (vodMeta?.src == TG_NATIVE) { stopVlc(); player.stop(); player.clearMediaItems() }
        nativeTelegram.cancelDownload()
    }
    internal fun disconnectNativeTelegram() {
        cancelNativeTelegramPlay()
        if (vodMeta?.src == TG_NATIVE) exitFull()
        nativeTelegram.disconnect()
    }
    internal fun clearNativeTelegramMedia() {
        if (vodMeta?.src == TG_NATIVE) { message = tr("סגור את הנגן לפני ניקוי המטמון", "Close the player before clearing the cache"); return }
        nativeTelegram.clearDownloaded()
    }
    private fun playNativeTelegram(meta: VodMeta) {
        cancelNativeTelegramPlay()
        val expected = detail?.item?.id
        nativePlayJob = viewModelScope.launch {
            message = tr("פותח וידאו מ־Telegram…", "Opening Telegram video…")
            try {
                val prepared = nativeTelegram.prepare(meta)
                if (isActive && (expected == null || detail?.item?.id == expected)) playVod(prepared)
                else nativeTelegram.cancelDownload()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = tr("לא ניתן לנגן את הקובץ. בדוק את החיבור ואת מקום האחסון הפנוי.", "Unable to play the file. Check connection and free storage.") }
        }
    }

    private fun expiredSources(user: JSONObject?, account: AccountInfo) =
        Boot(user, emptyList(), emptyList(), emptyList(), emptyMap(), emptyList(), emptyList(), emptyList(), null, expired = account)

    private fun loadAlternate(cfg: Config, previous: Playlist?): Boot {
        val now = System.currentTimeMillis() / 1000
        val mainServer = Xtream(cfg).base
        for ((index, playlist) in cfg.playlists.withIndex()) {
            if (!playlist.xtream || !playlist.valid || playlist == previous) continue
            val provider = Xtream(Config(server = playlist.server, username = playlist.user, password = playlist.pass))
            if (provider.base == mainServer && playlist.user == cfg.username) continue
            val user = runCatching { provider.account().optJSONObject("user_info") }.getOrNull() ?: continue
            if (user.str("auth") != "1" || AccountInfo.from(user).isExpired(now)) continue
            val catalog = runCatching { M3u.load(index, playlist) }.getOrNull() ?: continue
            val channels = catalog.live.values.flatten().distinctBy { it.id }
            if (channels.none { !it.radio }) continue
            return Boot(user, catalog.liveCats, catalog.vodCats, emptyList(), catalog.live, channels,
                listOf(catalog), emptyList(), null, alternate = playlist)
        }
        return Boot(null, emptyList(), emptyList(), emptyList(), emptyMap(), emptyList(), emptyList(), emptyList(), null)
    }

    private fun remindSubscription() {
        val info = account ?: return
        val now = System.currentTimeMillis()
        if (subscriptionNotice != null || !info.renewalDue(now / 1000)) return
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).apply { timeZone = appZone }
            .format(java.util.Date(now))
        val source = activeAlternate
        val key = "${source?.server ?: config.server}| ${source?.user ?: config.username} | ${info.exp} | $day"
        if (prefs.lastRenewalReminder == key) return
        prefs.lastRenewalReminder = key
        subscriptionNotice = SubscriptionNotice.RENEWAL
    }

    private fun showExpiredSubscription() {
        zapJob?.cancel()
        pendingServer = null
        serversTried.clear()
        full = false
        stopVlc()
        player.stop()
        current = null
        playCat = null
        rowCat = null
        vodMode = false
        vodMeta = null
        stageError = null
        grid = null
        detail = null
        guide = null
        sourcePicker = null
        subscriptionNotice = SubscriptionNotice.EXPIRED
    }

    fun acknowledgeSubscriptionNotice() {
        val expired = subscriptionNotice == SubscriptionNotice.EXPIRED
        subscriptionNotice = null
        if (expired && liveCats.isEmpty()) account?.let(::loadSources)
    }

    private fun checkSubscriptionAfterPlaybackFailure(channel: Channel) {
        if (testMode || vodMode || channel.radio || subscriptionCheck?.isActive == true) return
        val fallback = activeAlternate
        val provider = if (!channel.direct) xt else fallback?.let {
            Xtream(Config(server = it.server, username = it.user, password = it.pass))
        }
        if (provider == null) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastSubscriptionCheck?.let { now - it < 60_000 } == true && account?.isExpired(System.currentTimeMillis() / 1000) != true) return
        lastSubscriptionCheck = now
        subscriptionCheck = viewModelScope.launch {
            val knownInfo = account
            val fresh = withContext(Dispatchers.IO) {
                runCatching { provider.account().optJSONObject("user_info")?.let(AccountInfo::from) }.getOrNull()
            }
            if (current?.id != channel.id || isPlaying || vodMode) return@launch
            val info = fresh ?: knownInfo ?: return@launch
            account = info
            if (info.isExpired(System.currentTimeMillis() / 1000)) showExpiredSubscription() else remindSubscription()
        }
    }

    private var guideRefreshJob: Job? = null

    /** TV guides: the provider (short guide per channel, always), the user's country, the playlists and extra sources. */
    private suspend fun loadGuides(playlistEpgs: List<String>) {
        val x = xt
        val cc = effectivePlace?.cc
        val countries = guideCountries + listOfNotNull(cc)
        withContext(Dispatchers.IO) {
            val urls = listOf(Xmltv.ISRAEL_GUIDE) + config.xmltvUrls + config.playlists.map { it.epgUrl() }.filter { it.isNotBlank() } + playlistEpgs +
                (if (config.useProviderXmltv && x != null) listOf(x.xmltvUrl()) else emptyList()) +
                countries.flatMap { runCatching { Xmltv.countryGuides(it) }.getOrDefault(emptyList()) }
            runCatching { xmltv.load(urls) }
        }
        cc?.let { guideCountries += it.uppercase() }
        guideCountries += "IL"
        epgVersion++
        epg.refreshMatched(viewModelScope)
        aiMatchAll()
    }

    /** Opening a category of another country also brings that country's guide. */
    private val guideCountries = HashSet<String>()
    private fun wantCountryGuide(cat: Category) {
        val cc = catArt.art(CatKind.LIVE, cat.name).country ?: return
        if (testMode || guideCountries.size >= 6 || !guideCountries.add(cc)) return
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) { runCatching { xmltv.add(Xmltv.countryGuides(cc)) }.getOrDefault(false) }
            if (added) { epgVersion++; epg.refreshMatched(viewModelScope); aiMatchGuides(cat) }
        }
    }

    // ------------------------------------------------------------ smart guide matching
    private val epgMapStore = JsonStore(File(app.filesDir, "epgmap.json"))
    private val aiAsked = HashSet<String>()
    private val aiQueue = ArrayDeque<Pair<Channel, Category>>()
    private var aiMatching = false

    init {
        val o = epgMapStore.read()
        o.keys().forEach { k -> xmltv.aiMap[k] = o.optString(k) }
    }

    /**
     * Channels that have no guide after the provider and the simple matching: the AI compares their names with the
     * guide's channels (also across languages: "YES SPORT 1" / "ספורט 1", "KAN 11" / "כאן 11"). Results are kept.
     */
    fun aiMatchGuides(cat: Category) = aiMatchGuides(listOf(cat))

    /** All the categories of countries whose guide is loaded: matched in the background, a batch at a time. */
    private fun aiMatchAll() {
        val ccs = (guideCountries + listOfNotNull(effectivePlace?.cc)).map { it.uppercase() }.toSet()
        aiMatchGuides(liveCats.filter { it.id != FAV_ID && catArt.art(CatKind.LIVE, it.name).country?.uppercase() in ccs })
    }

    private fun aiMatchGuides(cats: List<Category>) {
        if (testMode || !xmltv.hasGuides()) return
        val groups = cats.map { it to byCat[it.id].orEmpty().toList() }
        val titles = ident.map.toMap()
        val asked = aiAsked.toSet()
        viewModelScope.launch {
            val todo = withContext(Dispatchers.Default) {
                groups.asSequence()
                    .flatMap { (category, channels) -> channels.asSequence().map { it to category } }
                    .distinctBy { it.first.name }
                    .filter { (ch, _) ->
                        val title = titles[ch.name]?.title
                        !ch.radio && ch.name !in asked && !xmltv.aiMap.containsKey(ch.name) &&
                            !xmltv.isIsraeli(ch, title, epgCountry(ch)) &&
                            xmltv.confident(ch.epgId, ch.name, title) == null
                    }
                    .take(400).toList()
            }
            for (item in todo) {
                val name = item.first.name
                if (!xmltv.aiMap.containsKey(name) && aiAsked.add(name)) aiQueue.addLast(item)
            }
            if (aiMatching || aiQueue.isEmpty()) return@launch
            aiMatching = true
            try {
                while (aiQueue.isNotEmpty()) {
                    val batch = ArrayList<Pair<Channel, Category>>()
                    while (batch.size < 40 && aiQueue.isNotEmpty()) batch += aiQueue.removeFirst()
                    val country = batch.groupingBy { catArt.art(CatKind.LIVE, it.second.name).country?.lowercase() }.eachCount()
                        .maxByOrNull { it.value }?.key ?: effectivePlace?.cc?.lowercase()
                    val list = batch.map { it.first }
                    val found = withContext(Dispatchers.IO) {
                        runCatching {
                            val all = xmltv.candidates()
                            val cands = (all.filter { country != null && it.first.lowercase().endsWith(".$country") }.ifEmpty { all }).take(500)
                            val chans = JSONArray(); list.forEachIndexed { i, c -> chans.put(JSONObject().put("i", i).put("n", titleOf(c))) }
                            val guide = JSONArray(); cands.forEach { (id, n) -> guide.put(JSONObject().put("id", id).put("n", n)) }
                            val prompt = """Match TV channels from an IPTV provider to the SAME channels in a TV guide list.
Names can be in different languages and scripts (for example Hebrew and English: "Channel 12" = "ערוץ 12", "KAN 11" = "כאן 11"),
and can have extra words like HD, FHD, provider or country tags. Only match when you are confident it is the same channel;
numbers must agree. Leave out channels with no match.
Answer with JSON only: {"m":[{"i":<channel i>,"id":"<guide id>"}]}
CHANNELS: $chans
GUIDE: $guide"""
                            val m = Ai.json(config, prompt).optJSONArray("m") ?: JSONArray()
                            val ids = cands.map { it.first }.toSet()
                            (0 until m.length()).mapNotNull { m.optJSONObject(it) }.mapNotNull { o ->
                                val c = list.getOrNull(o.optInt("i", -1)) ?: return@mapNotNull null
                                val id = o.str("id").takeIf { it in ids } ?: return@mapNotNull null
                                c.name to id
                            }.toMap()
                        }
                    }
                    val f = found.getOrNull()
                    if (f == null) { list.forEach { aiAsked -= it.name }; delay(20_000); continue }
                    for (c in list) xmltv.aiMap[c.name] = f[c.name].orEmpty()
                    withContext(Dispatchers.IO) {
                        synchronized(epgMapStore) { val o = epgMapStore.read(); list.forEach { o.put(it.name, xmltv.aiMap[it.name].orEmpty()) }; epgMapStore.write(o) }
                    }
                    if (f.isNotEmpty()) { epgVersion++; epg.refreshMatched(viewModelScope) }
                }
            } finally { aiMatching = false }
        }
    }

    /** The category that matches the device language and the user's country. */
    private fun languagePick(): Pair<Channel, Category>? {
        val lang = I18n.lang(config.appLang)
        val cc = effectivePlace?.cc?.uppercase()
        fun score(c: Category): Int {
            val country = catArt.art(CatKind.LIVE, c.name).country
            val name = c.name.lowercase()
            var s = 0
            if (country != null && country == cc && cc in lang.countries) s += 6
            if (country != null && country in lang.countries) s += 4
            if (lang.words.any { name.contains(it) }) s += 3
            if (country != null && country == cc) s += 2
            return s
        }
        val best = liveCats.filter { it.id != FAV_ID && visibleChannels(it).any { ch -> !ch.radio } }
            .map { it to score(it) }.filter { it.second > 0 }.maxByOrNull { it.second }?.first ?: return null
        val ch = visibleChannels(best).firstOrNull { !it.radio } ?: return null
        return ch to best
    }

    // ------------------------------------------------------------ favorites and hidden categories
    private fun hideKey(kind: CatKind, c: Category) = "${kind.name}:${c.id}"
    fun isHidden(kind: CatKind, c: Category) = hideKey(kind, c) in hidden

    private fun rebuildVisible() {
        val byId = allChannels.associateBy { it.id }
        val favs = favorites.mapNotNull { byId[it] }.filter { it.id !in hiddenChannels }
        byCat[FAV_ID] = favs.toMutableList()
        val visible = allLive.filter { hideKey(CatKind.LIVE, it) !in hidden }
        val opening = visible.indexOfFirst { it.id == openingLiveCategoryId }.coerceAtLeast(0)
        liveCats = if (visible.isEmpty() && favs.isEmpty()) emptyList() else
            visible.toMutableList().apply { add(opening, favCat) }
        vodCats = allVodCats.filter { hideKey(CatKind.VOD, it) !in hidden }
        seriesCats = allSeriesCats.filter { hideKey(CatKind.SERIES, it) !in hidden }
        if (rowCat?.id == FAV_ID && favs.isEmpty()) rowCat = liveCats.firstOrNull { it.id != FAV_ID }
    }

    fun isFavorite(ch: Channel) = ch.id in favorites

    fun toggleFavorite(ch: Channel) {
        val add = ch.id !in favorites
        favorites = if (add) favorites + ch.id else favorites - ch.id
        prefs.favorites = favorites
        rebuildVisible()
        message = if (add) tr("נוסף למועדפים: {0}", "Added to Favorites: {0}", titleOf(ch)) else tr("הוסר מהמועדפים", "Removed from Favorites")
        pushSyncLater()
    }

    fun setHidden(kind: CatKind, c: Category, hide: Boolean) {
        hidden = if (hide) hidden + hideKey(kind, c) else hidden - hideKey(kind, c)
        prefs.hidden = hidden
        rebuildVisible()
        if (hide && rowCat?.id == c.id) rowCat = liveCats.firstOrNull { it.id != FAV_ID }
        pushSyncLater()
    }

    /** For the "manage categories" screen: everything, including hidden ones. */
    fun allCategories(kind: CatKind) = when (kind) { CatKind.LIVE -> allLive; CatKind.VOD -> allVodCats; CatKind.SERIES -> allSeriesCats; else -> emptyList() }

    fun visibleChannels(category: Category?): List<Channel> {
        val channels = byCat[category?.id].orEmpty()
        return if (hiddenChannels.isEmpty()) channels else channels.filter { it.id !in hiddenChannels }
    }

    fun setChannelsHidden(ids: Collection<String>, hide: Boolean) {
        hiddenChannels = if (hide) hiddenChannels + ids else hiddenChannels - ids.toSet()
        prefs.hiddenChannels = hiddenChannels
        rebuildVisible()
        pushSyncLater()
    }

    fun setGrouping(enabled: Boolean) {
        if (groupChannels == enabled) return
        groupChannels = enabled
        prefs.groupChannels = enabled
        pushSyncLater()
    }

    fun pickChannelSource(ch: Channel) {
        sourcePicker = null
        if (ch.id !in hiddenChannels) onChannelClick(ch)
    }

    fun channelOptions(ch: Channel, group: List<Channel> = listOf(ch)) {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        items += (if (isFavorite(ch)) tr("הסרה מהמועדפים", "Remove from Favorites") else tr("הוספה למועדפים", "Add to Favorites")) to { toggleFavorite(ch) }
        if (vlcActive && current?.id == ch.id && !vodMode) {
            vlc.audioTracks.forEachIndexed { index, track ->
                val name = track.name.ifBlank { tr("רצועה {0}", "Track {0}", index + 1) }
                val label = tr("שמע · {0}", "Audio · {0}", name)
                items += (if (track.selected) "✓ $label" else label) to {
                    if (vlcActive && current?.id == ch.id && !vodMode) vlc.chooseAudio(track.id)
                }
            }
        }
        if (!ch.radio) {
            items += tr("הסתרת הערוץ הזה", "Hide this channel") to {
                setChannelsHidden(listOf(ch.id), true)
                message = tr("הערוץ הוסתר. אפשר להחזיר אותו בהגדרות.", "Channel hidden. Restore it in Settings.")
            }
            if (group.size > 1) items += tr("הסתרת כל מקורות הערוץ", "Hide all channel sources") to {
                setChannelsHidden(group.map { it.id }, true)
            }
            items += (if (ch.archiveDays > 0) tr("לוח שידורים וצפייה לאחור", "TV guide and catch-up") else if (ch.kids) tr("לוח שידורים", "TV guide") else tr("לוח שידורים והקלטות", "TV guide and recordings")) to {
                if (full && !vodMode) exitFull()
                openGuide(ch)
            }
            val (cur, _) = epg.now(ch.id, System.currentTimeMillis())
            if (!ch.kids && cur != null) items += tr("הקלטת התוכנית: {0}", "Record this program: {0}", cur.title) to { record(ch, cur.title, cur.start * 1000, cur.end * 1000) }
            if (!ch.kids) items += tr("הקלטה בשעות שתבחרו…", "Record at a time you choose…") to { recordDialog = ch }
            if (!ch.kids) items += tr("הקלטה עכשיו (שעה)", "Record now (1 hour)") to {
                val now = System.currentTimeMillis(); record(ch, titleOf(ch), now, now + 3600_000)
            }
            if (ch.archiveDays > 0 && cur != null) items += tr("מההתחלה", "Start over") to { playCatchup(ch, cur) }
        }
        options = OptionsState(titleOf(ch), items)
    }

    fun categoryOptions(kind: CatKind, c: Category) {
        if (c.id == FAV_ID) return
        options = OptionsState(Names.cleanCat(c.name), listOf(
            tr("הסתרת הקטגוריה", "Hide this category") to { setHidden(kind, c, true); message = tr("הקטגוריה הוסתרה. אפשר להחזיר אותה בהגדרות.", "Category hidden. You can bring it back in Settings.") },
            tr("ניהול קטגוריות", "Manage categories") to { manageCatsOpen = true },
        ))
    }

    // ------------------------------------------------------------ weather and news
    fun refreshWeather() {
        val p = effectivePlace ?: run {
            weatherError = if (autoLocation && detectingLocation) null else tr("לא הוגדר מיקום", "No location set")
            return
        }
        if (testMode) return
        weatherJob?.cancel()
        val lang = config.appLang
        weatherJob = viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { WeatherApi.load(p, lang) } }
            if (effectivePlace != p || config.appLang != lang) return@launch
            r.onSuccess { weather = it; weatherError = null }.onFailure { weatherError = it.message }
        }
    }

    private var newsJob: Job? = null
    private var newsEdition = ""
    fun refreshNews() {
        if (!config.newsOn) { newsJob?.cancel(); flashes = emptyList(); return }
        if (testMode) return
        val lang = config.appLang
        val cc = effectivePlace?.cc ?: I18n.lang(lang).newsGl
        val edition = "$lang:$cc"
        if (newsEdition != edition) { newsJob?.cancel(); newsEdition = edition; flashes = emptyList() }
        if (newsJob?.isActive == true) return
        newsJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { NewsApi.flashes(lang, cc) } }.getOrDefault(emptyList())
            if (!config.newsOn || newsEdition != edition) return@launch
            if (result.isNotEmpty()) flashes = result
            else if (lang == "he") flashes = flashes.filter { it.time >= System.currentTimeMillis() - 24 * 60 * 60_000L }
        }
    }

    // ------------------------------------------------------------ backup server addresses
    private val serversTried = HashSet<String>()
    private var pendingServer: String? = null

    /** A backup address that worked becomes the main one, and the previous main one becomes a backup. */
    private fun promote(server: String) {
        if (server == config.server) return
        val old = config.server
        val c = config.copy(server = server, backupServers = (listOf(old) + config.backupServers).filter { it.isNotBlank() && it != server }.distinct())
        prefs.save(c)
        config = c
        xt = Xtream(c)
        message = tr("השרת הראשי לא ענה, עברתי לכתובת הגיבוי. היא נשמרה כברירת המחדל.", "The main server did not answer; switched to the backup address and saved it as the default.")
    }

    /** A provider channel does not play: try the same channel through the next backup address. */
    private fun tryNextServer(ch: Channel): Boolean {
        val next = config.backupServers.firstOrNull { it !in serversTried && it != config.server } ?: run {
            if (pendingServer != null) { pendingServer = null; xt = Xtream(config) }
            serversTried.clear()
            return false
        }
        serversTried += next
        stageError = tr("הערוץ לא מתנגן. מנסה כתובת גיבוי…", "The channel does not play. Trying a backup address…")
        viewModelScope.launch {
            val cand = Xtream(config.copy(server = next))
            val ok = withContext(Dispatchers.IO) { runCatching { cand.account().optJSONObject("user_info")?.str("auth") == "1" }.getOrDefault(false) }
            if (current?.id != ch.id) return@launch
            if (!ok) {
                if (!tryNextServer(ch)) {
                    stageError = notBroadcasting()
                    checkSubscriptionAfterPlaybackFailure(ch)
                }
                return@launch
            }
            xt = cand
            pendingServer = next
            fallbackUsed = false
            startLive("m3u8" in allowed)
        }
        return true
    }

    private fun notBroadcasting() = tr("הערוץ לא משדר כרגע. נסו ערוץ אחר.", "This channel is not broadcasting right now. Try another channel.")

    fun saveSettings(c: Config) {
        prefs.save(c)
        config = c
        applyLocale()
        showSettings = false
        player.stop()
        vodCache.clear()
        refreshWeather()
        refreshNews()
        epg.reset()
        current = null
        pushSyncLater()
        boot()
    }

    // ------------------------------------------------------------ names and logos
    fun titleOf(ch: Channel) = if (ch.kids) ch.name else Names.cleanTitle(Names.splitPrefix(ch.name).second).ifEmpty { ch.name }
    var epgVersion by mutableIntStateOf(0); private set

    private val tvLogoCache = HashMap<String, String?>()

    // pictures for movie categories: three posters from the category itself
    val catPosters = androidx.compose.runtime.mutableStateMapOf<String, List<String>>()
    private val catPosterStore = JsonStore(File(app.filesDir, "catposters.json"))
    private val catPosterSem = kotlinx.coroutines.sync.Semaphore(2)
    private val catPosterAsked = HashSet<String>()

    init {
        val o = catPosterStore.read()
        o.keys().forEach { k -> o.optJSONArray(k)?.let { a -> catPosters[k] = (0 until a.length()).map { a.optString(it) } } }
    }

    suspend fun loadCatPosters(kind: CatKind, c: Category) {
        val k = "${kind.name}:${c.id}"
        if (catPosters.containsKey(k) || !catPosterAsked.add(k)) return
        plVod[c.id]?.let { l -> catPosters[k] = l.map { it.image }.filter { it.startsWith("http") }.distinct().take(3); return }
        val x = xt ?: return
        val list = withContext(Dispatchers.IO) {
            catPosterSem.withPermit {
                runCatching { if (kind == CatKind.VOD) x.vodStreams(c.id) else x.series(c.id) }.getOrDefault(emptyList())
                    .map { it.image }.filter { it.startsWith("http") }.distinct().take(3)
            }
        }
        catPosters[k] = list
        withContext(Dispatchers.IO) {
            synchronized(catPosterStore) { val o = catPosterStore.read(); o.put(k, JSONArray(list)); catPosterStore.write(o) }
        }
    }

    /** A logo from the tv-logos library by the channel name or its identified name. */
    private fun tvLogo(ch: Channel): String? {
        if (ch.radio || !TvLogos.ready) return null
        val ck = ch.name + "|" + ident.map[ch.name]?.title.orEmpty()
        if (tvLogoCache.containsKey(ck)) return tvLogoCache[ck]
        val country = Names.splitPrefix(ch.name).first
        val r = TvLogos.match(ch.name, country) ?: ident.map[ch.name]?.title?.let { TvLogos.match(it, country) }
            ?: ch.epgId.substringBefore('.').takeIf { it.length > 2 }?.let { TvLogos.match(it, country) }
        tvLogoCache[ck] = r
        return r
    }

    fun logosOf(ch: Channel): List<String> {
        if (ch.kids) return listOf(ch.icon).filter { it.isNotBlank() }
        val tvl = tvLogo(ch)
        val guideLogo = if (epgVersion > 0 && !ch.radio) xmltv.iconFor(ch.name) else null
        val list = if (ch.radio) listOfNotNull(ch.icon) else listOfNotNull(ident.map[ch.name]?.logo, tvl, ch.icon, guideLogo)
        val wiki = logoFinder.map[ch.name]?.ifEmpty { null }
        return (list + listOfNotNull(wiki)).filter { it.isNotBlank() }.distinct()
    }
    private val vodLookup = VodLookup(JsonStore(File(ctx.filesDir, "vod-localized-v1.json")))

    fun titleOfVod(item: VodItem) = vodTitle(item.name)

    internal suspend fun findVod(item: VodItem, locale: VodLocale, details: DetailState? = null): VodMatch {
        if (testMode || isPrivateTelegram(item.src)) return VodMatch(titleOfVod(item), year = vodYear(item.year, item.name))
        return vodLookup.resolve(details?.title ?: item.name, details?.meta?.firstOrNull()?.let { vodYear(it) }
            .orEmpty().ifBlank { item.year }, item.series, details?.imdb.orEmpty().ifBlank { details?.movie?.imdb.orEmpty() }.ifBlank { item.imdb },
            details?.tmdb.orEmpty().ifBlank { item.tmdb }, locale, item.name, item.lookupKey(), details != null)
    }

    internal suspend fun cachedVodTitles(locale: VodLocale) = vodLookup.cachedTitles(locale)

    internal suspend fun searchVodAliases(query: String, locale: VodLocale) =
        if (testMode) emptyList() else vodLookup.searchAliases(query, locale)

    internal suspend fun searchModernVod(query: String, series: Boolean, aliases: List<VodSearchAlias>) =
        if (testMode) emptyList() else plusCatalog.searchModern(query, if (series) "series" else "movie",
            aliases.filter { it.series == series }.map { it.originalTitle }.filter { it.isNotBlank() })

    internal suspend fun summarizeVod(item: VodItem, match: VodMatch, plot: String, locale: VodLocale): VodSummary =
        if (testMode || isPrivateTelegram(item.src)) VodSummary(plot) else vodLookup.summary(match, item.series, plot.ifBlank { item.desc }, locale)

    // ------------------------------------------------------------ search
    fun openSearch() {
        searchOpen = true
        if (libLoading || (allVod != null && allSeries != null)) return
        val x = xt
        libLoading = true
        libStatus = tr("טוען את ספריית הסרטים והסדרות…", "Loading the movies and series library…")
        viewModelScope.launch {
            val playlists = plVod.values.toList()
            val (playlistSeries, playlistMovies) = withContext(Dispatchers.IO) { playlists.flatten().partition { it.series } }
            val v = withContext(Dispatchers.IO) { runCatching { x?.vodStreams("").orEmpty() + playlistMovies } }
            allVod = v.getOrElse { playlistMovies }.filterNot { it.src == TG_NATIVE } + nativeTelegram.catalog.value?.vod?.get(TelegramNative.MOVIES).orEmpty()
            val sr = withContext(Dispatchers.IO) { runCatching { x?.series("").orEmpty() + playlistSeries } }
            allSeries = sr.getOrElse { playlistSeries }.filterNot { it.src == TG_NATIVE } + nativeTelegram.catalog.value?.vod?.get(TelegramNative.SERIES).orEmpty()
            libStatus = listOfNotNull(
                v.exceptionOrNull()?.let { tr("ספריית הסרטים לא נטענה: {0}", "The movies library did not load: {0}", it.message) },
                sr.exceptionOrNull()?.let { tr("ספריית הסדרות לא נטענה: {0}", "The series library did not load: {0}", it.message) },
            ).joinToString("\n")
            libLoading = false
        }
    }

    fun playFromSearch(ch: Channel) {
        searchOpen = false
        val cat = if (ch.radio) radioCats.firstOrNull { byCat[it.id]?.contains(ch) == true } else liveCats.firstOrNull { it.id != FAV_ID && byCat[it.id]?.contains(ch) == true }
        if (cat != null && ch.radio) openRadioCategory(cat) else if (cat != null) rowCat = cat
        playLive(ch, cat)
    }

    // ------------------------------------------------------------ live
    fun onMiniClick() {
        val ch = current ?: return
        if (ch.kids && !vodMode) { full = true; return }
        if (player.playbackState == Player.STATE_IDLE && !vodMode && !vlcActive) playLive(ch, playCat) else full = true
    }

    private var zapJob: Job? = null
    private var lastZapAt = 0L

    fun selectRowCat(c: Category) {
        rowCat = c
        wantCountryGuide(c)
    }

    fun playLive(ch: Channel, cat: Category?) {
        cancelNativeTelegramPlay()
        groupBackups.clear()
        plusResolveJob?.cancel()
        streamWatchdog?.cancel(); streamWatchdog = null
        autoplay = true
        current = ch
        playCat = if (ch.kids && cat?.id != FAV_ID && cat?.id !in ch.categoryIds) liveCats.firstOrNull { it.id in ch.categoryIds } else cat ?: rowCat
        if (ch.kids) {
            player.stop(); player.clearMediaItems(); stopVlc(); full = true
        }
        vodMode = false
        vodMeta = null
        stageError = null
        // Update the selected channel immediately, then commit expensive playback work once browsing pauses.
        val now = android.os.SystemClock.elapsedRealtime()
        val rapid = lastZapAt != 0L && now - lastZapAt < 700
        lastZapAt = now
        zapJob?.cancel()
        if (!rapid) {
            zapJob = null
            commitLiveChannel(ch)
        } else {
            zapJob = viewModelScope.launch {
                delay(450)
                zapJob = null
                if (current?.id == ch.id && !vodMode) commitLiveChannel(ch)
            }
        }
    }

    private fun commitLiveChannel(ch: Channel) {
        if (!ch.radio) {
            prefs.lastStream = ch.id
            prefs.lastCategory = playCat?.id
        }
        fallbackUsed = false
        vlcTried = false
        urlIdx = 0
        liveUrls = orderUrls(ch.urls)
        epg.want(viewModelScope, ch)
        applyVideoCap()
        startLive("m3u8" in allowed)
    }

    private fun directItem(url: String, headers: Map<String, String>): MediaItem {
        applyHeaders(headers)
        val b = MediaItem.Builder().setUri(url)
        if (url.contains(".m3u8", true)) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        else if (url.contains(".mpd", true) || url.contains("livedash", true)) b.setMimeType(MimeTypes.APPLICATION_MPD)
        return b.build()
    }

    /** HTTP headers for playback. The User-Agent is set separately, because ExoPlayer overrides it. */
    private fun applyHeaders(h: Map<String, String>) {
        val ua = h.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
        http.setAllowCrossProtocolRedirects(h.keys.none { it.equals("Authorization", true) })
        http.setUserAgent(ua ?: Net.PLAYER_UA)
        http.setDefaultRequestProperties(h.filterKeys { !it.equals("User-Agent", true) })
    }

    /** For tests: how many times the player was restarted. */
    var liveStarts = 0; private set

    private fun startLive(hls: Boolean) {
        val ch = current ?: return
        stopVlc()
        if (ch.kids) {
            streamWatchdog?.cancel(); player.stop(); player.clearMediaItems(); stageError = null
            return
        }
        liveStarts++
        if (ch.direct) {
            val url = liveUrls.getOrNull(urlIdx) ?: ch.urls.first()
            player.setMediaItem(directItem(url, ch.headersFor(url)))
            player.prepare()
            player.playWhenReady = true
            if (player.playbackState == Player.STATE_BUFFERING) armStreamWatchdog()
            return
        }
        applyHeaders(emptyMap())
        val x = xt ?: return
        liveHls = hls
        val item = MediaItem.Builder()
            .setUri(x.streamUrl("live", ch.id, if (hls) "m3u8" else "ts"))
            .setMimeType(if (hls) MimeTypes.APPLICATION_M3U8 else MimeTypes.VIDEO_MP2T)
            .build()
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = true
    }

    private fun armStreamWatchdog() {
        streamWatchdog?.cancel()
        if (testMode || (!vodMode && current?.kids == true) || vlcActive || vodMeta?.src == TG_NATIVE || (if (vodMode) vodMeta?.id?.startsWith("plusvod:") != true else current?.direct != true && groupBackups.isEmpty())) return
        streamWatchdog = viewModelScope.launch {
            delay(15_000)
            if (player.playbackState != Player.STATE_BUFFERING || vlcActive || zapJob?.isActive == true) return@launch
            streamWatchdog = null
            recordSource(false)
            if (vodMode) {
                val m = vodMeta ?: return@launch
                val vs = variants(m)
                if (vodVariant + 1 < vs.size) { vodVariant++; setVodItem(m, player.currentPosition) }
                else { player.stop(); stageError = tr("מקורות הווידאו אינם מגיבים", "Video sources are not responding") }
            } else {
                val ch = current ?: return@launch
                if (urlIdx + 1 < liveUrls.size) { urlIdx++; startLive(true) }
                else if (advanceGroup()) return@launch
                else if (!tryVlcLive(ch)) { player.stop(); stageError = notBroadcasting() }
            }
        }
    }

    private fun onPlaybackError(e: PlaybackException) {
        if (!vodMode && current?.kids == true) return
        streamWatchdog?.cancel(); streamWatchdog = null
        if (zapJob?.isActive == true) return
        recordSource(false)
        if (!vodMode) {
            if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                player.seekToDefaultPosition(); player.prepare(); return
            }
            val ch = current
            if (ch != null && ch.direct) {
                if (urlIdx + 1 < liveUrls.size) { urlIdx++; startLive(true); return }
            } else if (!fallbackUsed) { fallbackUsed = true; startLive(!liveHls); return }
            else if (ch != null && config.backupServers.isNotEmpty() && tryNextServer(ch)) return
            if (advanceGroup()) return
            if (ch != null && tryVlcLive(ch)) return
            stageError = notBroadcasting()
            ch?.let(::checkSubscriptionAfterPlaybackFailure)
        } else onVodError(e)
    }

    fun onChannelClick(ch: Channel) {
        if (current?.id == ch.id && !vodMode) full = true else playLive(ch, rowCat)
    }

    fun fullScreenChannels(): List<Channel> {
        val playing = current ?: return emptyList()
        val category = if (playing.radio && playCat?.id?.startsWith(WorldRadio.PREFIX) == true) radioList else visibleChannels(playCat)
        return if (category.any { it.id == playing.id }) category else listOf(playing) + category
    }

    fun zap(d: Int) {
        val list = if (current?.radio == true && playCat?.id?.startsWith(WorldRadio.PREFIX) == true) radioList else visibleChannels(playCat)
        if (list.isEmpty()) return
        val i = list.indexOfFirst { it.id == current?.id }
        playLive(list[(i + d + list.size) % list.size], playCat)
    }

    fun exitFull() {
        if (vodMeta?.src == TG_NATIVE) { stopVlc(); player.stop(); player.clearMediaItems() }
        cancelNativeTelegramPlay()
        aiJob?.cancel()
        aiBusy = false
        full = false
        if (vodMode) {
            stopVlc()
            vodMode = false
            vodMeta = null
            stageError = null
            fallbackUsed = false
            urlIdx = 0
            liveUrls = orderUrls(current?.urls.orEmpty())
            if (current != null) startLive("m3u8" in allowed) else player.stop()
        }
        applyVideoCap()
    }

    fun onAppStart() {
        refreshNetworkLocation()
        continueUpdateAfterPermission()
        checkUpdate()
        if (officialVodPage != null) return
        remindSubscription()
        if (!testMode) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (lastAccountCheck == null || now - (lastAccountCheck ?: now) >= 60_000) {
                lastAccountCheck = now
                syncAccount(silent = true)
            }
        }
        if (current == null || (!autoplay && !vodMode)) return
        if (vodMode) { if (vlcActive) vlc.resume() else player.play() }
        else if (vlcActive || player.playbackState == Player.STATE_IDLE) { fallbackUsed = false; vlcTried = false; startLive("m3u8" in allowed) }
    }

    fun onAppStop() {
        if (vodMeta?.src == TG_NATIVE) { exitFull(); player.stop(); return }
        cancelNativeTelegramPlay()
        streamWatchdog?.cancel(); streamWatchdog = null
        if (vlcActive) { if (vodMode) vlc.pause() else vlc.stop() }
        if (vodMode) player.pause() else player.stop()
    }

    // ------------------------------------------------------------ radio (Radio Browser)
    fun openRadioCategory(c: Category, play: Boolean = false) {
        val wc = WorldRadio.find(c.id) ?: return
        radioCat = c
        prefs.lastRadioCat = c.id
        byCat[c.id]?.takeIf { it.isNotEmpty() }?.let { radioList = it; return }
        if (testMode) return
        radioLoading = c.id
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { WorldRadio.stations(wc) } }
            if (radioLoading == c.id) radioLoading = null
            r.onFailure { message = it.message ?: tr("מאגר הרדיו לא זמין", "The radio directory is not available") }
            r.onSuccess { list ->
                byCat[c.id] = list.toMutableList()
                if (radioCat?.id == c.id) radioList = list
                if (list.isEmpty()) message = tr("אין תחנות בקטגוריה הזאת", "No stations in this category")
                else if (play) playLive(list.first(), c)
            }
        }
    }

    fun playRadio(st: Channel) = playLive(st, radioCat)

    // ------------------------------------------------------------ guide, catch-up and recordings
    fun openGuide(ch: Channel) {
        guide = GuideState(ch)
        options = null
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { epg.programs(ch, full = true) }
            }
            if (guide?.ch?.id != ch.id) return@launch
            guide = GuideState(ch, r.getOrNull().orEmpty(), r.exceptionOrNull()?.message)
        }
    }

    /** Can this past program be watched again (the provider keeps an archive for the channel). */
    fun canCatchup(ch: Channel, p: Prog): Boolean {
        if (ch.kids || ch.direct || ch.archiveDays <= 0 || xt == null) return false
        val now = System.currentTimeMillis() / 1000
        return p.start < now && p.start > now - ch.archiveDays * 86400L
    }

    fun playCatchup(ch: Channel, p: Prog) {
        val x = xt ?: return
        val urls = x.catchupUrls(ch.id, p)
        guide = null
        options = null
        playVod(VodMeta("direct", "${ch.id}@${p.start}", "", "${titleOf(ch)} · ${p.title}", "", "", query = p.title,
            src = "catchup", url = urls.first(), alts = urls.drop(1), live = true))
    }

    fun record(ch: Channel, title: String, startMs: Long, endMs: Long) {
        options = null
        if (ch.kids) { message = tr("הקלטת YouTube אינה זמינה", "YouTube recording is unavailable"); return }
        if (endMs <= System.currentTimeMillis()) { message = tr("התוכנית כבר הסתיימה", "This program has already ended"); return }
        if (!Recorder.canExact(ctx)) exactAlarmUi?.invoke()
        Recorder.schedule(ctx, ch, title, startMs, endMs)
        val one = account?.maxCons?.toIntOrNull() == 1 && !ch.direct
        message = (if (startMs <= System.currentTimeMillis() + 60_000) tr("ההקלטה התחילה: {0}", "Recording started: {0}", title)
            else tr("ההקלטה תוזמנה: {0}, {1}", "Recording scheduled: {0}, {1}", title, hhmm(startMs / 1000))) +
            if (one) tr(" (המנוי מאפשר צפייה אחת: בזמן ההקלטה אי אפשר לצפות בערוץ אחר)", " (your plan allows one stream: you cannot watch another channel while recording)") else ""
    }

    fun playRecording(r: Rec) {
        recordingsOpen = false
        playVod(VodMeta("direct", r.id, "", r.title, "", "", query = r.title, src = "rec", url = Uri.fromFile(File(r.file)).toString(), live = true))
    }

    // ------------------------------------------------------------ VOD
    fun openGrid(kind: CatKind, cat: Category) {
        val key = "${kind.name}:${cat.id}"
        plVod[cat.id]?.let { grid = GridState(kind, cat, it); return }
        grid = GridState(kind, cat, vodCache[key])
        if (vodCache.containsKey(key)) return
        val x = xt ?: return
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { if (kind == CatKind.VOD) x.vodStreams(cat.id) else x.series(cat.id) } }
            res.onSuccess { vodCache[key] = it }
            if (grid?.cat?.id == cat.id) grid = grid?.copy(items = res.getOrNull(), error = res.exceptionOrNull()?.message)
        }
    }

    fun findLogo(ch: Channel) {
        if (ch.radio) return
        logoFinder.find(viewModelScope, ch.name, titleOf(ch))
    }

    private var detailLoad: Job? = null

    fun openDetail(item: VodItem) {
        detailLoad?.cancel()
        cancelNativeTelegramPlay()
        val title = titleOfVod(item)
        if (item.src == TG_NATIVE) { plusResolveJob?.cancel(); detail = nativeTelegram.detail(item); return }
        if (item.src == "telegram") { plusResolveJob?.cancel(); detail = telegramLibrary.detail(item); return }
        if (item.src == "plus") {
            plusResolveJob?.cancel()
            val initial = DetailState(item, loading = true, title = title, plot = item.desc,
                webPage = item.refs.firstOrNull { it.page.isNotBlank() }?.page.orEmpty())
            detail = initial
            detailLoad = viewModelScope.launch {
                val res = withContext(Dispatchers.IO) { runCatching { plusCatalog.detail(item) } }
                if (detail === initial) detail = res.getOrElse { initial.copy(loading = false, error = it.message) }
            }
            return
        }
        val direct = item.src == "m3u"
        val episode = if (direct && item.series) vodEpisodeNumbers(item.name) else null
        val playable = when {
            direct -> VodMeta(if (item.series) "series" else "direct", item.id, item.ext, title, item.tmdb, item.year,
                season = episode?.first.orEmpty(), episode = episode?.second.orEmpty(),
                query = title, imdb = item.imdb, src = "m3u", url = item.url)
            !item.series -> VodMeta("movie", item.id, item.ext, title, item.tmdb, item.year, query = title, imdb = item.imdb)
            else -> null
        }
        val initial = DetailState(item, loading = !direct, title = title, plot = item.desc, movie = playable,
            tmdb = item.tmdb, imdb = item.imdb)
        detail = initial
        if (direct) return
        detailLoad = viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { if (item.series) seriesDetail(item) else movieDetail(item) } }
            if (detail !== initial) return@launch
            detail = res.getOrElse { initial.copy(loading = false, error = it.message) }
        }
    }

    private fun movieDetail(item: VodItem): DetailState {
        val o = xt!!.vodInfo(item.id)
        val info = o.optJSONObject("info") ?: JSONObject()
        val md = o.optJSONObject("movie_data") ?: JSONObject()
        val name = vodTitle(md.str("name").ifEmpty { item.name })
        val year = vodYear(info.str("releasedate").ifEmpty { info.str("release_date") }.ifBlank { item.year }, item.name)
        val rating = info.str("rating").toDoubleOrNull()?.takeIf { it > 0 }?.let { tr("דירוג {0}", "Rating {0}", "%.1f".format(it)) }
        val meta = VodMeta("movie", md.str("stream_id").ifEmpty { item.id }, md.str("container_extension").ifEmpty { item.ext },
            name, info.str("tmdb_id"), year, query = name, imdb = info.str("imdb_id").ifEmpty { info.str("imdb") })
        return DetailState(item, false, null, name, info.str("cover_big").ifEmpty { info.str("movie_image") }.ifEmpty { item.image },
            listOf(year, info.str("genre"), info.str("duration"), rating.orEmpty()).filter { it.isNotBlank() },
            info.str("plot").ifEmpty { info.str("description") }, meta, tmdb = info.str("tmdb_id"))
    }

    private fun seriesDetail(item: VodItem): DetailState {
        val o = xt!!.seriesInfo(item.id)
        val info = o.optJSONObject("info") ?: JSONObject()
        val seasons = sortedMapOf<Int, MutableList<Episode>>()
        fun add(e: JSONObject, season: String) {
            val inf = e.optJSONObject("info") ?: JSONObject()
            seasons.getOrPut(season.toIntOrNull() ?: 0) { mutableListOf() }.add(
                Episode(e.str("id"), e.str("episode_num"), e.str("title"), e.str("container_extension").ifEmpty { "mp4" },
                    inf.str("movie_image"), inf.str("duration")))
        }
        when (val eps = o.opt("episodes")) {
            is JSONObject -> eps.keys().forEach { k ->
                val a = eps.optJSONArray(k) ?: return@forEach
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { add(it, k) }
            }
            is JSONArray -> for (i in 0 until eps.length()) {
                val a = eps.optJSONArray(i) ?: continue
                for (j in 0 until a.length()) a.optJSONObject(j)?.let { add(it, it.str("season")) }
            }
        }
        val name = vodTitle(info.str("name").ifEmpty { item.name })
        val map = LinkedHashMap<String, List<Episode>>()
        seasons.forEach { (k, v) -> map[k.toString()] = v }
        return DetailState(item, false, null, name, info.str("cover").ifEmpty { item.image },
            listOf(info.str("releaseDate").ifEmpty { info.str("release_date") }.take(4), info.str("genre"),
                if (map.isNotEmpty()) tr("{0} עונות", "{0} seasons", map.size) else "").filter { it.isNotBlank() },
            info.str("plot").ifEmpty { info.str("description") }, null, map, info.str("tmdb_id").ifEmpty { info.str("tmdb") },
            info.str("imdb_id").ifEmpty { info.str("imdb") })
    }

    fun playPlus(d: DetailState, ep: Episode? = null, season: String = "") {
        plusResolveJob?.cancel()
        val refs = ep?.refs ?: d.item.refs
        val title = if (ep == null) d.title else "${d.title} - ${ep.title}"
        if (PlusCatalog.isModern(d.item)) {
            val current = detail?.takeIf { it.item.id == d.item.id } ?: return
            val selection = if (ep == null) d.title else tr("עונה {0}, פרק {1}: {2}", "Season {0}, episode {1}: {2}", season, ep.num, ep.title)
            detail = current.copy(watchLoading = true, watchOptions = null, watchSelection = selection)
            val request = detail
            plusResolveJob = viewModelScope.launch {
                val meta = withContext(Dispatchers.IO) { runCatching { plusCatalog.resolve(d.item, refs, title, season, ep?.num.orEmpty()) }.getOrNull() }
                if (detail !== request) return@launch
                if (meta != null) { detail = detail?.copy(watchLoading = false); playVod(meta); return@launch }
                val options = withContext(Dispatchers.IO) { runCatching { plusCatalog.watchOptions(d.item, season, ep?.num.orEmpty()) }.getOrDefault(emptyList()) }
                if (detail === request) detail = detail?.copy(watchLoading = false, watchOptions = options)
            }
            return
        }
        message = tr("מאתר מקור צפייה…", "Finding a playback source…")
        plusResolveJob = viewModelScope.launch {
            val meta = withContext(Dispatchers.IO) { runCatching { plusCatalog.resolve(d.item, refs, title, season, ep?.num.orEmpty()) }.getOrNull() }
            if (detail?.item?.id != d.item.id) return@launch
            if (meta != null) playVod(meta)
            else if (PlusCatalog.broadcasterPage(d.webPage)) openOfficialVod(d.webPage)
            else message = tr("אין מקור וידאו ישיר זמין כרגע", "No direct video source is currently available")
        }
    }

    fun playEpisode(d: DetailState, ep: Episode, season: String) {
        if (d.item.src == TG_NATIVE) { playNativeTelegram(nativeTelegram.meta(d.item, season, ep.num)); return }
        if (d.item.src == "plus") { playPlus(d, ep, season); return }
        if (d.item.src == "telegram") {
            telegramLibrary.resolve(d.item, season, ep.num)?.let(::playVod) ?: run { message = tr("הפרק אינו זמין", "Episode unavailable") }; return
        }
        playVod(VodMeta("series", ep.id, ep.ext, tr("{0}, עונה {1} פרק {2}", "{0}, season {1} episode {2}", d.title, season, ep.num),
            d.tmdb, "", season, ep.num, query = d.origTitle.ifEmpty { d.title }, imdb = d.imdb))
    }

    // ------------------------------------------------------------ machine-translated subtitles
    /** No subtitles in the user's language: translate subtitles in another language. */
    private fun startAi(m: VodMeta) {
        if (vodMeta !== m) return
        aiJob?.cancel()
        aiJob = viewModelScope.launch {
            aiBusy = true
            try { runAi(m) } finally { if (vodMeta === m || vodMeta == null) aiBusy = false }
        }
    }

    private suspend fun runAi(m: VodMeta) {
        val target = config.langOrder.first()
        val tName = langName(target)
        run {
            val key = "ai2$target" + (m.src + m.id + m.season + m.episode + m.url).hashCode().toUInt().toString(16)
            subsDir.mkdirs()
            val file = File(subsDir, "ai-$key.srt")
            val doneMark = File(subsDir, "ai-$key.done")
            if (file.exists() && doneMark.exists()) {
                attachAi(m, Subs.Sub("ai", key, target, tr("תרגום (שמור במכשיר)", "Translation (saved on the device)"), 0), file)
                subStatus = tr("כתוביות מתורגמות ל{0}", "Subtitles translated to {0}", tName)
                return@run
            }
            subStatus = tr("לא נמצאו כתוביות ב{0}: מחפש כתוביות בשפה אחרת לתרגום…", "No {0} subtitles found: looking for subtitles in another language to translate…", tName)
            val src = withContext(Dispatchers.IO) { runCatching { subs.translationSource(m, target) }.getOrNull() }
            if (vodMeta !== m) return@run
            if (src == null) { subStatus = tr("לא נמצאו כתוביות לתרגום", "No subtitles found to translate"); return@run }
            val cues = AiSubs.parse(src.text)
            if (cues.isEmpty()) return@run
            val sourceLabel = src.language.takeIf(String::isNotBlank)?.let(::langName) ?: src.name
            val sub = Subs.Sub("ai", key, target, "${Ai.engine(config)} · $sourceLabel", 0)
            subStatus = tr("מתרגם כתוביות ל{0}…", "Translating subtitles to {0}…", tName)
            var shown = false
            val out = AiSubs.translate(config, m.query.ifBlank { m.title }, cues, target, sourceLanguage = src.language) { done, total, partial ->
                withContext(Dispatchers.Main) {
                    if (vodMeta !== m) return@withContext
                    subStatus = tr("מתרגם כתוביות ל{0}: {1}%", "Translating subtitles to {0}: {1}%", tName, done * 100 / total)
                    if (!shown && partial.any { it != null }) {
                        shown = true
                        withContext(Dispatchers.IO) { file.writeText(AiSubs.write(cues, partial)) }
                        attachAi(m, sub, file)
                    }
                }
            }
            if (vodMeta !== m) return@run
            if (out.none { it != null }) { subStatus = tr("התרגום נכשל", "The translation failed"); return@run }
            withContext(Dispatchers.IO) { file.writeText(AiSubs.write(cues, out)); doneMark.writeText("1") }
            subStatus = tr("כתוביות ב{0} מוכנות", "{0} subtitles ready", tName)
            attachAi(m, sub, file)
        }
    }

    private fun attachAi(m: VodMeta, s: Subs.Sub, f: File) {
        if (vodMeta !== m) return
        if (onlineSubs.none { it.key == s.key }) onlineSubs = listOf(s) + onlineSubs
        val other = activeSub != "auto" && activeSub != "ext:${s.key}"
        loadedSubs[s.key] = s to f
        if (other) return
        activeSub = "ext:${s.key}"
        pendingSub = s.key
        setVodItem(m, player.currentPosition)
    }

    fun playVod(input: VodMeta) {
        if (input.src == TG_NATIVE && input.url.isBlank()) { playNativeTelegram(input); return }
        if (input.src != TG_NATIVE) cancelNativeTelegramPlay()
        val order = if (input.id.startsWith("plusvod:") && !isPrivateTelegram(input.src) && input.url.isNotBlank()) orderUrls(listOf(input.url) + input.alts) else emptyList()
        val m = if (order.isEmpty()) input else input.copy(url = order.first(), alts = order.drop(1), headers = input.headersFor(order.first()), sourceHeaders = order.associateWith(input::headersFor))
        aiJob?.cancel()
        aiBusy = false
        vodVariant = 0
        vodProbed = false
        stopVlc()
        vlcTried = false
        zapJob?.cancel()
        vodMode = true
        vodMeta = m
        full = true
        stageError = null
        loadedSubs.clear()
        onlineSubs = emptyList()
        pendingSub = null
        activeSub = "auto"
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverrides().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setPreferredTextLanguages(*config.langOrder.toTypedArray())
            .setPreferredAudioLanguages(*config.langOrder.toTypedArray()).build()
        setVodItem(m, 0)
        if (m.live || (m.src != "xt" && m.src != "m3u") || (m.src == "m3u" && m.kind == "series" && m.episode.isBlank())) {
            subStatus = ""
            return
        }
        subBusy = true
        subStatus = tr("מחפש כתוביות ברשת…", "Looking for subtitles online…")
        val target = config.langOrder.first()
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { subs.search(m) } }
            if (vodMeta !== m) return@launch
            subBusy = false
            res.onFailure { subStatus = tr("חיפוש הכתוביות נכשל: {0}", "Subtitle search failed: {0}", it.message); startAi(m) }
            res.onSuccess { r ->
                onlineSubs = r.subs
                subStatus = if (r.subs.isEmpty()) tr("לא נמצאו כתוביות ברשת", "No subtitles found online")
                    else tr("נמצאו {0} כתוביות", "Found {0} subtitles", r.subs.size)
                if (hasEmbeddedIn(target)) return@onSuccess
                // subtitles in the app language are chosen automatically
                val mine = r.subs.firstOrNull { it.lang == target }
                if (mine != null) chooseOnline(mine) else startAi(m)
            }
        }
    }

    private fun hasEmbeddedIn(lang: String) = tracks.groups.any { g ->
        g.type == C.TRACK_TYPE_TEXT && (0 until g.length).any { i ->
            val f = g.getTrackFormat(i)
            !isOurs(f, null) && f.language?.substringBefore('-')?.let { it == lang || (lang == "he" && it == "iw") } == true
        }
    }

    private fun isOurs(f: Format, key: String?) =
        if (key == null) f.id?.contains("ext-") == true else f.id?.endsWith("ext-$key") == true

    fun chooseOnline(s: Subs.Sub) {
        val m = vodMeta ?: return
        activeSub = "ext:${s.key}"
        loadedSubs[s.key]?.let {
            pendingSub = s.key
            if (selectText { f -> isOurs(f, s.key) } || selectText { f -> f.label == subLabel(s) }) pendingSub = null
            announce(s); return
        }
        subBusy = true
        subStatus = tr("מוריד כתוביות: {0}…", "Downloading subtitles: {0}…", langName(s.lang))
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { subs.download(s) } }
            if (vodMeta !== m) return@launch
            subBusy = false
            res.onFailure { subStatus = tr("ההורדה נכשלה: {0}", "Download failed: {0}", it.message); message = subStatus; activeSub = "auto" }
            res.onSuccess { f ->
                loadedSubs[s.key] = s to f
                pendingSub = s.key
                setVodItem(m, player.currentPosition)
                announce(s)
            }
        }
    }

    private fun announce(s: Subs.Sub) { message = tr("כתוביות: {0} ({1})", "Subtitles: {0} ({1})", langName(s.lang), s.sourceName) }

    fun chooseEmbedded(group: Tracks.Group, index: Int) {
        activeSub = "emb:${group.mediaTrackGroup.id}:$index"
        pendingSub = null
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
    }

    fun subsOff() {
        activeSub = "off"
        pendingSub = null
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
    }

    fun chooseAudio(group: Tracks.Group, index: Int) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
    }

    private fun selectText(match: (Format) -> Boolean): Boolean {
        for (g in player.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) if (match(g.getTrackFormat(i))) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                return true
            }
        }
        return false
    }

    private fun subLabel(s: Subs.Sub) = "${langName(s.lang)} (${s.sourceName})"

    fun stopLivePlayback() {
        if (!vodMode && current?.kids == true) full = false
        zapJob?.cancel()
        stopVlc()
        player.stop()
        stageError = null
    }

    fun toggleLivePlayback() {
        if (!vodMode && current?.kids == true) { full = !full; return }
        if (!vlcActive && player.playbackState == Player.STATE_IDLE) {
            current?.let { playLive(it, playCat) }
        } else {
            togglePlay()
        }
    }

    fun canSeekLive(): Boolean = if (vlcActive) vlc.isSeekable else player.isCurrentMediaItemSeekable

    fun togglePlay() {
        if (vlcActive) { if (vlc.isPlaying) vlc.pause() else vlc.resume(); return }
        if (player.isPlaying) player.pause() else player.play()
    }
    fun seekBy(ms: Long) {
        if (vlcActive) { vlc.time = vlc.time + ms; return }
        player.seekTo((player.currentPosition + ms).coerceAtLeast(0))
    }

    private var vodVariant = 0
    private var vodProbed = false

    /** Other ways to play the same item: as is, other catch-up formats, as HLS, and m3u8 / TS at the provider. */
    private fun variants(m: VodMeta): List<Pair<String, String?>> {
        val base = m.url.ifEmpty { xt?.streamUrl(m.kind, m.id, m.ext) ?: return emptyList() }
        fun mime(u: String) = when {
            u.contains(".m3u8", true) -> MimeTypes.APPLICATION_M3U8
            u.contains(".mpd", true) || u.contains("livedash", true) -> MimeTypes.APPLICATION_MPD
            u.endsWith(".ts", true) -> MimeTypes.VIDEO_MP2T
            else -> null
        }
        val out = mutableListOf(base to mime(base))
        m.alts.forEach { out += it to mime(it) }
        if (m.src != "rec" && !isPrivateTelegram(m.src) && !m.id.startsWith("plusvod:")) out += base to MimeTypes.APPLICATION_M3U8
        if (m.url.isEmpty()) xt?.let { x ->
            if (m.ext != "m3u8") out += x.streamUrl(m.kind, m.id, "m3u8") to MimeTypes.APPLICATION_M3U8
            if (m.ext != "ts") out += x.streamUrl(m.kind, m.id, "ts") to MimeTypes.VIDEO_MP2T
        }
        return out.distinct()
    }

    /** Reads the start of the file to see what the server really returns. */
    private fun probe(url: String, headers: Map<String, String>): String {
        if (url.startsWith("file:")) return "unknown"
        val rq = okhttp3.Request.Builder().url(url).header("User-Agent", Net.PLAYER_UA).header("Range", "bytes=0-4095")
            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        Net.client.newCall(rq).execute().use { r ->
            val b = r.body?.byteStream()?.use { ins ->
                val buf = ByteArray(4096); var n = 0
                while (n < buf.size) { val k = ins.read(buf, n, buf.size - n); if (k <= 0) break; n += k }
                buf.copyOf(n)
            } ?: ByteArray(0)
            val head = String(b, Charsets.ISO_8859_1)
            val ctype = r.header("Content-Type").orEmpty().lowercase()
            return when {
                !r.isSuccessful -> "http:${r.code}"
                head.startsWith("#EXTM3U") || "mpegurl" in ctype -> "hls"
                b.size > 8 && head.substring(4, 8) == "ftyp" -> "mp4"
                b.isNotEmpty() && b[0] == 0x47.toByte() -> "ts"
                "text/html" in ctype || "json" in ctype || head.trimStart().startsWith("<") || head.trimStart().startsWith("{") ->
                    "text:" + String(b, Charsets.UTF_8).replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().take(120)
                else -> "unknown"
            }
        }
    }

    private fun onVodError(e: PlaybackException) {
        val m = vodMeta ?: return
        val parsing = e.errorCode in setOf(
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED, PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )
        val vs = variants(m)
        val subFile = loadedSubs.values.lastOrNull()?.second
        val failed = tr("הקובץ לא מתנגן במכשיר הזה ({0}).", "This file does not play on this device ({0}).", e.errorCodeName)
        if (m.src == TG_NATIVE) {
            if (vs.isNotEmpty() && tryVlc(vs.first().first, emptyMap(), subFile, player.currentPosition)) return
            player.stop(); nativeTelegram.cancelDownload(); stageError = failed; return
        }
        if (m.id.startsWith("plusvod:") && vodVariant + 1 < vs.size) {
            vodVariant++; setVodItem(m, player.currentPosition); return
        }
        if (!parsing || vs.isEmpty()) {
            if (vs.isNotEmpty() && tryVlc(vs.first().first, m.headersFor(vs.first().first), subFile, player.currentPosition)) return
            stageError = failed; return
        }
        val pos = player.currentPosition
        viewModelScope.launch {
            if (!vodProbed && m.alts.isEmpty() && !m.id.startsWith("plusvod:")) {
                vodProbed = true
                val kind = withContext(Dispatchers.IO) { runCatching { probe(vs.first().first, m.headersFor(vs.first().first)) }.getOrDefault("unknown") }
                if (vodMeta !== m) return@launch
                when {
                    kind.startsWith("text:") -> {
                        stageError = tr("השרת של הספק החזיר הודעה במקום וידאו: \"{0}\"\nלפעמים זה קורה כשכל החיבורים המותרים במנוי תפוסים.",
                            "The provider's server returned a message instead of video: \"{0}\"\nThis can happen when all the connections your plan allows are in use.", kind.removePrefix("text:"))
                        return@launch
                    }
                    kind == "http:404" -> { stageError = tr("הקובץ לא נמצא אצל הספק (שגיאה 404).", "The file was not found at the provider (error 404)."); return@launch }
                }
            }
            if (vodVariant + 1 < vs.size) {
                vodVariant++
                setVodItem(m, pos)
            } else if (!tryVlc(vs.first().first, m.headersFor(vs.first().first), subFile, pos)) {
                stageError = if (m.src == "catchup") tr("הספק לא מאפשר לצפות בתוכנית הזאת לאחור.", "The provider does not offer this program for catch-up.") else failed
            }
        }
    }

    private fun setVodItem(m: VodMeta, pos: Long) {
        val vs = variants(m)
        val (url, mime) = vs.getOrNull(vodVariant) ?: vs.firstOrNull() ?: return
        if (vlcActive) { vlc.play(url, m.headersFor(url), loadedSubs.values.lastOrNull()?.second, vlc.time); return }
        applyHeaders(m.headersFor(url))
        val b = MediaItem.Builder().setUri(url)
        if (mime != null) b.setMimeType(mime)
        if (loadedSubs.isNotEmpty()) b.setSubtitleConfigurations(loadedSubs.values.map { (s, f) ->
            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(f))
                .setId("ext-${s.key}").setMimeType(MimeTypes.APPLICATION_SUBRIP).setLanguage(s.lang)
                .setLabel(subLabel(s)).build()
        })
        player.setMediaItem(b.build(), pos)
        player.prepare()
        player.playWhenReady = true
        if (player.playbackState == Player.STATE_BUFFERING) armStreamWatchdog()
    }

    // ------------------------------------------------------------ release updates
    internal var availableUpdate by mutableStateOf<Updates.Release?>(null); private set
    var updatePrompt by mutableStateOf(false)
    var updateBusy by mutableStateOf(false); private set
    var updateStatus by mutableStateOf(""); private set
    internal var updateProgress by mutableStateOf<UpdateProgress?>(null); private set
    private val updatePrefs = app.getSharedPreferences("bool_updates", android.content.Context.MODE_PRIVATE)
    private var updateLastAttempt = 0L
    var settingsFormVersion by mutableIntStateOf(0); private set
    private var pendingApk: File? = null
    private var awaitingInstallPermission = false

    fun checkUpdate(manual: Boolean = false) {
        if (testMode || updateBusy) return
        val now = System.currentTimeMillis()
        if (!manual && now - updateLastAttempt in 0 until 30_000L) return
        updateLastAttempt = now
        updateBusy = true
        if (manual) updateStatus = tr("בודק עדכונים…", "Checking for updates…")
        viewModelScope.launch {
            try {
                availableUpdate = withContext(Dispatchers.IO) { Updates.check() }
                updatePrefs.edit().putLong("checked", now).apply()
                updatePrompt = availableUpdate != null
                updateStatus = if (availableUpdate == null && manual) tr("אין גרסה חדשה זמינה", "No newer release is available") else ""
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) {
                if (manual) updateStatus = tr("לא היה אפשר לבדוק עדכונים", "Could not check for updates")
            } finally { updateBusy = false }
        }
    }

    fun downloadUpdate() {
        val release = availableUpdate ?: return
        if (updateBusy) return
        if (pendingApk?.takeIf { it.name == Updates.apkName(release.version) }?.exists() == true) {
            openInstaller()
            return
        }
        updateBusy = true
        val transfer = UpdateTransfer(release.bytes)
        updateStatus = ""
        updateProgress = transfer.snapshot(android.os.SystemClock.elapsedRealtime())
        viewModelScope.launch {
            val sampleProgress = launch {
                while (isActive) {
                    delay(500)
                    updateProgress = transfer.snapshot(android.os.SystemClock.elapsedRealtime())
                }
            }
            try {
                pendingApk = withContext(Dispatchers.IO) { Updates.downloadAndVerify(ctx, release, transfer) }
                openInstaller()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Updates.SignatureMismatch) { updateStatus = tr("חתימת הגרסה החדשה שונה. לא ניתן להתקין אותה מעל הגרסה הקיימת. יש לגבות הגדרות ולבדוק את הוראות העדכון.", "Signing certificate differs. In-place update is not possible. Back up settings and check the update instructions.") }
            catch (_: Exception) { updateStatus = tr("הורדת העדכון או אימות החתימה נכשלו", "Update download or signature verification failed") }
            finally {
                sampleProgress.cancel()
                updateProgress = null
                updateBusy = false
            }
        }
    }

    private fun openInstaller() {
        val file = pendingApk ?: return
        try {
            if (!ctx.packageManager.canRequestPackageInstalls()) {
                awaitingInstallPermission = true
                updateStatus = tr("אשר ל־BOOLTV PLUS להתקין עדכונים בהגדרות Android", "Allow BOOLTV PLUS to install updates in Android settings")
                Updates.allowInstallation(ctx)
            } else {
                updateStatus = tr("אשר התקנה בחלון Android", "Confirm installation in the Android window")
                Updates.install(ctx, file)
            }
        } catch (_: Exception) { updateStatus = tr("מסך ההתקנה אינו זמין במכשיר הזה", "The installer is unavailable on this device") }
    }

    private fun continueUpdateAfterPermission() {
        if (!awaitingInstallPermission) return
        awaitingInstallPermission = false
        if (ctx.packageManager.canRequestPackageInstalls()) openInstaller()
    }

    // ------------------------------------------------------------ email account and device sync
    private var syncJob: Job? = null
    private var accountJob: Job? = null
    private var accountSession: EmailSync.Session? = null
    private var syncGeneration = 0L
    private var lastAccountCheck: Long? = null
    var accountEntryOpen by mutableStateOf(false)

    fun signInAccount(email: String, password: String, confirmation: String, register: Boolean): Boolean {
        if (!accountConfigured || accountBusy) return false
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()) {
            syncStatus = tr("הזן כתובת מייל תקינה", "Enter a valid email address")
            return false
        }
        if (password.isEmpty() || (register && password.length < 8)) {
            syncStatus = tr("הזן סיסמה. לרישום נדרשים לפחות 8 תווים.", "Enter a password. Registration needs at least 8 characters.")
            return false
        }
        if (register && password != confirmation) {
            syncStatus = tr("הסיסמאות אינן תואמות", "The passwords do not match")
            return false
        }
        val local = snapshot()
        runAccount {
            val (session, backup) = withContext(Dispatchers.IO) {
                val access = emailSync.signIn(email.trim(), password, register)
                val remote = emailSync.read(access)
                val revision = remote?.revision ?: emailSync.write(access, local)
                access.session.copy(revision = revision) to remote?.settings
            }
            if (backup != null) applyRemote(backup)
            prefs.syncDirty = false
            rememberAccount(session)
            accountEntryOpen = false
            if (register) message = tr("נרשמת בהצלחה", "Registration successful")
        }
        return true
    }

    private fun snapshot() = SettingsSnapshot.snapshot(config, favorites, hidden, hiddenChannels, groupChannels)

    private fun applyRemote(o: JSONObject) {
        require(o.optInt("v") == 2) { "Unsupported settings format" }
        val (c, fav, hid) = SettingsSnapshot.apply(o, config)
        val reconnect = c.server != config.server || c.username != config.username || c.password != config.password ||
            c.playlists != config.playlists || c.xmltvUrls != config.xmltvUrls || c.useProviderXmltv != config.useProviderXmltv
        favorites = fav
        hidden = hid
        hiddenChannels = SettingsSnapshot.hiddenChannels(o)
        groupChannels = o.optBoolean("group")
        prefs.favorites = fav
        prefs.hidden = hid
        prefs.hiddenChannels = hiddenChannels
        prefs.groupChannels = groupChannels
        prefs.save(c)
        config = c
        applyLocale()
        rebuildVisible()
        refreshWeather()
        refreshNews()
        if (reconnect || (current == null && c.configured)) {
            stopVlc()
            player.stop()
            current = null
            if (c.configured) {
                showSettings = false
                boot()
            } else {
                showSettings = true
            }
        }
        settingsFormVersion++
        message = tr("ההגדרות שוחזרו מהחשבון", "Settings restored from your account")
    }

    private fun rememberAccount(session: EmailSync.Session) {
        emailSync.remember(session)
        accountSession = session
        accountEmail = session.email
        syncStatus = tr("מסונכרן עם {0}", "Synced with {0}", session.email)
    }

    private fun runAccount(work: suspend () -> Unit) {
        if (accountBusy) return
        accountBusy = true
        syncStatus = tr("מתחבר ומסנכרן…", "Connecting and syncing…")
        accountJob = viewModelScope.launch {
            try {
                work()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val code = (e as? EmailSync.Failure)?.code
                syncStatus = when (code) {
                    "EMAIL_EXISTS" -> tr("כבר יש חשבון לכתובת הזאת. בחר כניסה.", "An account already exists. Choose Sign in.")
                    "INVALID_LOGIN_CREDENTIALS", "EMAIL_NOT_FOUND", "INVALID_PASSWORD" ->
                        tr("המייל או הסיסמה שגויים", "The email or password is incorrect")
                    "SYNC_CONFLICT" -> tr("ההגדרות בענן השתנו במכשיר אחר. השינויים המקומיים נשמרו. אפשר לשחזר מהענן.",
                        "Another device changed the cloud settings. Local changes were kept. You can restore from the cloud.")
                    "UNREADABLE_BACKUP" -> tr("המכשיר לא הצליח לפענח את הגיבוי עם הסיסמה הזאת", "This password could not decrypt the backup")
                    else -> tr("ההתחברות או הסנכרון נכשלו ({0})", "Sign-in or sync failed ({0})", code ?: "NETWORK")
                }
            } finally {
                accountBusy = false
            }
        }
    }

    fun syncAccount(restore: Boolean = false, silent: Boolean = false) {
        if (!accountConfigured || testMode || accountBusy) return
        val existing = accountSession
        if (existing == null && !emailSync.hasSession()) return
        val dirty = prefs.syncDirty
        val generation = syncGeneration
        val local = snapshot()
        runAccount {
            val stored = existing ?: withContext(Dispatchers.IO) { emailSync.restoreSession() }
                ?: throw EmailSync.Failure("INVALID_SESSION")
            accountSession = stored
            accountEmail = stored.email
            val (session, remote) = withContext(Dispatchers.IO) {
                val access = emailSync.refresh(stored)
                val cloud = emailSync.read(access)
                val revision = when {
                    restore -> cloud?.revision ?: throw EmailSync.Failure("NO_BACKUP")
                    dirty -> {
                        if (cloud?.revision != stored.revision) throw EmailSync.Failure("SYNC_CONFLICT")
                        emailSync.write(access, local)
                    }
                    else -> cloud?.revision ?: emailSync.write(access, local)
                }
                access.session.copy(revision = revision) to cloud
            }
            if ((!dirty || restore) && remote != null && (restore || remote.revision != stored.revision)) {
                if (generation != syncGeneration) throw EmailSync.Failure("SYNC_CONFLICT")
                applyRemote(remote.settings)
            }
            if (generation == syncGeneration) prefs.syncDirty = false
            rememberAccount(session)
            if (silent && !dirty && remote?.revision == stored.revision) syncStatus = ""
            if (prefs.syncDirty) pushSyncLater()
        }
    }

    private fun pushSyncLater() {
        if (accountEmail == null || testMode) return
        syncGeneration++
        prefs.syncDirty = true
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            delay(3000)
            accountJob?.join()
            syncAccount()
        }
    }

    fun signOutAccount() {
        if (accountBusy) return
        syncJob?.cancel()
        emailSync.forget()
        accountSession = null
        accountEmail = null
        prefs.syncDirty = false
        syncStatus = tr("התנתקת. ההגדרות נשארו במכשיר.", "Signed out. Settings stay on this device.")
    }

    override fun onCleared() {
        cancelNativeTelegramPlay()
        nativeTelegram.close()
        if (vlcLazy.isInitialized()) vlc.release()
        player.release()
        super.onCleared()
    }
}
