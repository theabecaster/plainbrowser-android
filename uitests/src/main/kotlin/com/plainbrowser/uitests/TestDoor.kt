package com.plainbrowser.uitests

import android.Manifest
import android.net.Uri
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.uitests.IsolatedApp.Companion.ID

/** Asks the app for what no test can do or see from outside yet (app/src/devFullDebug, TestDoor.kt). An isolated run alone answers. */
object TestDoor {
    val address: Uri get() = Uri.parse("content://$ID.door")

    /** @property made how many Activities of windows this process has made. @property tasks also those whose window Android has yet to make */
    class Windows(val made: Int, val tasks: List<Int>, val live: List<String>)

    /** @property tabs the ordinary ones' addresses in order, the chosen one with a star behind it @property privateTabs how many: no address of theirs leaves the app */
    class Window(val id: String, val task: Int, val isPrivate: Boolean, val tabs: String, val privateTabs: Int)

    private fun ask(method: String, arg: String? = null, extras: Bundle? = null): Bundle {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        // Asking starts an app that has ended, as an ordinary one.
        check(IsolatedApp.isRunning) { "Plain does not run" }
        automation.adoptShellPermissionIdentity(Manifest.permission.DUMP)
        try {
            return checkNotNull(instrumentation.context.contentResolver.call(address, method, arg, extras))
        } finally {
            automation.dropShellPermissionIdentity()
        }
    }

    fun windows() = ask("windows").run { Windows(getInt("made"), getIntegerArrayList("tasks")!!, getStringArrayList("live")!!) }
    fun window(id: String = windows().live.single()) = ask("window", id).run { Window(id, getInt("task"), getBoolean("isPrivate"), getString("tabs")!!, getInt("privateTabs")) }

    /** What Android took from the window when it was left. Null while it can be seen. */
    fun taken(window: String): ByteArray? = ask("taken", window).getByteArray("bytes")

    fun openPrivateTab(window: String, address: String? = null) { val _ = ask("openPrivateTab", window, Bundle().apply { putString("address", address) }) }
    fun closePrivateTabs(window: String) { val _ = ask("closePrivateTabs", window) }
    fun chooseTab(window: String, at: Int) { val _ = ask("chooseTab", window, Bundle().apply { putInt("at", at) }) }

    /** Its task goes from Recents too. By itself Android leaves the process then, as it does not after a swipe in Recents. */
    fun close(window: String) { val _ = ask("close", window) }
    fun recreate(window: String) { val _ = ask("recreate", window) }

    /** As a tap on the task's card in Recents does. */
    fun bringForward(task: Int) { val _ = ask("bringForward", "$task") }

    /** [from] is gone from the store then, as when a person merges two windows. */
    fun moveTabs(from: String, to: String) { val _ = ask("moveTabs", from, Bundle().apply { putString("to", to) }) }

    /** What Plain says to a second pool in its process. Null: it made one. */
    fun secondPool(): String? = ask("secondPool").getString("refusal")
}
