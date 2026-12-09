package com.bool.iptv

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w393dp-h852dp-port-xxhdpi-finger")
class AccountPasswordVisibilityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun togglesPasswordInSignInAndBothPasswordFieldsInRegistration() {
        assumeTrue(EmailSync.configured)
        lateinit var vm: AppVm
        rule.runOnUiThread {
            AppVm.testMode = true
            vm = ViewModelProvider(rule.activity)[AppVm::class.java]
            I18n.set("he")
            InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        }
        rule.setContent { BoolTheme { AccountEntryDialog(vm) } }

        val password = "sample-pass"
        val confirmation = "sample-check"
        rule.onNodeWithText("סיסמה").performTextInput(password)
        assertNotEquals(password, displayedText("סיסמה"))
        click("הצג סיסמה")
        rule.onNodeWithText("הסתר סיסמה").assertIsDisplayed()
        assertEquals(password, displayedText("סיסמה"))
        click("הסתר סיסמה")
        assertNotEquals(password, displayedText("סיסמה"))

        click("משתמש חדש? הרשמה")
        val repeated = "הקלד שוב את הסיסמה"
        rule.onNodeWithText("סיסמה").performTextInput(password)
        rule.onNodeWithText(repeated).performTextInput(confirmation)
        assertNotEquals(password, displayedText("סיסמה"))
        assertNotEquals(confirmation, displayedText(repeated))
        click("הצג סיסמה")
        assertEquals(password, displayedText("סיסמה"))
        assertEquals(confirmation, displayedText(repeated))
        click("הסתר סיסמה")
        assertNotEquals(password, displayedText("סיסמה"))
        assertNotEquals(confirmation, displayedText(repeated))
    }

    private fun click(label: String) {
        rule.onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    private fun displayedText(label: String): String =
        rule.onNodeWithText(label).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
}
