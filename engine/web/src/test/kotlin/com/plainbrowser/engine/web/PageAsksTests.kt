package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FileAsk
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.dialogLimit
import com.plainbrowser.core.browsercore.dialogWindow
import com.plainbrowser.core.browsercore.pageTextLimit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What pages ask the person, through the pool as the shell has it. */
class PageAsksTests {
    private val engine = FakeEngine()
    private val clock = TestTimeSource()
    private val shell = FakeShell()
    private val pool = EnginePool(engine, FakeTime(), shell, FakeProfiles().gate, clock = clock)
    private val window = pool.window(FakeWindow("A", engine.said))
    private val tab = pool.makeTab(address = "https://a.com/")

    init {
        pool.prepare()
        engine.isThere()
        window.isSeen = true
        window.show(listOf(tab))
        page.comes()
    }

    @AfterEach fun end() = pool.end()

    private val page get() = engine.pages.first()
    private val answers = mutableListOf<String>()

    private fun <A> asks(question: PageQuestion<A>, of: FakePage = page) = of.events.asks(question) { answers += if (it is PageQuestion.Credentials) "${it.user} ${it.password}" else "$it" }
    private fun confirms(of: FakePage = page) = asks(PageQuestion.Confirms("https://a.com", "Sure?"), of)
    private fun signIn(of: FakePage = page) = asks(PageQuestion.SignIn("a.com", isInClear = false, hasFailed = false), of)

    @Test fun theShellAsksAndThePageHearsTheAnswer() {
        asks(PageQuestion.Says("https://a.com", "Hello"))
        confirms()
        asks(PageQuestion.WantsText(null, "Name?", "x"))
        signIn()
        assertEquals(emptyList<String>(), answers)
        for (answer in listOf(Unit, true, "Heron", PageQuestion.Credentials("me", "word"))) shell.says(answer)
        assertEquals(listOf("kotlin.Unit", "true", "Heron", "me word"), answers)
        assertEquals(listOf("asks Says", "asks Confirms", "asks WantsText", "asks SignIn"), shell.heard())
    }

    @Test fun aPageThatNobodySeesAsksNothing() {
        window.show(listOf(null))
        asks(PageQuestion.Says(null, "Hello"))
        confirms()
        asks(PageQuestion.WantsText(null, "Name?", "x"))
        assertEquals(listOf("kotlin.Unit", "false", "null"), answers)
        assertEquals(emptyList<String>(), shell.heard())
    }

    @Test fun afterSomeDialogsTheNextAreDismissedUnseenForAWhile() {
        shell.answersAtOnce = true
        repeat(FixedChoices.dialogLimit + 2) { confirms() }
        assertEquals(FixedChoices.dialogLimit, shell.heard().size)
        assertEquals(FixedChoices.dialogLimit + 2, answers.size)
        clock += FixedChoices.dialogWindow - 1.milliseconds
        confirms()
        assertEquals(0, shell.heard().size)
        clock += 1.milliseconds
        confirms()
        assertEquals(1, shell.heard().size)
    }

    @Test fun aViewThatComesBackBeginsNoNewCount() {
        shell.answersAtOnce = true
        repeat(FixedChoices.dialogLimit) { confirms() }
        window.show(listOf(null))
        pool.giveBackMemory()
        assertTrue(page.isClosed)
        window.show(listOf(tab))
        shell.heard()
        confirms(engine.pages.last())
        assertEquals(emptyList<String>(), shell.heard())
    }

    /** Else a page of a server that asks would not come. */
    @Test fun aSignInIsNoDialogToBeCounted() {
        shell.answersAtOnce = true
        repeat(FixedChoices.dialogLimit) { confirms() }
        shell.heard()
        signIn()
        assertEquals(listOf("asks SignIn"), shell.heard())
    }

    /** The page stands still until its answer comes. */
    @Test fun whoLeavesTheTabAnswersWithIt() {
        confirms()
        asks(PageQuestion.WantsText(null, "Name?", ""))
        shell.heard()
        window.show(listOf(null))
        assertEquals(listOf("false", "null"), answers)
        assertEquals(listOf("takes Confirms away", "takes WantsText away"), shell.heard())
    }

