package com.plainbrowser.app

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.MotionPolicy
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The bar goes with what a finger does to a real page, and comes back; a page pulled past its top loads again. */
@RunWith(AndroidJUnit4::class)
class BarAndScrollOnThePhoneTest : BarAndPageTest() {
    /** Away: 1:1 with the finger to the pill, the page larger once and no layout of the window. Back: the same way, and nothing on the page was tapped. */
    @Test fun aDragTakesItToThePillAndBack() = onPage { id, _ ->
        val whole = place()
        val high = onMain { first.area.height }
        picture("rest")
        var layouts = 0
        val sizes = ArrayList<Int>()
        val counts = ViewTreeObserver.OnGlobalLayoutListener { layouts++ }
        val hears = View.OnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ -> if (sizes.lastOrNull() != bottom - top) sizes += bottom - top }
        onMain {
            first.area.viewTreeObserver.addOnGlobalLayoutListener(counts)
            first.area.addOnLayoutChangeListener(hears)
        }
        val finger = Finger()
        finger.goes(down = -40.0, steps = 12)
        finger.stands()
        val half = place()
        picture("half")
        assertTrue("it goes with the finger: $whole, $half", (hasButtons || half.centerY() > whole.centerY()) && half.width() < whole.width() - 20 * density)
        finger.goes(down = -60.0, steps = 12)
        finger.stands()
        finger.leaves()
        assertEquals(Rest.Small, rest())
        picture("pill")
        note("whole $whole, half $half, pill ${place()}, sizes $sizes of $high, layouts $layouts")
        assertEquals("layouts of the window in a drag", 0, layouts)
        assertEquals("the page gets one size more", 1, sizes.size)
        assertTrue("it is larger: $sizes", sizes.single() > high)
        Finger(y = window * 0.4f).goes(down = 60.0, steps = 14).run { stands(); leaves() }
        assertEquals(Rest.Whole, rest())
        assertEquals(whole, place())
        assertEquals(high, onMain { first.area.height })
        onMain { first.area.viewTreeObserver.removeOnGlobalLayoutListener(counts) }
        assertEquals("heron", onMain { tab(id).state.value.title })
    }

    @Test fun theSmallPillComesBackFirstAndEditsNext() = onPage { id, _ ->
        Finger().goes(down = -90.0, steps = 20).run { stands(); leaves() }
        assertEquals(Rest.Small, rest())
        place().run { tap(centerX(), centerY()) }
        assertEquals(Rest.Whole, rest())
        assertTrue("one tap opens no search", !onMain { isInSearch })
        assertEquals("the page heard nothing", "heron", onMain { tab(id).state.value.title })
        place().run { tap(centerX(), centerY()) }
        val _ = eventually("the search") { true.takeIf { isInSearch } }
    }

    /** The strip at the lower edge is the bar's, and a dp over it is the page's. */
    @Test fun aFlickTakesItAwayAndTheStripBringsItBack() = onPage { id, _ ->
        fun flick() {
            Finger().goes(down = -260.0, steps = 6).leaves()
            assertEquals(Rest.Away, rest())
        }
        flick()
        picture("away")
        note("away: the page ends at $pageEnd of $window, the strip is $strip high")
        tap(window / 3f, window - strip - 3 * density)
        eventually("the page has the tap over the strip", { "${tab(id).state.value.title}" }) { true.takeIf { tab(id).state.value.title == "taps 1" } }
        assertEquals(Rest.Away, rest())
        tap(window / 3f, window - strip + 3 * density)
        assertEquals(Rest.Whole, rest())
        assertEquals("the page heard nothing of the strip", "taps 1", onMain { tab(id).state.value.title })
    }

    /** On its way off the screen the small pill is still seen, over the strip: a tap there is meant for it. */
    @Test fun aPillThatLeavesTakesItsTap() = onPage { id, _ ->
        Finger().goes(down = -90.0, steps = 20).run { stands(); leaves() }
        assertEquals(Rest.Small, rest())
        val small = place().top
        val edge = window - strip
        var tapped = ""
        // Seen and tapped before one frame is drawn: nothing moves between.
        val sees = ViewTreeObserver.OnPreDrawListener {
            val at = placeNow()
            val y = at.top + 4 * density
            if (tapped.isEmpty() && at.top > small + density && y < edge - 2 * density) {
                tapped = "$at over $edge"
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val now = SystemClock.uptimeMillis()
                    MotionEvent.obtain(now, now, action, at.centerX(), y, 0).run { first.window.decorView.dispatchTouchEvent(this); recycle() }
                }
            }
            true
        }
        onMain { first.window.decorView.viewTreeObserver.addOnPreDrawListener(sees) }
        Finger().goes(down = -260.0, steps = 6).leaves()
        val _ = eventually("it was seen on its way") { true.takeIf { tapped.isNotEmpty() } }
        onMain { first.window.decorView.viewTreeObserver.removeOnPreDrawListener(sees) }
        assertEquals(Rest.Whole, rest())
        note("tapped at $tapped")
        assertEquals("the page heard nothing", "heron", onMain { tab(id).state.value.title })
    }

    /** With 112 or less to scroll nothing moves. */
    @Test fun aShortPageKeepsItWhole() = onPage(rows = 3) { _, _ ->
        val whole = place()
        Finger().goes(down = -200.0, steps = 20).run { stands(); leaves() }
        rests()
        assertEquals(whole, place())
    }

    /** With less movement the small pill stands at once where it rests, and the two looks dissolve over all of its height. */
    @Test fun withLessMovementItDissolves() {
        assumeTrue(PhoneSettings.isEmulator)
        PhoneSettings.set("global", "animator_duration_scale", "0")
        try {
            eventually("less movement") { true.takeIf { MotionPolicy.reduces } }
            onPage { _, _ ->
                val finger = Finger().goes(down = -50.0, steps = 12).apply { stands() }
                val held = place()
                finger.leaves()
                frame()
                val at = place()
                repeat(6) {
                    picture("dissolve-$it")
                    frame()
                }
                assertEquals("it is at its rest from the first frame", at, rests(::place))
                assertTrue("held $held, then $at", (hasButtons || at.centerY() > held.centerY()) && at.width() < held.width())
                picture("dissolved")
            }
        } finally {
            PhoneSettings.putBack { set("global", "animator_duration_scale", "1.0") }
            eventually("motion is on again") { true.takeIf { !MotionPolicy.reduces } }
        }
    }

    @Test fun aPullLoadsThePageOnce() = onPage { id, site ->
        val web = onMain { first.web!! }
        fun pull(by: Double, name: String, moves: (Float) -> Unit) {
            val finger = Finger(y = window * 0.25f)
            finger.goes(down = by, steps = 24)
            finger.stands()
            moves(onMain { web.translationY } / density)
            picture(name)
            finger.leaves()
        }
        pull(by = 80.0, "pull-short") { assertTrue("the page goes down a little: $it", it in 15f..60f) }
        eventually("it is back") { true.takeIf { web.translationY == 0f } }
        assertEquals("nothing is loaded", 1, site.asked.get())
        pull(by = 260.0, "pull-armed") { assertTrue("it is armed: $it", it in 85f..160f) }
        eventually("it is loaded again", { "${site.asked}" }) { true.takeIf { site.asked.get() == 2 && web.translationY == 0f && !tab(id).state.value.isLoading } }
        rests()
        picture("pull-after")
        assertEquals("once", 2, site.asked.get())
        assertEquals("at its top", 0, onMain { web.scrollY })
    }

    /** Down and up again with one finger: the page is at its place first, and scrolls on from there by no more than the finger went. */
    @Test fun aPullTurnedBackScrollsOnWithoutAJump() = onPage { _, site ->
        val web = onMain { first.web!! }
        val finger = Finger(y = window * 0.3f)
        finger.goes(down = 100.0, steps = 20)
        val steps = ArrayList<Int>()
        finger.goes(down = -160.0, steps = 32) { steps += onMain { web.scrollY } }
        finger.stands()
        finger.leaves()
        rests()
        val largest = steps.zipWithNext { a, b -> abs(b - a) }.max() / density
        note("turned back: $steps, ends at ${onMain { web.scrollY }}")
        assertTrue("no jump: $steps", largest < 20)
        assertEquals("the way past its place", 60f, onMain { web.scrollY } / density, 20f)
        assertEquals(1, site.asked.get())
    }
}
