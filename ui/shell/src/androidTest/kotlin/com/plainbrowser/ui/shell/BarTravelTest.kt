package com.plainbrowser.ui.shell

import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.ChromeGeometry
import com.plainbrowser.core.browsercore.ChromeRest
import com.plainbrowser.core.browsercore.PageFoot
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.ui.designsystem.BarButton
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.MotionPolicy
import java.lang.reflect.Proxy
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The bar and the pull with a finger and a page that say what they like, in any order. What a real page does is the app's to test. */
@RunWith(AndroidJUnit4::class)
class BarTravelTest {
    private class Screen(activity: ComponentActivity) : BarTravel.Room, PagePuller.Room {
        private val density = activity.resources.displayMetrics.density
        private val looking = activity.looking()
        val asks = ArrayList<(PageFoot) -> Unit>()
        var reloads = 0
        val page = View(looking)
        val bar = PhoneBarView(looking)
        private val pages = PageArea(looking)
        val arrow = PullArrow(looking)
        private val puller = PagePuller(pages, arrow, this)
        val travel = BarTravel(bar, pages, this, puller)
        private var began = 0L
        private var at = 0L
        private var y = 0f
        private var scroll = 0
        private var exact = 0f

        init {
            activity.setContentView(FrameLayout(looking).apply {
                for (view in listOf(pages, arrow)) addView(view)
                addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            })
            pages.add(Proxy.newProxyInstance(EngineView::class.java.classLoader, arrayOf(EngineView::class.java)) { _, called, _ -> page.takeIf { called.name == "getView" } } as EngineView, 0, below = false)
            bar.show(onPage())
            window()
            travel.rules(mayHide = true, assists = false)
        }

        override fun size(rest: ChromeRest) = Unit
        override fun moved() = Unit
        override fun stands() = Unit
        override fun askFoot(covered: Int, then: (PageFoot) -> Unit) { asks += then }
        override val mayReload = true
        override val ground = Color.WHITE
        override fun reload() { reloads++ }

        fun window(width: Int = 400, clear: Rect? = null) = travel.stand(ChromeGeometry(700.0, 32.0, hasButtonBar = false), 0.0, width, clear)

        private fun tell(action: Int) {
            val event = MotionEvent.obtain(began, at, action, 200f, y, 0)
            travel.finger(event)
            puller.told(event).let { if (it !== event) it.recycle() }
            event.recycle()
        }

        fun down() {
            began = SystemClock.uptimeMillis()
            at = began
            y = 300 * density
            tell(MotionEvent.ACTION_DOWN)
        }

        /** The finger goes [by], in dp, in steps of 8 ms, and the page with it if it [scrolls]. */
        fun goes(by: Int, steps: Int = 10, scrolls: Boolean = true) = repeat(steps) {
            at += 8
            y += by * density / steps
            tell(MotionEvent.ACTION_MOVE)
            if (!scrolls) return@repeat
            // Each step on its own would lose a part of a pixel.
            exact -= by * density / steps
            pageGoes(to = exact.roundToInt())
        }

        /** First the way that makes it a scroll, and then [by] of the page. */
        fun drags(by: Int, steps: Int = 10) {
            down()
            goes(if (by < 0) -12 else 12, steps = 2, scrolls = false)
            goes(by, steps)
        }

        private fun pageGoes(to: Int) {
            val from = scroll
            scroll = to
            travel.scrolled(from, to, (8000 * density).toInt(), 400)
        }

        fun standsAt(dp: Int) {
            exact = dp * density
            scroll = exact.roundToInt()
        }

        /** It rested first, so it is no flick. */
        fun up(rested: Boolean = true) {
            if (rested) at += 300
            tell(MotionEvent.ACTION_UP)
        }

        fun secondFinger() {
            val fingers = Array(2) { MotionEvent.PointerProperties().apply { id = it } }
            val places = Array(2) { MotionEvent.PointerCoords().apply { x = 200f + it * 50; y = this@Screen.y } }
            val action = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            val event = MotionEvent.obtain(began, at, action, 2, fingers, places, 0, 0, 1f, 1f, 0, 0, 0, 0)
            travel.finger(event)
            puller.told(event).let { if (it !== event) it.recycle() }
            event.recycle()
        }

