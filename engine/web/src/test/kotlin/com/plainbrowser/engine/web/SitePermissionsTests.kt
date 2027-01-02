package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.SitePermission.*
import com.plainbrowser.core.browsercore.SitePermissionValue
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.AccessState.*
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.platform.android.SystemFeature.*
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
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
    private val time = FakeTime()
    private val pool = EnginePool(engine, time, shell, FakeProfiles().gate)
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
    private fun says(isYes: Boolean) = shell.says(isYes)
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
            late(true)
            assertEquals(emptyList<Boolean>(), got(), "a late yes is nobody's")
        }
        assertEquals(emptyMap<String, Any>(), shell.answers.kept)
        pool.close(tab)
        wants(Camera)
        assertEquals(listOf(false), got(), "a view that is over")
    }

    /** The page broke off: what is in the view is no page to answer. */
    @Test fun aPageThatFailsEndsItsQuestion() {
        fun fails(isOverPage: Boolean, number: Int) = page.events.changed(PageState(SITE, failure = PageFailure(SITE, LoadFailure.NotFound, isOverPage, number)))
        wants(Camera)
        fails(isOverPage = true, number = 2)
        assertEquals(1, shell.questions.size, "another load failed, and the page that asked is still there")
        fails(isOverPage = false, number = 2)
        assertEquals(listOf(false), got())
        assertTrue(shell.questions.isEmpty())
        assertEquals(emptyMap<String, Any>(), shell.answers.kept)
        wants(Camera)
        fails(isOverPage = false, number = 2)
        assertEquals(1, shell.questions.size, "what is asked later is not the failed page's")
    }

    /** Another app, the lock, a split screen: the window leaves sight, and its page keeps its place. */
    @Test fun aQuestionStaysWhileItsWindowIsOutOfSight() {
        wants(Camera)
        window.isSeen = false
        window.isSeen = true
        assertEquals(listOf("asks Allows"), heard())
        says(true)
        assertEquals(listOf(true), got())
    }

    @Test fun aQuestionEndsWhenAnotherTabTakesItsPlace() {
        val other = other()
        for (leaves in listOf({ window.show(listOf(other)) }, { window.show(listOf(null)) })) {
            wants(Camera)
            val late = shell.questions.values.single()
            leaves()
            assertEquals(listOf(false), got())
            assertTrue(shell.questions.isEmpty())
            late(true)
            window.show(listOf(tab))
            assertEquals(emptyList<Boolean>(), got(), "a late yes is nobody's")
            assertEquals(emptyMap<String, Any>(), shell.answers.kept)
        }
        wants(Camera)
        assertEquals(1, shell.questions.size, "the page may ask again")
        pool.close(tab)
        assertEquals(listOf(false), got())
        assertEquals(emptyMap<String, Any>(), shell.answers.kept)
    }

    /** What a frame of another site asks for stands in line behind it. */
    @Test fun noQuestionInLineOpensOverTheNextPage() {
        val other = other()
        wants(Camera)
        wants(Camera, site = "https://c.com")
        heard()
        window.show(listOf(other))
        assertEquals(listOf(false, false), got())
        assertEquals(List(2) { "takes Allows away" }, heard())
    }

    /** The page that is in front now asks for itself, and its answer is not that of the one that left. */
    @Test fun aQuestionThatEndedHoldsNobodyBack() {
        val other = other()
        for (said in listOf(true, false)) {
            wants(Camera)
            window.show(listOf(other))
            assertEquals(listOf(false), got())
            wants(Camera, of = engine.pages.last())
            says(said)
            assertEquals(listOf(said), got())
            window.show(listOf(tab))
            shell.answers.kept.clear()
        }
    }

    /** Two pages of a site wait for one question, and the one that asked it leaves. */
    @Test fun whoSharedAQuestionThatLeftTheScreenHearsNoToo() {
        val other = other()
        window.show(listOf(tab, other))
        wants(Camera)
        wants(Camera, of = engine.pages.last())
        window.show(listOf(null, other))
        assertEquals(listOf(false, false), got())
        assertTrue(shell.questions.isEmpty())
        wants(Camera, of = engine.pages.last())
        says(true)
        assertEquals(listOf(true), got())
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

    @Test fun whoSharedAQuestionThatWentAwayHearsNoToo() {
        val other = other()
        window.show(listOf(tab, other))
        wants(Camera)
        wants(Camera, of = engine.pages.last())
        page.events.pageHasGone()
        assertEquals(listOf(false, false), got())
        assertTrue(shell.questions.isEmpty())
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

    @Test fun whoWaitsForAPageThatGoesHearsNoToo() {
        window.show(listOf(tab, other()))
        wants(Camera)
        wants(Camera, Microphone, of = engine.pages.last())
        page.events.pageHasGone()
        assertEquals(listOf(false, false), got())
        assertTrue(shell.questions.isEmpty())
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
    private val asked = mutableListOf<(Boolean?) -> Unit>()
    private fun privately(isPrivate: Boolean = true) = gone.ask(SiteRequest(tab, isPrivate, listOf(Camera), SITE, isShown = { true }, isSeen = { true }, isInSight = { true }) { _, answer -> { answer(null) }.also { asked += answer } }) { got += it }

    @Test fun aPrivateAnswerStaysInItsSession() {
        privately()
        asked.removeAt(asked.lastIndex)(true)
        privately()
        assertEquals(listOf(true, true), got())
        assertEquals(emptyMap<String, Any>(), shell.answers.kept, "nothing of it is stored")
        privately(isPrivate = false)
        assertEquals(1, asked.size, "an ordinary tab does not know it")
        asked.removeAt(asked.lastIndex)(false)
        assertEquals(listOf(false), got())
        privately()
        assertEquals(listOf(true), got(), "nor the other way round")
        gone.privateSessionEnded()
        privately()
        assertEquals(1, asked.size)
    }

    @Test fun aClearMakesAnOpenPrivateSessionAskAnew() {
        privately()
        asked.removeAt(0)(true)
        gone.forgetPrivateAnswers()
        privately()
        assertEquals(1, asked.size)
        gone.forgetPrivateAnswers()
        asked.removeAt(0)(true)
        assertEquals(listOf(true, true), got(), "the page is still there, and has its answer")
        privately()
        assertEquals(1, asked.size, "which is not kept past the clear")
    }

    @Test fun aQuestionOfTheLastPrivateSessionAnswersNoLaterOne() {
        privately()
        gone.privateSessionEnded()
        privately()
        assertEquals(2, asked.size, "not shared")
        asked.removeAt(0)(true)
        assertEquals(listOf(false), got(), "that session has no page any more")
        asked.removeAt(0)(null)
        privately()
        assertEquals(1, asked.size, "not remembered")
    }

    @Test fun aQuestionOfTheLastPrivateSessionEndsNothingOfTheNext() {
        privately()
        gone.privateSessionEnded()
        shell.phone.isLooking = CompletableDeferred()
        privately()
        asked.removeAt(0)(null)
        shell.phone.isLooking!!.complete(Unit)
        assertEquals(listOf(false), got())
        assertEquals(1, asked.size, "the next one has its question")
        gone.privateSessionEnded()
        privately()
        asked.removeAt(0)(null)
        asked.removeAt(0)(true)
        assertEquals(listOf(false, true), got(), "and keeps one that is open")
    }

    /** Through the pool: a page says itself that it is private, and the end of the session takes the answers along. */
    @Test fun aPrivatePageAsksAnewInTheNextSession() {
        val apart = pool.window(FakeWindow("P", engine.said)).also { it.isSeen = true }
        for (session in 1..2) {
            val private = pool.makeTab(address = SITE, isPrivate = true)
            apart.show(listOf(private))
            val its = engine.pages.last().also { it.comes() }
            wants(Camera, of = its)
            assertEquals(listOf("asks Allows"), heard(), "session $session")
            says(true)
            wants(Camera, of = its)
            assertEquals(listOf(true, true), got())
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
        assertEquals(listOf("notice Location is restricted", "notice Location is restricted", "notice access.locationOff", "notice access.locationOff"), heard())
        assertEquals(emptyMap<String, Any>(), shell.answers.kept)
        looksAgain()
        wants(Location)
        assertEquals(emptyList<String>(), heard(), "nothing has changed in the settings")
        shell.phone.states[LOCATION] = ALLOWED
        looksAgain()
        shell.phone.states[LOCATION] = SWITCHED_OFF
        wants(Location)
        assertEquals(listOf("notice access.locationOff"), heard())
    }

    private fun looksAgain() = runBlocking { shell.permissions.lookAgain(tab) }
    private fun rows(of: EngineTab = tab) = runBlocking { shell.permissions.values(of, SITE) }

    /** The rows of Site Settings: what the site asked for, and nothing else. */
    @Test fun aSiteHasARowForWhatItAskedFor() {
        assertEquals(emptyMap<Any, Any>(), rows())
        assertEquals(0, shell.phone.looks, "each page is read, and most ask for nothing: the phone is left alone")
        shell.phone.states[LOCATION] = SWITCHED_OFF
        wants(Location)
        assertEquals(mapOf(Location to SitePermissionValue.LOCATION_OFF), rows())
        shell.phone.states[LOCATION] = DENIED_FOR_GOOD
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

    /** To take something away counts more than one request. What Plain owes a page waits. */
    @Test fun whatIsTakenBackEndsBehindTheLockToo() {
        val private = pool.makeTab(address = SITE, isPrivate = true)
        pool.window(FakeWindow("P", engine.said)).also { it.isSeen = true }.show(listOf(private))
        engine.pages.last().comes()
        pool.privateTabsAreLocked = { true }
        fun reloads() = engine.heard().count { "reloads" in it }
        val _ = reloads()
        private.owesReload(PageOrigin.of(SITE))
        private.reloadOwed()
        assertEquals(0, reloads(), "owed")
        shell.permissions.choose(false, Camera, SITE, private)
        assertEquals(1, reloads(), "taken back")
        tab.owesReload(PageOrigin.of(SITE))
        tab.reloadOwed()
        assertEquals(1, reloads(), "an ordinary page has no lock")
    }

    /** The engine takes nothing back from a page, and another load would send its form again. */
    @Test fun aFormsPageThatLosesWhatItWasGivenHasExpired() {
        val form = "$SITE/form"
        wants(Camera)
        says(true)
        page.goesTo(form, isForm = true)
        engine.heard()
        shell.permissions.choose(false, Camera, SITE, tab)
        assertEquals(emptyList<String>(), engine.heard(), "only the page before had it")
        shell.permissions.choose(true, Camera, SITE, tab)
        wants(Camera)
        assertEquals(listOf(true, true), got())
        engine.heard()
        shell.permissions.choose(false, Microphone, SITE, tab)
        assertEquals(emptyList<String>(), engine.heard(), "it never had that")
        assertFalse(tab.state.value.isExpired)
        shell.permissions.choose(false, Camera, SITE, tab)
        assertTrue(tab.state.value.run { isExpired && canGoBack && address == form }, "${tab.state.value}")
        assertTrue(page.isClosed)
        assertTrue(engine.heard().none { "loads" in it }, "nothing is asked for")
    }

    private fun withCamera(isForm: Boolean): Pair<EngineTab, FakePage> {
        val tab = pool.makeTab(address = SITE).also { window.show(listOf(it)) }
        val page = engine.pages.last()
        page.comes()
        if (isForm) page.goesTo("$SITE/form", isForm = true)
        shell.permissions.choose(true, Camera, SITE, tab)
        wants(Camera, of = page)
        assertEquals(listOf(true), got())
        return tab to page
    }

    /** What Plain asked for by its address loses nothing by being asked for once more. */
    @Test fun whatIsTakenBackUnderALoadOfPlainsEndsAtOnce() {
        for (to in listOf("https://b.com/", "$SITE/next")) for (isForm in listOf(false, true)) for (hasFailed in listOf(false, true)) {
            val (tab, page) = withCamera(isForm)
            tab.load(to)
            if (hasFailed) page.fails(PageFailure(to, LoadFailure.NotFound, isOverPage = true, number = 1))
            engine.heard()
            shell.permissions.choose(false, Camera, SITE, tab)
            val what = "$to, a form $isForm, failed $hasFailed"
            assertTrue(page.isClosed, what)
            val next = engine.pages.last()
            assertEquals(listOf("${next.name} loads $to"), engine.heard().filter { "loads" in it }, what)
            assertEquals(to to true, tab.state.value.run { address to isLoading }, what)
            next.comes()
            time.pass(10.seconds)
            time.frameEnds()
            assertEquals(Triple(to, false, true), tab.state.value.run { Triple(address, isExpired, canGoBack) }, what)
            pool.close(tab)
        }
    }

    /** It may be a form that is being sent, and ends with its page. So that page gets a moment. */
    @Test fun whatIsTakenBackUnderALoadOfThePageWaitsForIt() {
        for (end in listOf("the next page", "nothing", "a failure", "a stop", "no end")) for (isForm in listOf(false, true)) {
            val (tab, page) = withCamera(isForm)
            page.begins()
            engine.heard()
            val what = "$end, a form $isForm"
            shell.permissions.choose(false, Camera, SITE, tab)
            time.frameEnds()
            time.pass(4.seconds)
            assertEquals(emptyList<String>(), engine.heard(), "$what: the load goes on")
            when (end) {
                "the next page" -> page.goesTo("https://b.com/")
                "nothing" -> page.comesToNothing()
                "a failure" -> page.fails(PageFailure("https://b.com/", LoadFailure.NotFound, isOverPage = true, number = 1))
                "a stop" -> tab.stop()
                else -> time.pass(1.seconds)
            }
            time.frameEnds()
            val loads = engine.heard().filter { "loads" in it }
            when {
                end == "the next page" -> assertEquals(emptyList<String>() to "https://b.com/", loads to tab.state.value.address, what)
                isForm -> assertEquals(Triple(true, "$SITE/form", 0), tab.state.value.run { Triple(isExpired, address, loads.size) }, what)
                else -> {
                    assertTrue(page.isClosed, "$what: nothing may keep the camera, however slow the next one is")
                    assertEquals(listOf("${engine.pages.last().name} loads $SITE"), loads, what)
                }
            }
            time.pass(10.seconds)
            time.frameEnds()
            assertEquals(emptyList<String>(), engine.heard().filter { "loads" in it }, "$what: and once")
            pool.close(tab)
        }
    }

    /** It loads anew in its view. A server that is slow, or has no page, does not leave it the camera. */
    @Test fun anOrdinaryPageKeepsNothingUntilItsServerAnswers() {
        for (end in listOf("the page", "nothing", "no end")) {
            val (tab, page) = withCamera(isForm = false)
            engine.heard()
            shell.permissions.choose(false, Camera, SITE, tab)
            time.frameEnds()
            page.begins(isReload = true, isByPage = false)
            time.frameEnds()
            assertEquals(listOf("${page.name} reloads"), engine.heard().filter { "loads" in it }, end)
            when (end) {
                "the page" -> page.isAt(0)
                "nothing" -> page.comesToNothing()
                else -> Unit
            }
            time.frameEnds()
            time.pass(5.seconds)
            time.frameEnds()
            assertEquals(end != "the page", page.isClosed, end)
            // The warm page took the load, and the next one is made since.
            assertEquals(if (end == "the page") emptyList() else listOf("loads $SITE"), engine.heard().filter { "loads" in it }.map { it.substringAfter("${it.split(' ')[1]} ") }, end)
            pool.close(tab)
        }
    }

    /** What was taken back belongs to the document that had it, and to no later one. */
    @Test fun theNextPageOwesNothingForTheOneBefore() {
        for (isAllowedAgain in listOf(true, false)) {
            val (tab, page) = withCamera(isForm = true)
            page.begins()
            shell.permissions.choose(false, Camera, SITE, tab)
            time.pass(1.seconds)
            page.goesTo("$SITE/next", isForm = true)
            if (isAllowedAgain) {
                shell.permissions.choose(true, Camera, SITE, tab)
                wants(Camera, of = page)
                assertEquals(listOf(true), got())
            }
            time.pass(10.seconds)
            time.frameEnds()
            assertEquals(false to "$SITE/next", tab.state.value.run { isExpired to address }, "allowed again $isAllowedAgain")
            tab.goBack()
            page.isAt(1)
            time.frameEnds()
            assertEquals(!isAllowedAgain to "$SITE/form", tab.state.value.run { isExpired to address }, "the one before, allowed again $isAllowedAgain")
            pool.close(tab)
        }
    }

    /** The person has gone on meanwhile, to a server that is slow. */
    @Test fun whatIsAskedForSinceIsStillWanted() {
        val (tab, page) = withCamera(isForm = true)
        page.begins()
        shell.permissions.choose(false, Camera, SITE, tab)
        tab.load("https://b.com/")
        engine.heard()
        time.pass(5.seconds)
        time.frameEnds()
        assertTrue(page.isClosed)
        assertEquals(listOf("${engine.pages.last().name} loads https://b.com/"), engine.heard().filter { "loads" in it })
        assertEquals("https://b.com/", tab.state.value.address)
    }

    @Test fun aPageThatComesRightAfterOneThatHasToGoStays() {
        page.goesTo("$SITE/form", isForm = true)
        wants(Location)
        says(true)
        page.goesTo("$SITE/next")
        shell.permissions.choose(false, Location, SITE, tab)
        tab.goBack()
        page.isAt(1)
        page.goesTo("https://b.com/")
        time.frameEnds()
        assertEquals(false to "https://b.com/", tab.state.value.run { isExpired to address })
        assertFalse(page.isClosed)
    }

    /** Taken back while another page of the site is there, and the engine brings it back as it was. */
    @Test fun aPageThatComesBackWithWhatItLostGoes() {
        page.goesTo("$SITE/form", isForm = true)
        wants(Location)
        says(true)
        page.goesTo("$SITE/next")
        shell.permissions.choose(false, Location, SITE, tab)
        tab.goBack()
        page.isAt(1)
        time.frameEnds()
        assertTrue(tab.state.value.run { isExpired && address == "$SITE/form" }, "${tab.state.value}")
    }

    /** The engine made it anew out of what it had stored: no document of before is there. */
    @Test fun aPageThatIsMadeAnewForBackHasNothing() {
        page.goesTo("$SITE/form", isForm = true)
        wants(Location)
        says(true)
        page.goesTo("$SITE/next")
        shell.permissions.choose(false, Location, SITE, tab)
        page.keepsPages = false
        tab.goBack()
        page.isAt(1)
        time.frameEnds()
        assertFalse(tab.state.value.isExpired)
    }

    /** `history.pushState`: two places of the list, one document. */
    @Test fun aPageThatComesBackAtAnotherOfItsPlacesGoesToo() {
        page.goesTo("$SITE/form", isForm = true)
        wants(Location)
        says(true)
        page.pushes("$SITE/form#more")
        page.goesTo("$SITE/next")
        shell.permissions.choose(false, Location, SITE, tab)
        page.sharesPlace(1, 2)
        page.isAt(1)
        time.frameEnds()
        assertTrue(tab.state.value.isExpired, "${tab.state.value}")
    }

    @Test fun whatIsAllowedAgainInTimeStays() {
        for (isBack in listOf(false, true)) {
            val (tab, page) = withCamera(isForm = true)
            if (isBack) page.goesTo("$SITE/next") else page.begins()
            shell.permissions.choose(false, Camera, SITE, tab)
            shell.permissions.choose(true, Camera, SITE, tab)
            if (isBack) page.isAt(1) else page.comesToNothing()
            time.pass(10.seconds)
            time.frameEnds()
            assertEquals(false to "$SITE/form", tab.state.value.run { isExpired to address }, "back $isBack")
            pool.close(tab)
        }
    }

    /** Allowed again over another tab, and given to the page anew. */
    @Test fun whatIsGivenAgainInTimeStays() {
        for (isGiven in listOf(true, false)) {
            val (tab, page) = withCamera(isForm = true)
            page.begins()
            shell.permissions.choose(false, Camera, SITE, tab)
            shell.permissions.choose(true, Camera, SITE, this.tab)
            got()
            if (isGiven) {
                wants(Camera, of = page)
                assertEquals(listOf(true), got())
            }
            time.pass(5.seconds)
            assertEquals(!isGiven, page.isClosed, "given $isGiven")
            pool.close(tab)
        }
    }

    /** The person's own Reload is its way out, also before the engine has begun with it. */
    @Test fun aFormThatIsToBeSentAgainIsWaitedFor() {
        val (tab, page) = withCamera(isForm = true)
        tab.reload()
        shell.permissions.choose(false, Camera, SITE, tab)
        time.frameEnds()
        assertFalse(page.isClosed)
        page.isAt(1)
        time.pass(5.seconds)
        time.frameEnds()
        assertEquals(false to false, page.isClosed to tab.state.value.isExpired)
    }

    @Test fun aPageOfAnotherSiteIsNotLoadedAnew() {
        val (tab, page) = withCamera(isForm = false)
        page.goesTo("https://b.com/")
        engine.heard()
        shell.permissions.choose(false, Camera, SITE, tab)
        time.pass(5.seconds)
        time.frameEnds()
        assertEquals(emptyList<String>(), engine.heard().filter { "loads" in it || "closes" in it })
    }

    /** The wait of the first no ends with the yes. */
    @Test fun aSecondNoHasAWaitOfItsOwn() {
        val (tab, page) = withCamera(isForm = true)
        page.begins()
        shell.permissions.choose(false, Camera, SITE, tab)
        time.pass(2.seconds)
        shell.permissions.choose(true, Camera, SITE, tab)
        time.pass(2.seconds)
        shell.permissions.choose(false, Camera, SITE, tab)
        time.pass(4.seconds)
        assertFalse(page.isClosed, "the form may be answered yet")
        time.pass(1.seconds)
        assertTrue(page.isClosed)
    }

    /** It leads on at once, to a server that says nothing. */
    @Test fun aPageThatComesBackAndLeadsOnGetsNoMoreThanItsWait() {
        page.goesTo("$SITE/form", isForm = true)
        wants(Location)
        says(true)
        page.goesTo("$SITE/next")
        shell.permissions.choose(false, Location, SITE, tab)
        tab.goBack()
        page.isAt(1)
        page.begins()
        time.frameEnds()
        assertFalse(page.isClosed)
        time.pass(5.seconds)
        assertTrue(page.isClosed)
    }

    @Test fun whatTheEngineHasLetGoOfIsForgotten() {
        val grants = PageGrants()
        grants.comes("one")
        grants.add(Camera, SITE)
        grants.leaves()
        grants.gone("one")
        grants.comes("one")
        assertFalse(SITE to Camera in grants)
    }

    /** What failed over it is not asked for again: it may have been a form. */
    @Test fun aPageUnderAFailureOfItsSiteGoes() {
        val (tab, page) = withCamera(isForm = false)
        page.begins()
        page.fails(PageFailure("$SITE/next", LoadFailure.NotPrivate, isOverPage = true, number = 1))
        engine.heard()
        shell.permissions.choose(false, Camera, SITE, tab)
        time.frameEnds()
        assertTrue(page.isClosed)
        assertEquals(listOf("${engine.pages.last().name} loads $SITE"), engine.heard().filter { "loads" in it })
    }

    /** The engine keeps a page for Back, with what it was given. */
    @Test fun aPageThatComesBackHasWhatItWasGiven() {
        val form = "$SITE/form"
        page.goesTo(form, isForm = true)
        wants(Location)
        says(true)
        page.goesTo("$SITE/next")
        tab.goBack()
        page.isAt(1)
        assertFalse(tab.state.value.isExpired)
        shell.permissions.choose(false, Location, SITE, tab)
        assertTrue(tab.state.value.run { isExpired && address == form }, "${tab.state.value}")
    }

    /** Loaded again it is a new document. */
    @Test fun aPageThatIsLoadedAgainWasGivenNothing() {
        page.goesTo("$SITE/form", isForm = true)
        wants(Camera)
        says(true)
        tab.reload()
        page.isAt(1)
        shell.permissions.choose(false, Camera, SITE, tab)
        assertFalse(tab.state.value.isExpired)
    }

    // --- A question that nobody answered ---

    @Test fun aQuestionNobodyAnsweredIsANoForThisOnce() {
        val private = pool.makeTab(address = SITE, isPrivate = true)
        for (shown in listOf(tab, private)) {
            (if (shown === tab) window else pool.window(FakeWindow("private", engine.said)).also { it.isSeen = true }).show(listOf(shown))
            val its = if (shown === tab) page else engine.pages.last().also { it.comes() }
            wants(Camera, Microphone, of = its)
            shell.says(null)
            assertEquals(listOf(false), got())
            assertEquals(emptyMap<SitePermission, Any>(), runBlocking { shell.permissions.values(shown, SITE) })
            wants(Camera, Microphone, of = its)
            assertEquals(1, shell.questions.size, "it is asked again")
            says(true)
            assertEquals(listOf(true), got())
            shell.answers.kept.clear()
            shell.permissions.privateSessionEnded()
        }
    }

    /** Or the next question would open at once. */
    @Test fun aQuestionNobodyAnsweredEndsTheRequestsThatWaited() {
        wants(Camera)
        wants(Camera, Microphone)
        wants(Location)
        heard()
        shell.says(null)
        assertEquals(List(3) { false }, got())
        assertEquals(emptyList<String>(), heard())
        assertEquals(emptyMap<String, Any>(), shell.answers.kept)
    }

    /** They still read the stored answers as the question ended. What is allowed already stays allowed. */
    @Test fun aQuestionNobodyAnsweredEndsTheRequestsThatRead() {
        shell.answers.kept[SITE] = mapOf(Location to true)
        wants(Camera)
        shell.answers.isReading = CompletableDeferred()
        wants(Microphone)
        wants(Location)
        heard()
        shell.says(null)
        shell.answers.isReading!!.complete(Unit)
        assertEquals(mapOf(false to 2, true to 1), got().groupingBy { it }.eachCount())
        assertEquals(emptyList<String>(), heard().filter { "Allows" in it })
    }

    @Test fun anotherSiteGoesOn() {
        wants(Camera)
        wants(Camera, site = "https://c.com")
        wants(Location, site = "https://c.com")
        shell.says(null)
        assertEquals(listOf(false), got())
        says(true)
        assertEquals(listOf(true), got())
        assertEquals(listOf(listOf(Location)), asked(), "what waited there has its turn")
    }

    /** One of the two has a question, and the other still looks something up. */
    @Test fun privatePagesAndTheOthersEndNothingOfEachOther() {
        for (isPrivate in listOf(true, false)) {
            privately(isPrivate)
            shell.phone.isLooking = CompletableDeferred()
            privately(!isPrivate)
            asked.removeAt(0)(null)
            shell.phone.isLooking!!.complete(Unit)
            assertEquals(1, asked.size, "the other kind has its question")
            asked.removeAt(0)(false)
            assertEquals(listOf(false, false), got())
            gone.privateSessionEnded()
            shell.answers.kept.clear()
        }
    }

    /** The question has moved to the page that is seen, and ends there. */
    @Test fun aQuestionThatMovedEndsForBothPages() {
        val beside = sameSiteBeside()
        wants(Camera)
        wants(Camera, of = beside)
        window.isSeen = false
        assertEquals(listOf("asks Allows", "takes Allows away", "asks Allows"), heard())
        shell.says(null)
        assertEquals(listOf(false, false), got())
        assertTrue(shell.questions.isEmpty())
    }

    /** It never had a question, so none of it has ended. */
    @Test fun aPageThatLeftBeforeItsQuestionEndsNothingOfTheOthers() {
        val beside = sameSiteBeside()
        shell.answers.isReading = CompletableDeferred()
        wants(Camera)
        wants(Camera, of = beside)
        shell.answers.whenRead = {
            shell.answers.whenRead = {}
            window.show(listOf(null))
        }
        shell.answers.isReading!!.complete(Unit)
        assertEquals(listOf(false), got())
        says(true)
        assertEquals(listOf(true), got())
    }

    /** The window goes between the look at the answers and the question. */
    @Test fun whatWasReadBeforeTheWindowWentIsReadAgain() {
        val beside = sameSiteBeside()
        var comes = {}
        shell.answers.whenRead = {
            shell.answers.whenRead = {}
            comes = anew()
        }
        wants(Camera, Microphone)
        wants(Camera, of = beside)
        says(true)
        assertEquals(listOf(true), got())
        comes()
        assertEquals(listOf(listOf(Microphone)), asked())
    }

    /** Its page waits for a window while the question ends in another one. */
    @Test fun anEndCountsForWhoWaitsForAWindow() {
        val beside = sameSiteBeside()
        wants(Camera, of = beside)
        val comes = anew()
        wants(Location)
        shell.says(null)
        assertEquals(listOf(false), got())
        comes()
        assertEquals(listOf(false), got())
        assertTrue(shell.questions.isEmpty())
    }

    @Test fun anEndInTheNextWindowCountsForAll() {
        wants(Camera)
        val comes = anew()
        wants(Location)
        comes()
        shell.says(null)
        assertEquals(listOf(false, false), got())
        assertTrue(shell.questions.isEmpty())
    }

    /** One of the two still reads, and the phone has the other off by the time the question ends. */
    @Test fun afterAnEndNothingIsToldOrNoted() {
        shell.phone.states[CAMERA] = DENIED_FOR_GOOD
        wants(Location)
        shell.answers.isReading = CompletableDeferred()
        wants(Camera)
        shell.phone.states[LOCATION] = SWITCHED_OFF
        heard()
        shell.says(null)
        shell.answers.isReading!!.complete(Unit)
        assertEquals(listOf(false, false), got())
        assertEquals(emptyList<String>(), heard())
        assertEquals(emptyMap<SitePermission, Any>(), rows())
        wants(Location)
        assertEquals(listOf("notice access.locationOff"), heard(), "the next time it is told")
    }

    /** It waits for the window before Android can be asked. */
    @Test fun afterAnEndAndroidIsNotAsked() {
        shell.phone.states[CAMERA] = DENIED_FOR_GOOD
        shell.phone.isAway = CompletableDeferred()
        wants(Camera)
        wants(Microphone)
        heard()
        shell.says(null)
        shell.phone.isAway!!.complete(Unit)
        assertEquals(listOf(false, false), got())
        assertEquals(emptyList<String>(), heard())
    }

    /** Android's question is open as the page's ends. */
    @Test fun afterAnEndAndroidsNoIsNotTold() {
        shell.phone.states[CAMERA] = DENIED_FOR_GOOD
        shell.phone.answers[CAMERA] = DENIED_FOR_GOOD
        shell.phone.isAsking = CompletableDeferred()
        wants(Camera)
        wants(Microphone)
        heard()
        shell.says(null)
        shell.phone.isAsking!!.complete(Unit)
        assertEquals(listOf(false, false), got())
        assertEquals(emptyList<String>(), heard())
        assertEquals(emptyMap<SitePermission, Any>(), rows())
    }

    /** Android's last no has come, and the page waits for its next window to be told. */
    @Test fun afterAnEndTheNextWindowTellsNothing() {
        val beside = sameSiteBeside()
        shell.phone.states[CAMERA] = DENIED_FOR_GOOD
        shell.phone.answers[CAMERA] = DENIED_FOR_GOOD
        shell.phone.isAsking = CompletableDeferred()
        wants(Camera)
        wants(Microphone, of = beside)
        val comes = anew()
        shell.phone.isAsking!!.complete(Unit)
        heard()
        shell.says(null)
        comes()
        assertEquals(listOf(false, false), got())
        assertEquals(emptyList<String>(), heard())
    }

    @Test fun afterAnEndAndroidIsAskedForWhatTheSiteMay() {
        shell.answers.kept[SITE] = mapOf(Location to true)
        shell.phone.states[LOCATION] = DENIED_FOR_GOOD
        wants(Camera)
        shell.answers.isReading = CompletableDeferred()
        repeat(2) { wants(Location) }
        heard()
        shell.phone.answers[LOCATION] = DENIED_FOR_GOOD
        shell.says(null)
        shell.answers.isReading!!.complete(Unit)
        assertEquals(listOf("phone asks LOCATION", "notice Location is off for Plain", "phone asks LOCATION"), heard())
        assertEquals(List(3) { false }, got())
    }

    /** Android is busy with another site meanwhile. */
    @Test fun whatWasAllowedBeforeAClearIsNotAskedOfAndroidAfterAnEnd() {
        shell.answers.kept[SITE] = mapOf(Camera to true)
        shell.answers.kept["https://c.com"] = mapOf(Microphone to true)
        shell.phone.isAsking = CompletableDeferred()
        wants(Microphone, site = "https://c.com")
        wants(Camera)
        shell.answers.clear()
        wants(Location)
        shell.says(null)
        shell.phone.isAsking!!.complete(Unit)
        assertEquals(listOf("phone asks MICROPHONE"), heard().filter { "phone" in it })
        assertEquals(List(3) { false }, got())
    }

    /** A clear in between begins another count, so the site has two questions. */
    @Test fun anEndTakesTheSitesOtherQuestionsAlong() {
        for (ends in 0..1) {
            wants(Camera)
            shell.answers.clear()
            wants(Location)
            wants(Camera, site = "https://c.com")
            assertEquals(3, shell.questions.size)
            heard()
            shell.questions.remove(shell.questions.keys.elementAt(ends))!!(null)
            assertEquals(listOf(false, false), got())
            assertEquals(listOf("takes Allows away"), heard())
            assertEquals("https://c.com", (shell.questions.keys.single() as PageQuestion.Allows).site)
            says(true)
            assertEquals(listOf(true), got())
            shell.answers.kept.clear()
        }
    }

    @Test fun anEndTakesNoAnswerAlong() {
        wants(Camera)
        shell.answers.clear()
        wants(Location)
        shell.answers.isKeeping = CompletableDeferred()
        shell.questions.remove(shell.questions.keys.last())!!(true)
        shell.says(null)
        wants(Location)
        assertTrue(shell.questions.isEmpty(), "it has its answer, which is still being written")
        shell.answers.isKeeping!!.complete(Unit)
        assertEquals(listOf(false, true, true), got())
    }

    @Test fun anEndLeavesTheQuestionOfTheOtherKind() {
        for (isPrivate in listOf(true, false)) {
            privately(isPrivate)
            privately(!isPrivate)
            asked.removeAt(0)(null)
            asked.removeAt(0)(true)
            assertEquals(listOf(false, true), got())
            gone.privateSessionEnded()
            shell.answers.kept.clear()
        }
    }

    // --- An answer that is still being written ---

    /** Its window goes meanwhile. Nobody asks again, and who waits has the answer. */
    @Test fun aQuestionThatHasItsAnswerIsNotTakenBack() {
        val beside = sameSiteBeside()
        for (isLate in listOf(false, true)) {
            wants(Camera)
            if (!isLate) wants(Camera, of = beside)
            shell.answers.isKeeping = CompletableDeferred()
            says(true)
            window.isSeen = false
            if (isLate) wants(Camera, of = beside)
            shell.answers.isKeeping!!.complete(Unit)
            assertEquals(listOf(true, true), got(), "asks late: $isLate")
            assertEquals(1, heard().count { it == "asks Allows" })
            window.isSeen = true
            shell.answers.kept.clear()
        }
    }

    /** The disk is full: who waits would read nothing, and ask anew. */
    @Test fun whoWaitsForAnAnswerThatIsBeingWrittenReadsNothing() {
        val beside = sameSiteBeside()
        wants(Camera)
        wants(Camera, of = beside)
        shell.answers.isKeeping = CompletableDeferred()
        says(true)
        shell.answers.whenKept = { error("disk") }
        shell.answers.isHandingOver = CompletableDeferred()
        window.isSeen = false
        shell.answers.isKeeping!!.complete(Unit)
        shell.answers.isHandingOver!!.complete(Unit)
        assertEquals(listOf(true, true), got())
        assertEquals(1, heard().count { it == "asks Allows" })
    }

    /** What it read is from before the answer, and the question has gone when it arrives. */
    @Test fun whoReadJustBeforeTheAnswerWasWrittenLooksAgain() {
        for (isYes in listOf(true, false)) {
            wants(Camera)
            shell.answers.isKeeping = CompletableDeferred()
            says(isYes)
            shell.answers.isHandingOver = CompletableDeferred()
            wants(Camera)
            shell.answers.isKeeping!!.complete(Unit)
            shell.answers.isHandingOver!!.complete(Unit)
            assertEquals(listOf(isYes, isYes), got())
            assertEquals(1, heard().count { it == "asks Allows" }, "the person said $isYes")
            shell.answers.kept.clear()
        }
    }

    /** The disk is full: what was said is all that there is. */
    @Test fun aYesToMoreThatCouldNotBeKeptIsAYesToLess() {
        shell.answers.whenKept = { error("disk") }
        wants(Camera, Microphone)
        wants(Camera)
        says(true)
        assertEquals(listOf(true, true), got())
        assertTrue(shell.questions.isEmpty())
    }

    /** Android's question took its time, and the person has refused the site meanwhile. */
    @Test fun whatWasReadBeforeAndroidAskedIsReadAgain() {
        shell.phone.states[CAMERA] = DENIED_FOR_GOOD
        shell.phone.isAsking = CompletableDeferred()
        wants(Camera)
        shell.answers.kept[SITE] = mapOf(Camera to false)
        shell.phone.isAsking!!.complete(Unit)
        assertEquals(listOf(false), got())
        assertEquals(listOf("phone asks CAMERA"), heard(), "once, and no question of Plain's")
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

    /** Until then a look at it takes its time. */
    var isLooking: CompletableDeferred<Unit>? = null

    /** Until then the window is not in front. */
    var isAway: CompletableDeferred<Unit>? = null

    override fun mayAsk(tab: EngineTab) = isAway?.isCompleted != false
    override suspend fun untilItMayAsk(tab: EngineTab): Boolean {
        isAway?.await()
        return true
    }

    override suspend fun state(tab: EngineTab, feature: SystemFeature): AccessState {
        looks++
        isLooking?.await()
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
    /** Until then a read takes its time. */
    var isReading: CompletableDeferred<Unit>? = null
    override suspend fun of(site: String): Map<SitePermission, Boolean> {
        isReading?.await()
        val read = kept[site].orEmpty()
        whenRead()
        isHandingOver?.await()
        return read
    }
    /** Until then what was read is on its way. */
    var isHandingOver: CompletableDeferred<Unit>? = null
    /** Until then a write takes its time. */
    var isKeeping: CompletableDeferred<Unit>? = null
    override suspend fun remember(isAllowed: Boolean, permissions: Collection<SitePermission>, site: String, clears: Int) {
        isKeeping?.await()
        whenKept()
        if (clears == this.clears) kept[site] = kept[site].orEmpty() + permissions.associateWith { isAllowed }
    }
}
