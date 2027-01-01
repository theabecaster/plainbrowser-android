package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.SitePermission.*
import com.plainbrowser.core.browsercore.SitePermissionValue
import com.plainbrowser.engine.web.PageQuestion.Said
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.AccessState.*
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.platform.android.SystemFeature.*
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Who may use the camera, the microphone and the location: through the pool, as the shell has it. */
class SitePermissionsTests {
    private val engine = FakeEngine()
    private val shell = FakeShell()
    private val pool = EnginePool(engine, FakeTime(), shell, FakeProfiles().gate)
    private val window = pool.window(FakeWindow("A", engine.said))
    private val tab = pool.makeTab(address = SITE)

    init {
        pool.prepare()
        engine.isThere()
        window.isSeen = true
        window.show(listOf(tab))
        page.comes()
    }

    @AfterEach fun end() = pool.end()

    private val page get() = engine.pages.first()
    private val got = mutableListOf<Boolean>()
    private fun wants(vararg permissions: SitePermission, site: String = SITE, of: FakePage = page) = of.events.wants(permissions.toList(), site) { got += it }
    private fun heard() = shell.heard()
    private fun says(isYes: Boolean) = shell.says(if (isYes) Said.Yes else Said.No)
    private fun got() = got.toList().also { got.clear() }
    private fun other() = pool.makeTab().also { it.load("https://b.com/") }

    @Test fun aYesIsKeptAndNotAskedAgain() {
        wants(Camera)
        assertEquals(emptyList<Boolean>(), got())
        says(true)
        assertEquals(listOf(true), got())
        assertEquals(listOf("asks Allows", "phone asks CAMERA"), heard(), "the site first, then Android")
        wants(Camera)
        assertEquals(listOf(true), got())
        assertEquals(emptyList<String>(), heard())
        assertEquals(mapOf(SITE to mapOf(Camera to true)), shell.answers.kept)
    }

    @Test fun aNoIsKeptAndAndroidIsNotAsked() {
        wants(Camera, Microphone)
        says(false)
        wants(Microphone)
        assertEquals(listOf(false, false), got())
        assertEquals(listOf("asks Allows"), heard())
        assertEquals(mapOf(SITE to mapOf(Camera to false, Microphone to false)), shell.answers.kept)
    }

    @Test fun onlyWhatHasNoAnswerIsAsked() {
        shell.answers.kept[SITE] = mapOf(Camera to true)
        wants(Microphone, Camera)
        assertEquals(listOf(Microphone), (shell.questions.keys.single() as PageQuestion.Allows).permissions)
        says(true)
        assertEquals(listOf(true), got())
        assertEquals("phone asks MICROPHONE, CAMERA", heard().last())
        wants(Location)
        assertEquals(1, shell.questions.size)
    }

    @Test fun everySiteHasItsOwnAnswer() {
        shell.answers.kept[SITE] = mapOf(Camera to true)
        for (other in listOf("https://a.com:8443", "http://a.com", "https://www.a.com")) {
            wants(Camera, site = other)
            assertEquals(other, (shell.questions.keys.single() as PageQuestion.Allows).site)
            says(false)
        }
        assertEquals(List(3) { false }, got())
    }

    /** What stands in until the dialog is there says no, and nobody has said it. */
    @Test fun aNoThatNobodySaidIsNotKept() {
        shell.answersAtOnce = true
        wants(Camera)
        assertEquals(listOf(false), got())
        assertEquals(emptyMap<String, Any>(), shell.answers.kept)
        shell.answersAtOnce = false
        wants(Camera)
        assertEquals(listOf("asks Allows", "asks Allows"), heard(), "the first real question comes")
        says(true)
        assertEquals(listOf(true), got())
    }

    @Test fun aPageThatNobodySeesAsksNothing() {
        val other = other()
        val hidden = engine.pages.last()
        wants(Camera, site = "https://b.com", of = hidden)
        shell.answers.kept["https://b.com"] = mapOf(Camera to true)
        wants(Camera, site = "https://b.com", of = hidden)
        assertEquals(listOf(false, false), got())
        assertEquals(emptyList<String>(), heard())
        window.show(listOf(other))
        shell.answers.kept.clear()
        wants(Camera, site = "https://b.com", of = hidden)
        assertEquals(listOf("asks Allows"), heard(), "nothing of it was kept")
    }

    // --- The page goes while somebody thinks ---

    @Test fun anotherPageEndsTheQuestion() {
        val ends = listOf<() -> Unit>({ page.events.pageHasGone() }, { tab.load("https://c.com/") }, { tab.stop() }, { page.events.died() })
        for (end in ends) {
            wants(Camera)
            val late = shell.questions.values.single()
            end()
            assertEquals(listOf(false), got())
            assertTrue(shell.questions.isEmpty())
            late(Said.Yes)
            assertEquals(emptyList<Boolean>(), got(), "a late yes is nobody's")
        }
        assertEquals(emptyMap<String, Any>(), shell.answers.kept)
        pool.close(tab)
        wants(Camera)
        assertEquals(listOf(false), got(), "a view that is over")
    }

