package com.plainbrowser.ui.designsystem.compose

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.testing.phone.PhoneSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A question that no row points at, on the card in the middle: what whoever asks hears of it, and what TalkBack finds. */
@RunWith(AndroidJUnit4::class)
class QuestionInTheMiddleOnThePhoneTest {
    @get:Rule val byDay = PhoneByDay()

    /** The one that turns the phone: another kind would turn it back. */
    private val reader get() = instrumentation.uiAutomation
    private fun AccessibilityNodeInfo.all(): Sequence<AccessibilityNodeInfo> = sequence { yield(this@all); for (at in 0 until childCount) getChild(at)?.let { yieldAll(it.all()) } }
    private fun nodes(): List<AccessibilityNodeInfo> { reader.clearCache(); return reader.rootInActiveWindow?.all()?.toList().orEmpty() }
    private fun find(what: String, holds: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val end = SystemClock.uptimeMillis() + 10_000
        while (true) {
            nodes().firstOrNull(holds)?.let { return it }
            check(SystemClock.uptimeMillis() < end) { "no $what" }
            frames(2)
        }
    }
    private fun press(name: String) = assertTrue(find(name) { it.isClickable && "${it.text}" == name }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    private fun line() = find("line") { it.isEditable }
    private fun types(text: String) = assertTrue(line().performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }))

    private class Stage(val activity: ComponentActivity, val text: TypedText) {
        var asks by mutableStateOf(true)
        val done = mutableListOf<String>()
    }

    private fun asking(words: String = "Birds", hasLine: Boolean = true, hasAnswer: Boolean = true, test: (Stage) -> Unit) = inWindow { activity ->
        val stage = onMain {
            val stage = Stage(activity, TypedText(words))
            val answers = if (hasAnswer) listOf(Question.Answer("Rename") { stage.done += "renamed ${stage.text.words}" }) else emptyList()
            val question = Question(if (hasAnswer) "Rename Favorite" else "It was not saved.", null, answers, if (hasAnswer) "Cancel" else "OK", if (hasLine) Question.Field("Name", stage.text) else null) { stage.done += "cancelled" }
            activity.setContentView(ComposeView(activity).apply { setContent { PlainTheme { Box(Modifier.fillMaxSize()) { if (stage.asks) AskQuestion(question) { stage.done += "gone"; stage.asks = false } } } } })
            stage
        }
        test(stage)
    }

    private fun Stage.hears(vararg what: String) {
        eventually("what is heard", what.toList()) { done.toList() }
        eventually("the window has the focus again", true) { activity.hasWindowFocus() }
        assertEquals("once", what.toList(), onMain { done.toList() })
    }

    @Test fun theAnswerTakesWhatIsTyped() = asking { stage ->
        types("Coast")
        press("Rename")
        stage.hears("gone", "renamed Coast")
        assertEquals("it is kept as the line goes", "Coast", onMain { stage.text.words })
    }

    @Test fun aNameIsWholeHoweverLong() = "a".repeat(6000).let { long ->
        asking(long) { stage ->
            press("Rename")
            stage.hears("gone", "renamed $long")
        }
    }

    @Test fun doneIsTheAnswer() = asking { stage ->
        types("Coast")
        assertTrue(line().performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id))
        stage.hears("gone", "renamed Coast")
    }

    @Test fun cancelAndBackAreTheWayOut() {
        for (isBack in listOf(false, true)) asking { stage ->
            types("Coast")
            if (!isBack) press("Cancel")
            // The first may be the keyboard's.
            else repeat(2) { if (onMain { stage.done.isEmpty() }) { assertTrue(reader.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)); frames(40) } }
            stage.hears("gone", "cancelled")
        }
    }

    @Test fun withoutAnAnswerItsOneButtonIsTheWayOut() = asking(hasLine = false, hasAnswer = false) { stage ->
        press("OK")
        stage.hears("gone", "cancelled")
    }

    /** Whoever asked takes it away: nobody has answered. */
    @Test fun takenAwayItSaysNothing() = asking { stage ->
        types("Coast")
        onMain { stage.asks = false }
        stage.hears()
        assertEquals("what was typed is kept", "Coast", onMain { stage.text.words })
    }

    /** From the top down: what is asked, the line with its name, the way out, the answer. */
    @Test fun talkBackFindsItInItsOrder() = asking { _ ->
        val line = line()
        assertEquals("its name", "Name", "${line.hintText}")
        val title = find("title") { "${it.text}" == "Rename Favorite" }
        assertTrue("a heading", title.isHeading)
        assertEquals(listOf("Rename Favorite", "Birds", "Cancel", "Rename"), nodes().filter { !it.text.isNullOrEmpty() }.map { "${it.text}" })
    }

    /** The keyboard comes with the line, also on the phone's side, where the window stays and the question with what was typed: both answers are over it. */
    @Test fun aTurnKeepsWhatIsTypedAndTheAnswersInReach() {
        try {
            asking { stage ->
                assertTrue(line().isFocused)
                types("Coast")
                for (isTurned in listOf(false, true)) {
                    PhoneSettings.setRotation(isTurned)
                    eventually("turned: $isTurned", isTurned) { stage.activity.window.decorView.run { width > height } }
                    reader.serviceInfo = reader.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
                    var seen = ""
                    val end = SystemClock.uptimeMillis() + 10_000
                    while (true) {
                        frames(10)
                        val keyboard = reader.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let { Rect().also(it::getBoundsInScreen) }
                        val answers = nodes().filter { it.isClickable && "${it.text}" in listOf("Cancel", "Rename") }.map { Rect().also(it::getBoundsInScreen) }
                        seen = "the keyboard $keyboard, the answers $answers"
                        if (keyboard != null && answers.size == 2 && answers.all { it.height() >= 48 * stage.activity.resources.displayMetrics.density - 1 && it.bottom <= keyboard.top }) break
                        assertTrue("turned $isTurned: $seen", SystemClock.uptimeMillis() < end)
                    }
                    assertEquals("Coast", "${line().text}")
                }
                press("Rename")
                stage.hears("gone", "renamed Coast")
            }
        } finally {
            PhoneSettings.setRotation(isTurned = false)
            inWindow { activity -> eventually("upright for the next case", true) { activity.window.decorView.run { height > width } } }
        }
    }
}
