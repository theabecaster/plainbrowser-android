package com.plainbrowser.app

import android.content.ClipData
import android.content.ClipDescription
import android.content.res.Configuration
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import androidx.activity.BackEventCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.designsystem.ProgressBarView
import com.plainbrowser.ui.designsystem.isPrivateLook
import com.plainbrowser.ui.shell.R as Shell
import java.lang.ref.WeakReference
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What the window tells its bar, and what Back in it means, over real pages. */
@RunWith(AndroidJUnit4::class)
class BarOnThePhoneTest : PagesTest() {
    /** The first window of a process opens with its field, which hides the bar and takes the first Back. */
    @Before fun atTheBar() = first.clearForPage()

    private val spoken get() = onMain { first.findViewById<View>(Shell.id.browserAddress).stateDescription?.toString().orEmpty() }

    private fun goOn(id: TabID, name: String) {
        onMain { tab(id).load(page(name)) }
        eventually("$name speaks") { said(id)?.takeIf { it.name == name } }
    }

    private fun begins() = onMain { first.onBackPressedDispatcher.dispatchOnBackStarted(BackEventCompat(0f, 500f, 0.1f, BackEventCompat.EDGE_LEFT)) }
    private fun lifts() = onMain { first.onBackPressedDispatcher.onBackPressed() }

    /** The person saw one page under the finger. Another one came meanwhile, and its Back is not what they asked for. */
    @Test fun aBackByGestureDoesNothingToThePageThatCameMeanwhile() {
        val id = first.open("heron")
        goOn(id, "ibis")
        begins()
        goOn(id, "egret")
        lifts()
        ticks("the page stays", id)
        assertEquals("egret", onMain { said(id)!!.name })
        // The control, and the next gesture has nothing of the last one.
        begins()
        lifts()
        eventually("one page back") { said(id)?.takeIf { it.name == "ibis" } }
        lifts()
        eventually("a key asks at its own moment") { said(id)?.takeIf { it.name == "heron" } }
    }

    /** The page adds an entry to its history under the finger, at the same address and with no load. What it says as its sound is whether it stands at that entry. */
    @Test fun aBackByGestureDoesNothingToAnEntryThatThePageMadeMeanwhile() {
        val id = first.open("heron")
        onMain { tab(id).load(page("ibis", "const played = () => history.state ?? 0; setTimeout(() => history.pushState(1, ''), 3000);")) }
        eventually("ibis speaks") { said(id)?.takeIf { it.name == "ibis" } }
        begins()
        assertEquals("the control: it began before", 0, onMain { said(id)!!.played })
        eventually("the page has made its entry") { true.takeIf { said(id)!!.played == 1 } }
        lifts()
        ticks("the page stays", id)
        assertEquals("ibis 1", onMain { said(id)!!.run { "$name $played" } })
        begins()
        lifts()
        eventually("the control: the next one goes back") { true.takeIf { said(id)?.run { name == "heron" || played == 0 } == true } }
    }

    @Test fun aBackByGestureDoesNotCloseTheSheetThatCameMeanwhile() {
        val id = first.open("heron")
        goOn(id, "ibis")
        begins()
        first.openSheet()
        lifts()
        ticks("the page stays", id)
        assertEquals("ibis", onMain { said(id)!!.name })
        assertTrue("and the sheet", onMain { first.sheet()!!.isOpen })
        begins()
        lifts()
        eventually("the next one closes it") { true.takeIf { !first.sheet()!!.isOpen } }
        assertEquals("ibis", onMain { said(id)!!.name })
    }

    /** The finger rests all the while, so nothing asks on its way: the gesture is over with the first moment that something else was there. */
    @Test fun aBackByGestureIsOverOnceASheetHasBeenThere() {
        val id = first.open("heron")
        goOn(id, "ibis")
        begins()
        first.openSheet()
        onMain { first.screen.clear { } }
        eventually("the sheet has gone") { true.takeIf { first.sheet()!!.visibility == View.GONE } }
        lifts()
        ticks("the page stays", id)
        assertEquals("ibis", onMain { said(id)!!.name })
        begins()
        lifts()
        eventually("the control: the next one goes back") { said(id)?.takeIf { it.name == "heron" } }
    }

