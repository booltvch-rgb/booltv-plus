package com.bool.iptv

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

@Composable
internal fun AccountCardSettings(vm: AppVm) {
    val email = vm.accountEmail
    Column(Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(14.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("חשבון BoolTV Plus", "BoolTV Plus account"), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            if (email == null) tr("הרשמה או כניסה במייל ובסיסמה לשמירת רשימות ניגון, מועדפים והגדרות בין מכשירים.",
                "Register or sign in with email and password to sync playlists, favorites and settings across devices.")
            else tr("מחובר: {0}", "Signed in: {0}", email), color = Soft,
        )
        if (vm.syncStatus.isNotBlank()) Text(vm.syncStatus, color = Muted)
        if (email == null) {
            Pill(tr("כניסה או הרשמה", "Sign in or register"), primary = true) { vm.accountEntryOpen = true }
        } else {
            var confirmRestore by remember { mutableStateOf(false) }
            Pill(tr("סנכרון עכשיו", "Sync now")) { vm.syncAccount() }
            Pill(tr("שחזור מהענן", "Restore cloud settings")) { confirmRestore = true }
            Pill(tr("התנתקות", "Sign out")) { vm.signOutAccount() }
            if (confirmRestore) CompactDialog({ confirmRestore = false }) {
                Text(tr("לשחזר מהענן?", "Restore from cloud?"), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(tr("הגיבוי בענן יחליף את ההגדרות המקומיות במכשיר.", "The cloud backup will replace settings on this device."))
                Pill(tr("שחזור", "Restore"), primary = true) { confirmRestore = false; vm.syncAccount(restore = true) }
                Pill(tr("ביטול", "Cancel")) { confirmRestore = false }
            }
        }
    }
}

@Composable
internal fun AccountEntryDialog(vm: AppVm) {
    var register by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var showPasswords by remember { mutableStateOf(false) }
    CompactDialog({ vm.accountEntryOpen = false }) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (register) tr("יצירת חשבון", "Create account") else tr("כניסה לחשבון", "Sign in"),
                fontWeight = FontWeight.Bold, fontSize = 20.sp)
            if (!vm.accountConfigured) {
                Text(tr("סנכרון חשבונות יהיה זמין לאחר חיבור שירות החשבונות בגרסת ההפצה.",
                    "Account sync will become available after the account service is configured in the release."), color = Soft)
            } else {
                Field(tr("כתובת מייל", "Email address"), email, { email = it }, email = true)
                Field(tr("סיסמה", "Password"), password, { password = it }, secret = true, revealSecret = showPasswords)
                if (register) {
                    Field(tr("הקלד שוב את הסיסמה", "Repeat password"), confirmation, { confirmation = it },
                        secret = true, revealSecret = showPasswords)
                }
                OutlinedButton(onClick = { showPasswords = !showPasswords }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (showPasswords) tr("הסתר סיסמה", "Hide password") else tr("הצג סיסמה", "Show password"))
                }
                Button(onClick = {
                    if (vm.signInAccount(email, password, confirmation, register)) {
                        password = ""
                        confirmation = ""
                        showPasswords = false
                    }
                }, enabled = !vm.accountBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (register) tr("הרשמה", "Register") else tr("כניסה", "Sign in"))
                }
                OutlinedButton(onClick = { register = !register; password = ""; confirmation = ""; showPasswords = false },
                    enabled = !vm.accountBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (register) tr("יש לי חשבון", "I already have an account") else tr("משתמש חדש? הרשמה", "New user? Register"))
                }
            }
            if (vm.syncStatus.isNotBlank()) Text(vm.syncStatus, color = Soft)
            OutlinedButton(onClick = { vm.accountEntryOpen = false }, modifier = Modifier.fillMaxWidth()) { Text(tr("סגירה", "Close")) }
        }
    }
}

