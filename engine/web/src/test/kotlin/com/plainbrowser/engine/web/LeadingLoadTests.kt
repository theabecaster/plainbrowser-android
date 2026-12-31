package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Whose redirects are offered to apps. */
class LeadingLoadTests {
    private val load = LeadingLoad<Any>()
    private fun isSentOn(address: String = NEXT) = load.isSentOn(address)
    private fun starts(address: String, isByApp: Boolean = false) = Any().also { load.started(it, address, isByApp) }

    @Test fun aLinkIsKnownWhicheverWordComesFirst() {
        load.leads(LINK)
        starts(LINK)
        assertTrue(isSentOn())
        load.over()
        val link = starts(LINK)
        assertFalse(isSentOn(), "nobody has said why")
        load.leads(LINK)
        assertTrue(isSentOn())
        load.ended(link)
        assertFalse(isSentOn(FORM), "it ends with its load")
    }

    /** The link had an answer without a page, and then the page sends a form. */
    @Test fun afterItsEndNothingElseIsIt() {
        load.leads(LINK)
        load.ended(starts(LINK))
        assertFalse(isSentOn())
        starts(FORM)
        assertFalse(isSentOn())
    }

    @Test fun whatTakesItsPlaceIsNotIt() {
        load.leads(LINK)
        val link = starts(LINK)
        starts(FORM)
        assertFalse(isSentOn())
        load.ended(link)
        assertFalse(isSentOn())
        load.leads(LINK)
        starts(FORM)
        assertFalse(isSentOn(), "the link never set out")
        starts(LINK)
        assertFalse(isSentOn())
    }

    @Test fun theSameLinkTwiceIsTheSecond() {
        load.leads(LINK)
        val first = starts(LINK)
        load.leads(LINK)
        starts(LINK)
        load.ended(first)
        assertTrue(isSentOn())
    }

    /** The engine tells of the start when a server has sent the load on already. */
    @Test fun aRedirectMayComeBeforeTheStart() {
        load.leads(LINK)
        assertTrue(isSentOn(NEXT))
        assertTrue(isSentOn(END))
        val link = starts(NEXT)
        assertTrue(isSentOn(END))
        load.ended(link)
        assertFalse(isSentOn(FORM), "the page sends a form")
        load.asked()
        assertTrue(isSentOn(NEXT))
        load.ended(starts(NEXT, isByApp = true))
        assertFalse(isSentOn(FORM))
        assertFalse(isSentOn(FORM), "a question changes nothing")
    }

    /** A rule refuses it, and then the page sends a form. */
    @Test fun aRefusedLinkIsOver() {
        load.leads(LINK)
        load.over()
        assertFalse(isSentOn(FORM))
        starts(FORM)
        assertFalse(isSentOn(FORM))
    }

    /** What comes in the place of an error page: the page there leads to it, and the app wants it. */
    @Test fun aLinkThatTheAppWantsIsALink() {
        load.asked()
        load.leads(LINK)
        starts(LINK, isByApp = true)
        assertTrue(isSentOn())
    }

    /** The engine writes the address of the app in its own way, so it is not compared. */
    @Test fun theAppsLoadIsTheNextThatIsNoPages() {
        load.asked()
        starts(LINK, isByApp = true)
        assertTrue(isSentOn())
        load.over()
        assertFalse(isSentOn())
        starts(LINK, isByApp = true)
        assertFalse(isSentOn(), "a reload")
        load.asked()
        starts(FORM)
        assertFalse(isSentOn())
    }

    private companion object {
        const val LINK = "https://t.example/1"
        const val NEXT = "https://t.example/2"
        const val END = "https://t.example/3"
        const val FORM = "https://a.com/send"
    }
}
