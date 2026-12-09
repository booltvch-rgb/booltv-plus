package com.bool.iptv

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * מדמה טלוויזיית Android עם שלט: מסך 1080p (960x540dp), בלי מסך מגע, וניווט בחיצים בלבד.
 * בודק שהשלט מזיז את הפוקוס בכל המסך, ושזפזופ מהיר ומתמשך לא מפיל את האפליקציה.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch")
class TvRemoteTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var vm: AppVm

    private fun chans(cat: String, n: Int) = (1..n).map {
        Channel("$cat-$it", "Channel $cat $it HD", "", "", listOf(cat), it, archiveDays = 3)
    }

    @Before fun setUp() {
        AppVm.testMode = true
        AppVm.isTv = true
        val app = ApplicationProvider.getApplicationContext<Application>()
        vm = AppVm(app)
        val cats = (1..40).map { Category("c$it", if (it == 1) "IL | Hebrew" else "Category $it") }
        val map = cats.associate { c -> c.id to chans(c.id, if (c.id == "c1") 120 else 30) }
        val radio = (1..20).map { Channel("r$it", "Radio $it", "", "", listOf("rb:c:IL"), it, urls = listOf("http://127.0.0.1:9/r$it"), radio = true) }
        rule.runOnUiThread { vm.seedForTest(cats, map, radio) }
        // פס המבזקים זז בכל פריים, אז השעון של הבדיקה מתקדם ידנית
        rule.mainClock.autoAdvance = false
        // טלוויזיה אמיתית עולה במצב "ללא מגע" (שלט בלבד)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        rule.setContent { TvMode(); BoolTheme { App(vm) } }
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
    }

    @After fun tearDown() { rule.runOnUiThread { vm.player.stop() } }

    private fun focused(): SemanticsNodeInteraction = rule.onNode(isFocused())
    private fun settle() { repeat(4) { rule.mainClock.advanceTimeBy(250); rule.waitForIdle() } }
    private fun hasFocus() = rule.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty()
    private fun press(k: Key, times: Int = 1) {
        repeat(times) {
            rule.onRoot().performKeyInput { pressKey(k) }
            rule.mainClock.advanceTimeBy(120)
        }
        rule.waitForIdle()
    }
    private fun focusedBounds() = focused().fetchSemanticsNode().boundsInRoot
    private fun focusedLabel(): String {
        val n = focused().fetchSemanticsNode()
        val t = n.config.getOrElseNullable(SemanticsProperties.Text) { null }?.joinToString { a -> a.text }
        return "${t?.take(30)} @${n.boundsInRoot.top.toInt()},${n.boundsInRoot.left.toInt()}"
    }

    /** מקש שעובר דרך החלון, בדיוק כמו לחיצה בשלט (לא ישירות לממשק). */
    private fun windowKey(code: Int, times: Int = 1, gapMs: Long = 120) {
        repeat(times) {
            rule.runOnUiThread {
                rule.activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
                rule.activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
            }
            rule.mainClock.advanceTimeBy(gapMs)
        }
        rule.waitForIdle()
    }

    @Test fun channelRowWrapsAround() {
        windowKey(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        println(">> start ${focusedLabel()}")
        windowKey(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.mainClock.advanceTimeBy(200); rule.waitForIdle()
        val last = focusedLabel()
        println(">> wrapped to $last")
        assertTrue("לא עבר לסוף השורה: $last", last.contains("120"))
        windowKey(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
        rule.mainClock.advanceTimeBy(200); rule.waitForIdle()
        assertTrue("לא חזר לתחילת השורה", Regex("c1 1\\b").containsMatchIn(focusedLabel()))
    }

    @Test fun windowKeysReachTheUi() {
        val start = focusedBounds()
        windowKey(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        val down = focusedBounds()
        assertTrue("חץ למטה מהשלט לא הזיז את הפוקוס", start != down)
        windowKey(android.view.KeyEvent.KEYCODE_DPAD_LEFT, 2)
        assertTrue("חץ שמאלה מהשלט לא הזיז את הפוקוס", down != focusedBounds())
        windowKey(android.view.KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(hasFocus())
    }

    @Test fun fullscreenZapDebounced() {
        rule.runOnUiThread { vm.full = true }
        rule.mainClock.advanceTimeBy(300); rule.waitForIdle()
        val first = vm.current
        val startsBefore = vm.liveStarts
        // 40 לחיצות מהירות על "ערוץ הבא" דרך החלון
        windowKey(android.view.KeyEvent.KEYCODE_CHANNEL_DOWN, 40, gapMs = 60)
        rule.mainClock.advanceTimeBy(1_500)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1_500, java.util.concurrent.TimeUnit.MILLISECONDS)
        rule.waitForIdle()
        assertTrue("הערוץ לא השתנה", vm.current?.id != first?.id)
        val starts = vm.liveStarts - startsBefore
        println(">> zap starts=$starts current=${vm.current?.id}")
        assertTrue("הנגן הופעל מחדש $starts פעמים בזפזופ מהיר", starts in 1..3)
        windowKey(android.view.KeyEvent.KEYCODE_BACK)
        assertTrue("Back מהשלט לא יצא ממסך מלא", !vm.full)
        assertTrue(hasFocus())
    }

    @Test fun fullscreenKeepsFocusAcrossRepeatedDirectionalZaps() {
        rule.runOnUiThread { vm.full = true }
        settle()
        val down = android.view.KeyEvent.KEYCODE_DPAD_DOWN
        val up = android.view.KeyEvent.KEYCODE_DPAD_UP
        windowKey(down, times = 11, gapMs = 25)
        assertTrue(vm.current?.id == "c1-12")
        windowKey(up, times = 5, gapMs = 30)
        assertTrue(vm.current?.id == "c1-7")
        assertTrue(vm.full)
    }

    @Test fun eitherArrowReachesToolsRepeatedlyAfterClosingSearch() {
        val up = android.view.KeyEvent.KEYCODE_DPAD_UP
        val down = android.view.KeyEvent.KEYCODE_DPAD_DOWN
        val right = android.view.KeyEvent.KEYCODE_DPAD_RIGHT
        val left = android.view.KeyEvent.KEYCODE_DPAD_LEFT
        windowKey(up)
        assertTrue(focusedLabel().contains("חי"))
        windowKey(up)
        assertTrue(focusedLabel().contains("חי"))
        for (arrow in listOf(left, right, left, right)) {
            windowKey(arrow)
            val description = focused().fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
            assertTrue("חיפוש" in description)
            windowKey(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
            assertTrue(vm.searchOpen)
            rule.runOnUiThread { vm.searchOpen = false }
            settle()
            assertTrue(focusedLabel().contains("חי"))
        }
        windowKey(right)
        windowKey(down)
        assertTrue(focusedLabel().contains("חי"))
        windowKey(down)
        assertTrue(focusedLabel().contains("Channel c1"))
    }

    @Test fun holdingOkOnCategoryWaitsForReleaseAndOnlyOpensMenu() {
        val up = android.view.KeyEvent.KEYCODE_DPAD_UP
        val down = android.view.KeyEvent.KEYCODE_DPAD_DOWN
        val ok = android.view.KeyEvent.KEYCODE_DPAD_CENTER
        windowKey(up)
        windowKey(down, times = 2)
        assertTrue("expected opening category or favorites, got "+focusedLabel(),
            focusedLabel().contains("Hebrew") || focusedLabel().contains("Category") || focusedLabel().contains("מועדפים"))
        if (focusedLabel().contains("מועדפים")) windowKey(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
        val time = android.os.SystemClock.uptimeMillis()
        val hiddenBefore = vm.hidden
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(android.view.KeyEvent(time, time, android.view.KeyEvent.ACTION_DOWN, ok, 0))
            rule.activity.dispatchKeyEvent(android.view.KeyEvent(time, time + 650, android.view.KeyEvent.ACTION_DOWN, ok, 1))
        }
        settle()
        assertTrue(vm.options == null)
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(android.view.KeyEvent(time, time + 700, android.view.KeyEvent.ACTION_UP, ok, 0))
        }
        settle()
        assertNotNull(vm.options)
        assertTrue(vm.hidden == hiddenBefore)
    }

    @Test fun homeHasInitialFocusForRemote() {
        assertTrue(focusedLabel().contains("חי"))
    }

    @Test fun compactPlayerActionsShareTheTopBarAndWorkWithTheRemote() {
        val news = rule.onNodeWithTag("news-ticker").fetchSemanticsNode().boundsInRoot
        val actions = rule.onNodeWithTag("tv-player-actions").fetchSemanticsNode().boundsInRoot
        val settings = rule.onNodeWithContentDescription("הגדרות").fetchSemanticsNode().boundsInRoot
        assertTrue(actions.center.y == settings.center.y)
        assertTrue(actions.right <= settings.left && actions.bottom < news.top)
        val down = android.view.KeyEvent.KEYCODE_DPAD_DOWN
        val up = android.view.KeyEvent.KEYCODE_DPAD_UP
        val left = android.view.KeyEvent.KEYCODE_DPAD_LEFT
        val ok = android.view.KeyEvent.KEYCODE_DPAD_CENTER
        windowKey(left, times = 5)
        assertTrue(focusedLabel().contains("מסך מלא"))
        windowKey(left)
        assertTrue(focusedLabel().contains("לוח שידורים וצפייה לאחור"))
        windowKey(ok)
        assertNotNull(vm.guide)
        settle()
        windowKey(android.view.KeyEvent.KEYCODE_BACK)
        settle()
        assertTrue(vm.guide == null)
        assertTrue(focusedLabel(), focusedLabel().contains("חי"))
        windowKey(left, times = 7)
        assertTrue(focusedLabel().contains("למועדפים"))
        windowKey(ok)
        assertTrue(vm.current?.let(vm::isFavorite) == true)
        windowKey(down)
        assertTrue(focusedLabel().contains("חי"))
        windowKey(down)
        assertTrue(focusedLabel().contains("Channel c1"))
        assertTrue(focusedBounds().top - news.bottom < 120f)
        windowKey(up)
        assertTrue(focusedLabel().contains("חי"))
    }

    @Test fun dpadMovesFocusEverywhere() {
        assertTrue(hasFocus())
        val seen = HashSet<String>()
        // למטה בכל השורות, ובכל שורה ימינה ושמאלה
        repeat(14) {
            val before = focusedBounds()
            press(Key.DirectionDown)
            assertTrue("הפוקוס אבד אחרי חץ למטה", hasFocus())
            println(">> down -> ${focusedLabel()}")
            seen += focusedLabel()
            press(Key.DirectionLeft, 3); assertTrue(hasFocus()); seen += focusedLabel()
            press(Key.DirectionRight, 3); assertTrue(hasFocus())
            seen += focusedLabel()
            if (before == focusedBounds()) return@repeat
        }
        repeat(14) { press(Key.DirectionUp); assertTrue("הפוקוס אבד אחרי חץ למעלה", hasFocus()) }
        println(">> seen=${seen.size}")
        assertTrue("החיצים לא הזיזו את הפוקוס (${seen.size})", seen.size >= 8)
    }

    @Test fun okOpensFullscreenAndBackReturns() {
        windowKey(android.view.KeyEvent.KEYCODE_DPAD_LEFT, times = 5)
        windowKey(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
        settle()
        assertTrue(vm.full)
        windowKey(android.view.KeyEvent.KEYCODE_CHANNEL_UP, times = 3)
        windowKey(android.view.KeyEvent.KEYCODE_DPAD_DOWN, times = 3)
        windowKey(android.view.KeyEvent.KEYCODE_BACK)
        settle()
        assertTrue("Back לא יצא ממסך מלא", !vm.full)
        assertTrue(focusedLabel().contains("חי"))
    }

    @Test fun rapidZappingDoesNotCrash() {
        rule.runOnUiThread { vm.full = true }
        rule.waitForIdle()
        repeat(150) { i ->
            rule.onRoot().performKeyInput { pressKey(if (i % 7 == 6) Key.DirectionDown else Key.DirectionUp) }
            rule.mainClock.advanceTimeBy(40)
        }
        rule.mainClock.advanceTimeBy(3_000)
        rule.waitForIdle()
        assertNotNull(vm.current)
        rule.runOnUiThread { vm.exitFull() }
        rule.waitForIdle()
        assertTrue(hasFocus())
    }

    @Test fun rapidCategoryBrowsingDoesNotCrash() {
        repeat(60) { i ->
            rule.runOnUiThread { vm.rowCat = vm.liveCats[i % vm.liveCats.size] }
            rule.mainClock.advanceTimeBy(30)
        }
        // גלילה מהירה בשורת הערוצים
        press(Key.DirectionDown)
        repeat(200) { rule.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }; rule.mainClock.advanceTimeBy(16) }
        repeat(200) { rule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }; rule.mainClock.advanceTimeBy(16) }
        rule.mainClock.advanceTimeBy(2_000); rule.waitForIdle()
        assertTrue(hasFocus())
    }

    /** Long OK on a channel opens the menu; adding to favorites creates the Favorites category; Back closes everything. */
    @Test fun longPressFavoritesAndMenu() {
        val ch = vm.byCat["c1"]!![3]
        rule.runOnUiThread { vm.channelOptions(ch) }
        settle()
        assertTrue("the menu has focus", hasFocus())
        rule.runOnUiThread { vm.options?.items?.first()?.second?.invoke(); vm.options = null }
        settle()
        assertTrue("favorites category exists", vm.liveCats.first().id == AppVm.FAV_ID)
        rule.runOnUiThread { vm.categoryOptions(CatKind.LIVE, vm.liveCats[1]) }
        settle()
        println(">> menu focus: " + focusedLabel() + " opts=" + vm.options?.title)
        windowKey(android.view.KeyEvent.KEYCODE_BACK)
        settle()
        assertTrue("Back closes the menu", vm.options == null)
        rule.runOnUiThread { vm.openGuide(ch) }
        rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        Thread.sleep(300) // the guide loads on a background thread (real time)
        rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        assertTrue("the guide has focus", hasFocus())
        windowKey(android.view.KeyEvent.KEYCODE_BACK)
        settle()
        println(">> guide after back: ${vm.guide?.progs?.size} err=${vm.guide?.error} full=${vm.full} opts=${vm.options}")
        assertTrue("Back closes the guide", vm.guide == null)
        rule.runOnUiThread { vm.recordingsOpen = true }
        settle()
        assertTrue("recordings has focus", hasFocus())
        println(">> rec nodes=" + rule.onAllNodesWithText("אין הקלטות עדיין").fetchSemanticsNodes().size)
        windowKey(android.view.KeyEvent.KEYCODE_BACK)
        settle()
        println(">> rec after back open=${vm.recordingsOpen}")
        assertTrue(!vm.recordingsOpen)
    }
}