@Composable
internal fun ChannelSourcesDialog(vm: AppVm, sources: List<Channel>) {
    val visible = sources.filter { it.id !in vm.hiddenChannels }
    val close = { vm.sourcePicker = null }
    val active = visible.indexOfFirst { it.id == vm.current?.id }.coerceAtLeast(0)
    val initialFocus = remember { FocusRequester() }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = active)
    CompactDialog(close) {
        val first = visible.firstOrNull()
        if (first != null) {
            Text(vm.titleOf(first), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), state = listState,
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                itemsIndexed(visible, key = { _, ch -> ch.id }) { index, ch ->
                    FocusCard({ vm.pickChannelSource(ch) },
                        (if (index == active) Modifier.focusRequester(initialFocus) else Modifier).fillMaxWidth(),
                        onLongClick = { close(); vm.channelOptions(ch, visible) }) {
                        Row(Modifier.fillMaxWidth().background(Surface2).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text((index + 1).toString(), color = FocusC, fontWeight = FontWeight.Bold)
                            Column(Modifier.weight(1f)) {
                                Text(Names.splitPrefix(ch.name).second, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (ch.id == vm.current?.id) Text(tr("המקור שמתנגן", "Now playing"), color = FocusC, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
            LaunchedEffect(active) { if (AppVm.isTv) { delay(120); runCatching { initialFocus.requestFocus() } } }
        }
        Pill(tr("סגירה", "Close"), onClick = close)
    }
}

@Composable
internal fun HiddenChannelsDialog(vm: AppVm) {
    CompactDialog({ vm.manageChannelsOpen = false }) {
        Text(tr("ערוצים מוסתרים", "Hidden channels"), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        val entries = remember(vm.allChannels, vm.hiddenChannels) {
            vm.allChannels.filter { it.id in vm.hiddenChannels }
        }
        if (entries.isEmpty()) Text(tr("אין ערוצים מוסתרים ברשימות הפעילות", "No hidden channels in the active lists"), color = Muted)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 330.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(entries, key = { it.id }) { ch ->
                FocusCard({ vm.setChannelsHidden(listOf(ch.id), false) }, Modifier.fillMaxWidth()) {
                    Text(tr("הצג שוב: {0}", "Show again: {0}", Names.splitPrefix(ch.name).second),
                        modifier = Modifier.fillMaxWidth().background(Surface2).padding(10.dp))
                }
            }
        }
        if (vm.hiddenChannels.isNotEmpty()) Pill(tr("הצג מחדש את כולם", "Restore all")) { vm.setChannelsHidden(vm.hiddenChannels, false) }
        Pill(tr("סגירה", "Close")) { vm.manageChannelsOpen = false }
    }
}

private const val SUPPORT_URL = "https://www.perfumeisaweapon.com"
@Composable
internal fun SupportCard() {
    val context = LocalContext.current
    var showQr by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(14.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("המסך שלכם. העזרה שלכם.", "Your screen. Your support."), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(tr("עבדנו קשה כדי ליצור עבורכם אפליקציה מלאה וחינמית. אף אחד לא משלם לנו על העבודה הזאת. קנו מוצר מהשותפים שלנו ועזרו לנו להמשיך לתחזק את BoolTV Plus.",
            "We worked hard to build a complete, free app for you. Nobody pays us for that work. Buy a product from our partners and help us keep maintaining BoolTV Plus."), color = Soft)
        Pill(tr("לקניות אצל השותפים", "Shop with our partners"), primary = true) {
            if (Diagnostics.isTv(context)) showQr = true
            else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_URL))) }
                .onFailure { showQr = true }
        }
        if (showQr) CompactDialog({ showQr = false }) {
            Text(tr("סרקו בטלפון כדי לבקר באתר", "Scan with your phone to visit the site"))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { QrCode(SUPPORT_URL, Modifier.size(204.dp), quietZone = 4) }
            Text("www.perfumeisaweapon.com", color = FocusC, fontSize = 13.sp)
            Pill(tr("סגירה", "Close")) { showQr = false }
        }
    }
}

@Composable
internal fun UpdateDialog(vm: AppVm) {
    val release = vm.availableUpdate ?: return
    CompactDialog({ vm.updatePrompt = false }) {
        Text(tr("BoolTV Plus {0} זמינה", "BoolTV Plus {0} is available", release.version), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        UpdateStatus(vm)
        Button(onClick = vm::downloadUpdate, enabled = !vm.updateBusy, modifier = Modifier.fillMaxWidth()) {
            Text(tr("הורדה והתקנה", "Download and install"))
        }
        OutlinedButton(onClick = { vm.updatePrompt = false }, modifier = Modifier.fillMaxWidth()) { Text(tr("מאוחר יותר", "Later")) }
    }
}

@Composable
internal fun UpdateStatus(vm: AppVm) {
    val progress = vm.updateProgress
    if (progress == null) {
        if (vm.updateStatus.isNotBlank()) Text(vm.updateStatus, color = Muted)
    } else {
        UpdateProgressIndicator(progress)
    }
}

@Composable
internal fun UpdateProgressIndicator(progress: UpdateProgress) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (progress.verifying) {
            Text(tr("בודק את חתימת העדכון…", "Verifying the update signature…"), color = Soft)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            Text(tr("מוריד את העדכון · {0}%", "Downloading the update · {0}%", progress.percent), color = Soft)
            LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
            Text(
                tr("{0} מתוך {1}", "{0} of {1}", Formatter.formatShortFileSize(context, progress.downloadedBytes),
                    Formatter.formatShortFileSize(context, progress.totalBytes)),
                color = Muted,
            )
            progress.bytesPerSecond?.let {
                Text(tr("{0} לשנייה", "{0}/s", Formatter.formatShortFileSize(context, it)), color = Muted)
            }
        }
    }
}

@Composable
internal fun CompactDialog(onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.widthIn(max = 450.dp).fillMaxWidth(0.92f)
            .background(Surface1, RoundedCornerShape(16.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}
