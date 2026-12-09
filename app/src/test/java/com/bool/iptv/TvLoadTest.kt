package com.bool.iptv

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ספק גדול: 400 קטגוריות ו-80 אלף ערוצים. מודד את העבודה בתהליכון של המסך בפעולות הנפוצות. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch")
class TvLoadTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun ms(block: () -> Unit): Long { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1_000_000 }
    private fun key(code: Int) = rule.runOnUiThread {
        rule.activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        rule.activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
    }

    @Test fun bigProvider() {
        AppVm.testMode = true; AppVm.isTv = true
        val vm = AppVm(ApplicationProvider.getApplicationContext<Application>())
        val cats = (1..400).map { Category("c$it", if (it == 1) "IL | Hebrew" else "VIP | Category number $it FHD") }
        val map = cats.associate { c -> c.id to (1..200).map { Channel("${c.id}-$it", "|AR| Channel ${c.id} number $it FHD", "", "", listOf(c.id), it) } }
        val seed = ms { rule.runOnUiThread { vm.seedForTest(cats, map, emptyList()) } }
        rule.mainClock.autoAdvance = false
        val first = ms { rule.setContent { TvMode(); BoolTheme { App(vm) } }; rule.mainClock.advanceTimeBy(1500); rule.waitForIdle() }
        // warm up, then measure
        repeat(5) { key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT); rule.mainClock.advanceTimeBy(50); rule.waitForIdle() }
        // דגימת מחסנית של התהליכון הראשי בזמן ניווט, כדי לראות מה יקר
        val main = Thread.getAllStackTraces().keys.first { it.name.contains("Main Thread") }
        val samples = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
        val run = java.util.concurrent.atomic.AtomicBoolean(true)
        val sampler = Thread {
            while (run.get()) {
                val st = main.stackTrace
                val ours = st.take(60).map { "${it.className.substringAfterLast('.')}.${it.methodName}" }
                    .filter { !it.startsWith("Method") }.take(14).joinToString(" < ")
                samples.getOrPut(ours) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
                Thread.sleep(3)
            }
        }.apply { isDaemon = true; start() }
        val nav = (1..30).map { ms { key(android.view.KeyEvent.KEYCODE_DPAD_LEFT); rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() } }
        run.set(false); sampler.join()
        val byFrame = java.util.HashMap<String, Int>()
        samples.forEach { (k, v) -> k.split(" < ").distinct().forEach { f -> byFrame[f] = (byFrame[f] ?: 0) + v.get() } }
        val total = samples.values.sumOf { it.get() }
        println(">> samples=$total")
        byFrame.entries.filter { it.key.contains("ofek", true) || it.key.contains("Focus") || it.key.contains("Recompos") || it.key.contains("measure", true) || it.key.contains("Lazy") }
            .sortedByDescending { it.value }.take(40).forEach { println(">>   ${it.value * 100 / total}%  ${it.key}") }
        val catSwitch = (1..20).map { i -> ms { rule.runOnUiThread { vm.rowCat = cats[i * 7 % cats.size] }; rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() } }
        rule.runOnUiThread { vm.full = true }; rule.mainClock.advanceTimeBy(300); rule.waitForIdle()
        val zap = (1..30).map { ms { key(android.view.KeyEvent.KEYCODE_CHANNEL_UP); rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() } }
        println(">> seed=${seed}ms first=${first}ms")
        println(">> nav median=${nav.sorted()[15]} max=${nav.max()}")
        println(">> catSwitch median=${catSwitch.sorted()[10]} max=${catSwitch.max()}")
        println(">> zap median=${zap.sorted()[15]} max=${zap.max()}")
        assertTrue(rule.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty())
    }
}
