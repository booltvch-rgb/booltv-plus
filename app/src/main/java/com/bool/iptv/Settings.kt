package com.bool.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(vm: AppVm) {
    val c = vm.config
    val tg = vm.telegramConnection
    var tgEndpoint by remember(tg) { mutableStateOf(tg?.endpoint.orEmpty()) }
    var tgToken by remember(tg) { mutableStateOf("") }
    BackHandler { vm.showSettings = false }
    var server by remember(c.server) { mutableStateOf(c.server) }
    var user by remember(c.username) { mutableStateOf(c.username) }
    var pass by remember { mutableStateOf("") }
    var osk by remember { mutableStateOf("") }
    var osUser by remember { mutableStateOf(c.osUser) }
    var osPass by remember { mutableStateOf("") }
    var langs by remember { mutableStateOf(c.subLangs) }
    var xmltv by remember(c.xmltvUrls) { mutableStateOf(c.xmltvUrls.joinToString("\n")) }
    var prov by remember { mutableStateOf(c.useProviderXmltv) }
    var problem by remember { mutableStateOf<String?>(null) }
    var newsOn by remember { mutableStateOf(c.newsOn) }
    var backups by remember { mutableStateOf(c.backupServers.joinToString("\n")) }
    var playlists by remember(c.playlists) { mutableStateOf(c.playlists) }
    val kept = tr("שמור. השאירו ריק כדי לא לשנות", "Saved. Leave empty to keep it")
    // setup from a phone: the small server runs only while this screen is open
    var phoneUrl by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        phoneUrl = vm.remoteSetup.start()
        onDispose { vm.remoteSetup.stop() }
    }
    val h2 = Modifier.padding(top = 12.dp)

    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) { BrandMark(30); Text("   " + tr("הגדרות", "Settings"), fontSize = 22.sp, color = Muted) }
            vm.account?.let { AccountCard(it) }
            AccountCardSettings(vm)
            phoneUrl?.let { PhoneSetupCard(it, vm.remoteSetup.pin) }

            Text(tr("שפה ומיקום", "Language and location"), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = h2)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill(tr("שפה: {0}", "Language: {0}", if (c.lang.isBlank()) tr("לפי המכשיר ({0})", "Device ({0})", I18n.lang(I18n.deviceLang()).native) else I18n.lang(c.lang).native)) { vm.langOpen = true }
                Pill(tr("מיקום: {0}", "Location: {0}", c.place?.label ?: tr("לא הוגדר", "not set"))) { vm.placeOpen = true }
            }
            Text(tr("המיקום קובע את מזג האוויר, השעה והתאריך, צלזיוס או פרנהייט, החדשות ולוח השידורים של המדינה.",
                "The location sets the weather, time and date, Celsius or Fahrenheit, the news and the country's TV guide."), color = Muted, fontSize = 14.sp)

            Text(tr("ספק Xtream Codes", "Xtream Codes provider"), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = h2)
            Field(tr("כתובת השרת", "Server address"), server, { server = it }, placeholder = "http://example.com:8080")
            Field(tr("שם משתמש", "User name"), user, { user = it })
            Field(tr("סיסמה", "Password"), pass, { pass = it }, secret = true, placeholder = if (c.password.isNotEmpty()) kept else "")
            Field(tr("כתובות גיבוי לשרת, כתובת בכל שורה", "Backup server addresses, one per line"), backups, { backups = it }, single = false, placeholder = "http://backup.example.com:8080")
            Text(tr("כשהשרת הראשי לא עונה או שערוץ לא מתנגן, האפליקציה מנסה את כתובות הגיבוי. כתובת שעבדה הופכת לראשית.",
                "When the main server does not answer or a channel does not play, the app tries the backup addresses. One that works becomes the main one."), color = Muted, fontSize = 14.sp)

            Text(tr("רשימות ניגון נוספות", "Additional playlists"), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = h2)
            PlaylistEditor(playlists) { playlists = it }

            Text(tr("Telegram · חיבור ישיר במכשיר", "Telegram · direct device connection"), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = h2)
            NativeTelegramSettings(vm)
            Text(tr("מחבר Telegram ישן (אופציונלי)", "Legacy Telegram bridge (optional)"), fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = h2)
            Text(tr("חבר חשבון באמצעות מחבר Telegram במחשב שבשליטתך. יופיעו רק קובצי וידאו מהשיחות שבחרת ושמותר לך לצפות בהם. אין להזין כאן את סיסמת Telegram.", "Connect through a Telegram bridge on your own computer. Only videos in selected authorized conversations are shown. Do not enter your Telegram password here."), color = Muted, fontSize = 14.sp)
            Field(tr("כתובת HTTPS של המחבר", "Bridge HTTPS address"), tgEndpoint, { tgEndpoint = it }, placeholder = "https://my-bridge.example.com")
            Field(tr("מפתח המחבר", "Bridge access token"), tgToken, { tgToken = it }, secret = true, placeholder = if (tg != null) kept else "")
            if (vm.telegramStatus.isNotBlank()) Text(vm.telegramStatus, color = Muted, fontSize = 14.sp)
            if (tg != null || tgEndpoint.isNotBlank()) Pill(tr("נתק Telegram", "Disconnect Telegram")) { tgEndpoint = ""; tgToken = ""; if (vm.saveTelegram("", "")) vm.boot() }
            Text(tr("ערוצים וקטגוריות", "Channels and categories"), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = h2)
            Pill(tr("ניהול קטגוריות ({0} מוסתרות)", "Manage categories ({0} hidden)", vm.hidden.size)) { vm.manageCatsOpen = true }
            Pill(tr("ערוצים מוסתרים ({0})", "Hidden channels ({0})", vm.hiddenChannels.size)) { vm.manageChannelsOpen = true }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(vm.groupChannels, vm::setGrouping)
                Text(tr("קבץ מקורות של אותו ערוץ בקטגוריה", "Group sources of the same channel within a category"))
            }
            Pill(tr("הקלטות", "Recordings")) { vm.recordingsOpen = true }

            Text(tr("כתוביות", "Subtitles"), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = h2)
            Text(tr("כתוביות בשפת האפליקציה נבחרות אוטומטית. כשאין, האפליקציה מתרגמת כתוביות משפה אחרת.",
                "Subtitles in the app language are chosen automatically. When there are none, the app translates subtitles from another language."), color = Muted, fontSize = 14.sp)
            Field(tr("מפתח OpenSubtitles", "OpenSubtitles key"), osk, { osk = it }, secret = true, placeholder = if (c.osKey.isNotEmpty()) kept else tr("לא חובה", "optional"))
            Field(tr("שם משתמש ב-OpenSubtitles", "OpenSubtitles user name"), osUser, { osUser = it }, placeholder = tr("לא חובה", "optional"))
            Field(tr("סיסמה ב-OpenSubtitles", "OpenSubtitles password"), osPass, { osPass = it }, secret = true, placeholder = if (c.osPass.isNotEmpty()) kept else tr("לא חובה", "optional"))
            Field(tr("שפות כתוביות לפי סדר (ריק = שפת האפליקציה ואז אנגלית)", "Subtitle languages in order (empty = app language, then English)"), langs, { langs = it }, placeholder = "${c.appLang},en")

            Text(tr("לוח שידורים", "TV guide"), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = h2)
            Field(tr("מקורות XMLTV נוספים, כתובת בכל שורה", "More XMLTV sources, one per line"), xmltv, { xmltv = it }, single = false)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(prov, { prov = it })
                Text(tr("להוריד גם את לוח השידורים המלא של הספק (כבד במכשירים חלשים)", "Also download the provider's full guide (heavy on weak devices)"))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(newsOn, { newsOn = it })
                Text(tr("להציג מבזקים (בעברית: ynet, וואלה כגיבוי)", "Show news (Hebrew: ynet, Walla backup; other languages: Google News)"))
            }
            Text(tr("מקורות תוכן", "Content sources"), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = h2)
            Pill(tr("רענון מקורות", "Refresh sources")) { vm.showSettings = false; vm.boot() }
            SupportCard()
            problem?.let { Text(it, color = Tally) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                Pill(tr("שמירה וחיבור", "Save and connect"), primary = true) {
                    val password = pass.ifBlank { if (server.isBlank()) "" else c.password }
                    val n = c.copy(
                        server = server.trim(), username = user.trim(), password = password,
                        osKey = osk.trim().ifBlank { c.osKey }, subLangs = langs.trim(),
                        xmltvUrls = xmltv.lines().map { it.trim() }.filter { it.isNotEmpty() }, useProviderXmltv = prov,
                        osUser = osUser.trim(), osPass = osPass.ifBlank { if (osUser.isBlank()) "" else c.osPass },
                        newsOn = newsOn, backupServers = backups.lines().map { it.trim() }.filter { it.isNotEmpty() },
                        playlists = playlists,
                    )
                    if (listOf(n.server, n.username, n.password).any { it.isNotBlank() } && !n.hasMain) { problem = tr("יש להשלים את פרטי Xtream או להשאיר את כולם ריקים.", "Complete Xtream credentials or leave all fields empty."); return@Pill }
                    if (!vm.saveTelegram(tgEndpoint, tgToken)) { problem = tr("יש להזין כתובת HTTPS ומפתח מחבר תקין, או להשאיר את שניהם ריקים.", "Enter a valid HTTPS bridge address and token, or leave both blank."); return@Pill }
                    vm.saveSettings(n)
                }
                Pill(tr("ביטול", "Cancel")) { vm.showSettings = false }
            }
        }
    }
}

