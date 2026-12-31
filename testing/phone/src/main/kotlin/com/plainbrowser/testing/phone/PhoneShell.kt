package com.plainbrowser.testing.phone

import android.app.UiAutomation
import android.os.ParcelFileDescriptor.AutoCloseInputStream

/**
 * A command of Android's shell, for a test. One that is refused fails the test: Android says so on the error stream, which `executeShellCommand` drops, and the test
 * would go on as if it had been done. `sourceRules` finds that call anywhere else. A program that the phone does not have is not
 * noticed: Android 17 then says nothing on either stream, and on 15 the call never ends.
 */
object PhoneShell {
    /** What [command] says. A warning is no refusal: `am start` gives one when the window is there already. */
    fun ask(automation: UiAutomation, command: String): String = bytes(automation, command).decodeToString()

    fun bytes(automation: UiAutomation, command: String): ByteArray {
        val (said, errors) = run(automation, command)
        refusal(command, said, errors)?.let { throw AssertionError("refused: $command\n$it") }
        return said
    }

    /** For a command that may fail, or must: what it says on both streams. */
    fun askWhatMayFail(automation: UiAutomation, command: String): String = run(automation, command).let { (said, errors) -> said.decodeToString() + errors }

    private fun run(automation: UiAutomation, command: String): Pair<ByteArray, String> {
        val (out, input, errors) = automation.executeShellCommandRwe(command)
        input.close()
        val said = AutoCloseInputStream(out).use { it.readBytes() }
        return said to AutoCloseInputStream(errors).use { it.readBytes() }.decodeToString()
    }

    /** Why [command] was not done, or null. What `dumpsys`, `logcat` and `cat` give are the words of others, errors among them. */
    internal fun refusal(command: String, said: ByteArray, errors: String): String? {
        errors.lines().filter { it.isNotBlank() && !it.startsWith("Warning:") }.takeIf { it.isNotEmpty() }?.let { return it.joinToString("\n") }
        if (command.substringBefore(' ') in TELLS) return null
        return said.decodeToString().lines().firstOrNull { REFUSED.containsMatchIn(it) }
    }

    private val TELLS = setOf("cat", "dumpsys", "logcat", "run-as")
    private val REFUSED = Regex("""^\s*(Error:|Failure|Security ?[Ee]xception|Exception occurred|[\w.]+Exception\b)""")
}