    /** The window is made anew, or another tab stands in front for a moment. */
    @Test fun aQuestionWaitsForItsPageToBeSeenAgain() {
        wants(Camera)
        window.show(listOf(null))
        assertEquals(listOf("asks Allows", "takes Allows away"), heard())
        assertEquals(emptyList<Boolean>(), got())
        window.show(listOf(tab))
        says(true)
        assertEquals(listOf(true), got())
        wants(Location)
        window.show(listOf(null))
        pool.close(tab)
        assertEquals(listOf(false), got(), "closed behind it")
        assertEquals(mapOf(SITE to mapOf(Camera to true)), shell.answers.kept)
    }

    /** The question of a page that left the screen holds up no other, and reads the answer of the other when its page is seen again. */
    @Test fun aQuestionThatNobodySeesHoldsNobodyBack() {
        val other = other()
        for (said in listOf(true, false)) {
            wants(Camera)
            window.show(listOf(other))
            assertTrue(shell.questions.isEmpty())
            wants(Camera, of = engine.pages.last())
            says(said)
            assertEquals(listOf(said), got())
            window.show(listOf(tab))
            assertEquals(listOf(said), got(), "the same answer")
            assertTrue(shell.questions.isEmpty(), "and no second question")
            shell.answers.kept.clear()
        }
    }

    /** Two pages wait for one question, and the one that asked it leaves. */
    @Test fun whoSharedAQuestionThatLeftTheScreenAsksForItself() {
        val other = other()
        window.show(listOf(tab, other))
        wants(Camera)
        wants(Camera, of = engine.pages.last())
        window.show(listOf(null, other))
        assertEquals(1, shell.questions.size)
        says(true)
        assertEquals(listOf(true), got())
        window.show(listOf(tab, other))
        assertEquals(listOf(true), got())
        assertTrue(shell.questions.isEmpty())
    }

    // --- The page leaves the screen while Plain looks something up ---

    @Test fun aPageThatLeftMeanwhileGetsNothing() {
        fun hides() = window.show(listOf(null))
        shell.answers.kept[SITE] = mapOf(Camera to true)
        shell.phone.states[CAMERA] = ALLOWED
        shell.answers.whenRead = ::hides
        wants(Camera)
        assertEquals(listOf(false), got(), "all is allowed, and nobody sees the page")
        window.show(listOf(tab))
        shell.answers.kept.clear()
        wants(Camera)
        assertEquals(listOf(false), got())
        window.show(listOf(tab))
        shell.answers.kept[SITE] = mapOf(Camera to true)
        shell.phone.states.clear()
        wants(Camera)
        assertEquals(listOf(false), got())
        assertEquals(emptyList<String>(), heard(), "neither the person nor Android was asked")
    }

    @Test fun aPageThatLeavesDuringTheLastLookGetsNothing() {
        shell.answers.kept[SITE] = mapOf(Camera to true)
        shell.phone.states[CAMERA] = ALLOWED
        var reads = 0
        shell.answers.whenRead = { if (++reads == 2) window.show(listOf(null)) }
        wants(Camera)
        assertEquals(2, reads, "once to decide, and once before the page gets it")
        assertEquals(listOf(false), got())
    }

    // --- Taken back in another window while the page waits ---

    /** For [site], over another tab than the one that asks. */
    private fun takesBack(permission: SitePermission) = shell.permissions.choose(false, permission, SITE, other())

    @Test fun whatIsTakenBackDuringThePagesQuestionIsNotGiven() {
        for (takesBack in listOf({ takesBack(Camera) }, { shell.answers.clear() })) {
            shell.answers.kept[SITE] = mapOf(Camera to true)
            for (feature in listOf(CAMERA, MICROPHONE)) shell.phone.states[feature] = ALLOWED
            wants(Camera, Microphone)
            assertEquals(listOf(listOf(Microphone)), asked())
            takesBack()
            says(true)
            assertEquals(listOf(false), got())
            shell.answers.clear()
        }
    }

    @Test fun whatIsTakenBackWhileAndroidAsksIsNotGiven() {
        for (permission in listOf(Camera, Location)) {
            shell.answers.kept[SITE] = mapOf(permission to true)
            shell.phone.isAsking = CompletableDeferred()
            wants(permission)
            takesBack(permission)
            shell.phone.isAsking!!.complete(Unit)
            assertEquals(listOf(false), got())
        }
    }

