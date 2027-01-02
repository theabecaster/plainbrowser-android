package com.plainbrowser.ui.designsystem.compose

import android.app.UiAutomation
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.designsystem.MenuPresence
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.withPrivateLook
import java.io.File
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The question that points at what asked it. Its pictures go into the app's folder `parts`. */
@RunWith(AndroidJUnit4::class)
class QuestionCardOnThePhoneTest {
    @get:Rule val byDay = PhoneByDay()
    @get:Rule val motion = PhoneInMotion()

    @Before fun glass() = onMain { GlassForTests.set(isOpaque = false) }
    @After fun asThePhoneHasIt() = onMain { GlassForTests.set(isOpaque = null) }

    private class Stage(val activity: ComponentActivity, val menu: PlainMenu) {
        var asks by mutableStateOf(true)
        /** Where what asks has moved to, in dp. */
        var moved by mutableStateOf<Int?>(null)
        val done = mutableListOf<String>()
        val density get() = activity.resources.displayMetrics.density
    }

    private val title = "Delete “Birds of the coast and of the open sea.pdf”?"
    private val message = "The file is removed from Files."

    /** The phone may have another text size of its own. */
    private fun Context.atText(scale: Float) = if (resources.configuration.fontScale == scale) this
        else ContextThemeWrapper(createConfigurationContext(Configuration(resources.configuration).also { it.fontScale = scale }), android.R.style.Theme_DeviceDefault_NoActionBar)

