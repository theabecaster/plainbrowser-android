package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.DarkPagesPage
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageAppearance.Dark
import com.plainbrowser.core.browsercore.PageAppearance.Light
import com.plainbrowser.core.browsercore.PageAppearance.Off
import com.plainbrowser.core.browsercore.PageAppearanceChoices
import com.plainbrowser.engine.web.PageShades.State
import com.plainbrowser.engine.web.PageShades.Word
import com.plainbrowser.engine.web.scripts.AppearanceScript
import com.plainbrowser.engine.web.scripts.FrameDocument
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PageShadesTests {
    private val text = AppearanceScript(File("../../contract/web-scripts/dark-pages.js").readText())
    private val time = FakeTime()
    /** What the view did, and what its pages were told: `script`, `ask`, or the words of a choice. */
    private val did = mutableListOf<String>()
    /** Null: the answer takes its time, and is given by [found]. */
    private var hasScript: Boolean? = true
    private var found: (Boolean) -> Unit = {}
    private var answers: (Boolean) -> Unit = {}

    private val page = object : PageShades.Page {
        override var script = text.Chosen(PageAppearanceChoices())
        override var main: FrameDocument? = null
        override var isMoving = false
        override val documents = mutableListOf<FrameDocument>()
        override fun colours(pick: PageAppearance) { did += "colours $pick" }
        override fun run(script: String, on: FrameDocument) {
            did += when (script) {
                this.script.late -> if (on.isMainFrame) "script" else "script in a frame"
                AppearanceScript.RECHECK -> "look again"
                else -> Regex("setChoice\\('(\\w+)', (\\w+)\\)").find(script)!!.groupValues.let { "be ${it[1]}${if (it[2] == "true") ", own" else ""}" }
            }
        }
        override fun ask(script: String, of: FrameDocument, then: (Boolean) -> Unit) {
            did += "ask"
            hasScript?.let(then) ?: run { found = then }
        }
        override fun call(body: String, on: FrameDocument, then: (Boolean) -> Unit) {
            did += "be ${Regex("setChoice\\('(\\w+)'").find(body)!!.groupValues[1]}, and say when"
            answers = then
        }
    }
    private val shades = PageShades(time, page)

    private fun chooses(default: PageAppearance? = null, vararg sites: Pair<String, PageAppearance>) { page.script = text.Chosen(PageAppearanceChoices(default, mapOf(*sites))) }
    private fun document(origin: String = "https://example.com", isMainFrame: Boolean = true) = FrameDocument(origin, isMainFrame, number = 1)
    private fun comes(origin: String = "https://example.com") = document(origin).also {
        page.main = it
        shades.began(it)
    }
    private fun says(state: State, of: FrameDocument, mode: PageAppearance = Off, isOwn: Boolean = false, toward: PageAppearance = Dark, ground: Int? = null) =
        shades.told(of, Word(state, mode.name.lowercase(), isOwn, toward, "d1", ground))
    private fun did() = did.toList().also { did.clear() }

    @Test fun aPageWithoutAChoiceIsJudgedOnceItIsLoaded() {
        shades.loads(true)
        val document = comes()
        shades.loads(true)
        assertEquals(emptyList<String>(), did(), "nothing at its start")
        shades.loads(false)
        shades.loads(false)
        assertEquals(listOf("script"), did())
        assertEquals(PageShade(), shades.now)
        says(State.Available, document)
        shades.loads(true)
        shades.loads(false)
        assertEquals(emptyList<String>(), did(), "once")
        assertEquals(PageShade(DarkPagesPage.Available, Dark, "d1"), shades.now)
        assertNull(shades.ground)
    }

    @Test fun nothingIsJudgedWhileItMoves() {
        page.isMoving = true
        comes()
        shades.loads(false)
        shades.loads(false)
        assertEquals(1, time.waits)
        time.pass(250.milliseconds)
        assertEquals(emptyList<String>(), did())
        page.isMoving = false
        time.pass(249.milliseconds)
        assertEquals(emptyList<String>(), did())
        time.pass(1.milliseconds)
        assertEquals(listOf("script"), did())
        assertEquals(0, time.waits)
    }

    @Test fun aWaitEndsWithItsDocument() {
        page.isMoving = true
        comes()
        shades.loads(false)
        shades.loads(true)
        comes("https://other.example")
        assertEquals(0, time.waits)
        page.isMoving = false
        time.pass(500.milliseconds)
        assertEquals(emptyList<String>(), did())
        shades.loads(false)
        assertEquals(listOf("script"), did())
    }

    @Test fun aKeptPageThatIsBackAfterTheEndOfItsLoadIsJudgedToo() {
        shades.loads(false)
        comes()
        assertEquals(listOf("script"), did())
    }

    @Test fun whatIsNoPageOfTheWebIsLeftAlone() {
        chooses(Dark)
        for (origin in listOf("null", "file://", "data:", "")) {
            comes(origin)
            shades.loads(false)
        }
        assertEquals(emptyList<String>(), did())
    }

    @Test fun aChosenSiteHasItFromTheStart() {
        chooses(null, "example.com" to Dark)
        val document = comes()
        shades.loads(false)
        assertEquals(listOf("ask"), did())
        says(State.Converted, document, Dark, isOwn = true)
        assertEquals(DarkPagesPage.Converted, shades.now.page)
        assertEquals(0xFF181818.toInt(), shades.ground)
        says(State.Converted, document, Dark, isOwn = true, toward = Light)
        assertEquals(0xFFF0F0F0.toInt(), shades.ground)
        says(State.Converted, document, Dark, isOwn = true, ground = 0xFF101214.toInt())
        assertEquals(0xFF101214.toInt(), shades.ground)
    }

    @Test fun aPageKeptSinceBeforeTheChoiceGetsTheScript() {
        chooses(null, "example.com" to Dark)
        hasScript = false
        comes()
        assertEquals(listOf("ask", "script"), did())
    }

    @Test fun anAnswerThatComesLateIsForItsOwnPage() {
        chooses(null, "example.com" to Dark)
        hasScript = null
        comes()
        shades.loads(false)
        assertEquals(listOf("ask"), did(), "it is not sent before it is known")
        val ofBefore = found
        comes()
        ofBefore(false)
        assertEquals(listOf("ask"), did())
        found(false)
        assertEquals(listOf("script"), did())
    }

    @Test fun anotherPortGetsItAtOnce() {
        chooses(null, "example.com" to Dark)
        comes("https://example.com:8443")
        assertEquals(listOf("script"), did())
    }

    @Test fun anOldChoiceInAPageIsPutRight() {
        val document = comes()
        says(State.Converted, document, Dark, isOwn = true)
        assertEquals(listOf("be off"), did())
        chooses(null, "example.com" to Light)
        says(State.Converted, document, Light, isOwn = false)
        assertEquals(listOf("be light, own"), did())
        says(State.Converted, document, Light, isOwn = true)
        assertEquals(emptyList<String>(), did())
    }

    @Test fun aWordOfAnotherDocumentIsNobodys() {
        val before = comes()
        comes("https://other.example")
        says(State.Converted, before, Dark)
        assertEquals(PageShade(), shades.now)
        assertEquals(emptyList<String>(), did())
    }

    /** They were there before the script, and nobody could be asked. */
    @Test fun framesOfAPageThatIsChosenLaterFollowToo() {
        val main = comes()
        page.documents += listOf(main, document(isMainFrame = false), document("https://other.example", isMainFrame = false))
        shades.loads(false)
        says(State.Available, main)
        chooses(null, "example.com" to Dark)
        did()
        says(State.Converted, main, Dark, isOwn = true)
        assertEquals(listOf("script in a frame"), did())
        says(State.Converted, main, Dark, isOwn = true, ground = 1)
        assertEquals(emptyList<String>(), did(), "once")
    }

    @Test fun framesOfAPageThatHadItFromItsStartAskForThemselves() {
        chooses(null, "example.com" to Dark)
        val main = comes()
        page.documents += listOf(main, document(isMainFrame = false))
        says(State.Converted, main, Dark, isOwn = true)
        assertEquals(listOf("ask"), did())
    }

    @Test fun theSameWordAgainIsNoNews() {
        val document = comes()
        assertEquals(listOf(true, false, true), listOf(State.Available, State.Available, State.Native).map { says(it, document) })
        assertEquals(false, says(State.Available, document(), Off), "another document's")
    }

    @Test fun onlyAFrameAsksForAFrame() {
        val main = comes()
        shades.frameAsks(main)
        assertEquals(emptyList<String>(), did())
        shades.frameAsks(document("https://other.example", isMainFrame = false))
        assertEquals(emptyList<String>(), did(), "of another origin")
        shades.frameAsks(document(isMainFrame = false))
        assertEquals(listOf("script in a frame"), did())
        comes("null")
        did()
        shades.frameAsks(document("null", isMainFrame = false))
        assertEquals(emptyList<String>(), did(), "neither has a name")
    }

    @Test fun theColoursFollowThePage() {
        chooses(null, "example.com" to Dark, "light.example" to Light)
        for (host in listOf("other.example", "www.example.com", "example.com", "light.example", null)) shades.isFor(host)
        assertEquals(listOf("colours Dark", "colours Light", "colours Off"), did())
        shades.isFor("example.com")
        chooses()
        shades.chosen(null)
        assertEquals(listOf("colours Dark", "colours Off"), did())
    }

    @Test fun aChoiceIsDrawnAndThenSaid() {
        val told = mutableListOf<Boolean>()
        shades.isFor("example.com")
        comes()
        shades.loads(false)
        chooses(null, "example.com" to Dark)
        did()
        shades.chosen { told += it }
        assertEquals(listOf("colours Dark", "be dark, and say when"), did())
        assertEquals(emptyList<Boolean>(), told)
        answers(true)
        shades.chosen { told += it }
        answers(false)
        shades.chosen { told += it }
        comes("https://other.example")
        answers(true)
        assertEquals(listOf(true, false, false), told)
    }

    @Test fun aChoiceBeforeTheJudgingBringsTheScript() {
        comes()
        chooses(Dark)
        shades.chosen {}
        assertEquals(listOf("script", "be dark, and say when"), did())
    }

    @Test fun aPageThatNobodySeesIsToldWithoutAWait() {
        says(State.Available, comes())
        chooses(null, "example.com" to Dark)
        shades.chosen(null)
        assertEquals(listOf("be dark, own"), did())
    }

    @Test fun whereNothingChangesNothingIsAwaited() {
        val told = mutableListOf<Boolean>()
        shades.chosen { told += it }
        comes()
        shades.chosen { told += it }
        assertEquals(listOf(true, true), told)
        assertEquals(emptyList<String>(), did())
    }

    @Test fun anotherAddressInTheSameDocumentIsLookedAtAgain() {
        val document = comes()
        shades.moved()
        assertEquals(emptyList<String>(), did(), "before its first word")
        shades.loads(false)
        did()
        for ((state, toward, isAgain) in listOf(
            Triple(State.Available, Dark, true), Triple(State.Native, Dark, true), Triple(State.Off, Dark, true), Triple(State.Inactive, Dark, true),
            Triple(State.Converted, Dark, false), Triple(State.Converted, Light, true),
        )) {
            says(state, document, toward = toward)
            shades.moved()
            assertEquals(if (isAgain) listOf("look again") else emptyList(), did(), "$state to $toward")
        }
        shades.loads(true)
        says(State.Inactive, document)
        shades.moved()
        assertEquals(emptyList<String>(), did(), "it loads, and is judged then")
    }

    @Test fun whatIsGoneIsForgotten() {
        val document = comes()
        says(State.Available, document)
        shades.ended(document)
        assertEquals(PageShade(), shades.now)
    }

    @Test fun theWordsForAStateAreTheScripts() {
        assertEquals(listOf(State.Inactive, State.Native, State.Converted, State.Off, State.Available), listOf("inactive", "native", "converted", "off", "available").map(State::of))
        assertNull(State.of("dark"))
    }
}