    /** The finger still moves, but no longer with this sheet: it goes back to its place at once and stays there. */
    @Test fun aSheetThatBackNoLongerHoldsGoesToItsPlaceUnderTheMovingFinger() {
        val id = first.open("heron")
        first.openSheet()
        fun place() = first.sheet()!!.getChildAt(1).translationY
        fun moves(to: Float) = onMain { first.onBackPressedDispatcher.dispatchOnBackProgressed(BackEventCompat(0f, 500f, to, BackEventCompat.EDGE_LEFT)) }
        var rest = -1f
        var looks = 0
        // Twice at one place is no rest: before its first frame the sheet waits under the screen.
        eventually("the sheet rests") { place().let { now -> looks = if (now == rest && now > 0) looks + 1 else 0; rest = now; true.takeIf { looks == 20 } } }
        begins()
        moves(1f)
        val held = onMain(::place)
        assertTrue("the control: it goes with the finger, $held after $rest", held > rest + 1)
        goOn(id, "ibis")
        // A second of a finger that is told of with each frame.
        repeat(60) {
            val drawn = CountDownLatch(1)
            onMain { Choreographer.getInstance().postFrameCallback { drawn.countDown() } }
            assertTrue(drawn.await(5, TimeUnit.SECONDS))
            moves(1f - it % 2 / 10f)
        }
        assertEquals("under the moving finger", rest, onMain(::place), 1f)
        lifts()
        assertTrue("the lift closes nothing", onMain { first.sheet()!!.isOpen })
    }

