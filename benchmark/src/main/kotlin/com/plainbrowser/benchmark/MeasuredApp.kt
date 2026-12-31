package com.plainbrowser.benchmark

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.testing.phone.Hands
import com.plainbrowser.testing.support.TestAddress
import java.util.regex.Pattern

/**
 * How every measurement starts Plain, always isolated: the phone may be somebody's (`gradle/isolation.tsv`). [entry] is the window: the
 * reference window for the proofs of the readers and for its own launch, else the browser's.
 */
internal class MeasuredApp(private vararg val arguments: String, private val extras: Map<String, String> = emptyMap(), private val entry: String = TestAddress.ENTRY) : Hands(ID) {
    init {
        check(TestIsolation.mode(all) != TestIsolation.Mode.Off) { "refusing to measure Plain without an isolation argument" }
    }

    /** What Plain is told. */
    val all get() = listOf(TestIsolation.IN_MEMORY, *arguments)

    /** Starts Plain and waits for its first drawing, then for its word that it is isolated. */
    fun start(scope: MacrobenchmarkScope) {
        val address = TestAddress.of(ID, all, extras, entry = entry)
        scope.startActivityAndWait(Intent.parseUri(address, Intent.URI_INTENT_SCHEME))
        if (waitForValue(MARKER) { true } == null) {
            scope.killProcess()
            error("Plain did not report test isolation; ended it so that it cannot touch a person's data")
        }
    }

    fun waitForStoreReady() = checkNotNull(waitForValue(MARKER) { "store:ready" in it }) { "the store was not ready: ${value(MARKER)}" }

    /** Plain makes them in a window that nobody touches; until then a look at the screen would only be in its way. */
    fun waitForSearchDrawings() = checkNotNull(waitForValue("searchDrawings") { it == "made" }) { "the search's drawings were not made" }

    /** What the target page says of its first paint, another word than [after]. Nobody looks at the page while it opens: a look costs it work. */
    fun paint(after: String): String {
        waitForRest()
        val said = Pattern.compile("(?!" + Pattern.quote(after) + "$)Paint [0-9.]+ [a-z]+ [0-9]+")
        return checkNotNull(device.wait(Until.findObject(By.pkg(ID).text(said)), WAIT_MS)) { "the target page reported no paint" }.text
    }

    fun waitForValue(id: String, fits: (String) -> Boolean): String? {
        val end = System.nanoTime() + WAIT_MS * 1_000_000
        while (System.nanoTime() < end) {
            value(id)?.takeIf(fits)?.let { return it }
            device.waitForIdle(POLL_MS)
        }
        return null
    }

    /** What the app says under an identifier. Its provider answers without a look at the screen, which would cost the measured app work. */
    fun value(id: String): String? {
        val automation = instrumentation.uiAutomation
        automation.adoptShellPermissionIdentity(Manifest.permission.DUMP)
        try {
            return instrumentation.context.contentResolver.query(Uri.parse("content://$ID.probes/$id"), null, null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        } finally {
            automation.dropShellPermissionIdentity()
        }
    }

    companion object {
        val ID: String = BuildConfig.TESTED_APP
        private const val MARKER = "plainTestIsolation"
        private const val WAIT_MS = 10_000L
        private const val POLL_MS = 50L
        private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
        val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    }
}
