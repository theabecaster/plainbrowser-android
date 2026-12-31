package com.plainbrowser.core.browsercore

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.jupiter.api.Test

/**
 * What a drag may ask on every frame makes no garbage: the bar's and the pill's answers, a held Forward, a predictive Back, a scroll, the divider.
 */
class RulesAllocationTests {
    private val memory = ManagementFactory.getThreadMXBean() as ThreadMXBean
    private var kept = 0

    private fun count(value: Enum<*>) {
        kept += value.ordinal
    }

    private fun count(value: Boolean) {
        if (value) kept++
    }

    private fun bytes(rounds: Int, block: () -> Unit): Long {
        repeat(rounds) { block() } // everything is loaded
        val before = memory.currentThreadAllocatedBytes
        repeat(rounds) { block() }
        return memory.currentThreadAllocatedBytes - before
    }

    @Test fun theBarsAnswers() {
        val state = ChromeState(hasTab = true, hasPage = true, isWebPage = true, canGoForward = true, offersMessages = true)
        val switcher = GalleryState(listCount = 3, closableCount = 3)
        val made = bytes(20_000) {
            val rules = ControlRules(state)
            count(rules.back)
            count(ControlRules.forwardHeld(rules.forward, isPlaced = false, fingerOnBar = true))
            count(rules.resting(rules.newTab))
            count(rules.more)
            count(rules.tabsButton)
            count(rules.barGrabber)
            count(rules.messagesButton)
            count(rules.pillReload)
            count(rules.pageAppearanceIndicator)
            count(rules.pillPackage(PagePackageFace.Saved))
            count(rules.pillListen(ListenFace.Playing))
            count(rules.pillComments)
            count(rules.chromeMayHide && rules.swipeUpOpensGallery && rules.acceptsBarGestures && rules.offersNewTabCard)
            count(GalleryRules(switcher).more)
        }
        expect(made < 20_000, "$made bytes in 20,000 rounds") // under one byte a round: the odd bytes are the JVM's own
        expect(kept > 0)
    }

    /** One scroll frame of the top bar and of the phone bar: the collapse, the tab row, and every place and size drawn from them. */
    @Test fun aScrollFrame() {
        val top = TopChromeGeometry(width = 951.0, safeTop = 82.0, corner = LayoutRect(807.0, 0.0, 144.0, 82.0), stripHeight = 34.0)
        val phone = ChromeGeometry(viewHeight = 852.0, safeBottom = 34.0, hasButtonBar = true)
        val collapse = ChromeCollapse()
        val tuck = StripTuck()
        var offset = 0.0
        var sum = 0.0
        val made = bytes(20_000) {
            offset = if (offset > 900) 0.0 else offset + 7
            count(collapse.scrolled(offset, top = 0.0, bottom = 2000.0, velocity = 0.4, canHide = true))
            val p = share(collapse.progress)
            if (offset > 500) tuck.follow((900 - offset) / 400)
            val strip = tuck.update(p, top.stripReveal(offset))
            sum += top.bandTranslation(p, strip) + top.stripTranslation(p, strip) + top.stripVisibleTop(p, strip) + top.pageObscuredTop(p, strip)
            sum += TopChromeGeometry.stripAlpha(top.stripVisibleFraction(p, strip)) + TopChromeGeometry.pillAlpha(p)
            sum += TopChromeGeometry.hostAlpha(p) + TopChromeGeometry.hostShellWidth(p, 300.0, 120.0) + top.buttonsTranslationY(p, 3.0)
            sum += phone.pillTranslation(p) + phone.pillScale(p) + phone.barTranslation(p) + ChromeGeometry.pillAlpha(p)
            sum += ChromeGeometry.phoneBarWidening(p) + ChromeGeometry.phoneBarOutset(p, 0.9, 200.0, 360.0)
        }
        expect(made < 20_000, "$made bytes in 20,000 rounds")
        expect(sum != 0.0 && kept > 0)
    }

    @Test fun aDividerUnderAFinger() {
        val drag = SidePaneDividerDrag(SidePaneDividerGeometry(0.0..1000.0), startWidth = 500.0)
        var travel = -600.0
        val made = bytes(20_000) {
            travel = if (travel > 600) -600.0 else travel + 5
            drag.move(travel)?.let(::count)
            count(drag.isCloseArmed || drag.isTakeOverArmed)
        }
        expect(made < 20_000, "$made bytes in 20,000 rounds")
        expect(kept > 0)
    }

    @Test fun aBackUnderAFinger() {
        val page = BackState(tab = newID(), canGoBack = true)
        val viewer = page.copy(postViewer = BackState.PostViewer(tab = newID(), isInPageArea = true), chat = "c")
        val states = listOf(page, viewer, page.copy(sheet = BackPages(newID(), page = 1)))
        for (state in states) {
            val gesture = need(BackRules.begin(state))
            val made = bytes(20_000) { count(BackRules.stillHolds(gesture, state)) }
            expect(made < 20_000, "${gesture.step}: $made bytes in 20,000 rounds")
        }
        expect(kept == states.size * 40_000)
    }
}
