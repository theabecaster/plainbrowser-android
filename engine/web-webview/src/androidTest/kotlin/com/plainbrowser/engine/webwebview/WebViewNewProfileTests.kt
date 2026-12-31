package com.plainbrowser.engine.webwebview

import android.os.StrictMode
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The engine reads a file of each new profile on a thread of its own. Whatever in the wipe asks for that file first waits for it on the main thread, and a debug build ends. */
class WebViewNewProfileTests {
    @Test fun aWipeRightAfterTheProfileIsMade() = onStage {
        val seen = CopyOnWriteArrayList<String>()
        val before = StrictMode.getThreadPolicy()
        val goesOn = AtomicBoolean(true)
        // With every core taken the engine's thread comes late.
        val load = List(2 * Runtime.getRuntime().availableProcessors()) { thread { while (goesOn.get()) Unit } }
        try {
            repeat(8) { round ->
                val profile = factory.profiles.make("new.$round")
                StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyListener(Runnable::run) { seen += it.stackTraceToString() }.build())
                try { assertTrue("round $round is wiped", profile.wipe()) } finally { StrictMode.setThreadPolicy(before) }
            }
            still()
        } finally {
            goesOn.set(false)
            load.forEach(Thread::join)
        }
        assertEquals("what the guard saw in ${seen.size} calls", emptyList<String>(), seen.filter { "WebViewProfiles" in it }.take(1))
    }
}
