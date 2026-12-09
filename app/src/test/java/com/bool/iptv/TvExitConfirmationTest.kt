package com.bool.iptv

import android.app.Application
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch")
class TvExitConfirmationTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun backClosesSubscreenThenOffersCancelOrExit() {
        val subscreenOpen = mutableStateOf(true)
        val activity = rule.activity
        rule.runOnUiThread {
            I18n.set("he")
            InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        }
        rule.setContent {
            BoolTheme {
                TvExitConfirmation(onExit = activity::finish)
                if (subscreenOpen.value) {
                    BackHandler { subscreenOpen.value = false }
                    Text("מסך משנה")
                } else {
                    Text("מסך הבית")
                }
            }
        }

        val title = rule.onNodeWithText("יציאה מ־Bool IPTV")
        val cancel = rule.onNodeWithText("ביטול")
        pressBack()
        rule.onNodeWithText("מסך הבית").assertIsDisplayed()
        title.assertDoesNotExist()

        pressBack()
        title.assertIsDisplayed()
        cancel.assertIsFocused().performClick()
        title.assertDoesNotExist()
        rule.onNodeWithText("מסך הבית").assertIsDisplayed()

        pressBack()
        title.assertIsDisplayed()
        rule.onNodeWithText("יציאה").performClick()
        assertTrue(activity.isFinishing)
    }

    private fun pressBack() {
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        rule.waitForIdle()
    }
}