/** Additional playlists: the list, and a small form to add one (M3U, or another Xtream account). */
@Composable
private fun PlaylistEditor(list: List<Playlist>, onChange: (List<Playlist>) -> Unit) {
    list.forEachIndexed { i, p ->
        Row(Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(10.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(p.name.ifBlank { tr("רשימה {0}", "Playlist {0}", i + 1) }, fontWeight = FontWeight.Bold)
                Text(if (p.xtream) "Xtream · ${p.server} · ${p.user}" else "M3U · ${p.url}", color = Muted, fontSize = 13.sp, maxLines = 1)
            }
            Pill(tr("הסרה", "Remove")) { onChange(list.filterIndexed { k, _ -> k != i }) }
        }
    }
    var kind by remember { mutableStateOf("m3u") }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var srv by remember { mutableStateOf("") }
    var usr by remember { mutableStateOf("") }
    var pwd by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().border(1.dp, Line, RoundedCornerShape(12.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("הוספת רשימה", "Add a playlist"), fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill(tr("רשימת M3U", "M3U playlist"), primary = kind == "m3u") { kind = "m3u" }
            Pill(tr("חשבון Xtream נוסף", "Another Xtream account"), primary = kind == "xtream") { kind = "xtream" }
        }
        Field(tr("שם", "Name"), name, { name = it }, placeholder = tr("למשל: ספק נוסף", "e.g. Second provider"))
        if (kind == "m3u") {
            Field(tr("כתובת הרשימה (M3U)", "Playlist address (M3U)"), url, { url = it }, placeholder = "http://…/playlist.m3u")
            Field(tr("כתובת לוח שידורים (XMLTV, לא חובה)", "TV guide address (XMLTV, optional)"), epg, { epg = it })
        } else {
            Field(tr("כתובת השרת", "Server address"), srv, { srv = it }, placeholder = "http://example.com:8080")
            Field(tr("שם משתמש", "User name"), usr, { usr = it })
            Field(tr("סיסמה", "Password"), pwd, { pwd = it }, secret = true)
        }
        Pill(tr("הוספה", "Add"), primary = true) {
            val p = Playlist(name.trim(), kind, url.trim(), epg.trim(), srv.trim(), usr.trim(), pwd)
            if (p.valid) { onChange(list + p); name = ""; url = ""; epg = ""; srv = ""; usr = ""; pwd = "" }
        }
        Text(tr("הערוצים של כל רשימה מופיעים כקטגוריות עם שם הרשימה. לחצו \"שמירה וחיבור\" כדי לטעון אותן.",
            "Each playlist's channels appear as categories with the playlist's name. Press \"Save and connect\" to load them."), color = Muted, fontSize = 13.sp)
    }
}