        fun cancels() = tell(MotionEvent.ACTION_CANCEL)

        /** The bar leaves the screen. */
        fun hides() {
            drags(-300)
            up()
        }

        /** What the Tab key and TalkBack come to. */
        val reached get() = ArrayList<View>().also { bar.addFocusables(it, View.FOCUS_FORWARD, View.FOCUSABLES_ALL) }
        val isPillReached get() = bar.pill in reached
    }

    private fun onScreen(test: Screen.() -> Unit) = inWindow { activity ->
        val screen = onMain { Screen(activity) }
        eventually("it stands", true) { screen.bar.width > 0 && screen.page.height > 0 && activity.hasWindowFocus() }
        screen.test()
    }

    private fun Screen.isAway() = eventually("the bar is away", 2.0) { travel.progress }

    @Test fun anotherTabIsScrolledFromItsOwnPlace() = onScreen {
        onMain {
            drags(-10)
            up()
            travel.follows()
            standsAt(3000)
            drags(-20)
            assertEquals("it has gone as far as the page", 20 / 56.0, travel.progress, 0.03)
            up()
        }
        eventually("and back", 0.0) { travel.progress }
    }

    /** As the iPhone's: the signs of the side buttons go evenly, their glass stays until the last moment. */
    @Test fun theGlassOfTheSideButtonsStaysLongerThanTheirSigns() = onScreen {
        fun parts() = (0 until bar.childCount).map(bar::getChildAt).filter { it !== bar.pill && it.isVisible }
        fun seen() = parts().run { filterIsInstance<GlassView>().map { it.ink }.distinct() to filterIsInstance<BarButton>().map { it.alpha }.distinct() }
        onMain {
            assertEquals(listOf(1f) to listOf(1f), seen())
            drags(-10)
            val (glass, signs) = seen()
            assertEquals(ChromeGeometry.phoneBarCapsulesAlpha(travel.progress).toFloat(), signs.single(), 0.001f)
            assertEquals(ChromeGeometry.phoneBarGlassAlpha(signs.single().toDouble()).toFloat(), glass.single(), 0.001f)
            goes(-20)
            assertEquals("both are gone", listOf(0f) to listOf(0f), seen())
            up()
        }
    }

    /** The bar that another tab or a turn of the phone brings back at once is there for everybody. */
    @Test fun aBarThatIsBackAtOnceCanBeReached() = onScreen {
        for (way in listOf<Screen.() -> Unit>({ travel.follows() }, { window(width = 500) }, { window(width = 500, clear = Rect(0, 0, 200, 700)) })) {
            onMain {
                assertTrue("it is there", isPillReached)
                hides()
            }
            isAway()
            onMain {
                assertTrue("it is away, and nobody comes to it: $reached", reached.isEmpty())
                way()
                assertEquals(0.0, travel.progress, 0.0)
                assertTrue("it is back", isPillReached)
            }
        }
        onMain {
            drags(-30)
            val there = travel.progress
            window(width = 500, clear = Rect(0, 0, 200, 700))
            assertEquals("the same window once more", there, travel.progress, 0.0)
            up()
        }
    }

    /** The page stops as the finger leaves, and only then the bar goes: no step of the page follows. */
    @Test fun aFooterIsLookedForOnceTheBarHasLeft() = onScreen {
        onMain {
            drags(-20)
            asks.single()(PageFoot.None)
            goes(-200, steps = 8)
            up(rested = false)
        }
        isAway()
        eventually("it is asked again", 2) { asks.size }
        onMain {
            assertEquals(700.0, travel.height(ChromeRest.Hidden), 0.0)
            asks[1](PageFoot.Stands)
            assertTrue("it ends above the strip", travel.height(ChromeRest.Hidden) < 700.0)
        }
        frames(30)
        assertEquals("and that is the last word", 2, onMain { asks.size })
    }