    @Test fun whatIsTakenBackWhileTheWindowIsMadeAnewIsNotGiven() {
        for (takesBack in listOf({ takesBack(Camera) }, { shell.phone.states[CAMERA] = DENIED_FOR_GOOD })) {
            shell.answers.kept[SITE] = mapOf(Camera to true)
            shell.phone.states.clear()
            shell.phone.isAsking = CompletableDeferred()
            val asks = pool.window(FakeWindow("D", engine.said))
            asks.isSeen = true
            asks.show(listOf(tab))
            wants(Camera)
            asks.leave()
            shell.inFront = tab
            shell.phone.isAsking!!.complete(Unit)
            assertEquals(emptyList<Boolean>(), got())
            takesBack()
            window.show(listOf(tab))
            assertEquals(listOf(false), got())
        }
    }

    @Test fun aPageThatLeftWhileAndroidAskedGetsNothing() {
        for (answer in listOf(ALLOWED, DENIED_FOR_GOOD)) {
            shell.answers.kept[SITE] = mapOf(Camera to true)
            shell.phone.states.clear()
            shell.phone.answers[CAMERA] = answer
            shell.phone.isAsking = CompletableDeferred()
            wants(Camera)
            window.show(listOf(null))
            shell.phone.isAsking!!.complete(Unit)
            assertEquals(listOf(false), got())
            assertEquals(listOf("phone asks CAMERA"), heard(), "and no notice")
            window.show(listOf(tab))
        }
    }

    @Test fun theEngineTakesARequestBack() {
        val takeBack = wants(Camera)
        takeBack()
        takeBack()
        assertEquals(listOf(false), got())
        says(true)
        assertEquals(emptyList<Boolean>(), got())
        assertEquals(mapOf(SITE to mapOf(Camera to true)), shell.answers.kept, "the person has answered all the same")
    }

    @Test fun aPageThatGoesWhileAndroidAsksGetsNothing() {
        shell.phone.isAsking = CompletableDeferred()
        wants(Camera)
        says(true)
        page.events.pageHasGone()
        shell.phone.isAsking!!.complete(Unit)
        assertEquals(listOf(false), got())
    }

    // --- Two at once ---

    @Test fun theSameQuestionIsAskedOnce() {
        val other = other()
        window.show(listOf(tab, other))
        val second = engine.pages.last()
        wants(Camera)
        wants(Camera, of = second)
        wants(Camera)
        assertEquals(1, shell.questions.size)
        says(true)
        assertEquals(List(3) { true }, got())
        assertEquals(listOf("asks Allows", "phone asks CAMERA"), heard(), "Android too")
    }

    @Test fun whoSharedAQuestionThatWentAwayAsksForItself() {
        val other = other()
        window.show(listOf(tab, other))
        wants(Camera)
        wants(Camera, of = engine.pages.last())
        page.events.pageHasGone()
        assertEquals(listOf(false), got())
        assertEquals(1, shell.questions.size)
        says(true)
        assertEquals(listOf(true), got())
    }

    private fun asked() = shell.questions.keys.map { (it as PageQuestion.Allows).permissions }

    /** The other one waits, and asks only for what has no answer by then. */
    @Test fun aSiteHasOneQuestionAtATime() {
        wants(Camera)
        wants(Camera, Microphone)
        wants(Location)
        assertEquals(listOf(listOf(Camera)), asked())
        says(true)
        assertEquals(listOf(listOf(Microphone)), asked())
        says(false)
        assertEquals(listOf(true, false), got())
        assertEquals(listOf(listOf(Location)), asked())
        says(true)
        assertEquals(listOf(true), got())
        assertEquals(mapOf(SITE to mapOf(Camera to true, Microphone to false, Location to true)), shell.answers.kept)
    }

    @Test fun aNoCountsForAllThatWaits() {
        for (others in listOf(arrayOf(Camera, Microphone) to arrayOf(Camera), arrayOf(Camera) to arrayOf(Camera, Microphone))) {
            wants(*others.first)
            wants(*others.second)
            says(false)
            assertEquals(listOf(false, false), got())
            assertTrue(shell.questions.isEmpty())
            assertEquals(false, shell.answers.kept[SITE]?.get(Camera))
            shell.answers.kept.clear()
        }
    }

    @Test fun aYesToMoreIsAYesToLess() {
        wants(Camera, Microphone)
        wants(Microphone)
        says(true)
        assertEquals(listOf(true, true), got())
        assertEquals(1, heard().count { it == "asks Allows" })
    }

    @Test fun aNoThatCouldNotBeKeptIsNotAskedAgainAtOnce() {
        shell.answers.whenKept = { error("disk") }
        wants(Camera)
        wants(Camera, Microphone)
        says(false)
        assertEquals(listOf(false, false), got())
        assertTrue(shell.questions.isEmpty())
    }

