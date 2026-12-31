package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.popupRetellAfterTap
import com.plainbrowser.core.browsercore.popupsOpenedPerPage
import com.plainbrowser.core.browsercore.popupsOpenedPerTab
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.HeldPopup
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Pop-ups without a tap: `PopupTests.swift` and `WebViewPool+Popups.swift`, as far as they are not the engine's. */
class HeldPopupsTests {
    private val clock = TestTimeSource()
    private val allowed = mutableSetOf<String>()
    private val sites = object : SiteList {
        override fun contains(site: String) = site in allowed
        override fun set(site: String, isIn: Boolean) { if (isIn) allowed += site else allowed -= site }
    }
    private var tab: TabPopups? = TabPopups()
    private var isShown = true
    private var hasPlace = true

    /** The notices, the last one last, and those that were taken off the screen. */
    private val told = mutableListOf<PopupNotice>()
    private val gone = mutableListOf<PopupNotice>()
    private val opened = mutableListOf<String>()
    private val popups = HeldPopups(clock, { tab }, { sites }, { isShown }, { notice ->
        if (hasPlace) { told += notice; { gone += notice } } else null
    }) { address, isByItself -> opened += if (isByItself) "$address by itself" else address }

    private var number = 0L
    private var page = document()

    init { popups.began(page) }

    private fun document(origin: String = "https://www.a.com", isMainFrame: Boolean = true) = FrameDocument(origin, isMainFrame, number)

    /** Another page comes, as the scripts tell it. */
    private fun goes(origin: String = "https://www.a.com") {
        popups.ended(page)
        number++
        page = document(origin)
        popups.began(page)
    }

    private fun wants(address: String = "https://a.com/1", from: FrameDocument = page) = popups.heldBack(from, HeldPopup(address, ""))

    @Test fun oneThatWasHeldBackIsToldAndOpens() {
        wants()
        val notice = told.single()
        assertEquals(1, notice.count)
        assertEquals("a.com", notice.site)
        assertTrue(notice.offersAllow)
        assertEquals(emptyList<String>(), opened)
        assertTrue(notice.open())
        assertEquals(listOf("https://a.com/1"), opened)
        assertEquals(emptySet<String>(), allowed)
    }

    @Test fun twoTapsOnOpenOpenOneTab() {
        wants()
        assertTrue(told.single().open())
        assertFalse(told.single().open())
        assertFalse(told.single().allow())
        assertEquals(listOf("https://a.com/1"), opened)
        assertEquals(emptySet<String>(), allowed)
    }

    @Test fun allowRemembersTheSiteAndOpensThisOne() {
        wants("https://b.com/pay")
        assertTrue(told.single().allow())
        assertEquals(setOf("a.com"), allowed)
        assertEquals(listOf("https://b.com/pay"), opened)
    }

    @Test fun anotherPageTakesTheNoticeAndItsPopup() {
        wants()
        goes()
        assertEquals(told, gone)
        assertFalse(told.single().open())
        assertFalse(told.single().allow())
        assertEquals(emptyList<String>(), opened)
        assertEquals(emptySet<String>(), allowed)
        assertEquals(0, popups.held)
        wants("https://a.com/2")
        assertEquals(2, told.size, "the next page tells again")
        assertEquals(1, told.last().count)
    }

    /** A page without scripts of ours comes next, or one that has not spoken yet. */
    @Test fun theEndOfThePageIsEnough() {
        wants()
        popups.ended(page)
        assertEquals(told, gone)
        assertFalse(told.single().open())
        assertEquals(0, popups.held)
    }

    /** The next page's word may come before the end of the old one is told. */
    @Test fun anotherPageTakesItAlsoWhenItSpeaksFirst() {
        val old = page
        wants()
        page = document()
        popups.began(page)
        assertFalse(told.single().open())
        wants("https://a.com/2")
        popups.ended(old)
        assertTrue(told.last().open(), "the end of the old page is not that of the new one")
        assertEquals(listOf("https://a.com/2"), opened)
    }

    @Test fun framesThatComeAndGoLeaveTheNotice() {
        wants()
        val frame = document("https://ads.com", isMainFrame = false)
        popups.began(frame)
        popups.ended(frame)
        assertEquals(emptyList<PopupNotice>(), gone)
        assertTrue(told.single().open())
    }

    @Test fun aChangeOfTabDropsItForGood() {
        wants()
        isShown = false
        popups.disappeared()
        assertEquals(told, gone)
        isShown = true
        assertFalse(told.single().open())
        wants("https://a.com/2")
        assertEquals(1, told.size, "it was told on this page")
        assertEquals(2, popups.held)
    }

    @Test fun aPageThatIsGoneHasNothing() {
        wants()
        popups.pageHasGone()
        assertEquals(told, gone)
        assertFalse(told.single().open())
        wants("https://a.com/2")
        assertEquals(1, told.size)
        assertEquals(0, popups.held)
    }