    @Test fun anAnswerThatComesLateIsNobodys() {
        lateinit var late: (Any?) -> Unit
        confirms()
        late = shell.questions.values.single()
        window.show(listOf(null))
        late(true)
        assertEquals(listOf("false"), answers)
    }

    @Test fun aSignInWaitsForThePerson() {
        val other = pool.makeTab()
        other.load("https://b.com/")
        val hidden = engine.pages.last()
        signIn(hidden)
        assertEquals(emptyList<String>(), answers + shell.heard())
        window.show(listOf(other))
        assertEquals(listOf("asks SignIn"), shell.heard())
        window.show(listOf(tab))
        assertEquals(listOf("takes SignIn away"), shell.heard())
        window.show(listOf(other))
        shell.says(PageQuestion.Credentials("me", "word"))
        assertEquals(listOf("me word"), answers)
    }

    /** What takes it off the screen knows the dialog and its window. */
    @Test fun aSignInThatWaitsLetsGoOfItsWindow() {
        signIn()
        val close = shell.closes.last()
        System.gc()
        assertNotNull(close.get(), "it is open")
        window.show(listOf(null))
        System.gc()
        assertNull(close.get())
        window.show(listOf(tab))
        shell.says(PageQuestion.Credentials("me", "word"))
        assertEquals(listOf("me word"), answers)
    }

    @Test fun aPageCannotPileUpSignIns() {
        window.show(listOf(null))
        repeat(FixedChoices.dialogLimit + 3) { signIn() }
        assertEquals(List(3) { "null" }, answers, "one too many has its answer at once, and the server's own page shows")
        window.show(listOf(tab))
        assertEquals(List(FixedChoices.dialogLimit) { "asks SignIn" }, shell.heard())
        signIn()
        assertEquals(4, answers.size, "those in the shell's line count too")
        pool.close(tab)
        assertEquals(List(4 + FixedChoices.dialogLimit) { "null" }, answers, "each request ends with its tab")
    }

    @Test fun whatThePersonDoesInPlainComesFirst() {
        for (act in listOf<(EngineTab) -> Unit>({ it.load("https://b.com/") }, { it.reload() }, { it.goBack() }, { it.goForward() }, { it.stop() })) {
            confirms()
            engine.heard()
            page.events.asks(PageQuestion.Confirms(null, "?")) { engine.said += "answered $it" }
            act(tab)
            assertEquals("answered false", engine.heard().first(), "before the page is told anything")
            assertTrue(shell.questions.isEmpty())
        }
        assertEquals(List(5) { "false" }, answers)
    }

    @Test fun anotherPageTakesTheQuestionsOfTheOneBefore() {
        signIn()
        page.events.pageHasGone()
        assertEquals(listOf("null"), answers)
        assertTrue(shell.questions.isEmpty())
    }

    @Test fun aTabThatIsClosedOrDiesLeavesNoQuestion() {
        confirms()
        page.events.died()
        assertEquals(listOf("false"), answers)
        val other = pool.makeTab()
        other.load("https://b.com/")
        signIn(engine.pages.last())
        pool.close(other)
        assertEquals(listOf("false", "null"), answers)
        confirms(engine.pages.last())
        assertEquals(3, answers.size, "a view that is over has its answer at once")
    }

    // --- The window is made anew ---

    private fun next(name: String = "B") = pool.window(FakeWindow(name, engine.said)).also { it.isSeen = true }

    @Test fun whatIsOpenWaitsForTheNextWindow() {
        confirms()
        signIn()
        asks(PageQuestion.LeavesPlain())
        window.leave()
        assertEquals(emptyList<String>(), answers)
        assertTrue(shell.questions.isEmpty(), "the old window shows none any more")
        asks(PageQuestion.WantsText(null, "Name?", "x"))
        pool.giveBackMemory()
        assertFalse(page.isClosed)
        shell.heard()
        next().show(listOf(tab))
        assertEquals(listOf("asks Confirms", "asks SignIn", "asks AsksForAnotherApp", "asks WantsText"), shell.heard())
        for (answer in listOf(true, null, false, "Heron")) shell.says(answer)
        assertEquals(listOf("true", "null", "false", "Heron"), answers)
    }

