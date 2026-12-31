package com.plainbrowser.ui.designsystem.compose

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.SheetPages
import com.plainbrowser.ui.designsystem.SheetStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The screens of a sheet, one over the other, in a fitted sheet on a real display. */
@RunWith(AndroidJUnit4::class)
class SheetPagesOnThePhoneTest {
    @get:Rule val byDay = PhoneByDay()
    @get:Rule val motion = PhoneInMotion()

    /** A field and [count] rows, each 56 dp high. */
    private class Rows(context: Context, count: Int) : SheetContent {
        private val row = (56 * context.resources.displayMetrics.density).toInt()
        var under = -1
        var taps = 0
        val field = EditText(context).apply { hint = "Field" }
        override val view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(field, LinearLayout.LayoutParams(-1, row))
            repeat(count) { at -> addView(TextView(context).apply { text = "Row $at"; setOnClickListener { taps++ } }, LinearLayout.LayoutParams(-1, row)) }
        }
        override fun setFoot(pixels: Int) { under = pixels; view.setPadding(0, 0, 0, pixels) }
    }

    private class Screen(val activity: Activity, val frame: FrameLayout, val sheet: PlainSheet, val pages: SheetPages, val first: Rows) {
        val second = Rows(activity, 6)
        var turns = 0
        val row = (56 * activity.resources.displayMetrics.density).toInt()
        val panel: View get() = sheet.getChildAt(1)
        val width get() = pages.width.toFloat()
    }

    private fun withPages(isMirrored: Boolean = false, test: (Screen) -> Unit) = inWindow { activity ->
        val screen = onMain {
            activity.window.setDecorFitsSystemWindows(false)
            val frame = FrameLayout(activity).apply { layoutDirection = if (isMirrored) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }
            val first = Rows(activity, 3)
            val pages = SheetPages(activity, first)
            val sheet = PlainSheet(activity, pages, listOf(SheetStop.Fitted), "Settings")
            frame.addView(sheet)
            activity.setContentView(frame)
            Screen(activity, frame, sheet, pages, first).also { screen -> pages.turned = { screen.turns++ } }
        }
        eventually("laid out", true) { screen.frame.height > 0 && screen.frame.hasWindowFocus() }
        onMain { screen.sheet.open() }
        screen.rests("open")
        test(screen)
    }

    private fun Screen.rests(what: String) {
        var before = emptyList<Float>()
        var same = 0
        eventually("$what: it rests", true) {
            val now = listOf(panel.translationY, first.view.translationX, second.view.translationX, pages.childCount.toFloat())
            same = if (now == before && panel.width > 0) same + 1 else 0
            before = now
            same > 12
        }
    }

    private fun Screen.high() = onMain { frame.height - panel.translationY - first.under }.toInt()
    /** Adding nothing makes -0 a 0. */
    private fun Screen.places() = onMain { listOf(first.view.translationX, second.view.translationX).map { it + 0f } }
    private fun Screen.pushSecond() { onMain { pages.push(second) }; rests("pushed") }

    @Test fun aNewScreenComesOverTheLastAndTheSheetTakesItsHeight() = withPages { screen ->
        assertEquals(4 * screen.row.toFloat(), screen.high().toFloat(), 2f)
        onMain { screen.pages.push(screen.second) }
        eventually("on its way", true) { screen.second.view.translationX > 0 && screen.second.view.translationX < screen.width && screen.first.view.translationX < 0 }
        screen.rests("pushed")
        assertEquals(listOf(0f, 0f), screen.places())
        assertEquals(7 * screen.row.toFloat(), screen.high().toFloat(), 2f)
        onMain {
            assertEquals(listOf(1, 1), listOf(screen.pages.depth, screen.turns))
            assertEquals(View.INVISIBLE, screen.first.view.visibility)
            assertEquals("the foot is the new one's too", screen.first.under, screen.second.under)
            assertTrue(screen.pages.pop())
        }
        screen.rests("back")
        assertEquals(4 * screen.row.toFloat(), screen.high().toFloat(), 2f)
        onMain {
            assertEquals(listOf(0, 2, 1), listOf(screen.pages.depth, screen.turns, screen.pages.childCount))
            assertEquals(View.VISIBLE, screen.first.view.visibility)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, screen.first.view.importantForAccessibility)
            assertFalse("the first screen's Back is the sheet's", screen.pages.pop())
        }
    }

    @Test fun backGoesWithTheFingerAndACancelBringsThePageBack() {
        for (mirrored in listOf(false, true)) withPages(mirrored) { screen ->
            val side = if (mirrored) -1 else 1
            screen.pushSecond()
            onMain {
                screen.pages.backHeld(0.5f)
                assertEquals(View.VISIBLE, screen.first.view.visibility)
                assertEquals(side * screen.width / 2, screen.second.view.translationX, 1f)
                assertEquals(-side * screen.width * 0.15f, screen.first.view.translationX, 1f)
                screen.pages.backCancelled()
            }
            screen.rests("cancelled")
            assertEquals(listOf(0f, 0f), screen.places())
            onMain { assertEquals(listOf(View.INVISIBLE, 1), listOf(screen.first.view.visibility, screen.pages.depth)) }
            onMain {
                screen.pages.backHeld(0.4f)
                screen.pages.pop()
                assertEquals("on from the finger", side * screen.width * 0.4f, screen.second.view.translationX, 1f)
            }
            screen.rests("gone")
            onMain { assertEquals(listOf(0, 1), listOf(screen.pages.depth, screen.pages.childCount)); assertEquals(0f, screen.first.view.translationX, 0f) }
        }
    }

    /** Back in the middle of a push: the page below stays to be seen. */
    @Test fun aPageThatIsStillComingCanGoBack() = withPages { screen ->
        onMain { screen.pages.push(screen.second) }
        frames(4)
        onMain { screen.pages.pop() }
        screen.rests("back")
        onMain {
            assertEquals(listOf(View.VISIBLE, 0, 1), listOf(screen.first.view.visibility, screen.pages.depth, screen.pages.childCount))
            screen.pages.push(screen.second)
            screen.pages.pop()
            screen.pages.push(screen.second)
        }
        screen.rests("pushed again")
        onMain { assertEquals(listOf(View.INVISIBLE, 1, 2), listOf(screen.first.view.visibility, screen.pages.depth, screen.pages.childCount)) }
    }

    /** A second tap on a page that goes reaches nothing. */
    @Test fun aPageOnItsWayTakesNoTouch() = withPages { screen ->
        fun tap() = onMain {
            val from = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(from, from, action, screen.width / 2, screen.row * 1.5f, 0).run { screen.pages.dispatchTouchEvent(this); recycle() }
        }
        screen.pushSecond()
        tap()
        eventually("a page at rest does", 1) { screen.second.taps }
        onMain { screen.pages.pop() }
        tap()
        screen.rests("back")
        assertEquals(listOf(0, 1), onMain { listOf(screen.first.taps, screen.second.taps) })
    }

    /** While a finger holds Back the page below is seen, and another finger on it reaches nothing: the person has not gone there yet. */
    @Test fun underAHeldBackNothingTakesATouch() = withPages { screen ->
        fun tap() = onMain {
            val from = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(from, from, action, screen.width / 8, screen.row * 1.5f, 0).run { screen.pages.dispatchTouchEvent(this); recycle() }
        }
        screen.pushSecond()
        onMain { screen.pages.backHeld(0.5f) }
        tap()
        frames(3)
        onMain { screen.pages.backCancelled() }
        screen.rests("cancelled")
        assertEquals(listOf(0, 0), onMain { listOf(screen.first.taps, screen.second.taps) })
        tap()
        eventually("and again when it is back", 1) { screen.second.taps }
    }

    /** A link opens a third screen while Back is held: the two below are where they were, out of sight. */
    @Test fun aPushDuringAHeldBackPutsThePagesBack() = withPages { screen ->
        screen.pushSecond()
        val third = onMain { Rows(screen.activity, 2) }
        onMain { screen.pages.backHeld(0.5f); screen.pages.push(third) }
        screen.rests("pushed")
        assertEquals(listOf(0f, 0f), screen.places())
        assertEquals(listOf(View.INVISIBLE, View.INVISIBLE, 2), onMain { listOf(screen.first.view.visibility, screen.second.view.visibility, screen.pages.depth) })
        onMain { screen.pages.pop() }
        screen.rests("back")
        assertEquals(listOf(View.INVISIBLE, View.VISIBLE, 1), onMain { listOf(screen.first.view.visibility, screen.second.view.visibility, screen.pages.depth) })
    }

    /** Closed on its second screen, it opens on the first, at that one's height. */
    @Test fun theNextOpeningBeginsOnTheFirstScreen() = withPages { screen ->
        screen.pushSecond()
        onMain { screen.sheet.close() }
        eventually("gone", View.GONE) { screen.sheet.visibility }
        onMain { screen.sheet.open() }
        screen.rests("again")
        assertEquals(listOf(0, 1, View.VISIBLE, View.IMPORTANT_FOR_ACCESSIBILITY_AUTO), onMain { listOf(screen.pages.depth, screen.pages.childCount, screen.first.view.visibility, screen.first.view.importantForAccessibility) })
        assertEquals(listOf(0f, 0f), screen.places())
        assertEquals(4 * screen.row.toFloat(), screen.high().toFloat(), 2f)
    }

    @Test fun theKeyboardGoesWithItsPage() = withPages { screen ->
        onMain { screen.first.field.requestFocus(); screen.frame.windowInsetsController!!.show(WindowInsets.Type.ime()) }
        eventually("the keyboard", true) { screen.frame.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        screen.pushSecond()
        eventually("no keyboard", false) { screen.frame.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        assertFalse(onMain { screen.first.field.hasFocus() })
    }

    @Test fun withLessMovementTheScreensDissolve() = withPages { screen ->
        setMotion("0")
        eventually("motion is off", true) { MotionPolicy.reduces }
        onMain {
            screen.first.view.setBackgroundColor(Color.RED)
            screen.pages.push(screen.second)
            screen.second.view.setBackgroundColor(Color.BLUE)
            assertEquals(listOf(0f, 0f), listOf(screen.first.view.translationX, screen.second.view.translationX))
            assertEquals(View.INVISIBLE, screen.first.view.visibility)
        }
        // On the display itself, beside the words: from the one to the other through both.
        val seen = mutableListOf<Int>()
        val end = SystemClock.uptimeMillis() + 5_000
        while (seen.lastOrNull() != Color.BLUE && SystemClock.uptimeMillis() < end) seen += screen.activity.onScreen(screen.pages, screen.pages.width - 20, screen.row / 2 + screen.row)
        note("dissolve: ${seen.map { "%06x".format(it and 0xffffff) }}")
        assertEquals(Color.BLUE, seen.last())
        assertTrue("a part of each: $seen", seen.any { Color.red(it) in 20..235 && Color.blue(it) in 20..235 })
    }
}