    @Test fun whoWaitsForAPageThatGoesAsksForItself() {
        window.show(listOf(tab, other()))
        wants(Camera)
        wants(Camera, Microphone, of = engine.pages.last())
        page.events.pageHasGone()
        assertEquals(listOf(false), got())
        assertEquals(listOf(listOf(Camera, Microphone)), asked())
    }

    @Test fun otherSitesDoNotWait() {
        wants(Camera)
        wants(Camera, site = "https://b.com")
        assertEquals(2, shell.questions.size)
    }

    // --- Clears ---

    @Test fun anAnswerFromBeforeAClearIsNotKept() {
        wants(Camera)
        shell.answers.clear()
        says(true)
        assertEquals(listOf(true), got(), "the page has it for this once")
        assertEquals(emptyMap<String, Any>(), shell.answers.kept)
        wants(Camera)
        assertEquals(1, shell.questions.size)
    }

    @Test fun anAnswerThatIsDeletedWhileItIsReadDoesNotCount() {
        shell.answers.kept[SITE] = mapOf(Camera to true)
        shell.answers.whenRead = {
            shell.answers.whenRead = {}
            shell.answers.clear()
        }
        wants(Camera)
        assertEquals(listOf("asks Allows"), heard())
    }

    @Test fun aStoreThatFailsAllowsNothing() {
        shell.answers.whenRead = { error("disk") }
        wants(Camera)
        assertEquals(listOf(false), got())
        shell.answers.whenRead = {}
        shell.answers.whenKept = { error("disk") }
        wants(Camera)
        says(true)
        assertEquals(listOf(true), got(), "the person said it")
    }

    // --- Private ---

    private val gone = SitePermissions(CoroutineScope(Dispatchers.Unconfined), shell.answers, shell.phone) { _, _ -> true }
    private val asked = mutableListOf<(Said?) -> Unit>()
    private fun privately(isPrivate: Boolean = true) = gone.ask(SiteRequest(tab, isPrivate, listOf(Camera), SITE, isShown = { true }, isSeen = { true }, untilShown = {}, isInSight = { true }) { _, answer -> {}.also { asked += answer } }) { got += it }

    @Test fun aPrivateAnswerStaysInItsSession() {
        privately()
        asked.removeAt(asked.lastIndex)(Said.Yes)
        privately()
        assertEquals(listOf(true, true), got())
        assertEquals(emptyMap<String, Any>(), shell.answers.kept, "nothing of it is stored")
        privately(isPrivate = false)
        assertEquals(1, asked.size, "an ordinary tab does not know it")
        asked.removeAt(asked.lastIndex)(Said.No)
        assertEquals(listOf(false), got())
        privately()
        assertEquals(listOf(true), got(), "nor the other way round")
        gone.privateSessionEnded()
        privately()
        assertEquals(1, asked.size)
    }

    @Test fun aQuestionOfTheLastPrivateSessionAnswersNoLaterOne() {
        privately()
        gone.privateSessionEnded()
        privately()
        assertEquals(2, asked.size, "not shared")
        asked.removeAt(0)(Said.Yes)
        assertEquals(listOf(false), got(), "that session has no page any more")
        asked.removeAt(0)(null)
        privately()
        assertEquals(1, asked.size, "not remembered")
    }

    /** Through the pool: a page says itself that it is private, and the end of the session takes the answers along. */
    @Test fun aPrivatePageAsksAnewInTheNextSession() {
        for (session in 1..2) {
            val private = pool.makeTab(address = SITE, isPrivate = true)
            window.show(listOf(private))
            val its = engine.pages.last().also { it.comes() }
            wants(Camera, of = its)
            assertEquals(listOf("asks Allows"), heard(), "session $session")
            says(true)
            wants(Camera, of = its)
            assertEquals(listOf(true, true), got())
            window.show(listOf(tab))
            pool.close(private)
            pool.endPrivateSession()
            heard()
        }
        assertEquals(emptyMap<String, Any>(), shell.answers.kept, "nothing of it is stored")
    }

    // --- What the phone keeps from Plain ---

    @Test fun offForPlainIsToldOnceForASite() {
        for (off in listOf(BLOCKED_BY_POLICY, SWITCHED_OFF)) {
            shell.phone.states[LOCATION] = off
            repeat(2) { wants(Location) }
            wants(Location, site = "https://b.com")
            assertEquals(List(3) { false }, got())
        }
        assertEquals(listOf("notice Location is restricted", "notice Location is restricted", "notice null", "notice null"), heard())
        assertEquals(emptyMap<String, Any>(), shell.answers.kept)
        looksAgain()
        wants(Location)
        assertEquals(emptyList<String>(), heard(), "nothing has changed in the settings")
        shell.phone.states[LOCATION] = ALLOWED
        looksAgain()
        shell.phone.states[LOCATION] = SWITCHED_OFF
        wants(Location)
        assertEquals(listOf("notice null"), heard())
    }

