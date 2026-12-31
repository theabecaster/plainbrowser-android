package com.plainbrowser.ui.designsystem.compose

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.ui.designsystem.Haptics
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the first haptic of a process costs, beside later ones: each test runs in a process of its own. It says how long the call holds the main thread, and
 * how long after it Android's motor service has the vibration, read from that service's list to a millisecond.
 */
@RunWith(AndroidJUnit4::class)
class FirstHapticTest {
    @Test fun whenTheMotorWasAskedBefore() = first(isPrepared = true)
    @Test fun whenNothingWasAskedBefore() = first(isPrepared = false)

    private fun first(isPrepared: Boolean) = inWindow {
        Haptics.install(instrumentation.targetContext) { true }
        if (isPrepared) {
            onMain(Haptics::prepare)
            // The motor's thread tells nobody that it is done.
            SystemClock.sleep(500)
        }
        for (n in 1..4) {
            val before = list()
            var at = LocalTime.MIN
            var held = 0L
            onMain {
                at = LocalTime.now()
                val began = System.nanoTime()
                Haptics.play(HapticKind.Tap)
                held = System.nanoTime() - began
            }
            // Until the vibration is over and in the list, and past the gate.
            SystemClock.sleep(400)
            val new = (list() - before).singleOrNull()
            val after = new?.let { ChronoUnit.MICROS.between(at.truncatedTo(ChronoUnit.MILLIS), LocalTime.parse(it.split(Regex(" +"))[1])) / 1000 }
            note("prepared=$isPrepared call=$n main_us=${held / 1000} service_ms=${after ?: "dropped"}")
            assertTrue("later ones are always felt", n == 1 || new != null)
        }
    }

    private fun list() = shell("dumpsys vibrator_manager").lines().map(String::trim).filter { "| ${instrumentation.targetContext.packageName} (" in it && "usage: " in it }.toSet()
}
