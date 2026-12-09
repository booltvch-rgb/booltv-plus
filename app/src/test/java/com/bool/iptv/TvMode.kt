package com.bool.iptv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager

/** כמו טלוויזיה אמיתית: מצב קלט של שלט/מקלדת (לא מגע). */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvMode() {
    val m = LocalInputModeManager.current
    SideEffect { m.requestInputMode(InputMode.Keyboard) }
}