    private fun looksAgain() = runBlocking { shell.permissions.lookAgain(tab) }
    private fun rows(of: EngineTab = tab) = runBlocking { shell.permissions.values(of, SITE) }

    /** The rows of Site Settings: what the site asked for, and nothing else. */
    @Test fun aSiteHasARowForWhatItAskedFor() {
        assertEquals(emptyMap<Any, Any>(), rows())
        assertEquals(0, shell.phone.looks, "each page is read, and most ask for nothing: the phone is left alone")
        shell.phone.states[LOCATION] = SWITCHED_OFF
        wants(Location)
        assertEquals(mapOf(Location to SitePermissionValue.OFF_IN_SETTINGS), rows(), "it never had an answer")
        assertEquals(emptyMap<Any, Any>(), rows(pool.makeTab(isPrivate = true)), "a private tab knows nothing of it")
        shell.phone.states[LOCATION] = ALLOWED
        assertEquals(emptyMap<Any, Any>(), rows(), "nothing was answered, and nothing is in the way any more")
        shell.permissions.choose(true, Camera, SITE, tab)
        assertEquals(mapOf(Camera to SitePermissionValue.ALLOWED), rows())
        shell.phone.states[CAMERA] = BLOCKED_BY_POLICY
        assertEquals(mapOf(Camera to SitePermissionValue.RESTRICTED), rows())
        shell.permissions.choose(false, Camera, SITE, tab)
        shell.phone.states[CAMERA] = ALLOWED
        assertEquals(mapOf(Camera to SitePermissionValue.NOT_ALLOWED_HERE), rows())
        val private = pool.makeTab(isPrivate = true)
        assertEquals(emptyMap<Any, Any>(), rows(private))
        shell.permissions.choose(true, Camera, SITE, private)
        assertEquals(mapOf(Camera to SitePermissionValue.ALLOWED), rows(private))
        assertEquals(mapOf(Camera to SitePermissionValue.NOT_ALLOWED_HERE), rows(), "a choice in a private tab is for private tabs")
    }

    /** It is felt by this word, and a yes that could not be taken back must not feel as if it were. */
    @Test fun aChoiceSaysWhetherItWasWritten() {
        val said = ArrayList<Boolean>()
        shell.permissions.choose(true, Camera, SITE, tab) { said += it }
        shell.answers.whenKept = { throw IOException() }
        shell.permissions.choose(false, Camera, SITE, tab) { said += it }
        assertEquals(listOf(true, false), said)
        assertEquals(mapOf(Camera to SitePermissionValue.ALLOWED), rows())
    }

    /** Another window may show the site's rows. */
    @Test fun whoeverShowsTheSiteHearsWhatHasChanged() {
        val told = mutableListOf<Any?>()
        shell.permissions.changed = { site, isPrivate -> if (site == SITE && !isPrivate) told += shell.answers.kept[SITE]?.get(Camera) to shell.phone.states[CAMERA] }
        wants(Camera)
        assertEquals(emptyList<Any?>(), told)
        shell.phone.answers[CAMERA] = DENIED
        says(true)
        assertEquals(listOf(true to null, true to DENIED), told.distinct(), "the site's answer, then Android's")
        told.clear()
        shell.phone.states[CAMERA] = BLOCKED_BY_POLICY
        shell.answers.kept.clear()
        wants(Camera)
        assertEquals(listOf<Any?>(null to BLOCKED_BY_POLICY), told, "it wanted what the phone does not give")
        wants(Camera)
        assertEquals(1, told.size)
    }

    /** The page that asked goes while its answer is written. */
    @Test fun anAnswerIsToldWithoutThePageThatAsked() {
        var told = 0
        shell.permissions.changed = { _, _ -> told++ }
        shell.answers.whenKept = { pool.close(tab) }
        wants(Camera)
        says(true)
        assertEquals(mapOf(SITE to mapOf(Camera to true)), shell.answers.kept)
        assertEquals(1, told)
    }

    /** A file input that wants the camera: Android is asked, and no site. */
    @Test fun aFileInputAsksAndroidAlone() = runBlocking {
        suspend fun may(isInFront: Boolean = true) = shell.permissions.mayTakePictures(tab) { isInFront }
        shell.phone.states[CAMERA] = BLOCKED_BY_POLICY
        assertFalse(may())
        assertEquals(emptyList<String>(), heard())
        shell.phone.states[CAMERA] = ALLOWED
        assertTrue(may())
        assertEquals(emptyList<String>(), heard())
        for (before in listOf(NEVER_ASKED, DENIED, DENIED_FOR_GOOD)) for (answer in listOf(ALLOWED, DENIED)) {
            shell.phone.states[CAMERA] = before
            shell.phone.answers[CAMERA] = answer
            assertFalse(may(isInFront = false))
            assertEquals(emptyList<String>(), heard(), "another tab stands in front")
            assertEquals(answer == ALLOWED, may())
            assertEquals(listOf("phone asks CAMERA"), heard())
        }
    }

