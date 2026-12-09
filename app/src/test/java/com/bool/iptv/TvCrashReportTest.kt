package com.bool.iptv

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h360dp-land-television-xhdpi-notouch")
class TvCrashReportTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun longReportKeepsAllThreeActionsVisible() {
        var autoplay: Boolean? = null
        rule.runOnUiThread {
            I18n.set("he")
            InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        }
        rule.setContent {
            TvMode()
            BoolTheme {
                CrashReport(("at java.util.regex.Matcher.replaceAll(Matcher.java:1242)\n").repeat(90)) {
                    autoplay = it
                }
            }
        }

        val viewport = rule.onRoot().getUnclippedBoundsInRoot()
        for (label in listOf("שליחת פרטי התקלה", "המשך בלי ניגון אוטומטי", "המשך")) {
            val button = rule.onNodeWithText(label)
            button.assertIsDisplayed().assertHasClickAction()
            val bounds = button.getUnclippedBoundsInRoot()
            assertTrue("$label is clipped vertically", bounds.top >= viewport.top && bounds.bottom < viewport.bottom)
            assertTrue("$label is clipped horizontally", bounds.left >= viewport.left && bounds.right <= viewport.right)
        }
        rule.onNodeWithText("המשך בלי ניגון אוטומטי").performSemanticsAction(SemanticsActions.OnClick) { it() }
        assertEquals(false, autoplay)
    }
}
