package com.plainbrowser.ui.shell

import com.plainbrowser.core.browsercore.InlineCompletion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS `InlineCompletionControllerTests`, with a keyboard that composes as Android's do: every letter replaces the whole word. */
class InlineCompletionControllerTests {
    private class FakeField : InlineCompletionField {
        override var written = ""
        var from = 0
        var to = 0
        override var isComposingForeign = false
        override var canDrawCompletion = true
        override val isCaretAtEnd get() = from == to && to == written.length
        var drawn: String? = null
            private set
        var draws = 0
            private set

        override fun drawCompletion(suffix: String?) {
            drawn = suffix
            draws += 1
        }

        override fun replaceText(with: String) = put(with)

        fun put(value: String) {
            written = value
            from = value.length
            to = value.length
        }

        fun caret(at: Int) {
            from = at
            to = at
        }
    }

    private val field = FakeField()
    private val heard = mutableListOf<String>()
    private val controller = InlineCompletionController(field) { heard += it }
    private val github = "https://github.com/"

    private fun rows(text: String = field.written, pages: List<String> = listOf(github)) {
        val _ = controller.offer(InlineCompletion.make(text, pages), text)
    }

    /** One change as the field makes it: told before, then the text and the caret, then told after. */
    private fun change(result: String, caret: Int = result.length, byKey: Boolean = true) {
        controller.willChange(field.written, field.from, field.to, byKey)
        field.written = result
        field.caret(caret)
        val _ = controller.textDidChange()
    }

    private fun insert(what: String, byKey: Boolean = true) =
        change(field.written.replaceRange(field.from, field.to, what), field.from + what.length, byKey)

    private fun type(letters: String, answered: Boolean = true, pages: List<String> = listOf(github)) = letters.forEach {
        insert("$it")
        if (answered) rows(pages = pages)
    }

    private fun backspace() {
        if (controller.deleteBackward()) return
        change(field.written.dropLast(1))
        rows()
    }

    // --- Typing ---

    @Test fun typingDrawsTheCompletionWithoutChangingTheText() {
        type("git")
        assertEquals("git", field.written)
        assertEquals("hub.com", field.drawn)
        assertEquals(github, controller.current?.url)
    }

    @Test fun typingAlongItNarrowsItBeforeTheRowsCome() {
        type("git")
        type("h", answered = false)
        assertEquals("ub.com", field.drawn)
        assertEquals("github.com", controller.current?.text)
        type("U", answered = false)
        assertEquals("b.com", field.drawn)
        assertEquals("githUb.com", controller.current?.text)
    }

    @Test fun typingOffItTakesItAwayAtOnce() {
        type("git")
        type("x", answered = false)
        assertNull(field.drawn)
        assertNull(controller.current)
    }

    @Test fun typingToItsEndLeavesNothingDrawn() {
        type("github.com")
        assertNull(field.drawn)
        assertNull(controller.current)
    }

    @Test fun rowsWithoutACompletionTakeItAway() {
        type("git")
        rows(pages = emptyList())
        assertNull(field.drawn)
    }

    @Test fun rowsForAnOlderTextChangeNothing() {
        type("git")
        type("h", answered = false)
        rows("git", listOf("https://gitlab.com/"))
        assertEquals("ub.com", field.drawn)
        assertEquals(github, controller.current?.url)
    }

    @Test fun typingOverASelectionThatRunsToTheEndCompletes() {
        field.written = "https://example.org/page"
        field.from = 0
        field.to = field.written.length
        type("g")
        assertEquals("g", field.written)
        assertEquals("ithub.com", field.drawn)
    }

    @Test fun typingInTheMiddleCompletesNothing() {
        type("gt", answered = false)
        field.caret(1)
        type("i")
        assertEquals("git", field.written)
        assertNull(field.drawn)
    }

    // --- Deleting ---

    @Test fun oneBackspaceTakesOnlyTheCompletion() {
        type("git")
        backspace()
        assertEquals("git", field.written)
        assertNull(field.drawn)
        assertNull(controller.current)
    }

    @Test fun theSameTextIsNotCompletedAgainUntilTheyType() {
        type("git")
        backspace()
        rows()
        val _ = controller.textDidChange()
        rows()
        assertNull(field.drawn)
        backspace()
        assertEquals("gi", field.written)
        assertNull("deleting completes nothing", field.drawn)
        type("t")
        assertEquals("hub.com", field.drawn)
    }

    @Test fun backspaceWithNothingDrawnIsTheFields() {
        type("x")
        assertFalse(controller.deleteBackward())
    }

    // --- Where the text comes from ---

    @Test fun aPasteNeverCompletes() {
        insert("git", byKey = false)
        rows()
        assertNull(field.drawn)
        field.put("")
        insert("g", byKey = false)
        rows()
        assertNull("nor one of a single letter", field.drawn)
    }

    @Test fun manyLettersAtOnceNeverComplete() {
        insert("git")
        rows()
        assertNull("a word that was swiped or picked", field.drawn)
        insert("\n")
        rows()
        assertNull(field.drawn)
    }

    @Test fun textPlainSetItselfNeverCompletes() {
        type("gi")
        field.put("git")
        val _ = controller.textDidChange()
        rows()
        assertNull(field.drawn)
        assertNull(controller.current)
    }