/**
 * שדה טקסט שמתאים לשלט: מעבר בין שדות בחיצים לא פותח מקלדת. המקלדת נפתחת רק בלחיצה על OK,
 * ונסגרת כשיוצאים מהשדה בחץ למעלה או למטה. במגע (טלפון) השדה מתנהג כרגיל.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, secret: Boolean = false, placeholder: String = "", single: Boolean = true, modifier: Modifier = Modifier, email: Boolean = false, revealSecret: Boolean = false) {
    val remote = androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Keyboard
    var editing by remember { mutableStateOf(false) }
    val kb = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val ok = setOf(androidx.compose.ui.input.key.Key.DirectionCenter, androidx.compose.ui.input.key.Key.Enter, androidx.compose.ui.input.key.Key.NumPadEnter)
    val upDown = setOf(androidx.compose.ui.input.key.Key.DirectionUp, androidx.compose.ui.input.key.Key.DirectionDown, androidx.compose.ui.input.key.Key.Back)
    androidx.compose.runtime.LaunchedEffect(editing) { if (editing) { kotlinx.coroutines.delay(60); kb?.show() } }
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = single, minLines = if (single) 1 else 3,
        readOnly = remote && !editing,
        placeholder = if (placeholder.isNotEmpty()) ({ Text(placeholder) }) else null,
        visualTransformation = if (secret && !revealSecret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            autoCorrectEnabled = !secret && !email,
            keyboardType = when {
                secret -> androidx.compose.ui.text.input.KeyboardType.Password
                email -> androidx.compose.ui.text.input.KeyboardType.Email
                else -> androidx.compose.ui.text.input.KeyboardType.Text
            },
        ),
        textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
        modifier = modifier.fillMaxWidth()
            .onFocusChanged { if (!it.isFocused) editing = false }
            .onPreviewKeyEvent { e ->
                if (!remote || e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    !editing && e.key in ok -> { editing = true; true }
                    editing && e.key in upDown && (single || e.key == androidx.compose.ui.input.key.Key.Back) -> { editing = false; kb?.hide(); e.key == androidx.compose.ui.input.key.Key.Back }
                    else -> false
                }
            },
    )
}

/** קוד QR וכתובת: פותחים בטלפון, ממלאים שם את הפרטים, והטלוויזיה מתחברת. */
@Composable
private fun PhoneSetupCard(url: String, pin: String) {
    Row(
        Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(14.dp)).padding(18.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        QrCode(url, Modifier.size(150.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("הגדרה מהטלפון", "Set up from your phone"), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(tr("סרקו את הקוד במצלמה של הטלפון (באותה רשת Wi-Fi), או היכנסו לכתובת:", "Scan the code with your phone's camera (same Wi-Fi network), or open:"), color = Soft, fontSize = 14.sp)
            Text(url, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = FocusC)
            Text(tr("קוד אישור: {0}", "Confirmation code: {0}", pin), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun QrCode(text: String, modifier: Modifier, quietZone: Int = 1) {
    val matrix = remember(text, quietZone) {
        runCatching {
            com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
                mapOf(com.google.zxing.EncodeHintType.MARGIN to quietZone))
        }.getOrNull()
    } ?: return
    androidx.compose.foundation.Canvas(modifier.background(androidx.compose.ui.graphics.Color.White)) {
        val n = matrix.width
        val cell = size.minDimension / n
        for (y in 0 until n) for (x in 0 until n) if (matrix.get(x, y)) {
            drawRect(androidx.compose.ui.graphics.Color.Black, androidx.compose.ui.geometry.Offset(x * cell, y * cell),
                androidx.compose.ui.geometry.Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

@Composable
private fun AccountCard(a: AccountInfo) {
    val fmt = java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG, I18n.locale)
    val now = System.currentTimeMillis() / 1000
    val daysLeft = a.exp?.let { ((it - now) / 86400).toInt() }
    val warn = daysLeft != null && daysLeft <= 14
    Column(
        Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(14.dp))
            .border(2.dp, if (warn) Tally else Line, RoundedCornerShape(14.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(tr("המנוי שלך", "Your subscription"), color = Muted, fontSize = 14.sp)
        Text(
            when {
                a.exp == null -> tr("ללא תאריך תפוגה", "No expiry date")
                daysLeft!! < 0 -> tr("המנוי פג ב-{0}", "Expired on {0}", fmt.format(java.util.Date(a.exp * 1000)))
                else -> tr("בתוקף עד {0}", "Valid until {0}", fmt.format(java.util.Date(a.exp * 1000)))
            },
            fontSize = 24.sp, fontWeight = FontWeight.Bold, color = if (warn) Tally else TextC,
        )
        if (daysLeft != null && daysLeft >= 0) Text(if (daysLeft == 0) tr("מסתיים היום", "Ends today") else tr("נותרו {0} ימים", "{0} days left", daysLeft), color = if (warn) Tally else Soft)
        Text(listOfNotNull(
            a.status.ifEmpty { null }?.let { tr("סטטוס: {0}", "Status: {0}", if (it.equals("Active", true)) tr("פעיל", "active") else it) },
            a.maxCons.ifEmpty { null }?.let { tr("צפיות במקביל: {0} מתוך {1}", "Streams: {0} of {1}", a.activeCons.ifEmpty { "0" }, it) },
            if (a.trial) tr("מנוי ניסיון", "Trial") else null,
        ).joinToString("   "), color = Muted, fontSize = 14.sp)
    }
}
