package com.bool.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun App(vm: AppVm, onExit: (() -> Unit)? = null) {
    // Register before the screen handlers so Back closes the active screen first.
    if (AppVm.isTv && onExit != null) TvExitConfirmation(onExit)
    Box(Modifier.fillMaxSize().background(Bg)) {
        when {
            // first run: where the user is (and the language)
            vm.showSettings -> androidx.compose.runtime.key(vm.settingsFormVersion) { SettingsScreen(vm) }
            vm.error != null && vm.current == null -> ErrorScreen(vm)
            vm.loading && vm.current == null -> Text(tr("טוען ערוצים…", "Loading channels…"), color = Muted, modifier = Modifier.align(Alignment.Center))
            else -> {
                if (!AppVm.isTv || !vm.full) HomeScreen(vm)
                vm.grid?.let { GridScreen(vm, it) }
                if (vm.searchOpen) SearchScreen(vm)
                vm.detail?.let { DetailScreen(vm, it) }
                vm.guide?.let { GuideScreen(vm, it) }
                if (vm.recordingsOpen) RecordingsScreen(vm)
            }
        }
        if (vm.manageCatsOpen) ManageCategoriesScreen(vm)
        if (vm.placeOpen) PlaceScreen(vm, firstRun = false)
        val kidsVisible = !vm.vodMode && vm.current?.kids == true
        val modal = vm.showSettings || vm.manageCatsOpen || vm.placeOpen || vm.manageChannelsOpen || vm.sourcePicker != null || vm.options != null || vm.recordDialog != null || vm.langOpen || vm.accountEntryOpen || vm.subscriptionNotice != null
        if (vm.full && (vm.current != null || vm.vodMode) && (!kidsVisible || !modal)) FullPlayer(vm)
        if (vm.manageChannelsOpen) HiddenChannelsDialog(vm)
        vm.sourcePicker?.let { ChannelSourcesDialog(vm, it) }
        vm.options?.let { OptionsDialog(vm, it) }
        vm.recordDialog?.let { RecordDialog(vm, it) }
        if (vm.langOpen) LanguageScreen(vm)
        if (vm.accountEntryOpen) AccountEntryDialog(vm)
        if (!vm.accountEntryOpen) {
            vm.subscriptionNotice?.let { SubscriptionDialog(it, vm::acknowledgeSubscriptionNotice) }
        }
        vm.officialVodPage?.let { OfficialVodScreen(vm, it) }
        if (vm.updatePrompt && vm.availableUpdate != null) UpdateDialog(vm)
        vm.message?.takeUnless { vm.full && !vm.vodMode && vm.current?.kids == true }?.let { msg ->
            LaunchedEffect(msg) { delay(3500); vm.message = null }
            Text(
                msg, color = Bg, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .background(TextC, RoundedCornerShape(50)).padding(horizontal = 18.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun SubscriptionDialog(notice: SubscriptionNotice, onOk: () -> Unit) {
    val expired = notice == SubscriptionNotice.EXPIRED
    val okFocus = remember { FocusRequester() }
    val onClose: () -> Unit = if (expired) ({}) else onOk
    CompactDialog(onClose) {
        Text(
            if (expired) tr("מנוי הטלוויזיה הסתיים", "TV subscription expired")
            else tr("תזכורת לחידוש מנוי הטלוויזיה", "TV subscription renewal reminder"),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            if (expired) tr(
                "תקופת מנוי הטלוויזיה שלך הסתיימה. צור קשר עם ספק ה־IPTV שלך לחידוש תקופת המנוי.",
                "Your TV subscription has ended. Contact your IPTV provider to renew it.",
            ) else tr(
                "מנוי הטלוויזיה שלך מסתיים בימים הקרובים. צור קשר עם ספק ה־IPTV שלך כדי לחדש את המנוי.",
                "Your TV subscription ends in the next few days. Contact your IPTV provider to renew it.",
            ), color = Soft,
        )
        Pill(tr("אישור", "OK"), primary = true, modifier = Modifier.focusRequester(okFocus), onClick = onOk)
        if (AppVm.isTv) LaunchedEffect(Unit) { okFocus.requestFocus() }
    }
}

@Composable
internal fun TvExitConfirmation(onExit: () -> Unit) {
    var showDialog by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = !showDialog) { showDialog = true }
    if (showDialog) {
        val cancelFocus = remember { FocusRequester() }
        val cancel = { showDialog = false }
        CompactDialog(cancel) {
            Text(tr("יציאה מ־BoolTV Plus", "Exit BoolTV Plus"), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(tr("האם אתה בטוח שברצונך לצאת מהאפליקציה?", "Are you sure you want to exit the app?"), color = Soft)
            Row(Modifier.onBackKey(cancel), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill(tr("ביטול", "Cancel"), modifier = Modifier.focusRequester(cancelFocus), onClick = cancel)
                Pill(tr("יציאה", "Exit")) {
                    showDialog = false
                    onExit()
                }
            }
            LaunchedEffect(Unit) { cancelFocus.requestFocus() }
        }
    }
}

@Composable
private fun ErrorScreen(vm: AppVm) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text(tr("אין חיבור לספק", "Cannot connect to the provider"), fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text(vm.error.orEmpty(), color = Soft, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 560.dp).padding(vertical = 14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill(tr("ניסיון חוזר", "Try again"), primary = true) { vm.boot() }
            Pill(tr("פתיחת ההגדרות", "Open settings")) { vm.showSettings = true }
        }
    }
}
