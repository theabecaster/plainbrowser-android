package com.plainbrowser.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.KeyEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.Coast
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.shell.R as Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What leaves the bar alone, and what brings it back. */
@RunWith(AndroidJUnit4::class)
class BarStaysAndReturnsOnThePhoneTest : BarAndPageTest() {
    private fun title(id: TabID) = onMain { tab(id).state.value.title }
    private fun says(id: TabID, what: String) { val _ = eventually("the page says $what", { tab(id).state.value.title }) { true.takeIf { tab(id).state.value.title == what } } }
    private fun tapPage() = tap(onMain { first.area.width } / 2f, window * 0.4f)

    private fun AccessibilityNodeInfo.all(): Sequence<AccessibilityNodeInfo> = sequence { yield(this@all); for (at in 0 until childCount) getChild(at)?.let { yieldAll(it.all()) } }

    private fun goesSmall() {
        Finger().goes(down = -90.0, steps = 20).run { stands(); leaves() }
        assertEquals(Rest.Small, rest())
    }

    private fun goesAway() {
        Finger().goes(down = -260.0, steps = 6).leaves()
        assertEquals(Rest.Away, rest())
    }

    @Test fun aPagesOwnScrollLeavesIt() = onPage(html = text(120).replace("</script>", "; addEventListener('click', () => scrollTo(0, 3000))</script>")) { id, _ ->
        val whole = place()
        tapPage()
        says(id, "taps 1")
        eventually("the page has scrolled") { true.takeIf { first.web!!.scrollY > 2_000 * density } }
        rests()
        assertEquals(whole, place())
    }

    @Test fun aBoxInsideThePageLeavesIt() {
        val box = "<div id=box style='height:70vh;overflow:auto'>${(1..60).joinToString("") { "<p>In the box, $it." }}</div>"
        onPage(html = text(120).replace("<body>", "<body>$box").replace("</script>", "; box.onscrollend = () => document.title = 'box'</script>")) { id, _ ->
            val whole = place()
            Finger(y = window * 0.5f).goes(down = -200.0, steps = 20).run { stands(); leaves() }
            says(id, "box")
            rests()
            assertEquals(whole, place())
            assertEquals("the page itself stands", 0, onMain { first.web!!.scrollY })
        }
    }

    /** A footer of the page stands over the pill, and hears of one new size on the way there and one on the way back. */
    @Test fun aPageHearsOfOneSizeForEachRest() {
        val footer = "<div style='position:fixed;bottom:0;left:0;right:0;height:40px;background:#357'></div>"
        onPage(html = text(120).replace("<body>", "<body>$footer").replace("</script>", "; let sizes = 0; onresize = () => document.title = 'sizes ' + ++sizes</script>")) { id, _ ->
            picture("footer-rest")
            goesSmall()
            says(id, "sizes 1")
            picture("footer-pill")
            Finger(y = window * 0.4f).goes(down = 60.0, steps = 14).run { stands(); leaves() }
            assertEquals(Rest.Whole, rest())
            says(id, "sizes 2")
            repeat(30) { frame() }
            assertEquals("sizes 2", title(id))
            picture("footer-back")
        }
    }

    @Test fun thePagesEndBringsItBackAndStaysInSight() = onPage(rows = 40) { _, _ ->
        fun isAtEnd() = onMain { !first.web!!.canScrollVertically(1) }
        var flicks = 0
        while (!isAtEnd()) {
            check(flicks++ < 20) { "the end does not come" }
            Finger().goes(down = -300.0, steps = 6).leaves()
            rests()
            val _ = rests({ onMain { first.web!!.scrollY } })
        }
        assertEquals(Rest.Whole, rest())
        picture("end")
        assertTrue("the last line stands over the bar", isAtEnd())
        assertTrue("the page ends at $pageEnd, the bar begins at ${place().top}", pageEnd <= place().top)
    }

    // --- The page's lower edge while the bar is away ---

    /** Its title says how much room the page is told to leave below, and at its other sides together. */
    private fun footed(foot: String, viewport: String = "") = text(120).replace("width=device-width", "width=device-width$viewport")
        .replace("<body>", "<body>$foot<i id=e style='position:absolute;height:env(safe-area-inset-bottom)'></i><i id=o style='position:absolute;height:calc(env(safe-area-inset-top) + env(safe-area-inset-left) + env(safe-area-inset-right))'></i>")
        .replace("</script>", "; const high = i => Math.round(i.getBoundingClientRect().height * devicePixelRatio), says = () => document.title = 'room ' + high(e) + ' ' + high(o); setTimeout(() => { new ResizeObserver(says).observe(e); onresize = says; says() }, 1500)</script>")

    private fun foot(style: String) = "<div style='position:fixed;bottom:0;left:0;right:0;background:#357;color:#fff;$style'><button style='display:block;width:100%;height:44px'>Buy</button></div>"

