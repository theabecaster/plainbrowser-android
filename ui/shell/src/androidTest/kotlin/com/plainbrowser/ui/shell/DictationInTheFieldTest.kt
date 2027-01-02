package com.plainbrowser.ui.shell

import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FieldText
import com.plainbrowser.core.browsercore.InlineCompletion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The microphone among the field's options (docs/state-rules.md): where it stands, what a screen reader is told of it, and whose words end the listening. */
@RunWith(AndroidJUnit4::class)
class DictationInTheFieldTest {
    private val asked = mutableListOf<String>()
    private val doing = object : AddressFieldActions {
        override fun typed(text: String) { asked += "typed $text" }
        override fun entered(text: String) = Unit
        override fun completed(completion: InlineCompletion) = Unit
        override fun copied(address: String) = Unit
        override fun closed() = Unit
        override fun dictate() { asked += "dictate" }
        override fun changedByHand() { asked += "by hand" }
    }

    private fun inField(text: String = "", address: String? = null, microphone: Microphone = Microphone.Resting, isComing: Boolean = false, language: String = "en", test: (AddressField) -> Unit) = inWindow { activity ->
        val field = onMain {
            AddressField(activity.looking(language = language), (44 * activity.resources.displayMetrics.density).toInt(), doing).also {
                it.layoutDirection = it.resources.configuration.layoutDirection
                activity.setContentView(FrameLayout(activity).apply { addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)) })
                it.show(microphone, isComing, animates = false)
                it.open(FieldText(text, 0, text.length), address, 0.5)
            }
        }
        frames(2)
        test(field)
    }

    /** The one option that is there, by its name in the screen reader. */
    private val AddressField.shown get() = listOf(R.id.fieldCopy, R.id.fieldClear, R.id.fieldMic).mapNotNull { findViewById<View>(it) }
        .filter { it.visibility == View.VISIBLE }.joinToString { "${it.contentDescription} ${it.alpha}" }

    private fun AddressField.becomes(what: String) = eventually(what, "$what 1.0") { shown }

    @Test
    fun itStandsInAnEmptyFieldAlone() {
        inField { assertEquals("Dictate 1.0", onMain { it.shown }) }
        inField(microphone = Microphone.None) { assertEquals("a phone without a recogniser", "", onMain { it.shown }) }
        inField("heron") { assertEquals("Clear text 1.0", onMain { it.shown }) }
        inField("https://example.com/", "https://example.com/") { field ->
            assertEquals("Copy Link 1.0", onMain { field.shown })
            onMain { field.text.setText("") }
            field.becomes("Dictate")
        }
    }

    @Test
    fun itKeepsItsPlaceWhileItListensAndClearTakesItAfterwards() = inField { field ->
        onMain {
            field.findViewById<View>(R.id.fieldMic).performClick()
            assertEquals(listOf("dictate"), asked)
            field.show(Microphone.Listening, isLanguageComing = false)
            field.heard("plain")
            field.heard("plain browser")
        }
        field.becomes("Stop Dictation")
        onMain {
            assertEquals("plain browser", "${field.text.text}")
            assertEquals("its words are found as typed ones are, and are nobody's hand", listOf("dictate", "typed plain", "typed plain browser"), asked)
            field.show(Microphone.Resting, isLanguageComing = false)
        }
        field.becomes("Clear text")
        assertEquals("the words stay", "plain browser", onMain { "${field.text.text}" })
    }

    /** Each letter would pay for it. */
    @Test
    fun oneThatNobodySeesIsNotMade() = inField("heron", microphone = Microphone.None) { field ->
        onMain {
            field.show(Microphone.Resting, isLanguageComing = true)
            field.text.append("s")
            assertNull(field.findViewById<View>(R.id.fieldMic))
            field.text.setText("")
        }
        field.becomes("Dictate")
        assertEquals("Downloading", onMain { field.findViewById<View>(R.id.fieldMic).stateDescription })
    }

    @Test
    fun aHandInTheWordsIsTold() = inField { field ->
        onMain {
            field.show(Microphone.Listening, isLanguageComing = false)
            field.heard("plain")
            asked.clear()
            field.text.append("s")
        }
        assertEquals("by hand", onMain { asked.first() })
    }

    /** Its name says what a tap does: "selected" beside "Stop Dictation" would say it twice. */
    @Test
    fun aScreenReaderHearsItsNameAndThatItsLanguageComes() {
        inField(isComing = true) { assertEquals("Downloading", onMain { it.findViewById<View>(R.id.fieldMic).stateDescription }) }
        inField(isComing = true, language = "es") { assertEquals("Descargando", onMain { it.findViewById<View>(R.id.fieldMic).stateDescription }) }
        inField(microphone = Microphone.Listening) { field ->
            val mic = onMain { field.findViewById<View>(R.id.fieldMic) }
            assertNull(onMain { mic.stateDescription })
            val node = onMain { mic.createAccessibilityNodeInfo() }
            assertTrue("$node", !node.isSelected && !node.isChecked && node.isClickable)
        }
    }
}