    @Test fun theNextWindowWithAnotherTabAnswersAsIfItWereLeft() {
        confirms()
        signIn()
        val other = pool.makeTab(address = "https://b.com/")
        window.leave()
        shell.inFront = other
        val next = next()
        next.show(listOf(other))
        assertEquals(listOf("false"), answers, "the sign-in waits")
        next.show(listOf(tab))
        shell.says(PageQuestion.Credentials("me", "word"))
        assertEquals(listOf("false", "me word"), answers)
    }

    @Test fun aWindowThatEndsForGoodAnswersAtOnce() {
        confirms()
        signIn()
        files()
        window.leave(isForGood = true)
        assertEquals(listOf("false", "null"), answers)
        assertEquals(listOf<Any?>(null), got)
        confirms()
        assertEquals(3, answers.size)
    }

    /** All pages of a profile share a process, and one that waits for its answer holds up the others. */
    @Test fun aPageThatIsWantedElsewhereEndsAnOpenMessage() {
        val other = pool.makeTab(address = "https://b.com/")
        val beside = next("C")
        // It is loaded already: only the choice speaks for it.
        val third = pool.makeTab(address = "https://d.com/")
        beside.show(listOf(third))
        engine.pages.last().comes()
        beside.show(listOf(other))
        val wanted = listOf<Pair<String, () -> Unit>>(
            "a load" to { other.load("https://c.com/") }, "a reload" to { other.reload() },
            "another tab" to { beside.show(listOf(third)) },
            "a finger on the page" to { beside.touched(0) }, "its window comes to the front" to { beside.isWanted() },
        )
        for ((what, act) in wanted) {
            answers.clear()
            confirms()
            signIn()
            assertEquals(emptyList<String>(), answers)
            act()
            assertEquals(listOf("false"), answers, what)
            shell.says(null)
            beside.show(listOf(other))
        }
        clock += FixedChoices.dialogWindow
        confirms()
        answers.clear()
        window.leave()
        other.reload()
        assertEquals(listOf("false"), answers, "also in a window that has been put away")
    }

    @Test fun aWindowThatComesBackAndAPrivatePageLeaveAMessageOpen() {
        val other = pool.makeTab(address = "https://b.com/")
        val beside = next("C")
        beside.show(listOf(other))
        confirms()
        beside.leave()
        next("D").show(listOf(other))
        pool.makeTab(address = "https://p.com/", isPrivate = true).also { next("E").show(listOf(it)) }.reload()
        val behind = pool.makeTab()
        behind.load("https://e.com/")
        window.touched(0)
        window.isWanted()
        assertEquals(emptyList<String>(), answers)
    }

    @Test fun aPageSaysOnlySoMuch() {
        val long = "x".repeat(FixedChoices.pageTextLimit + 1)
        asks(PageQuestion.Says(null, long))
        asks(PageQuestion.Confirms(null, long))
        asks(PageQuestion.WantsText(null, long, long))
        val texts = shell.questions.keys.flatMap { when (it) { is PageQuestion.Says -> listOf(it.text); is PageQuestion.Confirms -> listOf(it.text); is PageQuestion.WantsText -> listOf(it.text, it.given); else -> emptyList() } }
        assertEquals(List(4) { FixedChoices.pageTextLimit }, texts.map { it.length })

        // A person at a computer, five units, and an accent on its own sign: cut before the character that would not fit whole.
        val person = "\uD83D\uDC69\u200D\uD83D\uDCBB"
        val fit = (FixedChoices.pageTextLimit - 1) / person.length
        val people = PageQuestion.WantsText(null, "x" + person.repeat(FixedChoices.pageTextLimit), "x".repeat(FixedChoices.pageTextLimit - 1) + "e\u0301")
        assertEquals("x" + person.repeat(fit), people.text)
        assertEquals("x".repeat(FixedChoices.pageTextLimit - 1), people.given)
    }

    // --- What is asked ---

