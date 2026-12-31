package com.plainbrowser.uitests

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.uitests.IsolatedApp.Companion.ID
import com.plainbrowser.uitests.IsolatedApp.Companion.device
import com.plainbrowser.uitests.IsolatedApp.Companion.shell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A link that starts Plain, over another app and over the home screen. No isolated start can come before it, so it opens the store that stays, and only
 * `scripts/link-router-phone.sh` runs it (`coldLinks`), on an app that it has installed.
 *
 * Android 15 and later refuse the window over the home screen when it is not asked for by the door itself and Android has not shown the door yet
 * (`TaskOpener.openNew`). That is a matter of milliseconds, so one green start proves little.
 */
@RunWith(AndroidJUnit4::class)
class ColdLinkTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Before fun onlyOnAnAppOfOurs() = assumeTrue("only scripts/link-router-phone.sh", InstrumentationRegistry.getArguments().getString("coldLinks") == "yes")

    @After fun end() { shell("am force-stop $ID") }

    private fun inFront() = shell("dumpsys activity activities").lines().firstOrNull { "topResumedActivity" in it }.orEmpty()

    /** Android's list has one that has ended for a moment longer, with an f. */
    private fun activities() = shell("dumpsys activity activities").lines().filter { "* Hist" in it && " $ID/" in it && " f}" !in it }

    private fun Context.send(links: Int) = instrumentation.runOnMainSync {
        repeat(links) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://heron$it.example/")).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(ID).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Null: one window came. Else what Android says. */
    private fun fault(links: Int, isAtHome: Boolean): String? {
        // Home is done before Plain ends: a Home that Android works off after the link takes the door away with it, as a person's would. With Plain ended first
        // the home screen is in front at once, and nothing tells that the key is still to come.
        if ("auncher" !in inFront()) device.pressHome()
        checkNotNull(IsolatedApp.waitFor { true.takeIf { "auncher" in inFront() } }) { "no home screen: ${inFront()}" }
        shell("am force-stop $ID")
        val sender = if (isAtHome) null else instrumentation.startActivitySync(Intent(instrumentation.context, Activity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val behind = if (isAtHome) "auncher" else "com.plainbrowser.uitests/"
        checkNotNull(IsolatedApp.waitFor { true.takeIf { behind in inFront() } }) { "$behind is not in front: ${inFront()}" }
        val began = shell("date +%s.%N").trim().dropLast(6)
        val from = SystemClock.elapsedRealtime()
        (sender ?: instrumentation.context).send(links)
        val came = IsolatedApp.waitFor { true.takeIf { "BrowserActivity" in inFront() && activities().size == 1 } } != null
        val time = SystemClock.elapsedRealtime() - from
        if (sender != null) instrumentation.runOnMainSync(sender::finish)
        val said = shell("logcat -d -v time -T $began -s ActivityTaskManager").lines().filter { ID in it }
        val start = said.firstOrNull { "START" in it && "BrowserActivity" in it }.orEmpty()
        IsolatedApp.note("$links over ${if (isAtHome) "home" else "an app"}: ${if (came) "$time ms" else "NO window"}, ${Regex("BAL_\\w+").find(start)?.value}")
        return if (came) null else "$links links: ${inFront().trim()}, ${activities()}\n${said.joinToString("\n") { it.take(400) }}"
    }

    private fun faults(isAtHome: Boolean) = (1..ROUNDS).flatMap { listOf(1, 5) }.mapNotNull { fault(it, isAtHome) }

    @Test fun overAnotherApp() = assertEquals(emptyList<String>(), faults(isAtHome = false))

    @Test fun overTheHomeScreen() = assertEquals(emptyList<String>(), faults(isAtHome = true))

    /** Links come all the while Plain starts, its door ends and its window opens. The script counts their tabs afterwards (`LinksAfterTheProcessTest`). */
    @Test fun aFlood() {
        shell("am force-stop $ID")
        val sender = instrumentation.startActivitySync(Intent(instrumentation.context, Activity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        for (round in 1..FLOODS) {
            shell("am force-stop $ID")
            repeat(FLOOD) { at ->
                instrumentation.runOnMainSync {
                    sender.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://heron$round-$at.example/")).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(ID).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                // How far the links are apart. Nothing is waited for.
                SystemClock.sleep(10)
            }
            // The doors go, and a door that was left comes forward once more.
            fun isOneWindow() = activities().singleOrNull()?.contains("BrowserActivity") == true
            val _ = IsolatedApp.waitFor { true.takeIf { isOneWindow() } }
            // The tabs are saved. Nothing says so outside a Plain that keeps its tabs for good.
            SystemClock.sleep(3_000)
            assertTrue("${activities()}", isOneWindow())
        }
        instrumentation.runOnMainSync(sender::finish)
    }

    private companion object { const val ROUNDS = 4; const val FLOODS = 5; const val FLOOD = 40 }
}