    // --- The window is made anew ---

    /** As the shell does it: the next window shows what the one before did. */
    private fun anew(shows: EngineTab = tab): () -> Unit {
        window.leave()
        shell.inFront = shows
        return {
            val next = pool.window(FakeWindow("B", engine.said))
            next.isSeen = true
            next.show(listOf(shows))
        }
    }

    @Test fun aQuestionWaitsForTheNextWindow() {
        wants(Camera)
        val comes = anew()
        assertEquals(emptyList<Boolean>(), got())
        assertTrue(shell.questions.isEmpty())
        wants(Location)
        comes()
        assertEquals(listOf(listOf(Camera)), asked())
        says(true)
        says(true)
        assertEquals(listOf(true, true), got())
    }

    /** Android gives its answer to the next Activity before that has its page. */
    @Test fun androidsAnswerReachesThePageOfTheNextWindow() {
        shell.answers.kept[SITE] = mapOf(Camera to true)
        shell.phone.isAsking = CompletableDeferred()
        wants(Camera)
        val comes = anew()
        pool.giveBackMemory()
        shell.phone.isAsking!!.complete(Unit)
        assertEquals(emptyList<Boolean>(), got())
        comes()
        assertEquals(listOf(true), got())
        assertFalse(page.isClosed)
        assertEquals(listOf("phone asks CAMERA"), heard())
    }

    @Test fun androidsLastNoIsToldInTheNextWindow() {
        shell.answers.kept[SITE] = mapOf(Camera to true)
        shell.phone.answers[CAMERA] = DENIED_FOR_GOOD
        shell.phone.isAsking = CompletableDeferred()
        wants(Camera)
        val comes = anew()
        shell.phone.isAsking!!.complete(Unit)
        comes()
        assertEquals(listOf(false), got())
        assertEquals(listOf("phone asks CAMERA", "notice Camera is off for Plain"), heard())
    }

    @Test fun anotherTabInTheNextWindowMeansNoForThisOnce() {
        val other = other()
        shell.answers.kept[SITE] = mapOf(Camera to true)
        shell.phone.isAsking = CompletableDeferred()
        wants(Camera)
        val comes = anew(shows = other)
        shell.phone.isAsking!!.complete(Unit)
        comes()
        assertEquals(listOf(false), got())
        assertEquals(mapOf(SITE to mapOf(Camera to true)), shell.answers.kept, "nothing of it is remembered")
    }

    /** Whoever waits for a window holds nobody up. */
    @Test fun androidIsFreeWhileAPageWaitsForItsWindow() {
        shell.answers.kept[SITE] = mapOf(Camera to true, Microphone to true, Location to true)
        val beside = pool.window(FakeWindow("C", engine.said))
        beside.isSeen = true
        beside.show(listOf(other()))
        shell.phone.isAsking = CompletableDeferred()
        wants(Microphone, of = engine.pages.last())
        wants(Camera)
        val comes = anew()
        shell.phone.isAsking!!.complete(Unit)
        assertEquals(listOf(true), got(), "the camera's turn has come, and its page has no window")
        wants(Location, of = engine.pages.last())
        assertEquals(listOf(true), got())
        comes()
        assertEquals(listOf(true), got())
        assertEquals(listOf("phone asks MICROPHONE", "phone asks LOCATION", "phone asks CAMERA"), heard())
    }

    /** The page hears the answer once it has a window again. Its turn is over before. */
    @Test fun androidIsFreeOnceItHasAnsweredAPageWithoutAWindow() {
        shell.answers.kept[SITE] = mapOf(Camera to true, Location to true)
        val beside = pool.window(FakeWindow("C", engine.said))
        beside.isSeen = true
        beside.show(listOf(other()))
        shell.phone.isAsking = CompletableDeferred()
        wants(Camera)
        val comes = anew()
        shell.phone.isAsking!!.complete(Unit)
        assertEquals(emptyList<Boolean>(), got())
        wants(Location, of = engine.pages.last())
        assertEquals(listOf(true), got())
        comes()
        assertEquals(listOf(true), got())
    }

    // --- A window that is not in front ---

    /** Android starts nothing from there, and does not say so. Meanwhile its turn is free for others. */
    @Test fun androidIsAskedWhenTheWindowIsBack() = runBlocking {
        shell.answers.kept[SITE] = mapOf(Camera to true, Microphone to true)
        shell.phone.isAway = CompletableDeferred()
        wants(Camera)
        wants(Microphone)
        var may: Boolean? = null
        val taking = CoroutineScope(Dispatchers.Unconfined).launch { may = shell.permissions.mayTakePictures(tab) { true } }
        assertEquals(emptyList<String>(), heard())
        assertEquals(emptyList<Boolean>(), got())
        shell.phone.isAway!!.complete(Unit)
        assertEquals(listOf(true, true), got())
        assertEquals(listOf("phone asks CAMERA", "phone asks MICROPHONE"), heard(), "the picture needs no question of its own by then")
        taking.join()
        assertEquals(true, may)
    }