    @Test fun aLateWordOfThePageBeforeIsNobodys() {
        val old = page
        goes("https://b.com")
        allowed += listOf("a.com", "b.com")
        wants("https://a.com/1", from = old)
        assertEquals(0, popups.held)
        assertEquals(0, told.size)
        assertEquals(emptyList<String>(), opened)
    }

    /** Each notice keeps its own, whatever comes after it. */
    @Test fun aLaterOneDoesNotTakeItsPlace() {
        wants("https://a.com/1")
        wants("https://a.com/2")
        hasPlace = false
        popups.tapped()
        wants("https://a.com/3")
        assertEquals(1, told.size)
        assertEquals(emptyList<PopupNotice>(), gone)
        assertTrue(told.single().open())
        assertEquals(listOf("https://a.com/1"), opened)
    }

    @Test fun aNewNoticeAfterATapTakesTheOldOneAway() {
        wants("https://a.com/1")
        popups.tapped()
        clock += FixedChoices.popupRetellAfterTap
        wants("https://a.com/2")
        assertEquals(listOf(1, 2), told.map { it.count })
        assertEquals(listOf(told.first()), gone)
        assertFalse(told.first().open())
        assertTrue(told.last().open())
        assertEquals(listOf("https://a.com/2"), opened)
    }

    @Test fun longAfterATapNothingIsToldAgain() {
        wants()
        popups.tapped()
        clock += FixedChoices.popupRetellAfterTap + 1.milliseconds
        wants("https://a.com/2")
        assertEquals(1, told.size)
    }

    @Test fun oneThatHadNoPlaceIsToldNextTime() {
        hasPlace = false
        wants("https://a.com/1")
        hasPlace = true
        isShown = false
        wants("https://a.com/2")
        assertEquals(0, told.size, "nobody sees the page")
        isShown = true
        wants("https://a.com/3")
        assertEquals(3, told.single().count)
        assertTrue(told.single().open())
        assertEquals(listOf("https://a.com/3"), opened)
    }

    @Test fun aFramesIsCountedAndNotTold() {
        allowed += listOf("a.com", "ads.com")
        for (origin in listOf("https://www.a.com", "https://ads.com", "null")) wants("https://a.com/ad", from = document(origin, isMainFrame = false))
        assertEquals(3, popups.held)
        assertEquals(0, told.size)
        assertEquals(emptyList<String>(), opened)
        allowed.clear()
        wants("https://b.com/")
        assertEquals(4, told.single().count, "the page's own is still told")
    }

    @Test fun aBlobLivesInItsPage() {
        allowed += "a.com"
        wants("blob:https://www.a.com/1234")
        wants("BLOB:https://www.a.com/1234")
        assertEquals(2, popups.held)
        assertEquals(0, told.size)
        assertEquals(emptyList<String>(), opened)
    }

    @Test fun aPageWithoutASiteHasNoPopups() {
        goes("null")
        wants()
        assertEquals(0, popups.held)
        assertEquals(0, told.size)
    }

    @Test fun anAllowedSiteOpensSoManyOnAPage() {
        allowed += "a.com"
        repeat(FixedChoices.popupsOpenedPerPage) { wants("https://a.com/$it") }
        assertEquals(List(FixedChoices.popupsOpenedPerPage) { "https://a.com/$it by itself" }, opened)
        assertEquals(0, told.size)
        wants("https://a.com/more")
        assertFalse(told.single().offersAllow, "it is allowed already")
        assertEquals(FixedChoices.popupsOpenedPerPage, opened.size)
    }

    @Test fun andSoManyInATab() {
        allowed += "a.com"
        repeat(FixedChoices.popupsOpenedPerTab + 5) {
            wants("https://a.com/$it")
            goes()
        }
        assertEquals(FixedChoices.popupsOpenedPerTab, opened.size)
        assertEquals(5, told.size)
    }

    @Test fun oneThatOpenedByItselfOpensNoneByItself() {
        tab = TabPopups(isByItself = true)
        allowed += "a.com"
        wants()
        assertEquals(emptyList<String>(), opened)
        assertTrue(told.single().open(), "the person may")
        assertEquals(listOf("https://a.com/1"), opened)
    }

    @Test fun anAllowedSiteOpensNothingWhileNobodySeesIt() {
        allowed += "a.com"
        isShown = false
        wants()
        tab = null
        isShown = true
        wants()
        assertEquals(emptyList<String>(), opened)
        assertEquals(2, popups.held)
    }

    @Test fun anAllowedSitesLeadsAnywhereOnTheWeb() {
        allowed += "a.com"
        val addresses = listOf("https://b.com/pay", "http://pay.a.com/", "HTTPS://a.com.b.com/")
        for (address in addresses) wants(address)
        assertEquals(addresses.map { "$it by itself" }, opened)
        goes()
        for (address in listOf("blob:https://a.com/1", "BLOB:https://a.com/2", "about:blank", "intent:https:")) wants(address)
        assertEquals(3, opened.size)
        assertEquals(4, popups.held)
    }
}