    @Test fun aSiteIsNamedAsOnTheIPhone() {
        assertEquals("https://a.com", PageQuestion.siteOf("https://a.com/x?y#z"))
        assertEquals("http://a.com:8080", PageQuestion.siteOf("http://a.com:8080/x"))
        assertEquals("https://a.com", PageQuestion.siteOf("blob:https://a.com/6a1f"))
        assertEquals("http://a.com:8080", PageQuestion.siteOf("BLOB:http://a.com:8080/6a1f"))
        for (none in listOf("about:blank", "about:srcdoc", "data:text/html,x", "", "blob:null/6a1f", "blob:blob:https://a.com/6a1f", "blob:")) assertNull(PageQuestion.siteOf(none))
    }

    @Test fun aPasswordInClear() {
        fun isInClear(page: String?, vararg onTheirWay: String) = PageQuestion.isInClear(onTheirWay.toList(), page)
        assertTrue(isInClear("https://b.com/", "http://a.com/x"))
        assertFalse(isInClear("https://b.com/", "https://a.com/x"))
        assertTrue(isInClear("http://a.com/", "https://a.com/x"), "a picture of the page that is there may ask, while the next is on its way")
        assertTrue(isInClear(null, "http://a.com/x", "https://a.com/x"), "the load before the last one too")
        assertTrue(isInClear("http://b.com/"), "a part of a page that is open to all")
        assertFalse(isInClear("https://b.com/"))
        assertFalse(isInClear(null, "https://a.com/x"))
        assertTrue(isInClear(null), "nobody knows who asks")
        assertTrue(isInClear("about:blank"))
    }

    // --- Files ---

    private val deleted = mutableListOf<String>()
    private val got = mutableListOf<List<String>?>()
    private fun files(of: FakePage = page) = of.events.asks(PageQuestion.Files(FileAsk(FileAsk.Wants.One))) { got += it?.addresses }
    private fun picture(name: String) = PageQuestion.PickedFiles(listOf(name), camera = name) { deleted += name }

    @Test fun aFileInputWaitsBehindItsChooser() {
        files()
        window.isSeen = false
        window.show(listOf(null))
        assertEquals(emptyList<Any?>(), got)
        assertEquals(1, shell.questions.size, "the chooser covers the page, and stays")
        window.show(listOf(tab))
        shell.says(picture("a"))
        assertEquals(listOf(listOf("a")), got)
        assertEquals(listOf("asks Files"), shell.heard(), "asked once")
    }

    /** Android has ended the window behind the picker, and is short of memory. */
    @Test fun aPageWithAPickerOpenStays() {
        files()
        window.show(listOf(null))
        window.leave()
        pool.giveBackMemory()
        assertFalse(page.isClosed)
        shell.says(picture("a"))
        assertEquals(listOf(listOf("a")), got)
        pool.giveBackMemory()
        assertTrue(page.isClosed)
    }

    @Test fun thePoolKnowsOfAnOpenPickerWithoutAWindow() {
        assertFalse(pool.hasPicker)
        files()
        window.show(listOf(null))
        window.leave()
        assertTrue(pool.hasPicker)
        shell.says(null)
        assertFalse(pool.hasPicker)
    }

    @Test fun aFileInputHasOneAnswerWhateverHappens() {
        for (end in listOf<() -> Unit>({ page.events.pageHasGone() }, { tab.load("https://c.com/") }, { tab.stop() }, { page.events.died() })) {
            files()
            val late = shell.questions.values.single()
            end()
            late(picture("late"))
            late(null)
            assertEquals(listOf<Any?>(null), got)
            assertEquals(listOf("late"), deleted, "nobody will read it")
            got.clear()
            deleted.clear()
        }
        window.show(listOf(null))
        files()
        assertEquals(listOf<Any?>(null), got, "a page that nobody sees opens nothing")
    }

    @Test fun theCamerasFileGoesWithItsPage() {
        for (name in listOf("a", "b")) {
            files()
            shell.says(picture(name))
        }
        tab.stop()
        assertEquals(emptyList<String>(), deleted, "the page is still there, and may send it")
        page.events.pageHasGone()
        assertEquals(listOf("a", "b"), deleted)
        files()
        shell.says(picture("c"))
        pool.close(tab)
        assertEquals(listOf("a", "b", "c"), deleted)
    }
}
