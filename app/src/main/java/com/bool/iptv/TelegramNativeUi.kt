package com.bool.iptv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun NativeTelegramSettings(vm: AppVm) {
    val tg = vm.nativeTelegram
    val state by tg.state.collectAsState()
    val bundledCredentials = BuildConfig.TELEGRAM_API_ID.toIntOrNull()?.let { it > 0 } == true && BuildConfig.TELEGRAM_API_HASH.matches(Regex("[0-9a-fA-F]{32}"))
    var apiId by remember { mutableStateOf("") }
    var apiHash by remember { mutableStateOf("") }
    var input by remember(state.phase) { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("התחברות מאובטחת ישירות ל־Telegram, ללא מחשב או שרת מתווך. יופיעו רק קבצים ניתנים לשמירה משיחות שתבחר ושמותר לך לצפות בהם.", "Connect directly to Telegram without a computer or intermediary. Only saveable video files from selected chats you are authorized to view are imported."), color = Muted, fontSize = 14.sp)
        if (state.status.isNotBlank()) Text(state.status, color = Muted, fontSize = 14.sp)
        when (state.phase) {
            NativeTgPhase.OFF -> {
                if (!bundledCredentials) {
                    Text(tr("נדרשים פעם אחת API ID ו־API Hash של Telegram. ניתן ליצור אותם ללא תשלום באתר my.telegram.org, תחת API development tools.", "A Telegram API ID and API Hash are needed once. Create them free at my.telegram.org under API development tools."), color = Muted)
                    Field("API ID", apiId, { apiId = it })
                    Field("API Hash", apiHash, { apiHash = it }, secret = true)
                }
                Pill(tr("התחברות ל־Telegram", "Connect Telegram"), primary = true) {
                    tg.connect(if (bundledCredentials) BuildConfig.TELEGRAM_API_ID else apiId, if (bundledCredentials) BuildConfig.TELEGRAM_API_HASH else apiHash)
                    apiId = ""; apiHash = ""
                }
            }
            NativeTgPhase.STARTING -> Text(tr("מתחבר ל־Telegram…", "Connecting to Telegram…"))
            NativeTgPhase.PHONE -> {
                Field(tr("מספר טלפון כולל קידומת מדינה", "Phone number with country code"), input, { input = it }, placeholder = "+972")
                if (!state.busy) {
                    Pill(tr("שלח קוד התחברות", "Send login code"), primary = true) { tg.phone(input); input = "" }
                    Pill(tr("התחברות באמצעות QR", "Sign in with QR")) { tg.qr(); input = "" }
                }
            }
            NativeTgPhase.QR -> {
                if (state.qr.isNotBlank()) QrCode(state.qr, Modifier.size(190.dp))
                Text(tr("בטלפון המחובר ל־Telegram: הגדרות > מכשירים > חיבור מכשיר שולחני. סרוק את הקוד. אין לשתף אותו.", "On your signed-in phone: Settings > Devices > Link Desktop Device. Scan the code. Do not share it."), color = Muted)
            }
            NativeTgPhase.EMAIL, NativeTgPhase.EMAIL_CODE, NativeTgPhase.CODE, NativeTgPhase.PASSWORD -> {
                val label = when (state.phase) {
                    NativeTgPhase.EMAIL -> tr("כתובת אימייל לאימות", "Verification email")
                    NativeTgPhase.EMAIL_CODE -> tr("קוד האימות שנשלח באימייל", "Email verification code")
                    NativeTgPhase.CODE -> tr("קוד ההתחברות שקיבלת מ־Telegram", "Login code received from Telegram")
                    else -> tr("סיסמת האימות הדו־שלבי של Telegram", "Telegram two-step verification password")
                }
                Field(label, input, { input = it }, secret = state.phase != NativeTgPhase.EMAIL)
                if (!state.busy) Pill(tr("אימות", "Verify"), primary = true) {
                    when (state.phase) {
                        NativeTgPhase.EMAIL -> tg.email(input)
                        NativeTgPhase.EMAIL_CODE -> tg.emailCode(input)
                        NativeTgPhase.CODE -> tg.code(input)
                        NativeTgPhase.PASSWORD -> tg.password(input)
                        else -> Unit
                    }
                    input = ""
                }
            }
            NativeTgPhase.READY -> {
                Text(tr("מחובר · {0} כותרים · {1} שיחות נבחרות", "Connected · {0} titles · {1} selected chats", state.count, state.selected.size))
                Field(tr("חפש שיחה או ערוץ", "Find chat or channel"), filter, { filter = it })
                val chats = state.chats.filter { it.title.contains(filter.trim(), ignoreCase = true) }.sortedByDescending { it.id in state.selected }
                chats.take(60).forEach { chat ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(chat.id in state.selected, { tg.select(chat.id, it) })
                        Text(chat.title, modifier = Modifier.weight(1f))
                    }
                }
                if (chats.size > 60) Text(tr("השתמש בחיפוש כדי להציג שיחות נוספות.", "Use search to find more chats."), color = Muted)
                Pill(tr("רענן רשימת שיחות", "Refresh chat list")) { tg.loadChats() }
                if (!state.busy) Pill(tr("רענן ספריית סרטים וסדרות", "Refresh movies and series"), primary = true) { tg.refresh() }
                Pill(tr("נקה קובצי וידאו שהורדו", "Clear downloaded video files")) { vm.clearNativeTelegramMedia() }
                Text(tr("הווידאו מתחיל להתנגן תוך הורדת מקטעים. ניתן לדלג בזמן הצפייה. המטמון הזמני נמחק בסיום או ביציאה מהנגן.", "Videos stream as chunks arrive, with seeking. Temporary video cache is deleted on completion or leaving the player."), color = Muted)
            }
            NativeTgPhase.SIGNING_OUT -> Text(tr("מנתק חשבון…", "Signing out…"))
            NativeTgPhase.ERROR, NativeTgPhase.UNSUPPORTED -> Pill(tr("נסה להתחבר מחדש", "Reconnect")) { tg.retry() }
        }
        if (state.phase != NativeTgPhase.OFF && state.phase != NativeTgPhase.SIGNING_OUT) {
            if (confirm) {
                Text(tr("לנתק את סשן Telegram במכשיר הזה ולמחוק את הספרייה והמטמון המקומיים?", "Sign out this Telegram session and delete its local library and cache?"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(tr("אישור ניתוק", "Confirm disconnect")) { confirm = false; vm.disconnectNativeTelegram() }
                    Pill(tr("ביטול", "Cancel")) { confirm = false }
                }
            } else Pill(tr("נתק חשבון Telegram מקומי", "Disconnect local Telegram account")) { confirm = true }
        }
    }
}