    /** It begins to tell once it has loaded, for its title is what the load is known by. */
    private fun onFooted(html: String, act: (TabID) -> Unit) = onPage(html = html) { id, _ ->
        says(id, "room 0 0")
        act(id)
    }

    private fun room(id: TabID) = title(id).split(' ').let { (_, below, others) ->
        assertEquals("the page stands beside the clock and the camera", "0", others)
        below.toInt()
    }

    @Test fun withTheBarAwayTextRunsToTheEdge() = onPage { _, _ ->
        goesAway()
        picture("edge-text")
        assertEquals(if (hasButtons) window - strip else window, pageEnd)
    }

    @Test fun aFooterStaysAboveTheLine() = onFooted(footed(foot(""))) { id ->
        goesAway()
        repeat(60) { frame() }
        picture("edge-footer")
        assertEquals(window - strip, pageEnd)
        assertEquals("nothing covers it, so it is told of no room", 0, room(id))
    }

    /** One that makes room itself gets the edge, and is told of the room only while the page lies under the line. */
    @Test fun aFooterThatMakesRoomGetsTheEdge() = onFooted(footed(foot("padding-bottom:env(safe-area-inset-bottom)"), ",viewport-fit=cover")) { id ->
        val whole = room(id)
        goesSmall()
        repeat(30) { frame() }
        val small = room(id)
        goesAway()
        repeat(60) { frame() }
        picture("edge-footer-room")
        val away = room(id)
        note("room told: whole $whole, pill $small, away $away; the page ends at $pageEnd of $window, strip $strip")
        assertEquals("no gap while it ends above the bar", 0 to 0, whole to small)
        if (hasButtons) return@onFooted assertEquals(window - strip to 0, pageEnd to away)
        assertEquals(window to strip, pageEnd to away)
    }

