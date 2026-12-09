package com.bool.iptv

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

private val dim = Color(0xEB060A12)

/** A short menu: long press on a channel or category, the Menu key, or OK in full screen. */
@Composable
fun OptionsDialog(vm: AppVm, o: OptionsState) {
    BackHandler { vm.options = null }
    val fr = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(dim).onBackKey { vm.options = null }, contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(24.dp).background(Surface1, RoundedCornerShape(16.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(o.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            o.items.forEachIndexed { i, (label, action) ->
                FocusCard({ vm.options = null; action() }, (if (i == 0) Modifier.focusRequester(fr) else Modifier).fillMaxWidth()) {
                    Text(label, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().background(Surface2).padding(14.dp))
                }
            }
            FocusCard({ vm.options = null }, Modifier.fillMaxWidth()) {
                Text(tr("סגירה", "Close"), color = Muted, modifier = Modifier.fillMaxWidth().padding(14.dp))
            }
        }
    }
    LaunchedEffect(o) { delay(120); runCatching { fr.requestFocus() } }
}

/** The guide of a channel: days back (catch-up, when the provider keeps an archive) and ahead (recordings). */
@Composable
fun GuideScreen(vm: AppVm, g: GuideState) {
    BackHandler { vm.guide = null }
    val ch = g.ch
    val now = System.currentTimeMillis() / 1000
    val dayFmt = remember(I18n.code) { SimpleDateFormat("EEE d/M", I18n.locale).apply { timeZone = appZone } }
    val days = remember(g.progs) {
        g.progs.orEmpty().groupBy { dayKey(it.start) }.toSortedMap()
    }
    val today = dayKey(now)
    var day by remember(g.progs) { mutableStateOf(if (days.containsKey(today)) today else days.keys.lastOrNull() ?: today) }
    val list = days[day].orEmpty()
    val listState = rememberLazyListState()
    val fr = remember { FocusRequester() }
    val backFr = remember { FocusRequester() }
    val nowIdx = list.indexOfFirst { it.start <= now && it.end > now }.let { if (it < 0) list.indexOfFirst { it.start > now } else it }.coerceAtLeast(0)
    Box(Modifier.fillMaxSize().background(Bg).safeDrawingPadding().onBackKey { vm.guide = null }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Pill(tr("חזרה", "Back"), modifier = Modifier.focusRequester(backFr)) { vm.guide = null }
                LogoPlate(vm.logosOf(ch), vm.titleOf(ch), Modifier.size(80.dp, 45.dp))
                Column(Modifier.weight(1f)) {
                    Text(vm.titleOf(ch), fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(if (ch.kids) tr("לוח וירטואלי · YouTube · ללא הקלטות", "Virtual schedule · YouTube · no recording") else if (ch.archiveDays > 0) tr("צפייה לאחור: {0} ימים אחורה", "Catch-up: {0} days back", ch.archiveDays)
                        else tr("הספק לא שומר ארכיון לערוץ הזה. אפשר להקליט תוכניות עתידיות.", "The provider keeps no archive for this channel. Upcoming programs can be recorded."),
                        color = Muted, fontSize = 14.sp)
                }
            }
            if (days.size > 1) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(days.keys.toList()) { k ->
                    val sel = k == day
                    FocusCard({ day = k }, shape = RoundedCornerShape(50)) {
                        Text(if (k == today) tr("היום", "Today") else dayFmt.format(Date(k * 1000)), fontWeight = FontWeight.Bold, color = if (sel) Bg else TextC,
                            modifier = Modifier.background(if (sel) TextC else Surface2).padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                }
            }
            when {
                g.progs == null -> Text(tr("טוען לוח שידורים…", "Loading the TV guide…"), color = Muted)
                g.progs.isEmpty() -> Text(g.error ?: tr("אין לוח שידורים לערוץ הזה", "No TV guide for this channel"), color = Muted)
                else -> LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 40.dp)) {
                    itemsIndexed(list, key = { _, p -> p.start }) { i, p ->
                        val past = p.end <= now
                        val live = p.start <= now && p.end > now
                        val catchup = vm.canCatchup(ch, p)
                        val action: () -> Unit = when {
                            catchup -> { { vm.playCatchup(ch, p) } }
                            live -> { { vm.guide = null; vm.playLive(ch, vm.playCat); vm.full = true } }
                            !past && !ch.kids -> { { vm.record(ch, p.title, p.start * 1000, p.end * 1000) } }
                            else -> { {} }
                        }
                        FocusCard(action, (if (i == nowIdx) Modifier.focusRequester(fr) else Modifier).fillMaxWidth(),
                            onLongClick = if (!past && !ch.kids) ({ vm.record(ch, p.title, p.start * 1000, p.end * 1000) }) else null) {
                            Row(Modifier.fillMaxWidth().background(if (live) Surface2 else Surface1).padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("${hhmm(p.start)}–${hhmm(p.end)}", color = if (live) Tally else Muted, fontWeight = FontWeight.Bold, modifier = Modifier.width(110.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (past && !catchup) Muted else TextC)
                                    if (p.desc.isNotBlank()) Text(p.desc, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Text(when {
                                    catchup && live -> tr("⟲ מההתחלה", "⟲ Start over")
                                    catchup -> tr("⟲ צפייה", "⟲ Watch")
                                    live -> tr("● חי", "● Live")
                                    !past && !ch.kids -> tr("● הקלטה", "● Record")
                                    else -> ""
                                }, color = if (catchup) FocusC else if (live) Tally else Soft, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(g.progs, day) {
        delay(150)
        if (list.isNotEmpty()) { runCatching { listState.scrollToItem((nowIdx - 2).coerceAtLeast(0)) }; delay(50); runCatching { fr.requestFocus() } }
        else runCatching { backFr.requestFocus() }
    }
}

private fun dayKey(sec: Long): Long {
    val c = Calendar.getInstance(appZone)
    c.timeInMillis = sec * 1000
    c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    return c.timeInMillis / 1000
}

/** Scheduled and finished recordings. */
@Composable
fun RecordingsScreen(vm: AppVm) {
    BackHandler { vm.recordingsOpen = false }
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val list = remember(Recorder.version, tick) { Recorder.all(ctx).sortedByDescending { it.start } }
    val fr = remember { FocusRequester() }
    val fmt = remember(I18n.code) { SimpleDateFormat("EEE d/M HH:mm", I18n.locale).apply { timeZone = appZone } }
    LaunchedEffect(Unit) { while (true) { delay(5000); tick++ } }
    Box(Modifier.fillMaxSize().background(Bg).safeDrawingPadding().onBackKey { vm.recordingsOpen = false }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Pill(tr("חזרה", "Back"), modifier = Modifier.focusRequester(fr)) { vm.recordingsOpen = false }
                    Text(tr("הקלטות", "Recordings"), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
                Text(tr("כדי להקליט: לחיצה ארוכה על ערוץ (או OK בזמן צפייה) ← הקלטה, או מתוך לוח השידורים.",
                    "To record: long press a channel (or OK while watching) → Record, or pick a program in the TV guide."),
                    color = Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                vm.current?.takeIf { !it.radio }?.let { ch ->
                    Row(Modifier.padding(top = 8.dp)) { Pill(tr("הקלטה חדשה: {0}", "New recording: {0}", vm.titleOf(ch)), primary = true) { vm.recordDialog = ch } }
                }
                if (!Recorder.canExact(ctx)) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("כדי שהקלטות יתחילו בזמן, צריך לאשר \"התראות ותזכורות\".", "For recordings to start on time, allow \"Alarms & reminders\"."), color = Tally, fontSize = 14.sp)
                    Pill(tr("אישור", "Allow")) { vm.exactAlarmUi?.invoke() }
                }
            }
            if (list.isEmpty()) item { Text(tr("אין הקלטות עדיין", "No recordings yet"), color = Muted) }
            items(list, key = { it.id }) { r ->
                val status = when (r.status) {
                    "scheduled" -> tr("מתוזמנת", "Scheduled")
                    "recording" -> tr("● מקליט עכשיו", "● Recording now")
                    "done" -> tr("מוכנה", "Ready")
                    "failed" -> tr("נכשלה", "Failed") + (if (r.note.isNotBlank()) " (${r.note})" else "")
                    "missed" -> tr("הוחמצה", "Missed")
                    else -> tr("בוטלה", "Cancelled")
                }
                Row(Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${Names.cleanTitle(Names.splitPrefix(r.channelName).second)} · ${fmt.format(Date(r.start))}–${hhmm(r.end / 1000)} · $status" +
                            (if (r.bytes > 0) " · ${r.bytes / (1024 * 1024)} MB" else ""), color = if (r.status == "recording") Tally else Muted, fontSize = 13.sp)
                    }
                    if (r.status == "done") Pill(tr("צפייה", "Watch"), primary = true) { vm.playRecording(r) }
                    if (r.active) Pill(if (r.status == "recording") tr("עצירה", "Stop") else tr("ביטול", "Cancel")) { Recorder.cancel(ctx, r.id) }
                    else Pill(tr("מחיקה", "Delete")) { Recorder.delete(ctx, r.id) }
                }
            }
        }
    }
    LaunchedEffect(Unit) { delay(150); runCatching { fr.requestFocus() } }
}

/** Show or hide categories (live, movies, series). */
@Composable
fun ManageCategoriesScreen(vm: AppVm) {
    BackHandler { vm.manageCatsOpen = false }
    var kind by remember { mutableStateOf(CatKind.LIVE) }
    val fr = remember { FocusRequester() }
    val cats = vm.allCategories(kind)
    Box(Modifier.fillMaxSize().background(Bg).safeDrawingPadding().onBackKey { vm.manageCatsOpen = false }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(32.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Pill(tr("חזרה", "Back"), modifier = Modifier.focusRequester(fr)) { vm.manageCatsOpen = false }
                    Text(tr("ניהול קטגוריות", "Manage categories"), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
                Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill(tr("ערוצים", "Channels"), primary = kind == CatKind.LIVE) { kind = CatKind.LIVE }
                    Pill(tr("סרטים", "Movies"), primary = kind == CatKind.VOD) { kind = CatKind.VOD }
                    Pill(tr("סדרות", "Series"), primary = kind == CatKind.SERIES) { kind = CatKind.SERIES }
                }
                Text(tr("OK מסתיר או מחזיר קטגוריה.", "OK hides or shows a category."), color = Muted, fontSize = 14.sp)
            }
            items(cats, key = { kind.name + it.id }) { c ->
                val hidden = vm.isHidden(kind, c)
                FocusCard({ vm.setHidden(kind, c, !hidden) }, Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().background(Surface1).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(12.dp).background(if (hidden) Line else Tally, CircleShape))
                        Text(Names.cleanCat(c.name), modifier = Modifier.weight(1f), color = if (hidden) Muted else TextC, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (hidden) tr("מוסתרת", "Hidden") else tr("מוצגת", "Shown"), color = Muted, fontSize = 13.sp)
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { delay(150); runCatching { fr.requestFocus() } }
}

/** Choose the app language: the device language, or any other. */
@Composable
fun LanguageScreen(vm: AppVm) {
    BackHandler { vm.langOpen = false }
    val fr = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(dim).safeDrawingPadding().onBackKey { vm.langOpen = false }, contentAlignment = Alignment.Center) {
        LazyColumn(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(24.dp).background(Surface1, RoundedCornerShape(16.dp)),
            contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text(tr("שפה", "Language"), fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp)) }
            item {
                FocusCard({ vm.setLanguage("") }, Modifier.focusRequester(fr).fillMaxWidth()) {
                    Text(tr("לפי שפת המכשיר ({0})", "Device language ({0})", I18n.lang(I18n.deviceLang()).native), fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().background(if (vm.config.lang.isBlank()) Surface2 else Surface1).padding(14.dp))
                }
            }
            items(I18n.LANGS) { l ->
                FocusCard({ vm.setLanguage(l.code) }, Modifier.fillMaxWidth()) {
                    Text(l.native, modifier = Modifier.fillMaxWidth().background(if (vm.config.lang == l.code) Surface2 else Surface1).padding(14.dp))
                }
            }
        }
    }
    LaunchedEffect(Unit) { delay(120); runCatching { fr.requestFocus() } }
}

/**
 * Where the user is: detected from the network, or chosen by city. Shown on the first run, and from Settings.
 * The first run also offers the language (the device language is already selected).
 */
@Composable
fun PlaceScreen(vm: AppVm, firstRun: Boolean) {
    if (!firstRun) BackHandler { vm.placeOpen = false }
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var detected by remember { mutableStateOf<Place?>(null) }
    var status by remember { mutableStateOf("") }
    val fr = remember { FocusRequester() }
    val searchFr = remember { FocusRequester() }
    val lang = vm.config.appLang
    LaunchedEffect(Unit) {
        if (AppVm.testMode) return@LaunchedEffect
        status = tr("מזהה מיקום…", "Detecting your location…")
        val r = withContext(Dispatchers.IO) { runCatching { Geo.detect(lang) } }
        detected = r.getOrNull()
        status = if (r.isSuccess) "" else tr("לא הצלחתי לזהות מיקום. חפשו עיר.", "Could not detect the location. Search for a city.")
    }
    LaunchedEffect(q) {
        if (q.trim().length < 2) { results = emptyList(); return@LaunchedEffect }
        delay(400)
        results = withContext(Dispatchers.IO) { runCatching { Geo.search(q, lang) }.getOrDefault(emptyList()) }
    }
    Box(Modifier.fillMaxSize().background(Bg).safeDrawingPadding().then(if (firstRun) Modifier else Modifier.onBackKey { vm.placeOpen = false }), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxWidth(), contentPadding = PaddingValues(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                if (firstRun) { BrandMark(40); Spacer(Modifier.height(10.dp)) }
                Text(if (firstRun) tr("ברוכים הבאים", "Welcome") else tr("מיקום", "Location"), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(tr("איפה אתם? המיקום קובע מזג אוויר, שעה ותאריך, צלזיוס או פרנהייט, חדשות ולוח שידורים.",
                    "Where are you? The location sets the weather, time and date, Celsius or Fahrenheit, news and the TV guide."), color = Soft)
            }
            if (firstRun) item {
                Pill(tr("יש לי חשבון BoolTV Plus", "I have a BoolTV Plus account")) { vm.accountEntryOpen = true }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("שפה:", "Language:"), color = Muted)
                    Pill(I18n.lang(lang).native) { vm.langOpen = true }
                }
            }
            item {
                val d = detected
                if (d != null) FocusCard({ vm.useNetworkLocation(d) }, Modifier.focusRequester(fr).fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().background(Surface2).padding(16.dp)) {
                        Text(tr("📍 המיקום שזוהה: {0}", "📍 Detected: {0}", d.label), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(tr("השתמש במיקום אוטומטי לפי הרשת", "Use automatic network location"), color = Muted, fontSize = 13.sp)
                    }
                } else if (status.isNotEmpty()) Text(status, color = Muted)
            }
            item { Field(tr("או חפשו עיר", "Or search for a city"), q, { q = it }, modifier = Modifier.focusRequester(searchFr)) }
            items(results) { p ->
                FocusCard({ vm.setPlace(p) }, Modifier.fillMaxWidth()) {
                    Text(p.label, modifier = Modifier.fillMaxWidth().background(Surface1).padding(14.dp))
                }
            }
            if (!firstRun) item { Pill(tr("ביטול", "Cancel")) { vm.placeOpen = false } }
        }
    }
    LaunchedEffect(detected) { delay(150); if (detected != null) runCatching { fr.requestFocus() } else runCatching { searchFr.requestFocus() } }
}

/** Record between a start and an end time chosen with the remote (steps of 5 / 15 minutes, hours and days). */
@Composable
fun RecordDialog(vm: AppVm, ch: Channel) {
    BackHandler { vm.recordDialog = null }
    val step = 5 * 60_000L
    val first = remember { ((System.currentTimeMillis() / step) + 1) * step }
    var start by remember { mutableStateOf(first) }
    var end by remember { mutableStateOf(first + 3600_000L) }
    var title by remember { mutableStateOf(vm.titleOf(ch)) }
    val fmt = remember(I18n.code) { SimpleDateFormat("EEE d/M  HH:mm", I18n.locale).apply { timeZone = appZone } }
    val fr = remember { FocusRequester() }
    val context = LocalContext.current
    val phone = !AppVm.isTv
    fun changeStart(value: Long) {
        val duration = end - start
        start = value.coerceAtLeast(first - step)
        end = start + duration
    }
    fun changeEnd(value: Long) {
        end = value.coerceAtLeast(start + step)
    }

    @Composable
    fun Pickers(label: String, value: Long, update: (Long) -> Unit) {
        val calendar = Calendar.getInstance(appZone).apply { timeInMillis = value }
        val date = SimpleDateFormat("EEE d/M/yyyy", I18n.locale).apply { timeZone = appZone }
        val time = SimpleDateFormat("HH:mm", I18n.locale).apply { timeZone = appZone }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            androidx.compose.material3.OutlinedButton(
                onClick = {
                    DatePickerDialog(context, { _, y, m, d ->
                        calendar.set(Calendar.DAY_OF_MONTH, 1)
                        calendar.set(Calendar.YEAR, y)
                        calendar.set(Calendar.MONTH, m)
                        calendar.set(Calendar.DAY_OF_MONTH, d)
                        update(calendar.timeInMillis)
                    }, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH)).show()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("תאריך: {0}", "Date: {0}", date.format(Date(value)))) }
            androidx.compose.material3.OutlinedButton(
                onClick = {
                    TimePickerDialog(context, { _, hour, minute ->
                        calendar.set(Calendar.HOUR_OF_DAY, hour)
                        calendar.set(Calendar.MINUTE, minute)
                        calendar.set(Calendar.SECOND, 0)
                        calendar.set(Calendar.MILLISECOND, 0)
                        update(calendar.timeInMillis)
                    }, calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), true).show()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("שעה: {0}", "Time: {0}", time.format(Date(value)))) }
        }
    }
    @Composable
    fun Stepper(label: String, value: Long, set: (Long) -> Unit, withDays: Boolean, first: Boolean = false) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("$label:  ${fmt.format(Date(value))}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            // all the buttons stay on screen, also on a narrow phone
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val steps = (if (withDays) listOf(-86_400_000L to tr("−יום", "−day")) else emptyList()) + listOf(
                    -3600_000L to tr("−שעה", "−1h"), -15 * 60_000L to "−15′", -5 * 60_000L to "−5′",
                    5 * 60_000L to "+5′", 15 * 60_000L to "+15′", 3600_000L to tr("+שעה", "+1h"),
                ) + (if (withDays) listOf(86_400_000L to tr("+יום", "+day")) else emptyList())
                steps.forEachIndexed { i, (d, t) ->
                    Pill(t, modifier = if (first && i == steps.size / 2) Modifier.focusRequester(fr) else Modifier) { set(value + d) }
                }
            }
        }
    }
    Box(
        Modifier.fillMaxSize().background(dim).safeDrawingPadding().imePadding().onBackKey { vm.recordDialog = null },
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(if (phone) 8.dp else 16.dp)
            .background(Surface1, RoundedCornerShape(16.dp))
            .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(if (phone) 12.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (phone) 10.dp else 16.dp)) {
            Text(tr("הקלטה: {0}", "Recording: {0}", vm.titleOf(ch)), fontSize = 24.sp, fontWeight = FontWeight.Bold)
            if (phone) {
                Pickers(tr("התחלה", "Start"), start, ::changeStart)
                Pickers(tr("סיום", "End"), end, ::changeEnd)
            } else {
                Stepper(tr("התחלה", "Start"), start, ::changeStart, true, first = true)
                Stepper(tr("סיום", "End"), end, ::changeEnd, false)
            }
            Text(tr("משך: {0} דקות", "Length: {0} minutes", (end - start) / 60_000), color = Muted)
            Field(tr("שם ההקלטה", "Recording name"), title, { title = it })
            val schedule = {
                vm.recordDialog = null
                vm.record(ch, title.ifBlank { vm.titleOf(ch) }, start, end)
            }
            if (phone) {
                androidx.compose.material3.Button(onClick = schedule, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("תזמון ההקלטה", "Schedule"))
                }
                androidx.compose.material3.OutlinedButton(onClick = { vm.recordDialog = null }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("ביטול", "Cancel"))
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Pill(tr("תזמון ההקלטה", "Schedule"), primary = true, onClick = schedule)
                    Pill(tr("ביטול", "Cancel")) { vm.recordDialog = null }
                }
            }
        }
    }
    LaunchedEffect(phone) { if (!phone) { delay(150); runCatching { fr.requestFocus() } } }
}