    @Test fun anAnswerOfTheTabBeforeIsNobodys() = onScreen {
        onMain {
            down()
            up()
            travel.follows()
            drags(-20)
            asks[0](PageFoot.None)
            goes(-300)
            up()
        }
        isAway()
        assertTrue("the page that is there has not answered", onMain { travel.height(ChromeRest.Hidden) } < 700.0)
    }

    @Test fun leavingTheWindowEndsWhatTheFingerBegan() = onScreen {
        for (isSeen in listOf(true, false)) {
            onMain {
                standsAt(0)
                drags(-40)
                assertEquals(40 / 56.0, travel.progress, 0.03)
                travel.left(isSeen)
                if (!isSeen) assertEquals("at once", 1.0, travel.progress, 0.0)
            }
            eventually("the bar rests", 1.0) { travel.progress }
            onMain {
                up()
                travel.follows()
                down()
                travel.pulled(true)
                goes(300, scrolls = false)
                assertTrue(page.translationY > 0)
                travel.left(isSeen)
            }
            eventually("the page is back", 0f) { page.translationY }
            onMain { up() }
            assertEquals("that was no release", 0, onMain { reloads })
        }
    }

    // --- A pull and its answer ---

    private fun Screen.pulls(far: Boolean) {
        down()
        travel.pulled(null)
        goes(if (far) 400 else 20, scrolls = false)
    }

    @Test fun anAnswerLoadsTheSamePageOnce() = onScreen {
        onMain {
            pulls(far = true)
            up()
            assertEquals("it waits", 0, reloads)
            // Caught on its way back.
            down()
            assertEquals(0, reloads)
            travel.pullAnswered(true)
            assertEquals("the next finger took nothing from it", 1, reloads)
            up()
        }
        frames(30)
        assertEquals(1, onMain { reloads })
    }

    /** The view goes back for another page by now, which was never asked. */
    @Test fun whatIsCaughtOnItsWayBackIsNotTheNextPagesPull() = onScreen {
        onMain {
            pulls(far = true)
            travel.pullAnswered(true)
            cancels()
            travel.pageLeaves()
            down()
            goes(400, scrolls = false)
            assertTrue("it is caught", page.translationY > 0)
        }
        frames(30)
        onMain { up() }
        frames(30)
        assertEquals(0, onMain { reloads })
    }

    @Test fun aWindowThatComesBackLooksForTheFooterAgain() = onScreen {
        onMain {
            drags(-20)
            asks.single()(PageFoot.None)
            goes(-200, steps = 8)
            up(rested = false)
            travel.left(isSeen = false)
        }
        frames(40)
        onMain {
            assertEquals(2.0, travel.progress, 0.0)
            assertEquals("nobody looks at it", 1, asks.size)
            travel.returns()
        }
        eventually("it is asked", 2) { asks.size }
    }

    @Test fun anAnswerThatNeverComesIsAYesForThisPageAlone() = onScreen {
        onMain {
            pulls(far = true)
            up()
            travel.pageLeaves()
        }
        frames(30)
        assertEquals("another page is there by now", 0, onMain { reloads })
        onMain {
            pulls(far = true)
            up()
            travel.follows()
        }
        frames(30)
        assertEquals("another tab", 0, onMain { reloads })
        onMain {
            pulls(far = true)
            up()
        }
        eventually("the time is over", 1) { reloads }
    }

    @Test fun eachPullIsAsLongAsItsOwnFinger() = onScreen {
        onMain {
            pulls(far = true)
            cancels()
        }
        eventually("the page is back", 0f) { page.translationY }
        onMain {
            down()
            travel.pulled(null)
            travel.pullAnswered(true)
            up()
            assertEquals("the one before was long", 0, reloads)
        }
    }

