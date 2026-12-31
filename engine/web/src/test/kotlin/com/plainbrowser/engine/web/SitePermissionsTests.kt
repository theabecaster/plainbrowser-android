package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.SitePermission.*
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.AccessState.*
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.platform.android.SystemFeature.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    private fun got() = got.toList().also { got.clear() }
    private fun other() = pool.makeTab().also { it.load("https://b.com/") }

    @Test fun aYesIsKeptAndNotAskedAgain() {
        wants(Camera)
        assertEquals(emptyList<Boolean>(), got())
        shell.says(true)
        assertEquals(listOf(true), got())
        assertEquals(listOf("asks Allows", "phone asks CAMERA"), heard(), "the site first, then Android")
        wants(Camera)
        assertEquals(listOf(true), got())
        assertEquals(emptyList<String>(), heard())
        assertEquals(mapOf(SITE to mapOf(Camera to true)), shell.answers.kept)
    }

    @Test fun aNoIsKeptAndAndroidIsNotAsked() {
        wants(Camera, Microphone)
        shell.says(false)
        wants(Microphone)
        assertEquals(listOf(false, false), got())
        assertEquals(listOf("asks Allows"), heard())
        assertEquals(mapOf(SITE to mapOf(Camera to false, Microphone to false)), shell.answers.kept)
    }

    @Test fun onlyWhatHasNoAnswerIsAsked() {
        shell.answers.kept[SITE] = mapOf(Camera to true)
        wants(Microphone, Camera)
        assertEquals(listOf(Microphone), (shell.questions.keys.single() as PageQuestion.Allows).permissions)
        shell.says(true)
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
            shell.says(false)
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
        shell.says(true)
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

    /** The window is made anew, or another tab stands in front for a moment. */
    @Test fun aQuestionWaitsForItsPageToBeSeenAgain() {
        wants(Camera)
        window.show(listOf(null))
        assertEquals(listOf("asks Allows", "takes Allows away"), heard())
        assertEquals(emptyList<Boolean>(), got())
        window.show(listOf(tab))
        shell.says(true)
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
            shell.says(said)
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
        shell.says(true)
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
        shell.says(true)
        assertEquals(emptyList<Boolean>(), got())
        assertEquals(mapOf(SITE to mapOf(Camera to true)), shell.answers.kept, "the person has answered all the same")
    }

    @Test fun aPageThatGoesWhileAndroidAsksGetsNothing() {
        shell.phone.isAsking = CompletableDeferred()
        wants(Camera)
        shell.says(true)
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
        shell.says(true)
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
        shell.says(true)
        assertEquals(listOf(true), got())
    }

    private fun asked() = shell.questions.keys.map { (it as PageQuestion.Allows).permissions }

    /** The other one waits, and asks only for what has no answer by then. */
    @Test fun aSiteHasOneQuestionAtATime() {
        wants(Camera)
        wants(Camera, Microphone)
        wants(Location)
        assertEquals(listOf(listOf(Camera)), asked())
        shell.says(true)
        assertEquals(listOf(listOf(Microphone)), asked())
        shell.says(false)
        assertEquals(listOf(true, false), got())
        assertEquals(listOf(listOf(Location)), asked())
        shell.says(true)
        assertEquals(listOf(true), got())
        assertEquals(mapOf(SITE to mapOf(Camera to true, Microphone to false, Location to true)), shell.answers.kept)
    }

    @Test fun aNoCountsForAllThatWaits() {
        for (others in listOf(arrayOf(Camera, Microphone) to arrayOf(Camera), arrayOf(Camera) to arrayOf(Camera, Microphone))) {
            wants(*others.first)
            wants(*others.second)
            shell.says(false)
            assertEquals(listOf(false, false), got())
            assertTrue(shell.questions.isEmpty())
            assertEquals(false, shell.answers.kept[SITE]?.get(Camera))
            shell.answers.kept.clear()
        }
    }

    @Test fun aYesToMoreIsAYesToLess() {
        wants(Camera, Microphone)
        wants(Microphone)
        shell.says(true)
        assertEquals(listOf(true, true), got())
        assertEquals(1, heard().count { it == "asks Allows" })
    }

    @Test fun aNoThatCouldNotBeKeptIsNotAskedAgainAtOnce() {
        shell.answers.whenKept = { error("disk") }
        wants(Camera)
        wants(Camera, Microphone)
        shell.says(false)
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
        shell.says(true)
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
        shell.says(true)
        assertEquals(listOf(true), got(), "the person said it")
    }

    // --- Private ---

    private val gone = SitePermissions(CoroutineScope(Dispatchers.Unconfined), shell.answers, shell.phone) { _, _ -> true }
    private val asked = mutableListOf<(Boolean?) -> Unit>()
    private fun privately(isPrivate: Boolean = true) = gone.ask(SiteRequest(tab, isPrivate, listOf(Camera), SITE, isShown = { true }, untilShown = {}) { _, answer -> asked += answer }) { got += it }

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

    /** Through the pool: a page says itself that it is private, and the end of the session takes the answers along. */
    @Test fun aPrivatePageAsksAnewInTheNextSession() {
        for (session in 1..2) {
            val private = pool.makeTab(address = SITE, isPrivate = true)
            window.show(listOf(private))
            val its = engine.pages.last().also { it.comes() }
            wants(Camera, of = its)
            assertEquals(listOf("asks Allows"), heard(), "session $session")
            shell.says(true)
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
        assertTrue(shell.permissions.askedWhileOff(SITE, LOCATION, isPrivate = false))
        assertFalse(shell.permissions.askedWhileOff(SITE, LOCATION, isPrivate = true))
        assertFalse(shell.permissions.askedWhileOff(SITE, CAMERA, isPrivate = false))
        shell.permissions.changed(setOf(LOCATION))
        wants(Location)
        assertEquals(listOf("notice null"), heard())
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
        shell.says(true)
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
        shell.says(true)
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

    override suspend fun state(tab: EngineTab, feature: SystemFeature) = states[feature] ?: NEVER_ASKED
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