    @Test fun whatIsWithdrawnMeanwhileIsNotAsked() {
        shell.answers.kept[SITE] = mapOf(Camera to true)
        shell.phone.isAway = CompletableDeferred()
        wants(Camera)
        page.events.pageHasGone()
        assertEquals(listOf(false), got())
        shell.phone.isAway!!.complete(Unit)
        assertEquals(emptyList<String>(), heard())
    }

    /** A page of the same site in a window beside this one. */
    private fun sameSiteBeside(): FakePage {
        val beside = pool.window(FakeWindow("C", engine.said))
        beside.isSeen = true
        beside.show(listOf(pool.makeTab(address = SITE)))
        return engine.pages.last().also { it.comes() }
    }

    @Test fun aQuestionThatNobodySeesMakesWay() {
        val beside = sameSiteBeside()
        wants(Camera)
        wants(Camera, of = beside)
        assertEquals(listOf(listOf(Camera)), asked(), "both are seen: one question is enough")
        window.isSeen = false
        wants(Camera, of = beside)
        assertEquals(listOf(listOf(Camera)), asked())
        assertEquals(listOf("asks Allows", "takes Allows away", "asks Allows"), heard(), "the first is taken back, and the page that is seen asks")
        says(true)
        assertEquals(List(3) { true }, got(), "its answer is for all")
    }

    @Test fun whoWaitsAsksOnceTheQuestionsWindowIsOutOfSight() {
        val beside = sameSiteBeside()
        wants(Camera)
        wants(Camera, of = beside)
        assertEquals(listOf("asks Allows"), heard())
        window.isSeen = false
        assertEquals(listOf("takes Allows away", "asks Allows"), heard())
        says(true)
        assertEquals(listOf(true, true), got())
    }

    /** Both are behind another app, and the one that waits comes back alone. */
    @Test fun whoWaitsAsksOnceItIsInSightAlone() {
        val beside = pool.window(FakeWindow("C", engine.said))
        beside.isSeen = true
        beside.show(listOf(pool.makeTab(address = SITE)))
        val waiting = engine.pages.last().also { it.comes() }
        wants(Camera)
        wants(Camera, of = waiting)
        beside.isSeen = false
        window.isSeen = false
        assertEquals(listOf("asks Allows"), heard(), "nobody sees the one or the other")
        beside.isSeen = true
        assertEquals(listOf("takes Allows away", "asks Allows"), heard())
        says(false)
        assertEquals(listOf(false, false), got())
    }

    @Test fun aQuestionThatWaitsForItsWindowMakesWay() {
        val beside = sameSiteBeside()
        wants(Camera, Microphone)
        val comes = anew()
        wants(Camera, of = beside)
        assertEquals(listOf(listOf(Camera)), asked())
        says(true)
        assertEquals(listOf(true), got())
        comes()
        assertEquals(listOf(listOf(Microphone)), asked(), "only what is still open")
        says(false)
        assertEquals(listOf(false), got())
        assertEquals(mapOf(SITE to mapOf(Camera to true, Microphone to false)), shell.answers.kept)
    }

    // --- Site Settings ---

    /** What a page has, it has until its next load. */
    @Test fun whatIsTakenBackEndsBehindAnotherTabToo() {
        val changes = mutableListOf<String>()
        shell.permissions.changed = { site, isPrivate -> changes += "$site $isPrivate" }
        shell.answers.whenKept = { window.show(listOf(other())) }
        engine.heard()
        shell.permissions.choose(false, Camera, SITE, tab)
        assertTrue(engine.heard().any { "reloads" in it }, "it loads anew")
        assertEquals(listOf("$SITE false"), changes)
        shell.answers.whenKept = {}
        shell.permissions.choose(true, Camera, SITE, tab)
        shell.permissions.choose(false, Camera, "https://b.com", tab)
        assertTrue(engine.heard().none { "reloads" in it }, "neither for a yes nor for a site that has gone")
        assertEquals(3, changes.size)
    }

    /** One Back is enough for all that wait for the same answer. */
    @Test fun backCountsForAllThatWait() {
        repeat(3) { wants(Camera) }
        wants(Location)
        shell.says(Said.Neither)
        assertEquals(List(3) { false }, got())
        assertEquals(listOf(listOf(Location)), asked(), "the other thing is asked about")
        assertEquals(emptyMap<String, Any>(), shell.answers.kept)
    }

