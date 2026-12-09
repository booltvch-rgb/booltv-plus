package com.bool.iptv

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** מאתר מצבים (state) שנכתבים שוב ושוב בלי סוף: לולאת הרכבה שמעסיקה את התהליכון הראשי. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch")
class LoopProbeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun probe() {
        AppVm.testMode = true; AppVm.isTv = true
        val vm = AppVm(ApplicationProvider.getApplicationContext<Application>())
        val cats = (1..40).map { Category("c$it", if (it == 1) "IL | Hebrew" else "Category $it") }
        val map = cats.associate { c -> c.id to (1..30).map { Channel("${c.id}-$it", "Channel ${c.id} $it HD", "", "", listOf(c.id), it) } }
        rule.runOnUiThread { vm.seedForTest(cats, map, emptyList()) }
        rule.mainClock.autoAdvance = false
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val traces = ConcurrentHashMap<String, String>()
        val h = Snapshot.registerApplyObserver { changed, _ ->
            for (o in changed) {
                val k = o.javaClass.simpleName + "@" + System.identityHashCode(o)
                val c = counts.getOrPut(k) { AtomicInteger() }.incrementAndGet()
                if (c == 1) traces["V:$k"] = o.toString().take(150)
                if (c == 50) traces[k] = Throwable().stackTrace.take(40).joinToString("\n  ")
            }
        }
        val w = Snapshot.registerGlobalWriteObserver { o ->
            val k = o.javaClass.simpleName + "@" + System.identityHashCode(o)
            val c = counts.getOrPut("W:$k") { AtomicInteger() }.incrementAndGet()
            if (c == 200) traces["W:$k"] = Throwable().stackTrace.take(45).joinToString("\n  ")
        }
        rule.setContent { BoolTheme { App(vm) } }
        repeat(300) { rule.mainClock.advanceTimeByFrame() }
        h.dispose(); w.dispose()
        println("==== TOP STATE CHANGES")
        counts.entries.sortedByDescending { it.value.get() }.take(15).forEach { println("${it.value.get()}  ${it.key}") }
        traces.forEach { (k, t) -> println("==== TRACE $k\n  $t") }
    }
}
