package com.bool.iptv

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpdateProgressIndicatorTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun showsPercentSpeedAndSignatureVerification() {
        val progress = mutableStateOf(UpdateProgress(5_000_000, 10_000_000, 2_000_000))
        rule.runOnUiThread { I18n.set("en") }
        rule.setContent { BoolTheme { UpdateProgressIndicator(progress.value) } }
        rule.onNodeWithText("50%", substring = true).assertIsDisplayed()
        rule.onNodeWithText("/s", substring = true).assertIsDisplayed()

        rule.runOnUiThread { progress.value = UpdateProgress(10_000_000, 10_000_000, verifying = true) }
        rule.onNodeWithText("Verifying the update signature…").assertIsDisplayed()
        rule.onNodeWithText("/s", substring = true).assertDoesNotExist()
    }
}