    /** Every word that the bar has said while somebody sees the window turn to private and back, not the last one alone. */
    @Test fun neitherModeEverSaysTheOthersAddress() {
        first.open("heron")
        val heron = onMain { windows.store.selectedTabID(first.id)!! }
        val words = ArrayList<Pair<Boolean, String>>()
        val listens = object : View.AccessibilityDelegate() {
            override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent): Boolean {
                // None for a moment: Android also tells of the old screen's going, before the next one is in.
                val screen: View? = host.getChildAt(0)
                screen?.findViewById<View>(Shell.id.browserAddress)?.stateDescription?.let { words += screen.context.isPrivateLook to "$it" }
                return super.onRequestSendAccessibilityEvent(host, child, event)
            }
        }
        automation.windows
        onMain { (first.screen.parent as View).accessibilityDelegate = listens }
        onMain { windows.store.open(url = "https://private.example/", window = first.id, isPrivate = true) }
        eventually("the private tab") { true.takeIf { words.any { (isPrivate, said) -> isPrivate && "private.example" in said } } }
        onMain {
            words += false to "back"
            windows.store.select(heron)
        }
        eventually("the regular one again") { true.takeIf { !first.showsPrivate && words.dropWhile { it.second != "back" }.any { (isPrivate, said) -> !isPrivate && said != "back" } } }
        onMain {
            assertEquals("a regular screen", emptyList<String>(), words.filter { !it.first && "private.example" in it.second }.map { it.second })
            assertEquals("a private one", emptyList<String>(), words.filter { it.first && "data:" in it.second }.map { it.second.take(40) })
        }
    }

    /** Nobody sees the window: what its page says then, and what the store shows by then, wait until somebody does. */
    @Test fun aPrivateAddressNeverStandsInARegularScreen() {
        val id = first.open("heron")
        // In a window that nobody sees a quiet page rests. One that plays goes on.
        first.tapPage()
        plays("its sound", id)
        val told = spoken
        first.leave()
        onMain { windows.store.open(url = "https://private.example/", window = first.id, isPrivate = true) }
        // Its title changes with every tick, and the window heard of each while it was seen.
        ticks("the page goes on", id)
        assertEquals("the regular screen as it was", told, spoken)
    }

    /** The engine's page of results, as the store has it: a private tab has no page yet, so nothing is asked of the network. */
    @Test fun aSearchComesBackAsItsWords() {
        val results = checkNotNull(FixedChoices.defaultSearchEngine.resultsURL("heron & ibis"))
        onMain { windows.store.open(url = results, window = first.id, isPrivate = true) }
        eventually("the pill has the page") { true.takeIf { results in "${first.findViewById<View>(Shell.id.browserAddress).stateDescription}" } }
        assertEquals("the words, to go on with", "heron & ibis", onMain { "${first.field.text}" })
    }

    /** Android shows on the screen what was copied, and so do keyboards. The copies of an isolated run never reach the clipboard. */
    @Test fun aCopyOutOfAPrivateWindowAsksToBeHidden() {
        fun copy(address: String, isPrivate: Boolean): ClipData {
            first.clearForPage()
            onMain { windows.store.open(url = address, window = first.id, isPrivate = isPrivate) }
            eventually("the pill has the page") { true.takeIf { address in "${first.findViewById<View>(Shell.id.browserAddress).stateDescription}" } }
            onMain { first.field }
            onMain { assertTrue(checkNotNull(first.findViewById<View>(Shell.id.fieldCopy)).performClick()) }
            return onMain { first.clips.copiedInIsolation!! }.also { assertEquals(address, "${it.getItemAt(0).text}") }
        }
        val site = HapticsOnThePhoneTest.Site(Base64.getDecoder().decode(page("heron").substringAfter("base64,")).decodeToString())
        site.use { assertNull("an ordinary copy is seen", copy("http://127.0.0.1:${it.port}/", isPrivate = false).description.extras) }
        assertTrue("a private one is not", copy("https://private.example/", isPrivate = true).description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
    }

    /** On the screen it looks like any reload, so a tap says that the stronger one was taken. */
    @Test fun reloadWithoutCacheIsFelt() {
        val heard = ArrayList<HapticKind>()
        // The address of the other pages here is their whole text, and before so long a name Reload gives way.
        val site = HapticsOnThePhoneTest.Site(Base64.getDecoder().decode(page("heron").substringAfter("base64,")).decodeToString())
        val id = onMain { windows.store.open(url = "http://127.0.0.1:${site.port}/", window = first.id) }
        eventually("heron speaks") { said(id)?.takeIf { it.name == "heron" } }
        val reload = eventually("Reload, and not Stop") { first.findViewById<View>(Shell.id.browserReload)?.takeIf { it.createAccessibilityNodeInfo().actionList.any { action -> action.id == Shell.id.pillReloadFromOrigin } } }
        val stop = onMain { Haptics.observe { heard += it } }
        try {
            val born = onMain { said(id)!!.born }
            onMain { assertTrue(reload.performAccessibilityAction(Shell.id.pillReloadFromOrigin, null)) }
            eventually("the page is new") { said(id)?.takeIf { it.name == "heron" && it.born != born } }
            assertEquals(listOf(HapticKind.Tap), onMain { heard.toList() })
            val fresh = onMain { said(id)!!.born }
            onMain { reload.performClick() }
            eventually("the page is new again") { said(id)?.takeIf { it.name == "heron" && it.born != fresh } }
            assertEquals("an ordinary reload says nothing", listOf(HapticKind.Tap), onMain { heard.toList() })
        } finally {
            onMain(stop)
            site.close()
        }
    }

    /** Larger text makes the screen anew. Whoever still told the old one would hold it, and the new one would stand still. */
    @Test fun theOldScreenIsLetGo() {
        val id = first.open("heron")
        first.leaveField()
        val old = onMain { WeakReference(first.screen) }
        onMain { first.onConfigurationChanged(Configuration(first.resources.configuration).apply { fontScale += 0.1f }) }
        assertFalse("the control: it is another one", onMain { first.screen === old.get() })
        goOn(id, "ibis")
        fun line(view: View): ProgressBarView? =
            view as? ProgressBarView ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { line(group.getChildAt(it)) } }
        // A page whose picture never comes. By itself the line creeps to a third, and only the end of the load fills it: what is between comes from the page.
        // The engine may leave such a page at a tenth for good, so the test says the number in its place, by the engine's own way into the tab.
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { silent ->
            HapticsOnThePhoneTest.Site("<!doctype html><title>waits</title><p>waits</p><img src=http://127.0.0.1:${silent.localPort}/never>").use { site ->
                onMain { tab(id).load("http://127.0.0.1:${site.port}/") }
                eventually("it loads") { true.takeIf { line(first.screen) != null && tab(id).state.value.isLoading } }
                onMain { tab(id).run { javaClass.declaredMethods.single { it.name.startsWith("progressed") }.apply { isAccessible = true }.invoke(this, 0.7) } }
                eventually("the new one hears how far the page is", { "the page ${tab(id).progress.value}, the line ${line(first.screen)?.progress}" }) { true.takeIf { (line(first.screen)?.progress ?: 0.0) in FixedChoices.progressCreep.ceiling + 0.05..0.99 } }
            }
        }
        assertNotNull("nobody holds the old one", waitFor {
            Runtime.getRuntime().gc()
            Runtime.getRuntime().runFinalization()
            true.takeIf { old.get() == null }
        })
    }
}
