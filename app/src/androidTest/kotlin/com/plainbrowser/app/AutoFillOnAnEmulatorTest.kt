package com.plainbrowser.app

import android.view.View
import android.view.ViewGroup.LayoutParams
import android.view.inspector.WindowInspector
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

    /** The name and the password of a site are asked for that site, and never in a private tab. */
    @Test fun aSignInAsksForItsServer() {
        assumePagesOpen()
        val before = asked().size
        HapticsOnThePhoneTest.Site("<title>inside</title>", key = "Basic none").use { site ->
            fun signIn(window: BrowserActivity, isPrivate: Boolean, whileItAsks: () -> Unit) {
                val _ = onMain { windows.store.open(url = "http://127.0.0.1:${site.port}/", window = window.id, isPrivate = isPrivate) }
                val cancel = eventually("Plain asks") { WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { it.findViewById<View>(android.R.id.button2)?.takeIf(View::isShown) } }
                eventually("the name has the keys") { true.takeIf { (cancel.rootView.findFocus() as? EditText)?.hasWindowFocus() == true } }
                whileItAsks()
                onMain { assertTrue(cancel.performClick()) }
                eventually("the question has gone") { true.takeIf { !cancel.isAttachedToWindow } }
            }
            val ordinary = launch()
            signIn(ordinary, isPrivate = false) { assertNotNull("AutoFill is asked: ${asked()}", waitFor { true.takeIf { asked().size > before } }) }
            val private = launch()
            private.goPrivate()
            signIn(private, isPrivate = true) {}
            control(private, "control behind a private sign-in")
            assertEquals(listOf("username for 127.0.0.1", "control behind a private sign-in"), asked().drop(before))
            ordinary.end()
            private.end()
        }
    }
}
