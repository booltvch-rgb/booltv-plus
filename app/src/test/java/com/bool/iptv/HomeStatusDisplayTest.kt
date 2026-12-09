package com.bool.iptv

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch")
class HomeStatusDisplayTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun weatherAndNewsAreVisibleWithoutClickActions() {
        lateinit var vm: AppVm
        rule.runOnUiThread {
            AppVm.testMode = true
            vm = ViewModelProvider(rule.activity)[AppVm::class.java]
            I18n.set("en")
        }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            BoolTheme {
                Column {
                    InfoTile(vm, Modifier.width(110.dp).height(100.dp), compact = true, phone = true)
                    NewsTicker(vm, Modifier)
                }
            }
        }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("Weather").assertIsDisplayed()
        rule.onNodeWithText("News").assertIsDisplayed()
        rule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }
}
