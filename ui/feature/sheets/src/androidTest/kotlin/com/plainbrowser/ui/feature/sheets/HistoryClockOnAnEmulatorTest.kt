package com.plainbrowser.ui.feature.sheets

import android.app.ActivityManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.storage.HistoryVisit
import java.io.FileInputStream
import java.time.ZoneId
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The open screen as the phone's clock moves. It sets the zone of the whole phone, so it runs on an emulator alone. */
@RunWith(AndroidJUnit4::class)
class HistoryClockOnAnEmulatorTest : ScreenOnThePhone("history", rows = "historyRow") {
    @Volatile private var now = Instant.parse("2026-12-10T20:00:00Z")

    private val store = object : HistoryStore {
        @Volatile var reads = 0
        override suspend fun visits(text: String, limit: Int): List<HistoryVisit> {
            reads++
            return listOf(HistoryVisit("https://example.org/", "Example", Instant.parse("2026-12-10T19:46:00Z"), id = 1))
        }
        override suspend fun delete(url: String) = Unit
        override suspend fun clear(start: Instant?) = Unit
        override fun changes() = emptyFlow<Unit>()
    }

    private fun shell(command: String) = instrumentation.uiAutomation.executeShellCommand(command).use { FileInputStream(it.fileDescriptor).readBytes().decodeToString().trim() }

    private fun set(zone: String) {
        val _ = shell("cmd alarm set-timezone $zone")
        until("the app has $zone") { ZoneId.systemDefault() == ZoneId.of(zone) }
    }

    private fun inSheet(test: (ComponentActivity) -> Unit) {
        assumeTrue("no emulator", Build.HARDWARE == "ranchu")
        val before = shell("getprop persist.sys.timezone")
        set("America/New_York")
        try {
            inSheet(isDark = false, isPrivate = false, "en-US", 1f, { place, menu -> historySheet(place, "history", menu, HistoryModel(store, scope, { now }), actions, of = null) }, test)
        } finally { set(before.ifEmpty { "GMT" }) }
    }

    private fun hasTime(time: String) = until(time) { said().any { it.replace('\u202F', ' ') == time } }

    @Test fun daysAndTimesFollowTheZoneOfThePhone() = inSheet { _ ->
        hasTime("2:46 PM")
        val _ = shell("cmd alarm set-timezone Asia/Tokyo")
        hasTime("4:46 AM")
        has("Today")
    }

    /** A window that nobody sees reads nothing for the clock, and is right as it comes back. */
    @Test fun aHiddenScreenWaitsAndCatchesUp() = inSheet { activity ->
        hasTime("2:46 PM")
        assertTrue(onMain { activity.moveTaskToBack(true) })
        until("it has stopped") { onMain { !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
        val reads = store.reads
        set("Asia/Tokyo")
        // Nothing tells of a read that does not come.
        Thread.sleep(1_500)
        assertEquals("nothing is read", reads, store.reads)
        activity.getSystemService(ActivityManager::class.java).appTasks.first { it.taskInfo?.taskId == activity.taskId }.moveToFront()
        hasTime("4:46 AM")
    }

    /** By the system's own word at the full minute: nothing else happens to the screen. */
    @Test fun todayBecomesYesterdayAtMidnight() = inSheet { _ ->
        has("Today")
        now += 1.days
        val end = System.nanoTime() + 75.seconds.inWholeNanoseconds
        while (words("Yesterday").isEmpty()) {
            check(System.nanoTime() < end) { "still ${said()}" }
            // Another process is asked, and it tells nobody when it has changed.
            Thread.sleep(500)
        }
    }
}