    @Test fun aNoticeWithoutAPlaceDoesNotCount() {
        shell.phone.states[CAMERA] = BLOCKED_BY_POLICY
        shell.showsNotices = false
        wants(Camera)
        shell.showsNotices = true
        repeat(2) { wants(Camera) }
        assertEquals(List(2) { "notice Camera is restricted" }, heard())
    }

    @Test fun aPageThatNobodySeesHasNoNotice() {
        shell.phone.states[CAMERA] = BLOCKED_BY_POLICY
        window.show(listOf(null))
        wants(Camera)
        assertEquals(emptyList<String>(), heard())
        assertEquals(listOf(false), got())
    }

    /** Android does not say when a person has changed it in the settings: it is asked, and shows nothing if it is still so. */
    @Test fun afterTheLastNoAndroidIsAskedFirst() {
        shell.phone.states[CAMERA] = DENIED_FOR_GOOD
        shell.phone.answers[CAMERA] = DENIED_FOR_GOOD
        wants(Camera)
        assertEquals(listOf("phone asks CAMERA", "notice Camera is off for Plain"), heard(), "no question that could not help")
        shell.phone.answers[CAMERA] = ALLOWED
        wants(Camera)
        assertEquals(listOf("phone asks CAMERA", "asks Allows"), heard())
        says(true)
        assertEquals(listOf(false, true), got())
    }

    @Test fun aSiteThatIsRefusedBringsNothingUp() {
        shell.answers.kept[SITE] = mapOf(Camera to false)
        for (state in listOf(NEVER_ASKED, DENIED, DENIED_FOR_GOOD, ALLOWED)) {
            shell.phone.states[CAMERA] = state
            wants(Camera)
        }
        assertEquals(List(4) { false }, got())
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun aNoToAndroidLeavesTheSitesAnswer() {
        shell.phone.answers[MICROPHONE] = DENIED
        wants(Camera, Microphone)
        says(true)
        assertEquals(listOf(false), got(), "half of it is no use")
        assertEquals(mapOf(SITE to mapOf(Camera to true, Microphone to true)), shell.answers.kept)
        assertEquals(listOf("asks Allows", "phone asks CAMERA, MICROPHONE"), heard(), "and no notice while Android asks again")
        shell.phone.answers[MICROPHONE] = ALLOWED
        wants(Camera, Microphone)
        assertEquals(listOf("phone asks MICROPHONE"), heard())
        assertEquals(listOf(true), got())
    }

    @Test fun motionIsNotAskedAboutHere() {
        wants(Motion)
        assertEquals(listOf(false), got())
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun memoryKeepsNothingFromBeforeAClear() = runBlocking {
        val memory = MemoryAnswers()
        val before = memory.clears()
        memory.remember(true, listOf(Camera), SITE, before)
        memory.remember(false, listOf(Location), SITE, before)
        assertEquals(mapOf(Camera to true, Location to false), memory.of(SITE))
        memory.clear()
        memory.remember(true, listOf(Camera), SITE, before)
        assertEquals(emptyMap<SitePermission, Boolean>(), memory.of(SITE))
    }

    private companion object { const val SITE = "https://a.com" }
}

/** A phone whose person says yes to Android, unless a test says otherwise. */
internal class FakePhone(private val said: MutableList<String>) : PhoneAccess {
    val states = HashMap<SystemFeature, AccessState>()
    val answers = HashMap<SystemFeature, AccessState>()
    /** Until then Android's question is open. */
    var isAsking: CompletableDeferred<Unit>? = null
    var looks = 0

    /** Until then the window is not in front. */
    var isAway: CompletableDeferred<Unit>? = null

    override fun mayAsk(tab: EngineTab) = isAway?.isCompleted != false
    override suspend fun untilItMayAsk(tab: EngineTab): Boolean {
        isAway?.await()
        return true
    }

    override suspend fun state(tab: EngineTab, feature: SystemFeature): AccessState {
        looks++
        return states[feature] ?: NEVER_ASKED
    }

    override suspend fun ask(tab: EngineTab, features: List<SystemFeature>) {
        said += "phone asks ${features.joinToString()}"
        isAsking?.await()
        for (feature in features) states[feature] = answers[feature] ?: ALLOWED
    }
}

internal class FakeAnswers : SiteAnswers {
    val kept = HashMap<String, Map<SitePermission, Boolean>>()
    private var clears = 0
    var whenRead = {}
    var whenKept = {}

    fun clear() {
        clears++
        kept.clear()
    }
    override suspend fun clears() = clears
    override suspend fun of(site: String) = kept[site].orEmpty().also { whenRead() }
    override suspend fun remember(isAllowed: Boolean, permissions: Collection<SitePermission>, site: String, clears: Int) {
        whenKept()
        if (clears == this.clears) kept[site] = kept[site].orEmpty() + permissions.associateWith { isAllowed }
    }
}
