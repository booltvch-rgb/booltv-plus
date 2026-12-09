package com.bool.iptv

import android.app.Application
import android.app.TimePickerDialog
import android.content.DialogInterface
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xhdpi")
class RecordDialogTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun stepsChangeTimes() {
        AppVm.testMode = true; AppVm.isTv = true
        val vm = AppVm(ApplicationProvider.getApplicationContext<Application>())
        val cats = listOf(Category("c1", "IL | Hebrew"))
        val map = mapOf("c1" to (1..5).map { Channel("c1-$it", "KAN $it", "", "", listOf("c1"), it) })
        rule.runOnUiThread { vm.seedForTest(cats, map) }
        rule.setContent { BoolTheme { App(vm) } }
        rule.runOnUiThread { vm.recordDialog = map["c1"]!![0] }
        rule.waitForIdle()
        fun startText() = rule.onAllNodesWithText("התחלה", substring = true).fetchSemanticsNodes().firstOrNull()?.config?.toString()
        val before = startText()
        rule.onAllNodesWithText("+שעה")[0].performClick()
        rule.waitForIdle()
        assertNotEquals(before, startText())
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-port-xhdpi")
    fun phoneCanEditTimeAndReachScheduleButton() {
        AppVm.testMode = true
        AppVm.isTv = false
        val channel = Channel("1", "KAN 11", "", "", emptyList(), 1)
        val vm = AppVm(ApplicationProvider.getApplicationContext<Application>())
        rule.setContent { BoolTheme { RecordDialog(vm, channel) } }
        val endTime = rule.onAllNodesWithText(tr("שעה:", "Time:"), substring = true)[1]
        endTime.performScrollTo().assertIsDisplayed().performClick()
        val dialog = ShadowDialog.getLatestDialog() as TimePickerDialog
        rule.runOnUiThread {
            dialog.updateTime(23, 45)
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        }
        rule.waitForIdle()
        rule.onNodeWithText(tr("תזמון ההקלטה", "Schedule"))
            .performScrollTo().assertIsDisplayed()
        assertEquals(2, rule.onAllNodesWithText(tr("תאריך:", "Date:"), substring = true).fetchSemanticsNodes().size)
    }
}
