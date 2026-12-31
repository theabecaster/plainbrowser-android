package com.plainbrowser.platform.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.testing.phone.PhoneShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Android itself refuses: how it says so differs from command to command, and none may go by in silence. No command here changes a thing. */
@RunWith(AndroidJUnit4::class)
class PhoneShellOnThePhoneTests {
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val ours = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    @Test fun aRefusedCommandFailsTheTest() {
        for (command in listOf("pm default-state $ours/androidx.test.core.app.NoSuchThing", "am start -n $ours/.NoSuchThing", "cat /no/such/file")) {
            val refused = assertThrows(command, AssertionError::class.java) { PhoneShell.ask(automation, command) }
            assertTrue("${refused.message}", refused.message!!.startsWith("refused: $command"))
            assertTrue(command, PhoneShell.askWhatMayFail(automation, command).isNotBlank())
        }
    }

    @Test fun oneThatIsDoneAnswers() = assertEquals("done", PhoneShell.ask(automation, "echo done").trim())
}
