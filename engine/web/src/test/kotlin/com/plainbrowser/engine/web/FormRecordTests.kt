package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadFormGrace
import com.plainbrowser.core.browsercore.downloadFormWaitFrame
import com.plainbrowser.core.browsercore.downloadFormWaitMain
import com.plainbrowser.core.browsercore.downloadFormsKept
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FormRecordTests {
    private val clock = TestTimeSource()
    private val record = FormRecord<String>(clock)
    private val file = "https://a/file"
    private val form = "https://a/send"
    private val moment = 1.milliseconds

    private fun mainForm(navigation: String = "n1", address: String = form) {
        record.requested(address, isForm = true, isMainFrame = true)
        record.started(navigation, address, isExplained = false)
    }

    private fun frameForm(address: String = form) = record.requested(address, isForm = true, isMainFrame = false)

    private fun link(navigation: String, address: String) {
        record.started(navigation, address, isExplained = true)
        record.requested(address, isForm = false, isMainFrame = true)
    }

    @Test fun anOrdinaryFileIsAskedFor() {
        assertTrue(record.mayAsk(file), "nothing was seen of it, as of a link with `download`")
        link("n1", file)
        assertTrue(record.mayAsk(file))
        record.requested(file, isForm = false, isMainFrame = false)
        assertTrue(record.mayAsk(file))
    }

    @Test fun theAnswerOfAFormIsNot() {
        mainForm()
        assertFalse(record.mayAsk("$form#part"))
        assertFalse(record.mayAsk(form), "again, late")
        assertTrue(record.mayAsk(file), "it was the answer: nothing is on its way any more")
        link("n2", form)
        assertTrue(record.mayAsk(form), "asked for by its address since")
    }

    @Test fun aFileOfAnotherAddressMayBeWhereTheFormLed() {
        link("n0", file)
        mainForm()
        assertFalse(record.mayAsk(file))
        assertFalse(record.mayAsk(file), "it says nothing of the form")
        record.ended("n1", hasCome = false)
        clock += FixedChoices.downloadFormGrace - moment
        assertFalse(record.mayAsk(file), "its own word may come after the end")
        clock += moment
        assertTrue(record.mayAsk(file))
    }

    @Test fun aPageThatCameIsTheAnswer() {
        mainForm()
        record.ended("n1", hasCome = true)
        assertTrue(record.mayAsk(file))
        assertFalse(record.mayAsk(form), "the file itself was asked for by a form")
    }

    @Test fun onlyItsOwnEndCounts() {
        mainForm()
        mainForm("n2", "https://a/other")
        record.ended("n1", hasCome = false)
        clock += FixedChoices.downloadFormGrace
        assertFalse(record.mayAsk(file))
        record.ended("n2", hasCome = true)
        assertTrue(record.mayAsk(file))
    }

    @Test fun theStartMayBeToldBeforeTheRequest() {
        record.started("n1", form, isExplained = false)
        record.requested(form, isForm = true, isMainFrame = true)
        record.ended("n1", hasCome = false)
        clock += FixedChoices.downloadFormGrace
        assertTrue(record.mayAsk(file), "one form, and not two")
    }

    @Test fun theStartMayBeToldAfterTheRedirect() {
        record.requested(form, isForm = true, isMainFrame = true)
        record.started("n1", "https://a/result", isExplained = false)
        record.ended("n1", hasCome = true)
        assertTrue(record.mayAsk(file))
    }

    @Test fun aLinkIsNoFormsStart() {
        record.requested(form, isForm = true, isMainFrame = true)
        link("n1", "https://a/page")
        record.ended("n1", hasCome = false)
        clock += FixedChoices.downloadFormGrace
        assertFalse(record.mayAsk(file))
    }

    @Test fun aLoadThatNobodyAnnouncedMayBeAForm() {
        record.started("n1", form, isExplained = false)
        assertFalse(record.mayAsk(file), "a service worker took it, and no request was seen")
        record.requested(form, isForm = false, isMainFrame = true)
        assertTrue(record.mayAsk(file), "it was asked for by its address")
        link("n2", form)
        assertTrue(record.mayAsk(file))
    }

    /** The engine may say what is asked for before it says that a load has begun. */
    @Test fun aRequestBeforeItsStartIsKnownAsOne() {
        record.requested(file, isForm = false, isMainFrame = true)
        record.started("n1", "$file#x", isExplained = false)
        assertTrue(record.mayAsk(file))
        // Once: the next one may be a form's again, and so may one to another address.
        record.started("n2", file, isExplained = false)
        assertFalse(record.mayAsk("https://a/other"))
        record.ended("n2", hasCome = true)
        record.requested(file, isForm = false, isMainFrame = true)
        record.started("n3", form, isExplained = false)
        assertFalse(record.mayAsk(file))
        record.ended("n3", hasCome = true)
        record.requested(file, isForm = false, isMainFrame = true)
        record.requested(form, isForm = true, isMainFrame = true)
        record.started("n4", file, isExplained = false)
        assertFalse(record.mayAsk("https://a/other"), "the form's server leads there")
        record.ended("n4", hasCome = true)
        assertTrue(record.mayAsk("https://a/other"), "and that was its answer")
        record.requested(file, isForm = false, isMainFrame = false)
        record.started("n5", file, isExplained = false)
        assertFalse(record.mayAsk("https://a/other"), "a frame's says nothing of the page's")
    }

    /** What was asked for after the start belongs to that start. */
    @Test fun aRequestAfterItsStartSaysNothingOfTheNext() {
        link("n1", file)
        record.started("n2", file, isExplained = false)
        assertFalse(record.mayAsk("https://a/other"))
    }

    @Test fun aPageThatNeverComesHoldsNothingForGood() {
        mainForm()
        clock += FixedChoices.downloadFormWaitMain - moment
        assertFalse(record.mayAsk(file))
        clock += moment
        assertTrue(record.mayAsk(file))
        assertFalse(record.mayAsk(form), "its own answer, however late")
    }

    @Test fun aFrameHoldsForAMoment() {
        frameForm()
        clock += FixedChoices.downloadFormWaitFrame - moment
        assertFalse(record.mayAsk(file))
        clock += moment
        assertTrue(record.mayAsk(file))
    }

    @Test fun aFramesAnswerEndsOneForm() {
        frameForm("$form#a")
        frameForm("https://b/send")
        record.frameFailed("$form#b")
        assertFalse(record.mayAsk(file))
        record.frameBegan("https://c")
        record.frameBegan("null")
        assertFalse(record.mayAsk(file), "neither is where the form went")
        record.frameBegan("https://b")
        assertTrue(record.mayAsk(file))
    }

    @Test fun aFramesAnswerSaysNothingOfThePagesForm() {
        mainForm()
        record.frameFailed(form)
        record.frameBegan("https://a")
        assertFalse(record.mayAsk(file))
    }

    @Test fun framesGoWithTheirPage() {
        frameForm()
        link("n1", "https://a/page")
        record.ended("n1", hasCome = false)
        clock += FixedChoices.downloadFormGrace
        assertFalse(record.mayAsk(file), "the page is there still")
        link("n2", "https://a/page")
        record.ended("n2", hasCome = true)
        assertTrue(record.mayAsk(file))
    }

    @Test fun aWindowKnowsWhatItsOpenerSent() {
        mainForm()
        assertTrue(record.copy().mayAsk(file), "what is on its way in the opener ends there")
        assertFalse(record.copy().mayAsk(form))
        assertFalse(record.mayAsk(file), "each goes on by itself")
        // The form is over, and its address is a form's still.
        record.ended("n1", hasCome = true)
        assertFalse(record.copy().mayAsk(form))
    }

    @Test fun manyFormsOfFramesNeverPushOutThePages() {
        mainForm()
        repeat(FixedChoices.downloadFormsKept * 2) { frameForm("https://b/$it") }
        clock += FixedChoices.downloadFormWaitFrame
        assertFalse(record.mayAsk(file))
        assertTrue(record.mayAsk("https://b/0").not(), "the page's form is out still")
        record.ended("n1", hasCome = true)
        assertTrue(record.mayAsk("https://b/0"), "forgotten")
        assertFalse(record.mayAsk("https://b/${FixedChoices.downloadFormsKept * 2 - 1}"))
    }
}
