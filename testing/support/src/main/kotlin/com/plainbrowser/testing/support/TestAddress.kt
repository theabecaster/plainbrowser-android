package com.plainbrowser.testing.support

import com.plainbrowser.core.browsercore.LaunchArguments

/** How every test starts Plain (docs/plan/01, 2.11). */
object TestAddress {
    /** The browser's window. */
    const val ENTRY = "com.plainbrowser.app.TestEntry"
    /** The smallest window with a field. */
    const val REFERENCE = "com.plainbrowser.app.PerfReferenceActivity"
    /** Asks for a permission and opens a dialog, until the browser does. */
    const val PERMISSION = "com.plainbrowser.app.PermissionActivity"
    const val EXTRA = "plain.args"

    /**
     * The start as an address, for `am start <address>`. Macrobenchmark makes the same kind from its intent; it keeps single values, never
     * arrays. Everything but letters and digits is escaped, so the address has no space, and inside single quotes no shell changes it.
     */
    fun of(applicationId: String, arguments: List<String>, extras: Map<String, String> = emptyMap(), anew: Boolean = false, entry: String = ENTRY): String =
        of(applicationId, LaunchArguments.write(arguments), extras, anew, entry)

    /**
     * The same with any [text] in place of the arguments. [extras] are for the reference window alone (`MadeUpWork`). [anew] clears what an
     * earlier run left in Plain's task: a window of another app there, such as a question about a permission, outlives the end of Plain,
     * and Android would show it again instead of starting Plain.
     */
    fun of(applicationId: String, text: String, extras: Map<String, String> = emptyMap(), anew: Boolean = false, entry: String = ENTRY): String =
        "intent:#Intent;" + (if (anew) "launchFlags=$ANEW;" else "") + "component=$applicationId/$entry;" + (mapOf(EXTRA to text) + extras).entries.joinToString("") { "S.${it.key}=${escaped(it.value)};" } + "end"

    /** FLAG_ACTIVITY_NEW_TASK and FLAG_ACTIVITY_CLEAR_TASK. */
    private const val ANEW = "0x10008000"

    /** The [address] of a start that opens a window of its own beside those that are there. */
    fun beside(address: String) = address.replace("#Intent;", "#Intent;launchFlags=$BESIDE;")

    /** FLAG_ACTIVITY_NEW_TASK, FLAG_ACTIVITY_NEW_DOCUMENT and FLAG_ACTIVITY_MULTIPLE_TASK. */
    private const val BESIDE = "0x18080000"

    private fun escaped(text: String) = text.toByteArray().joinToString("") { byte ->
        val c = byte.toInt().toChar()
        if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9') "$c" else "%%%02X".format(byte)
    }
}