    /** What asks is 320 by 40 dp, [y] under the window's top, or a button of 48 at [x]. */
    private fun asking(y: Int, x: Int? = null, fontScale: Float = 1f, isPrivate: Boolean = false, isRightToLeft: Boolean = false, changesForm: Boolean = false, title: String = this.title, message: String? = this.message, answer: String = "Delete File", test: (Stage) -> Unit) = inWindow { activity ->
        val stage = onMain {
            activity.window.setDecorFitsSystemWindows(false)
            val stage = Stage(activity, PlainMenu(activity.atText(fontScale).withPrivateLook(isPrivate)))
            val question = Question(title, message, listOf(Question.Answer(answer, isDestructive = true, id = "delete") { stage.done += answer }), "Cancel") { stage.done += "Cancel" }
            val screen = ComposeView(activity).apply {
                setContent {
                    PlainTheme(isPrivate) {
                        CompositionLocalProvider(LocalPlainMenu provides stage.menu, LocalDensity provides Density(stage.density, fontScale)) {
                            val anchor = rememberMenuAnchor()
                            Box(Modifier.fillMaxSize().background(Palette.paperCard.color)) {
                                Box(Modifier.offset((x ?: 30).dp, (stage.moved ?: y).dp).size(if (x == null) 320.dp else 48.dp, 40.dp).anchors(anchor)) { BasicText("Birds") }
                                if (stage.asks) AskQuestion(question, anchor, changesForm) { stage.done += "gone"; stage.asks = false }
                            }
                        }
                    }
                }
            }
            if (isRightToLeft) stage.menu.layoutDirection = View.LAYOUT_DIRECTION_RTL
            activity.setContentView(FrameLayout(activity).apply { addView(screen); addView(stage.menu) })
            stage
        }
        test(stage)
    }

    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { group.getChildAt(it).all() } } ?: emptyList())
    private fun Stage.words(text: String) = menu.all().filterIsInstance<TextView>().last { it.text.toString() == text }
    private fun View.place() = RectF().also { val at = IntArray(2); getLocationInWindow(at); it.set(at[0].toFloat(), at[1].toFloat(), at[0] + width * 1f, at[1] + height * 1f) }
    private fun Stage.stands() = eventually("it stands", true) { menu.isOpen && menu.getChildAt(0).run { alpha == 1f && scaleX == 1f } && words("Delete File").height > 0 }
    /** The card: its words begin 30 from its side and 22.7 under its top, its answer ends 16 over its foot. */
    private fun Stage.card() = RectF(words(title).place().left - 30 * density, words(title).place().top - (22.7f * density).roundToInt(), words(title).place().right + 30 * density, words("Delete File").place().bottom + 16 * density)
    private fun Stage.tap(x: Float, y: Float) = onMain {
        val from = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(from, SystemClock.uptimeMillis(), action, x, y, 0).run { activity.window.decorView.dispatchTouchEvent(this); recycle() }
    }

    @Test fun itStandsOverWhatAskedWhereItFitsAndElseUnderIt() {
        for (y in listOf(500, 60)) asking(y) { stage ->
            stage.stands()
            onMain {
                val card = stage.card()
                val dp = stage.density
                assertEquals("as wide as the iPhone's", 240 * dp, card.width(), 2f)
                assertEquals("its middle is that of what is seen of the row", (30 * dp + minOf(350 * dp, stage.activity.window.decorView.width * 1f)) / 2, card.centerX(), 2f)
                if (y == 500) assertEquals("the pointer touches the row's top", (y - 12.7f) * dp, card.bottom, 3f)
                else assertEquals("the pointer touches the row's foot", (y + 40 + 12.7f) * dp, card.top, 3f)
                val answer = stage.words("Delete File").place()
                assertEquals("a capsule as on the iPhone", listOf(208f, 48f), listOf(answer.width(), answer.height()).map { Math.round(it / dp).toFloat() })
            }
        }
    }

    /** The iPhone's longest answer, of Settings, stands on one line. */
    @Test fun aLongAnswerStaysOnOneLine() = asking(500, answer = "Clear History and Data") { stage ->
        eventually("it stands", true) { stage.menu.isOpen && stage.words("Clear History and Data").layout != null }
        assertEquals(1, onMain { stage.words("Clear History and Data").lineCount })
    }

    /** A small button's question stands beside it with the pointer on its edge, and at the largest text under it, inside the window. Well under the status bar: a card beside a button next to that has no room for its pointer. */
    @Test fun aButtonsQuestionStandsAtItsSide() {
        for (scale in listOf(1f, 2f)) asking(160, x = 8, fontScale = scale) { stage ->
            stage.stands()
            onMain {
                if (scale == 1f) assertEquals((8 + 48 + 12.7f) * stage.density, stage.card().left, 2f)
                else assertTrue("${stage.card()}", stage.card().left >= 7 * stage.density && stage.words(title).place().top > 200 * stage.density)
            }
        }
    }

    /** English in a window that reads from the right begins at its right edge, as on the iPhone. */
    @Test fun itsWordsBeginWhereTheWindowDoes() = asking(500, isRightToLeft = true) { stage ->
        stage.stands()
        onMain {
            for (words in listOf(stage.words(title), stage.words(message))) assertTrue("${words.text}", (0 until words.lineCount).all { words.layout.getLineRight(it) >= words.width - 1 } && words.layout.getLineLeft(0) > 0)
        }
    }

    /** A title with no sentence is in plain words, in the middle where it is one line. */
    @Test fun aTitleAloneIsTheWholeQuestion() {
        for ((asked, lines) in listOf("Clear all history?" to 1, "Clear the last hour of history?" to 2)) asking(60, x = 8, title = asked, message = null, answer = "Clear") { stage ->
            eventually("it stands", true) { stage.menu.isOpen && stage.menu.getChildAt(0).scaleX == 1f && stage.words("Clear").height > 0 }
            onMain {
                val words = stage.words(asked)
                val answer = stage.words("Clear")
                assertEquals(lines, words.lineCount)
                assertEquals(listOf(400, 500), listOf(words, answer).map { it.typeface.weight })
                assertEquals("in the middle", lines == 1, words.layout.getLineLeft(0) > 10 * stage.density)
                assertEquals("down to the answer", 17.5f, (answer.place().top - words.place().bottom) / stage.density, 0.5f)
            }
        }
    }

    /** The card's way out carries nothing: a window that ends meanwhile takes no answer with it. */
    @Test fun theAnswerHappensOnceAndAtTheTap() = asking(500) { stage ->
        stage.stands()
        onMain {
            val answer = stage.words("Delete File")
            answer.performClick()
            answer.performClick()
            assertEquals("while the card still goes", listOf("gone", "Delete File") to View.VISIBLE, stage.done.toList() to stage.menu.visibility)
        }
        eventually("it is gone", View.GONE) { stage.menu.visibility }
        eventually("once", listOf("gone", "Delete File")) { stage.done.toList() }
        assertFalse(MenuPresence.isOpen)
    }

    @Test fun aTouchBesideItAndBackAreTheWayOut() {
        for (isTouch in listOf(true, false)) asking(500) { stage ->
            stage.stands()
            if (isTouch) stage.tap(20 * stage.density, 620 * stage.density) else onMain { stage.menu.close() }
            eventually("it is gone", View.GONE) { stage.menu.visibility }
            eventually("no answer", listOf("gone", "Cancel")) { stage.done.toList() }
        }
    }

    /** TalkBack hears the title, the sentence and the answer, and every part of it has a way out. */
    @Test fun talkBackHearsItAndCanLeave() = asking(500) { stage ->
        stage.stands()
        onMain {
            assertEquals(title, stage.menu.getChildAt(0).accessibilityPaneTitle)
            val nodes = listOf(title, message, "Delete File").map { stage.words(it).createAccessibilityNodeInfo() }
            assertTrue("a heading", nodes[0].isHeading)
            assertEquals(listOf("android.widget.Button", "delete"), nodes[2].run { listOf(className, viewIdResourceName) })
            for (node in nodes) assertTrue("${node.text}", node.isDismissable && AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS in node.actionList)
            assertTrue(stage.words(message).performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS.id, null))
        }
        eventually("no answer", listOf("gone", "Cancel")) { stage.done.toList() }
    }

    /** The card goes with whatever asked. */
    @Test fun itGoesWithWhatAsked() = asking(500) { stage ->
        stage.stands()
        onMain { stage.asks = false }
        eventually("it is gone", View.GONE) { stage.menu.visibility }
        assertEquals(listOf("gone", "Cancel"), onMain { stage.done.toList() })
    }

    /** What asks moves in its list: the card goes along in the same frames. */
    @Test fun itStaysAtWhatAskedAsThatMoves() = asking(500) { stage ->
        stage.stands()
        for (y in 490 downTo 400 step 10) {
            onMain { stage.moved = y }
            frames(2)
            onMain { assertEquals("at $y", (y - 12.7f) * stage.density, stage.card().bottom, 3f) }
        }
        assertEquals(emptyList<String>(), onMain { stage.done.toList() })
    }

    /** Out of sight, and not gone: nobody answers a question about something they do not see. */
    @Test fun itClosesWhereWhatAskedIsOutOfSight() = asking(500) { stage ->
        stage.stands()
        var whileItLeaves: Int? = null
        val answer = onMain {
            val answer = stage.words("Delete File")
            stage.menu.viewTreeObserver.addOnPreDrawListener {
                if (!stage.menu.isOpen && whileItLeaves == null) {
                    whileItLeaves = stage.menu.visibility
                    answer.performClick()
                }
                true
            }
            stage.moved = 5000
            answer
        }
        eventually("it is gone", View.GONE) { stage.menu.visibility }
        assertEquals("pressed on its way out", View.VISIBLE, onMain { answer.performClick(); whileItLeaves })
        frames(5)
        assertEquals(listOf("gone", "Cancel"), onMain { stage.done.toList() })
    }

    /** A sheet that keeps its question: it is there in the next Activity of its window, before the sheet has come and its row has been laid out. */
    private inner class Keeping(window: HostWindow, private val rowAt: Float = 400f) {
        val stage = Stage(window, PlainMenu(window.atText(1f))).apply { asks = false }
        /** Asked from now on. */
        var ask = { }
        /** What asked is gone from its list, and the sheet goes on. */
        var drop = { }
        private var there: LayoutCoordinates? = null
        /** What is seen of the row now: a sheet that moves tells nobody. */
        val row get() = there?.boundsInWindow() ?: androidx.compose.ui.geometry.Rect.Zero
        private val question = Question(title, message, listOf(Question.Answer("Delete File", isDestructive = true, id = "delete") { stage.done += "Delete File" }), "Cancel") { stage.done += "Cancel" }
        val host = PlainComposeHost(window, "keeping") {
            var asks by rememberSaveable { mutableStateOf(false) }
            ask = { asks = true }
            drop = { asks = false }
            CompositionLocalProvider(LocalPlainMenu provides stage.menu) {
                val anchor = rememberMenuAnchor()
                Box(Modifier.fillMaxSize().background(Palette.paperCard.color).verticalScroll(rememberScrollState())) {
                    Box(Modifier.height((rowAt + 2000).dp))
                    Box(Modifier.offset(30.dp, rowAt.dp).size(320.dp, 40.dp).anchors(anchor).onGloballyPositioned { there = it }.clickable { asks = true }) { BasicText("Birds") }
                    if (asks) AskQuestion(question, anchor) { stage.done += "gone"; asks = false }
                }
            }
        }
        private val sheet = FrameLayout(window).apply { visibility = View.GONE; addView(host) }

        init {
            window.window.setDecorFitsSystemWindows(false)
            window.setContentView(FrameLayout(window).apply { addView(sheet); addView(stage.menu) })
        }

        /** From below, without another layout on its way. */
        fun comes() {
            sheet.translationY = stage.activity.window.decorView.height.toFloat()
            sheet.visibility = View.VISIBLE
            sheet.animate().translationY(0f).duration = 300
        }

        fun standsAtItsRow() {
            stage.stands()
            eventually("the sheet rests", 0f) { sheet.translationY }
            frames(3)
            onMain { assertEquals("the pointer touches the row's top", row.top - 12.7f * stage.density, stage.card().bottom, 3f) }
        }

        /** What Compose says of a list that TalkBack has scrolled. It says it only to a service that is on. */
        fun hearsTalkBackScroll() = onMain { val _ = host.requestSendAccessibilityEvent(host.getChildAt(0), AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED)) }

        /** A finger that goes up by [by] dp and rests before it leaves, so that nothing glides on. */
        fun scrolls(by: Int) {
            val from = SystemClock.uptimeMillis()
            val x = 200 * stage.density
            val y = 600 * stage.density
            fun sends(action: Int, at: Int, up: Float) = onMain {
                MotionEvent.obtain(from, from + at * 16L, action, x, y - up * stage.density, 0).run { stage.activity.window.decorView.dispatchTouchEvent(this); recycle() }
            }
            sends(MotionEvent.ACTION_DOWN, 0, 0f)
            for (step in 1..40) { sends(MotionEvent.ACTION_MOVE, step, minOf(by, step * by / 20).toFloat()); frames(1) }
            sends(MotionEvent.ACTION_UP, 41, by.toFloat())
        }
    }

    private fun inAWindowMadeAnew(isBelow: Boolean = false, test: (Keeping) -> Unit) = inHostWindow { window ->
        onMain { window.firstFrame.drawn() }
        val first = onMain { Keeping(window).also { it.comes() } }
        frames(30)
        onMain { first.ask() }
        first.standsAtItsRow()
        val next = window.madeAnew()
        val second = onMain { if (isBelow) Keeping(next, next.window.decorView.resources.displayMetrics.run { heightPixels / density } + 150) else Keeping(next) }
        frames(10)
        assertEquals("the window that went gave no answer", emptyList<String>(), onMain { first.stage.done.toList() })
        assertEquals("no place yet is no answer", emptyList<String>(), onMain { second.stage.done.toList() })
        test(second)
    }

    @Test fun inAWindowMadeAnewItStandsAtItsRowAgain() {
        for (isAnswered in listOf(true, false)) inAWindowMadeAnew { again ->
            onMain { again.comes() }
            again.standsAtItsRow()
            if (isAnswered) onMain { again.stage.words("Delete File").performClick() } else again.stage.tap(20 * again.stage.density, 620 * again.stage.density)
            eventually("its answer", listOf("gone", if (isAnswered) "Delete File" else "Cancel")) { again.stage.done.toList() }
            eventually("it is gone", View.GONE) { again.stage.menu.visibility }
        }
    }

    /** The sheet is closed before it was seen, or its row is gone from the list: the question is over, and does not come up later. */
    @Test fun aQuestionWhoseRowNeverComesEndsWithoutAnAnswer() {
        for (isClosed in listOf(true, false)) inAWindowMadeAnew { again ->
            onMain { if (isClosed) again.host.forget() else again.drop() }
            eventually("no answer", listOf("gone", "Cancel")) { again.stage.done.toList() }
            onMain { again.comes() }
            frames(40)
            assertEquals("once, and no card", listOf("gone", "Cancel") to View.GONE, onMain { again.stage.done.toList() to again.stage.menu.visibility })
        }
    }

    /** After a turn the row is below what is seen. A finger, a key and TalkBack each go on without the question, which comes again only for a tap on the row. */
    @Test fun whoeverGoesOnInTheSheetIsNotAskedLater() {
        for (way in listOf("finger", "key", "TalkBack")) inAWindowMadeAnew(isBelow = true) { again ->
            onMain { again.comes() }
            frames(40)
            assertEquals("out of sight is no answer yet", emptyList<String>(), onMain { again.stage.done.toList() })
            when (way) {
                "finger" -> again.scrolls(400)
                "key" -> instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_A)
                else -> again.hearsTalkBackScroll()
            }
            eventually("no answer, by $way", listOf("gone", "Cancel")) { again.stage.done.toList() }
            if (way != "finger") again.scrolls(400)
            eventually("the row is in sight", true) { again.row.height >= 39 * again.stage.density }
            frames(40)
            assertEquals("no card by itself, after $way", listOf("gone", "Cancel") to View.GONE, onMain { again.stage.done.toList() to again.stage.menu.visibility })
            val row = onMain { again.row }
            again.stage.tap(row.center.x, row.center.y)
            again.standsAtItsRow()
            onMain { again.stage.words("Delete File").performClick() }
            eventually("its answer", listOf("gone", "Cancel", "gone", "Delete File")) { again.stage.done.toList() }
        }
    }

    /** At twice the text size the card still points, stays in the window, and its answer can be reached whole and pressed. */
    @Test fun atTheLargestTextItGrowsAndScrolls() {
        for (words in listOf(message, message.repeat(12))) asking(500, fontScale = 2f, message = words) { stage ->
            stage.stands()
            onMain {
                val answer = stage.words("Delete File")
                answer.requestRectangleOnScreen(Rect(0, 0, answer.width, answer.height), true)
            }
            frames(5)
            onMain {
                val answer = stage.words("Delete File")
                val seen = Rect()
                assertTrue(answer.getGlobalVisibleRect(seen))
                assertEquals("all of the answer", listOf(answer.width, answer.height), listOf(seen.width(), seen.height()))
                assertTrue("in the window: $seen", seen.bottom <= stage.activity.window.decorView.height && seen.top >= 0)
                answer.performClick()
            }
            eventually("once", listOf("gone", "Delete File")) { stage.done.toList() }
        }
    }

    /** Only where the iPhone's own question changes form (`AccessibleQuestion`). */
    @Test fun whoeverAsksForItHasTheOtherFormAtTheLargestText() = asking(500, fontScale = 2f, changesForm = true) { stage ->
        val reader = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val end = SystemClock.uptimeMillis() + 10_000
        // Compose answers no search by text: the tree is walked.
        fun AccessibilityNodeInfo.says(words: String): Boolean = text?.toString() == words || (0 until childCount).any { getChild(it)?.says(words) == true }
        while (reader.rootInActiveWindow?.let { it.says(title) && it.says("Cancel") } != true) { check(SystemClock.uptimeMillis() < end) { "no Cancel" }; frames(2) }
        assertFalse(onMain { stage.menu.isOpen })
    }

    @Test fun pictures() {
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }
        for (name in listOf("day", "night", "private", "day-contrast", "night-contrast", "large", "side", "side-night", "side-large")) {
            val isNight = "night" in name
            val isSide = name.startsWith("side")
            setNight(if (isNight) "yes" else "no")
            setContrast(if (name.endsWith("contrast")) "1.0" else "0.0")
            eventually("the look", isNight) { instrumentation.targetContext.resources.configuration.isNightModeActive }
            for (y in if (isSide) listOf(60) else listOf(500, 60)) asking(
                y, x = if (isSide) 8 else null, fontScale = if ("large" in name) 2f else 1f, isPrivate = name == "private",
                title = if (isSide) "Clear the last hour of history?" else title, message = if (isSide) null else message, answer = if (isSide) "Clear Last Hour" else "Delete File",
            ) { stage ->
                eventually("it stands", true) { stage.menu.isOpen && stage.menu.getChildAt(0).run { alpha == 1f && scaleX == 1f } }
                frames(20)
                File(folder, "question-$name-${if (y == 60) "under" else "over"}.png").outputStream().use { stage.activity.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
}
