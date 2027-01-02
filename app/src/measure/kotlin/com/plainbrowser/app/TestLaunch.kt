package com.plainbrowser.app

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import com.plainbrowser.core.browsercore.LaunchArguments
import com.plainbrowser.core.browsercore.LaunchOptions
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.signposts.HardwareProbe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The browser's window by its alias in the manifest beside this file, and the one window of the tests. Any app may start the launcher with an extra, so the extra counts through these two alone. */
private const val ENTRY = "com.plainbrowser.app.TestEntry"
private const val REFERENCE = "com.plainbrowser.app.PerfReferenceActivity"
private const val EXTRA = "plain.args"

/** What a measured build takes, with the number of values behind each name (docs/plan/01, 2.11). `traffic` adds [trafficArguments]. */
internal val measuredArguments = mapOf(
    TestIsolation.IN_MEMORY to 0, TestIsolation.TEST_STORE to 0, TestIsolation.RESET to 0,
    "-PlainIntroSeen" to 1, "-PlainShowIntro" to 0, "-PlainAlternateIcons" to 1, "-PlainSoundtrack" to 1, "-PlainIntroHaptics" to 1, "-PlainSplash" to 0,
    "-PlainPerfReference" to 0, "-PlainPerfReferenceUnfocused" to 0, "-PlainPerfLeanField" to 0, FIELD_SHEET to 0,
    "-PlainMessagesDesign" to 1, "-PlainMessagesOpen" to 1,
    HARDWARE_PROBE to 0,
)
private const val HARDWARE_PROBE = "-PlainHardwareProbe"

/** The measured build's arguments and those of the traffic session. What each of the five starts comes with the step that needs it. */
internal val trafficArguments = measuredArguments + mapOf(
    "-PlainTestServer" to 1, "-PlainNetLog" to 1, "-PlainTestSites" to 0, "-PlainTestCast" to 0, "-PlainTestSummaries" to 0,
)

/** The start of a test: its arguments are read, checked and put to work before the app touches anything of its own. */
object TestLaunch {
    /** What this process was started with, as on the iPhone; empty for an ordinary one. A later start cannot change it (`TestIsolation.start`). */
    var options = LaunchOptions(emptyList())
        private set

    /** Only the shell may start these. The process may be a test's while a start of it comes from any app: each one is asked for itself. */
    private fun isTest(start: Intent) = start.component?.className.let { it == ENTRY || it == REFERENCE }

    /** A text that a test sent beside its arguments, or null. */
    fun extra(start: Intent, name: String): String? = if (isTest(start)) start.getStringExtra(name) else null

    /** Called first in the activity's `onCreate` and `onNewIntent`. Anything wrong with the arguments ends the app: a lost one is never a silent start. */
    fun begin(activity: Activity, restored: Boolean) {
        if (isTest(activity.intent)) {
            val text = checkNotNull(activity.intent.getStringExtra(EXTRA)) { "a start through $ENTRY needs $EXTRA, one string" }
            val arguments = checkNotNull(LaunchArguments.read(text)) { "$EXTRA is no JSON list of strings: $text" }
            val given = LaunchOptions(arguments, acceptedArguments)
            // It must be settled before anything else, so on the main thread. Asking for the folder makes it, and the debug guards end the app for that.
            val guards = StrictMode.allowThreadDiskWrites()
            val temporary = try { activity.cacheDir } finally { StrictMode.setThreadPolicy(guards) }
            TestIsolation.start(arguments, temporary, restored)
            options = given
            if (given.has(HARDWARE_PROBE)) HardwareProbe.turnOn()
            startBuildLogs(activity, given)
        }
        if (!TestIsolation.isActive) return
        IsolationMarker.begin(activity)
        SearchStandIn.begin(activity.window, activity.intent)
        // After onCreate: whoever asks for the window's root closes the window's choices.
        Handler(Looper.getMainLooper()).post { Probes.show(activity.window) }
    }

    /** The window has begun. In a test's run its marker says when [store] is open. */
    fun whenStoreIsReady(scope: CoroutineScope, store: suspend () -> Unit) {
        if (TestIsolation.isActive) scope.launch {
            store()
            IsolationMarker.storeIsReady()
        }
    }

    /** A test has no splash unless it asks for one: it would have to wait for its end. */
    val showsSplash get() = options.has("-PlainSplash")

    /** The search's drawings are made ([SearchAhead]): a first opening is measured after them. */
    fun drewAhead() { if (TestIsolation.isActive) Probes.set("searchDrawings", "made") }
}
