package com.plainbrowser.ui.shell

import android.view.animation.AnimationUtils
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.DuoLayout
import com.plainbrowser.core.browsercore.WindowFacts
import com.plainbrowser.testing.phone.PhoneSettings
import java.lang.ref.WeakReference
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** [WindowReader] with Android's own word on the folds. Only the emulator's console moves a hinge, so a script does that and says its angle as `hinge`. */
@RunWith(AndroidJUnit4::class)
class WindowOnAFoldTest {
    private val hinge = InstrumentationRegistry.getArguments().getString("hinge")?.toInt()
    private var turned = false

    @After fun upright() { if (turned) PhoneSettings.putBack { setRotation(isTurned = false) } }

    /** Bent it separates, flat it does not, whatever its width. */
    @Test
    fun theHingeIsReadAsItStands() {
        assumeTrue("no hinge", hinge != null)
        val (window, root) = openReading()
        try {
            eventually("a fold", 1) { root.layouts.last().folds.size }
            val facts = onMain { root.layouts.last() }
            note("hinge $hinge: $facts, bar ${bar(facts)}, first layout ${root.layouts.first().folds}, ${root.layouts.size} layouts")
            assertEquals(hinge!! < 180, facts.folds.single().isSeparating)
            assertTrue("as long as the window", facts.knowsItsFold())
        } finally { onMain { window.finish() } }
    }

    /** With the control: a window that is held is seen, so the look finds a listener that stayed. */
    @Test
    fun aWindowThatIsGoneIsNotHeld() {
        val held = mutableListOf<ComponentActivity>()
        assertFalse("the control", isCollected(gone(held::add), looks = 20))
        held.clear()
        assertTrue("something holds the window", isCollected(gone { }, looks = 200))
    }

    /** In a call of its own, so that nothing here holds the window. */
    private fun gone(hold: (ComponentActivity) -> Unit): WeakReference<ComponentActivity> {
        val (window, root) = openReading()
        hold(window)
        if (hinge != null) eventually("a fold", 1) { root.layouts.last().folds.size }
        assertTrue(onMain { root.listening.isActive })
        onMain { window.finish() }
        eventually("the end", Lifecycle.State.DESTROYED) { window.lifecycle.currentState }
        eventually("nobody listens", true) { root.listening.isCompleted }
        return WeakReference(window)
    }

    private fun isCollected(gone: WeakReference<*>, looks: Int): Boolean {
        repeat(looks) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            if (gone.get() == null) return true
            frames(3)
        }
        return false
    }

    private class Stand(val frame: Int, val time: Long, val facts: WindowFacts, val bar: String)

    private fun bar(facts: WindowFacts): String {
        val layout = DuoLayout(facts.input())
        return "%s %.1f to %.1f".format(if (layout.chromeOnTop) "top" else "bottom", layout.chromeLane.start, layout.chromeLane.endInclusive)
    }

    /**
     * The fold of the window before a turn counts no more, so the bar would move a second time if Android told of the new one after the first layout. It is told
     * before. The numbers are from the first layout in the new size to the last one in which the bar moved.
     */
    @Test
    fun theBarMovesOnceInATurn() {
        assumeTrue("no hinge", hinge != null)
        val (window, root) = openReading()
        var frame = 0
        val stop = eachFrame { frame += 1 }
        try {
            eventually("a fold", 1) { root.layouts.last().folds.size }
            repeat(6) { round ->
                val before = onMain { root.layouts.last().size }
                val stands = mutableListOf<Stand>()
                onMain { root.whenLaidOut = { stands += Stand(frame, AnimationUtils.currentAnimationTimeMillis(), it, bar(it)) } }
                turned = true
                PhoneSettings.setRotation(isTurned = round % 2 == 0)
                eventually("a new size", true) { stands.any { it.facts.size != before } }
                eventually("the fold of this window", true) { stands.last().facts.knowsItsFold() }
                frames(60)
                val seen = onMain { stands.toList() }
                val first = seen.first { it.facts.size != before }
                val moves = seen.zipWithNext().filter { (a, b) -> b.frame >= first.frame && a.facts.size == b.facts.size && a.bar != b.bar }.map { it.second }
                val last = moves.lastOrNull() ?: first
                note("hinge $hinge turn $round: ${moves.size} moves after the first, ${last.frame - first.frame} frames, ${last.time - first.time} ms")
                assertEquals("the bar moved again: ${seen.map { "frame ${it.frame - first.frame}: ${it.bar}, ${it.facts}" }}", 0, moves.size)
            }
        } finally {
            stop()
            onMain { window.finish() }
        }
    }

    /** Not the fold of the window before a turn, which has another length. */
    private fun WindowFacts.knowsItsFold() = folds.any { (place) ->
        if (place.height > place.width) place.minY == 0.0 && abs(place.height - size.height) < 1 else place.minX == 0.0 && abs(place.width - size.width) < 1
    }
}
