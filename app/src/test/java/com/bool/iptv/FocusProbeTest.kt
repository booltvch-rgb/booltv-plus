package com.bool.iptv

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch")
class FocusProbeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun focusedCount() = rule.onAllNodes(isFocused()).fetchSemanticsNodes().size

    @Test fun simpleCardTakesFocus() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        var mode = ""
        rule.setContent {
            TvMode()
            mode = LocalInputModeManager.current.inputMode.toString()
            val fr = remember { FocusRequester() }
            BoolTheme { Column { Pill("a", modifier = Modifier.focusRequester(fr)) {}; Pill("b") {} } }
            LaunchedEffect(Unit) { runCatching { fr.requestFocus() }.onFailure { println("REQ FAIL $it") } }
        }
        rule.waitForIdle()
        println("SIMPLE mode=$mode focused=${focusedCount()}")
        rule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }; rule.waitForIdle()
        println("SIMPLE after down focused=${focusedCount()}")
    }

    @Test fun appHome() {
        AppVm.testMode = true; AppVm.isTv = true
        val vm = AppVm(ApplicationProvider.getApplicationContext<Application>())
        val cats = (1..10).map { Category("c$it", "Category $it") }
        val map = cats.associate { c -> c.id to (1..20).map { Channel("${c.id}-$it", "Ch ${c.id} $it", "", "", listOf(c.id), it) } }
        rule.runOnUiThread { vm.seedForTest(cats, map, emptyList()) }
        rule.mainClock.autoAdvance = false
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        var mode = ""
        rule.setContent { TvMode(); mode = LocalInputModeManager.current.inputMode.toString(); BoolTheme { App(vm) } }
        for (t in listOf(100L, 300L, 1000L, 2000L)) { rule.mainClock.advanceTimeBy(t); rule.waitForIdle(); println("APP t+$t mode=$mode focused=${focusedCount()} strip=${vm.focusStripOnce}") }
        val decor = rule.activity.window.decorView
        println(">> ANDROID FOCUS: ${decor.findFocus()?.javaClass?.name} hasWindowFocus=${decor.hasWindowFocus()} touch=${decor.isInTouchMode}")
        fun walk(v: android.view.View, d: Int) {
            println(">> " + " ".repeat(d * 2) + v.javaClass.simpleName + " focusable=" + v.isFocusable + " focused=" + v.isFocused + (if (v is android.view.ViewGroup) " dfocus=" + v.descendantFocusability else ""))
            if (v is android.view.ViewGroup && d < 9) for (i in 0 until v.childCount) walk(v.getChildAt(i), d + 1)
        }
        walk(decor, 0)
        // מקש אמיתי דרך החלון (כמו שלט), לא ישירות לממשק
        val before = rule.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN))
            rule.activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN))
        }
        rule.mainClock.advanceTimeBy(200); rule.waitForIdle()
        val after = rule.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
        println(">> WINDOW KEY: before=$before after=$after android=${decor.findFocus()?.javaClass?.simpleName}")

    }
}
