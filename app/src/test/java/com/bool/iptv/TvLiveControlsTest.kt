package com.bool.iptv

import android.app.Application
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch")
class TvLiveControlsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun shortOkSelectsChannelsAndLongOkOnlyOpensOptions() {
        val category = Category("demo", "Demo")
        val channels = (1..7).map { Channel("$it", "Station $it", "", "", listOf(category.id), it) }
        lateinit var vm: AppVm
        rule.runOnUiThread {
            AppVm.testMode = true
            AppVm.isTv = true
            InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
            vm = ViewModelProvider(rule.activity)[AppVm::class.java]
            vm.seedForTest(listOf(category), mapOf(category.id to channels))
            vm.playLive(channels[3], category)
            I18n.set("en")
        }
        rule.setContent {
            TvMode()
            BoolTheme {
                TvLiveControls(vm)
                vm.options?.let { OptionsDialog(vm, it) }
            }
        }

        press(KeyEvent.KEYCODE_DPAD_CENTER, ViewConfiguration.getLongPressTimeout() + 100L)
        assertNotNull(vm.options)
        assertTrue(vm.favorites.isEmpty())
        press(KeyEvent.KEYCODE_BACK)
        assertNull(vm.options)

        press(KeyEvent.KEYCODE_DPAD_CENTER)
        rule.onNodeWithText("Nearby channels  ·  ↓ Player controls").assertIsDisplayed()
        rule.onNodeWithText("Station 4").assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithText("Station 5").assertIsFocused()
        assertEquals("4", vm.current?.id)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        rule.onNodeWithContentDescription("Play or pause").assertIsFocused()
        rule.onNodeWithContentDescription("Stop playback").assertIsDisplayed()
        press(KeyEvent.KEYCODE_DPAD_UP)
        rule.onNodeWithText("Station 5").assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("5", vm.current?.id)
        assertTrue(vm.favorites.isEmpty())
        assertNull(vm.options)
    }

    private fun press(code: Int, heldMs: Long = 35) {
        rule.runOnUiThread {
            val now = SystemClock.uptimeMillis()
            rule.activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
            rule.activity.dispatchKeyEvent(KeyEvent(now, now + heldMs, KeyEvent.ACTION_UP, code, 0))
        }
        rule.waitForIdle()
    }
}
