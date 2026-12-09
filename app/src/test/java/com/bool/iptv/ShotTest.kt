package com.bool.iptv

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Screenshots of the home screen (for checking the layout by eye). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ShotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String) {
        AppVm.testMode = true; AppVm.isTv = true
        val vm = AppVm(ApplicationProvider.getApplicationContext<Application>())
        val cats = (1..12).map { Category("c$it", if (it == 1) "IL | Hebrew" else "Sport $it") }
        val map = cats.associate { c -> c.id to (1..20).map { Channel("${c.id}-$it", "YES SPORT $it HD", "", "", listOf(c.id), it) } }
        val radio = (1..10).map { Channel("r$it", "Radio $it", "", "", listOf("rb:c:IL"), it, urls = listOf("http://127.0.0.1:9/r$it"), radio = true) }
        rule.runOnUiThread { vm.seedForTest(cats, map, radio) }
        rule.mainClock.autoAdvance = false
        rule.setContent { BoolTheme { App(vm) } }
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        File(System.getProperty("shotDir") ?: "/tmp", "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        rule.runOnUiThread { vm.player.stop() }
    }

    @Test @Config(qualifiers = "w411dp-h891dp-port-xhdpi") fun phone() = shot("phone")
    @Test @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch") fun tv() = shot("tv")
}