    /** Nothing may come of a reload, and then nobody waits. A load that ends because the next one begins is no end. */
    @Test fun theArrowTurnsAsLongAsALoad() = onScreen {
        fun turns() = onMain {
            pulls(far = true)
            travel.pullAnswered(true)
            up()
            assertTrue(arrow.isTurning)
        }
        turns()
        onMain {
            travel.loads(true)
            travel.loads(false)
            travel.loads(true)
        }
        frames(30)
        assertTrue("it loads", onMain { arrow.isTurning })
        onMain { travel.loads(false) }
        eventually("its load is over", false) { arrow.isTurning }
        eventually("the page is back", 0f) { page.translationY }
        onMain { travel.pageLeaves() }
        turns()
        val from = SystemClock.uptimeMillis()
        onMain { travel.loads(false) }
        eventually("none came", false) { arrow.isTurning }
        // It ends by itself as well, only later.
        val took = SystemClock.uptimeMillis() - from
        assertTrue("the end of the load ended it: $took ms", took < 1_200)
    }

    /** An answer may come while the arrow of the pull before still fades. */
    @Test fun anArrowThatFadesTurnsAfterAll() = onScreen {
        onMain {
            arrow.follow(60.0)
            arrow.leave()
        }
        frames(3)
        onMain { arrow.turn() }
        frames(30)
        assertEquals(true to 1f, onMain { arrow.isTurning to arrow.alpha })
    }

    /** The window may be away for a while in the middle of a load, and a page may never say that it is there. */
    @Test fun theArrowTurnsAgainAndNotForEver() = onScreen {
        onMain {
            pulls(far = true)
            travel.pullAnswered(true)
            up()
        }
        val began = SystemClock.uptimeMillis()
        val stage = onMain { arrow.parent as View }
        onMain { stage.visibility = View.INVISIBLE }
        frames(30)
        onMain { stage.visibility = View.VISIBLE }
        frames(2)
        val was = onMain { arrow.rotation }
        frames(5)
        val now = onMain { arrow.rotation }
        assertTrue("it turns on: from $was to $now, turning ${onMain { arrow.isTurning }}, seen ${onMain { arrow.isShown }}, less movement ${onMain { MotionPolicy.reduces }}, after ${SystemClock.uptimeMillis() - began} ms", now != was)
        eventually("nobody waits any longer", false) { arrow.isTurning }
        val took = SystemClock.uptimeMillis() - began
        assertTrue("after $took ms", took in 1_400..2_500)
        // A pull that comes while it fades finds it upright.
        onMain {
            arrow.follow(60.0)
            assertEquals(0f, arrow.rotation)
        }
        frames(5)
        assertEquals(0f, onMain { arrow.rotation })
    }

    @Test fun aSecondFingerAndAPageThatSaysNoLoadNothing() = onScreen {
        onMain {
            pulls(far = true)
            travel.pullAnswered(true)
            secondFinger()
            up()
        }
        eventually("the page is back", 0f) { page.translationY }
        onMain {
            travel.pageLeaves()
            pulls(far = true)
            travel.pullAnswered(false)
            up()
            assertTrue("on its way back", page.translationY > 0)
            val there = page.translationY
            down()
            goes(200, scrolls = false)
            assertTrue("nobody pulls it again", page.translationY <= there)
            up()
        }
        frames(30)
        assertEquals(0, onMain { reloads })
        assertEquals(0f, onMain { page.translationY })
    }

    /** The arrow keys look for what stands in their way: none of a bar that is away, and of a small one the pill alone. */
    @Test fun theArrowKeysComeToWhatIsSeen() = onScreen {
        fun reached() = ArrayList<View>().also { bar.addFocusables(it, View.FOCUS_DOWN, View.FOCUSABLES_ALL) }
        onMain {
            assertTrue(reached().size > 1)
            drags(-56)
            up()
        }
        eventually("the small pill", 1.0) { travel.progress }
        onMain { assertEquals(listOf<View>(bar.pill), reached()) }
        onMain { hides() }
        isAway()
        onMain { assertEquals(emptyList<View>(), reached()) }
    }

    /** They stand elsewhere then, or are gone. */
    @Test fun noButtonOfASmallBarHasItsNameShown() = onScreen {
        onMain {
            fun name() = bar.findViewById<View>(R.id.browserBack).run { bar.labelled(left + width / 2f, height / 2f) }
            assertNotNull(name())
            drags(-56)
            assertNull(name())
            up()
        }
    }
}
