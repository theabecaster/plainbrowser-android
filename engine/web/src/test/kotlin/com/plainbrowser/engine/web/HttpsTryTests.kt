package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HttpsFirst
import com.plainbrowser.core.browsercore.bridgeReplyTimeout
import com.plainbrowser.core.browsercore.httpsTryWait
import com.plainbrowser.engine.web.HttpsTry.Way
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HttpsTryTests {
    private val time = FakeTime()
    private val log = mutableListOf<String>()
    private val whose = mutableListOf<Boolean>()
    private val tries = HttpsTry<String>(HttpsFirst::of, time, object : HttpsTry.Page {
        override fun stopLoading() { log += "stops" }
        override fun fallBack(address: String, way: Way, isByApp: Boolean) {
            log += "$way $address"
            whose += isByApp
            if (way == mute) hopeless()
        }
        override fun nothingCame() { log += "nothing" }
    })
    private fun hopeless(): Unit = tries.cannotGo()

    /** The page has nobody who could go on. */
    private var mute: Way? = null
    private val asked = "http://a.example"
    private val secure = "https://a.example"

    private fun begins(name: String = "one", isByApp: Boolean = true) = assertFalse(tries.started(name, "$secure/", isByApp))

    @Test fun whatWorksOverHttpsStaysThere() {
        assertEquals(secure, tries.load(asked))
        begins()
        assertFalse(tries.ended("one", didCommit = true))
        assertEquals(0, time.waits)
        assertEquals(emptyList<String>(), log)
    }

    /** The page goes to the secure address, and back to the one of before: to the engine these are links of their own. */
    @Test fun theWaysOfATryAreStillTheSameLink() {
        assertFalse(tries.isOn(asked))
        assertEquals(secure, tries.link(asked, from = "https://b.example/"))
        assertTrue(tries.isOn("$secure/"))
        assertFalse(tries.isOn("https://c.example/"))
        begins(isByApp = false)
        tries.failed("$secure/")
        assertTrue(tries.ended("one", didCommit = false))
        assertTrue(tries.isOn("$asked/"))
        assertFalse(tries.ended("two", didCommit = true))
        assertFalse(tries.isOn(asked))
        val _ = tries.load(asked)
        assertFalse(tries.isOn(secure), "the app's own load is no link")
    }

    /** The engine may tell of the start only after that, with the address that it leads to. */
    @Test fun aLinkThatIsSentOnBeforeItsStartIsStillTheSame() {
        val other = "https://www.a.example/"
        for (isBack in listOf(false, true)) {
            val _ = tries.link(asked, from = null)
            if (isBack) begins(isByApp = false)
            if (isBack) tries.failed("$secure/")
            if (isBack) assertTrue(tries.ended("one", didCommit = false))
            tries.answered(other, isSameLoad = true)
            assertTrue(tries.isOn(other), "$isBack")
            assertFalse(tries.isOn("https://c.example/"))
            assertFalse(tries.started("two", other, isByApp = false))
            assertFalse(tries.ended("two", didCommit = true))
            assertFalse(tries.isOn(other), "a page is there")
        }
        val _ = tries.load(asked)
        tries.answered(other, isSameLoad = true)
        assertFalse(tries.isOn(other), "the app's own load is no link")
    }

    @Test fun whatNeedsNoTryIsLoadedAsItIs() {
        assertEquals("http://nas/", tries.load("http://nas/"))
        begins()
        assertEquals(0, time.waits)
        assertFalse(tries.ended("one", didCommit = true))
    }

    @Test fun anErrorPageIsReplaced() {
        val _ = tries.load(asked)
        begins()
        tries.failed("$secure/")
        assertTrue(tries.ended("one", didCommit = true))
        assertEquals(listOf("InPlace $asked") to listOf(true), log to whose)
        assertTrue(tries.started("two", "$asked/", isByApp = false), "the page that takes its place is the one that was asked for")
        // The engine asks about it as about any link, before or after that, and it is not tried a second time.
        assertNull(tries.link("$asked/", from = null))
        assertTrue(tries.started("two", "$asked/", isByApp = false))
        assertFalse(tries.ended("two", didCommit = true))
        assertEquals(secure, tries.link(asked, from = null), "the next one is")
    }

    @Test fun afterAWrongCertificateItIsAskedForAgain() {
        val _ = tries.load(asked)
        begins()
        tries.failed("$secure/")
        assertTrue(tries.ended("one", didCommit = false))
        assertEquals(listOf("Load $asked"), log)
    }

    @Test fun aServerThatSaysNothingIsLeftAfterAWhile() {
        val _ = tries.load(asked)
        begins()
        time.pass(FixedChoices.httpsTryWait)
        assertEquals(listOf("stops"), log)
        assertTrue(tries.ended("one", didCommit = false))
        assertEquals(listOf("stops", "Load $asked"), log)
    }

    @Test fun aLinkGoesOnFromItsPage() {
        assertEquals(secure, tries.link(asked, from = "https://b.example/"))
        begins(isByApp = false)
        assertNull(tries.link("$secure/", from = "https://b.example/"), "the engine asks about the way there too")
        time.pass(FixedChoices.httpsTryWait)
        assertTrue(tries.ended("one", didCommit = false))
        assertEquals(listOf("stops", "Link $asked"), log)
        assertNull(tries.link(asked, from = "https://b.example/"))
    }

    @Test fun aSiteWithoutHttpsIsNotTriedPageForPage() = assertNull(tries.link("$asked/two", from = "$asked/one"))

    /** A 204, a file, a stop, or another page in its place: https has answered, or nobody wants it. */
    @Test fun anEndWithoutAFaultIsNone() {
        val _ = tries.load(asked)
        begins()
        assertFalse(tries.ended("one", didCommit = false))
        val _ = tries.load(asked)
        begins("two")
        assertFalse(tries.started("three", "https://c.example/", isByApp = false))
        tries.failed("$secure/")
        assertFalse(tries.ended("two", didCommit = false))
        assertEquals(0, time.waits)
        assertEquals(emptyList<String>(), log)
    }

    @Test fun afterARedirectTheServerHasAnswered() {
        val _ = tries.load(asked)
        begins()
        tries.answered("https://c.example/", isSameLoad = true)
        tries.failed("https://c.example/")
        assertFalse(tries.ended("one", didCommit = true))
        assertEquals(0, time.waits)
    }

    /** However slow the page behind the redirect is, it does not come in the clear. */
    @Test fun aRedirectBeforeTheStartIsAnAnswerToo() {
        for (isByApp in listOf(true, false)) for (named in listOf("$secure/", "https://c.example/")) {
            assertEquals(secure, if (isByApp) tries.load(asked) else tries.link(asked, from = null))
            tries.answered("https://c.example/", isSameLoad = true)
            assertFalse(tries.started("one", named, isByApp))
            assertEquals(0, time.waits, "$isByApp $named")
            tries.failed("$secure/")
            assertFalse(tries.ended("one", didCommit = false))
        }
        assertEquals(emptyList<String>(), log)
    }

    @Test fun aLinkThatIsSentOnHasItsAnswer() {
        assertEquals(secure, tries.link(asked, from = null))
        begins(isByApp = false)
        tries.answered("https://c.example/", isSameLoad = true)
        assertEquals(0, time.waits)
        assertFalse(tries.ended("one", didCommit = true))
    }

    /** A script of the page sets out before the engine tells of the link, and then the link does. */
    @Test fun aLinkThatWasSentOnIsStillTheSameAfterTheLoadOfAnother() {
        assertEquals(secure, tries.link(asked, from = null))
        tries.answered("https://c.example/", isSameLoad = true)
        assertFalse(tries.started("script", "https://b.example/", isByApp = false))
        assertTrue(tries.isOn("https://c.example/"))
        assertFalse(tries.started("one", "https://c.example/", isByApp = false))
        assertFalse(tries.isOn("https://c.example/"), "it has begun")
    }

    /** The page there still has a form on its way when the app asks for another page. */
    @Test fun theRedirectOfAnotherLoadIsNoAnswer() {
        val _ = tries.load(asked)
        tries.answered("https://b.example/sent", isSameLoad = false)
        begins()
        assertEquals(1, time.waits)
        tries.over()
    }

    /** Its server sends it on at once, and the start names that address. */
    @Test fun whatComesInPlaceMayBeSentOnBeforeItsStart() {
        comesBack(Way.InPlace)
        tries.answered("http://b.example/", isSameLoad = false)
        assertFalse(tries.started("other", "http://b.example/", isByApp = false), "a form of the page")
        tries.over()
        comesBack(Way.InPlace)
        tries.answered("http://c.example/", isSameLoad = true)
        assertTrue(tries.started("two", "http://c.example/", isByApp = false))
        assertFalse(tries.ended("two", didCommit = true))
        assertFalse(tries.started("three", "http://c.example/", isByApp = false), "a link of that page")
        comesBack(Way.InPlace)
        tries.answered("http://c.example/", isSameLoad = true)
        comesBack(Way.InPlace)
        assertFalse(tries.started("four", "http://c.example/", isByApp = false), "the next one was not sent there")
    }

    /** Whoever asks for https gets that or an error, never a page in the clear. */
    @Test fun whatWasAskedForOverHttpsNeverFallsBack() {
        assertEquals("$secure/", tries.load("$secure/"))
        assertFalse(tries.started("one", "$secure/", isByApp = true))
        tries.failed("$secure/")
        assertFalse(tries.ended("one", didCommit = true))
        assertNull(tries.link("$secure/", from = "$asked/"))
        assertFalse(tries.started("two", "$secure/", isByApp = false))
        tries.failed("$secure/")
        assertFalse(tries.ended("two", didCommit = false))
        assertEquals(0, time.waits)
        assertEquals(emptyList<String>(), log)
    }

    @Test fun aNewCommandEndsIt() {
        val _ = tries.load(asked)
        begins()
        tries.over()
        tries.failed("$secure/")
        assertFalse(tries.ended("one", didCommit = false))
        assertEquals(0, time.waits)
    }

    @Test fun theFaultOfAnotherFileIsNotIts() {
        val _ = tries.load(asked)
        tries.failed("$secure/")
        begins()
        tries.failed("https://c.example/")
        assertFalse(tries.ended("one", didCommit = true))
    }

    private fun comesBack(way: Way) {
        if (way == Way.InPlace) {
            val _ = tries.load(asked)
            begins()
        } else {
            assertEquals(secure, tries.link(asked, from = null))
            begins(isByApp = false)
        }
        tries.failed("$secure/")
        assertTrue(tries.ended("one", didCommit = way == Way.InPlace))
    }

    /** A page that hangs: the engine says nothing of that. */
    @Test fun aPageThatDoesNotGoOnEndsTheLoad() {
        for (way in listOf(Way.Link, Way.InPlace)) {
            log.clear()
            comesBack(way)
            assertEquals(1, time.waits, "$way")
            time.pass(FixedChoices.bridgeReplyTimeout)
            assertEquals(listOf("$way $asked", "nothing"), log)
            tries.cannotGo()
            assertEquals(2, log.size, "it is said once")
            assertEquals(secure, tries.link(asked, from = null), "the next tap is a new one")
            tries.over()
        }
    }

    /** The page is not to come in the clear while somebody types a password. */
    @Test fun theTimeStandsStillWhileAServerAsksWhoItIs() {
        val _ = tries.load(asked)
        begins()
        tries.asksThePerson(true)
        time.pass(FixedChoices.httpsTryWait * 3)
        assertEquals(emptyList<String>(), log)
        tries.asksThePerson(false)
        assertFalse(tries.ended("one", didCommit = true))
        assertEquals(emptyList<String>() to 0, log to time.waits)
    }

    /** It may have been the server of a picture on the page before. */
    @Test fun aQuestionIsNoAnswerToTheTry() {
        val _ = tries.load(asked)
        tries.asksThePerson(true)
        begins()
        assertEquals(0, time.waits, "asked before it began")
        tries.asksThePerson(true)
        tries.asksThePerson(false)
        assertEquals(0, time.waits, "one is still open")
        tries.asksThePerson(false)
        time.pass(FixedChoices.httpsTryWait)
        assertEquals(listOf("stops"), log)
        assertTrue(tries.ended("one", didCommit = false))
        assertEquals(listOf("stops", "Load $asked"), log)
        tries.asksThePerson(true)
        tries.asksThePerson(false)
        assertEquals(0, time.waits, "nothing is tried any more")
    }

    @Test fun aPageWithNobodyToGoOnEndsItAtOnce() {
        mute = Way.Link
        comesBack(Way.Link)
        assertEquals(listOf("Link $asked", "nothing"), log)
        assertEquals(0, time.waits)
    }

    @Test fun aPageThatGoesOnIsNotEnded() {
        comesBack(Way.Link)
        assertFalse(tries.started("two", "$asked/", isByApp = false))
        tries.cannotGo()
        assertEquals(0, time.waits)
        assertEquals(listOf("Link $asked"), log)
        assertFalse(tries.ended("two", didCommit = true))
        comesBack(Way.Link)
        tries.over()
        tries.cannotGo()
        assertEquals(0, time.waits, "something else is wanted")
        assertEquals(listOf("Link $asked", "Link $asked"), log)
    }
}