    /** A banner that comes with the bar away: the page gets shorter at its next rest, once, and stays so. */
    @Test fun aBannerThatComesLateIsLiftedOnce() {
        val late = text(120).replace("</script>", "; addEventListener('scrollend', () => setTimeout(() => { document.body.insertAdjacentHTML('beforeend', `${foot("")}`); document.title = 'banner' }, 700), { once: true })</script>")
        onPage(html = late) { id, _ ->
            assumeTrue("over three buttons the page ends above them anyway", !hasButtons)
            goesAway()
            assertEquals(window, pageEnd)
            says(id, "banner")
            val ends = ArrayList<Int>()
            val hears = View.OnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ -> if (ends.lastOrNull() != bottom - top) ends += bottom - top }
            onMain { first.area.addOnLayoutChangeListener(hears) }
            repeat(3) {
                Finger().goes(down = -60.0, steps = 10).run { stands(); leaves() }
                repeat(40) { frame() }
            }
            assertEquals(Rest.Away, rest())
            picture("edge-banner")
            assertEquals("it got shorter once: $ends", 1, ends.size)
            assertEquals(window - strip, pageEnd)
        }
    }

    @Test fun aQuestionOfThePageBringsItBack() = onPage(html = text(120).replace("</script>", "; addEventListener('click', () => setTimeout(() => confirm('Stay?'), 0))</script>")) { _, _ ->
        goesSmall()
        tapPage()
        val _ = eventually("the whole bar") { true.takeIf { pill.scaleX == 1f && pill.translationY == 0f } }
    }

    @Test fun aFieldOfThePageBringsItBack() = onPage(html = text(120).replace("</script>", "; addEventListener('click', () => document.querySelector('input').focus())</script><input style='position:fixed;top:0;left:0'>")) { _, _ ->
        goesSmall()
        tapPage()
        eventually("the keyboard") { true.takeIf { first.hasKeyboard } }
        val _ = eventually("the whole bar") { true.takeIf { pill.scaleX == 1f && pill.translationY == 0f } }
    }

    private fun opensFind(withKeyboard: Boolean) {
        first.openSheet()
        val row = waitFor {
            automation.clearCache()
            automation.rootInActiveWindow?.all()?.firstOrNull { it.viewIdResourceName == PageSheetItem.Find.id }
        }
        check(checkNotNull(row) { "no Find on Page in the sheet" }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        eventually("the keyboard") { true.takeIf { first.hasKeyboard } }
        if (!withKeyboard) onMain { first.window.decorView.windowInsetsController!!.hide(WindowInsets.Type.ime()) }
        eventually("the keyboard, or none") { true.takeIf { first.hasKeyboard == withKeyboard } }
        repeat(30) { frame() }
    }

    /** Closes it: where the page is then, and the heights that it had on the way. */
    private fun closesFind(): List<Int> {
        val heights = ArrayList<Int>()
        val hears = View.OnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ -> if (heights.lastOrNull() != bottom - top) heights += bottom - top }
        val from = onMain {
            heights += first.area.height
            first.area.addOnLayoutChangeListener(hears)
            first.web!!.scrollY.also { check(first.findViewById<View>(Shell.id.findClose).performClick()) }
        }
        eventually("the page's bar") { true.takeIf { pill.isShown && !first.hasKeyboard } }
        repeat(40) { frame() }
        onMain { first.area.removeOnLayoutChangeListener(hears) }
        assertEquals("the page stands", from, onMain { first.web!!.scrollY })
        return heights
    }

    /** Find's bar stands where the whole one does, and the page scrolls and ends where it did. The page's bar comes back as the scroll has it by then. */
    @Test fun afterFindTheBarIsAsTheScrollHasIt() = onPage { _, _ ->
        val (whole, end) = place() to pageEnd
        for (hasKeyboard in listOf(true, false)) for (isBack in listOf(false, true)) {
            val what = "keyboard $hasKeyboard, back up $isBack"
            opensFind(hasKeyboard)
            val stood = pageEnd
            assertEquals(what, hasKeyboard, stood < end)
            val from = onMain { first.web!!.scrollY }
            fun drags(down: Double) = Finger(y = stood * if (down < 0) 0.7f else 0.3f).goes(down, steps = 20).run { stands(); leaves(); rests() }
            drags(-200.0)
            if (isBack) drags(90.0)
            assertTrue("$what: the page scrolled", onMain { first.web!!.scrollY } > from)
            assertEquals(what, whole to stood, place() to pageEnd)
            val heights = closesFind()
            picture("find-closed-$hasKeyboard-$isBack")
            assertEquals(what, if (isBack) Rest.Whole else Rest.Small, rest())
            assertEquals("$what: $heights", if (isBack && !hasKeyboard) 1 else 2, heights.size)
            if (isBack) assertEquals(what, whole to end, place() to pageEnd) else Finger(y = window * 0.4f).goes(down = 90.0, steps = 20).run { stands(); leaves() }
            assertEquals(what, Rest.Whole, rest())
        }
    }

    @Test fun anotherPageComesWithTheWholeBar() = onPage(html = text(120).replace("</script>", "; addEventListener('click', () => location = '/?next')</script>")) { _, _ ->
        goesSmall()
        tapPage()
        val _ = eventually("the whole bar") { true.takeIf { pill.scaleX == 1f && pill.translationY == 0f } }
    }

    @Test fun theTabKeyFindsIt() = onPage { _, _ ->
        goesAway()
        fun holder() = onMain { first.window.decorView.findFocus()?.run { javaClass.simpleName + (if (id != View.NO_ID) " " + resources.getResourceEntryName(id) else "") } }
        val holders = mutableListOf(holder())
        while (rest() == Rest.Away && holders.size < 6) {
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
            holders += holder()
        }
        note("the keys go to $holders")
        assertEquals("$holders", Rest.Whole, rest())
    }

    @Test fun whoeverTurnsOnTalkBackGetsItBack() {
        assumeTrue("it turns on a way of touching for the whole phone", PhoneSettings.isEmulator)
        onPage { _, _ ->
            goesAway()
            val info = automation.serviceInfo
            val flags = info.flags
            try {
                automation.serviceInfo = info.apply { this.flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE }
                val accessibility = first.getSystemService(AccessibilityManager::class.java)
                eventually("somebody reads") { true.takeIf { accessibility.isTouchExplorationEnabled } }
                assertEquals(Rest.Whole, rest())
                // And from then on it stays within reach.
                Finger().goes(down = -260.0, steps = 6).leaves()
                assertEquals(Rest.Small, rest())
            } finally { automation.serviceInfo = info.apply { this.flags = flags } }
        }
    }

    /** The bar decides at the release by how far the page will go, so the sum has to be the engine's. */
    @Test fun aFlickCarriesThePageAsFarAsWasSaid() = onPage(rows = 900) { _, _ ->
        val web = onMain { first.web!! }
        for (way in listOf(-60.0, -120.0, -260.0)) {
            val tracker = VelocityTracker.obtain()
            val finger = Finger(hears = { tracker.addMovement(it) })
            val from = onMain { web.scrollY }
            finger.flicks(down = way, steps = 8)
            tracker.computeCurrentVelocity(1_000)
            // The finger's own way less the part that made it a scroll, and then the coast.
            val slop = ViewConfiguration.get(first).scaledTouchSlop / density
            val coast = Coast.of(-tracker.yVelocity / density.toDouble())
            val said = -way - slop + coast
            tracker.recycle()
            val went = (rests({ onMain { web.scrollY } }) - from) / density
            note("a flick over $way: said $said with a coast of $coast, went $went")
            assertTrue("it is a flick", coast > 100)
            assertEquals("a flick over $way", said, went.toDouble(), said * 0.15 + 8)
        }
    }
}