    @Test fun oneLetterOfTwoUnitsIsOneLetter() {
        type("git")
        insert("\uD83D\uDE00")
        assertNull(field.drawn)
        field.put("")
        insert("e\u0301")
        rows(pages = listOf("https://\u00E9cole.fr/"))
        assertEquals("a letter and its accent", "cole.fr", field.drawn)
    }

    // --- Keyboards that compose ---

    @Test fun nothingWhileAnInputMethodComposes() {
        field.isComposingForeign = true
        change("g")
        rows()
        change("gi")
        rows()
        assertEquals(0, field.draws)
        assertNull(controller.current)
    }

    @Test fun compositionThatStartsTakesTheCompletionAway() {
        type("git")
        field.isComposingForeign = true
        controller.selectionDidChange()
        assertNull(field.drawn)
        assertNull(controller.current)
    }

    @Test fun aCompletionFromBeforeTheCompositionIsNeverWhereReturnGoes() {
        type("git")
        field.isComposingForeign = true
        assertNull(controller.current)
        assertNull(controller.returnTarget)
    }

    @Test fun aCorrectionOfTheKeyboardTakesItAway() {
        type("git")
        // On Return some keyboards put their own word in first, and only then send the key.
        change("get")
        assertNull(field.drawn)
        assertNull("Return opens what one sees", controller.returnTarget)
        rows(pages = listOf("https://getty.edu/"))
        assertNull("nobody typed this", field.drawn)
    }

    @Test fun aWordFinishedAsItStandsKeepsIt() {
        type("git")
        change("git")
        assertEquals("hub.com", field.drawn)
        assertEquals(github, controller.returnTarget?.url)
    }

    // --- Keys and the caret ---

    @Test fun acceptingMakesItTextWithTheCaretAtTheEnd() {
        type("git")
        assertTrue(controller.handle(InlineCompletionKey.Accept))
        assertEquals("github.com", field.written)
        assertTrue(field.isCaretAtEnd)
        assertNull(field.drawn)
        val _ = controller.textDidChange()
        rows()
        assertNull(field.drawn)
    }

    @Test fun returnAfterAcceptingOpensTheSamePage() {
        // The text alone would open https://example.com.
        val page = "http://www.example.com/"
        type("exa", pages = listOf(page))
        assertEquals(page, controller.returnTarget?.url)
        assertTrue(controller.handle(InlineCompletionKey.Accept))
        val _ = controller.textDidChange()
        rows(pages = listOf(page))
        assertEquals(page, controller.returnTarget?.url)
        type("/")
        assertNull("the text is the person's again", controller.returnTarget)
    }

    @Test fun dismissingLeavesTheTypedText() {
        type("git")
        assertTrue(controller.handle(InlineCompletionKey.Dismiss))
        assertEquals("git", field.written)
        assertNull(field.drawn)
        rows()
        assertNull(field.drawn)
    }

    @Test fun keysDoNothingWithoutACompletion() {
        type("x")
        assertFalse(controller.handle(InlineCompletionKey.Accept))
        assertFalse(controller.handle(InlineCompletionKey.Dismiss))
        assertEquals("x", field.written)
    }

    @Test fun aCaretThatMovesTakesItAway() {
        type("git")
        field.caret(1)
        controller.selectionDidChange()
        assertNull(field.drawn)
        field.caret(3)
        controller.selectionDidChange()
        rows()
        assertNull(field.drawn)
    }

    @Test fun aCaretMovedWhileRowsAreOnTheirWayBringsNoneBack() {
        type("git", answered = false)
        field.caret(1)
        controller.selectionDidChange()
        field.caret(3)
        controller.selectionDidChange()
        rows()
        assertNull(field.drawn)
    }

    @Test fun aCaretStillAtTheEndKeepsIt() {
        type("git")
        controller.selectionDidChange()
        assertEquals("hub.com", field.drawn)
    }

    @Test fun aSelectionTakesItAway() {
        type("git")
        field.from = 0
        controller.selectionDidChange()
        assertNull(field.drawn)
    }

    // --- Drawing and TalkBack ---

    @Test fun aFieldThatCannotDrawItShowsNothing() {
        field.canDrawCompletion = false
        type("git")
        assertNull(field.drawn)
        assertNull(controller.current)
    }

    @Test fun talkBackHearsEachNewAddressOnce() {
        type("git")
        type("hub")
        assertEquals(listOf("github.com"), heard)
        type("x")
        backspace()
        assertEquals("github", field.written)
        type(".", pages = listOf("https://github.blog/"))
        assertEquals(listOf("github.com", "github.blog"), heard)
    }

    @Test fun aCompletionThatCanNoLongerBeSeenIsGone() {
        type("git")
        field.canDrawCompletion = false
        assertNull(controller.current)
        assertFalse(controller.deleteBackward())
        assertNull(field.drawn)
        field.canDrawCompletion = true
        rows()
        assertNull("not before they type again", field.drawn)
    }

    @Test fun layoutThatLosesItTakesItAway() {
        type("git")
        controller.drawingLost()
        assertNull(field.drawn)
        assertNull(controller.current)
        assertFalse(controller.handle(InlineCompletionKey.Accept))
    }

    @Test fun resetForgetsEverything() {
        type("git")
        controller.reset()
        assertNull(field.drawn)
        rows()
        assertNull(field.drawn)
    }

    @Test fun drawsOnlyWhenWhatIsDrawnChanges() {
        type("git")
        val draws = field.draws
        rows()
        rows()
        assertEquals(draws, field.draws)
    }
}
