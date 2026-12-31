package com.plainbrowser.app

import android.view.View
import android.view.ViewGroup.LayoutParams
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What AutoFill is asked, told by a service that counts. `scripts/autofill-emulator.sh` chooses that service, which a person's phone is spared. */
@RunWith(AndroidJUnit4::class)
class AutoFillOnAnEmulatorTest {
    private fun asked() = shell("logcat -d -v raw -s PlainAutoFill:I").lines().filter { it.startsWith("asked: ") }.map { it.removePrefix("asked: ") }

    private fun focus(field: EditText) {
        onMain { assertTrue(field.requestFocus()) }
        eventually("the field has the keys") { true.takeIf { field.isFocused && field.hasWindowFocus() } }
    }

    /** The same field with the mark alone. AutoFill is asked about a window once, so it comes last, and its request shows that one before it would have been seen. */
    private fun control(window: BrowserActivity, name: String) {
        focus(onMain {
            EditText(window).also {
                it.contentDescription = name
                it.inputType = window.field.inputType
                it.imeOptions = window.field.imeOptions
                it.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                window.addContentView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
        })
        assertNotNull("$name asks: ${asked()}", waitFor { true.takeIf { name in asked() } })
    }

    @Test fun anAddressAsksNothing() {
        val before = asked().size
        val ordinary = launch()
        focus(ordinary.field)
        control(ordinary, "control in an ordinary window")
        val private = launch()
        private.goPrivate()
        focus(private.field)
        control(private, "control in a private window")
        assertEquals(listOf("control in an ordinary window", "control in a private window"), asked().drop(before))
        ordinary.end()
        private.end()
    }
}
