package com.plainbrowser.app

import android.app.Activity
import android.app.Application
import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.core.signposts.SignpostSink
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.R as Design
import com.plainbrowser.ui.shell.R as Shell
import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Plain's own window on a hinge. Only the emulator's console moves one, so `scripts/folds-emulator.sh` does it (`hinge=script`) as it reads `hinge <angle>` among the notes. */
@RunWith(AndroidJUnit4::class)
class FoldOnAnEmulatorTest : PagesTest() {
    @Before fun aHinge() {
        assumeTrue("no hinge", InstrumentationRegistry.getArguments().getString("hinge") == "script")
        first.bend(180)
    }

    private fun BrowserActivity.bend(angle: Int) {
        note("hinge $angle")
        eventually("the fold at $angle", { windows.memory.folds(id) }) { true.takeIf { windows.memory.folds(id).singleOrNull()?.isSeparating == (angle < 180) } }
    }

    private fun BrowserActivity.place(view: Int) = Rect().also { findViewById<View>(view).getGlobalVisibleRect(it) }

    /** The half that the bar keeps to, in the window's pixels. */
    private fun BrowserActivity.isOnOneSide(place: Rect): Boolean {
        val density = resources.displayMetrics.density
        val fold = windows.memory.folds(id).single().bounds
        return place.width() > 0 && (place.right <= fold.minX * density || place.left >= fold.maxX * density)
    }

    @Test fun aFoldLeavesThePageAndItsPlace() {
        val a = first.open("heron", "$FILE document.body.style.height = '9000px';")
        first.clearForPage()
        val (web, born) = onMain { first.web!! to said(a)!!.born }
        eventually("the page is long") { true.takeIf { web.canScrollVertically(1) } }
        onMain { web.scrollTo(0, 2000) }
        eventually("it stands there") { true.takeIf { web.scrollY == 2000 } }
        val marks = Collections.synchronizedList(ArrayList<String>())
        // The window goes on with what it has begun: its own sink hears all of it.
        val own = Signposter.sink
        Signposter.install(object : SignpostSink by own {
            override fun begin(name: String, cookie: Int) { if (name == "fold.transition") marks += "begin"; own.begin(name, cookie) }
            override fun end(name: String, cookie: Int, detail: String?) { if (name == "fold.transition") marks += "end $detail"; own.end(name, cookie, detail) }
        })
        try {
            for (angle in listOf(90, 180)) {
                first.bend(angle)
                ticks("the page goes on", a)
                onMain {
                    assertEquals("bar at $angle: ${first.place(Shell.id.browserAddress)}", angle < 180, first.isOnOneSide(first.place(Shell.id.browserAddress)))
                    assertSame(web, first.web)
                    assertEquals("the same document at the same place", born to 2000, said(a)!!.born to web.scrollY)
                }
            }
        } finally { Signposter.install(own) }
        // The page's own timer has run three times since: far more than a frame.
        assertEquals(listOf("begin", "end null", "begin", "end null"), marks.toList())
    }

    @Test fun aFoldLeavesWhatIsTyped() {
        onMain { first.field.setText("heron"); first.field.setSelection(1, 3) }
        eventually("the keyboard") { true.takeIf { first.hasKeyboard } }
        for (angle in listOf(90, 180)) {
            first.bend(angle)
            eventually("the row at $angle", { first.place(Shell.id.browserFieldRow) }) { true.takeIf { first.isOnOneSide(first.place(Shell.id.browserFieldRow)) == (angle < 180) } }
            onMain {
                val field = first.findViewById<EditText>(Shell.id.browserField)
                assertEquals("heron" to (1 to 3), "${field.text}" to (field.selectionStart to field.selectionEnd))
                assertTrue("the keys and the keyboard stay", first.isInField && first.hasKeyboard)
            }
        }
    }

    @Test fun aFoldShowsNothingOfALockedWindow() {
        onMain {
            TestOwner.answer = { OwnerCheck.Answer.Cancelled }
            TestOwner.hasLock = true
        }
        try {
            first.open("heron", isPrivate = true)
            first.leave()
            comeToFront(first)
            val cover = first.findViewById<PrivateCoverView>(Design.id.privateCover)
            val decor = first.window.decorView
            fun isWhole() = cover.isShown && cover.isLocked && cover.alpha == 1f && cover.width == decor.width && cover.height == decor.height
            eventually("locked") { true.takeIf { isWhole() } }
            val frames = mutableListOf<Boolean>()
            val watch = ViewTreeObserver.OnPreDrawListener { true.also { frames += isWhole() } }
            onMain { decor.viewTreeObserver.addOnPreDrawListener(watch) }
            for (angle in listOf(90, 180)) first.bend(angle)
            onMain { decor.viewTreeObserver.removeOnPreDrawListener(watch) }
            assertFalse("$frames", onMain { false in frames })
            assertTrue("still locked", onMain { isWhole() })
        } finally { onMain { TestOwner.hasLock = false } }
    }

    /** The library tells of folds only after the first frame. */
    @Test fun aWindowMadeAnewStandsBesideTheFoldAtOnce() {
        val a = first.open("heron")
        first.clearForPage()
        first.bend(90)
        val places = mutableListOf<Rect>()
        val look = object : Watch() {
            override fun onActivityStarted(activity: Activity) {
                val window = activity as? BrowserActivity ?: return
                window.window.decorView.viewTreeObserver.addOnDrawListener { window.place(Shell.id.browserAddress).takeIf { it.width() > 0 }?.let(places::add) }
            }
        }
        val app = instrumentation.targetContext.applicationContext as Application
        app.registerActivityLifecycleCallbacks(look)
        try {
            val next = first.madeAnew()
            ticks("the page goes on", a)
            ticks("and on", a)
            onMain {
                assertEquals("one place: ${places.distinct()}", 1, places.distinct().size)
                assertTrue("${places.first()}", next.isOnOneSide(places.first()))
            }
        } finally { app.unregisterActivityLifecycleCallbacks(look) }
    }
}
