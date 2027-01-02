package com.plainbrowser.app

import android.graphics.Bitmap
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.shell.R as Shell
import java.io.File

/** What the tests of the bar over a real page share: a page with text, a finger, and where the bar is drawn. */
abstract class BarAndPageTest : PagesTest(hasFieldSheet = false) {
    protected val density get() = first.resources.displayMetrics.density
    protected val pill get() = first.findViewById<View>(Shell.id.browserAddress)
    protected val isInSearch get() = first.findViewById<View>(Shell.id.browserField)?.isShown == true

    protected fun text(rows: Int) = """<!doctype html><meta name=viewport content="width=device-width"><title>heron</title><style>body{margin:0;font:17px/1.5 serif;background:#f6f1e4;color:#222}p{margin:0;padding:12px 16px}</style>
        <body>${(1..rows).joinToString("") { "<p>$it. The heron stands in the shallow water and waits for a fish to come near, and the page goes on." }}<script>let n = 0; onclick = () => document.title = 'taps ' + ++n</script>"""

    internal fun onPage(rows: Int = 120, html: String = text(rows), isPrivate: Boolean = false, act: (id: TabID, site: HapticsOnThePhoneTest.Site) -> Unit) = HapticsOnThePhoneTest.Site(html).use { site ->
        val address = "http://127.0.0.1:${site.port}/"
        val id = onMain { windows.store.open(url = address, window = first.id, isPrivate = isPrivate) }
        loads(id, address)
        first.clearForPage()
        eventually("the page is drawn") { true.takeIf { covers(first) == 0 } }
        rests()
        act(id, site)
    }

    /** Where the pill stands, as it is drawn. */
    protected fun place() = onMain(::placeNow)

    /** On the main thread. */
    protected fun placeNow() = RectF(0f, 0f, pill.width.toFloat(), pill.height.toFloat()).also {
        pill.matrix.mapRect(it)
        val parent = IntArray(2).also((pill.parent as View)::getLocationInWindow)
        it.offset(parent[0].toFloat() + pill.left, parent[1].toFloat() + pill.top)
    }

    protected fun rests() { val _ = rests(::place) }

    protected val window get() = onMain { first.window.decorView.height }

    /** How high the strip is that brings the bar back, in pixels. */
    protected val strip get() = onMain {
        first.window.decorView.rootWindowInsets.run { maxOf(getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.mandatorySystemGestures()).bottom, getInsets(WindowInsets.Type.tappableElement()).bottom + (16 * density).toInt()) }
    }

    protected val hasButtons get() = onMain { first.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.tappableElement()).bottom > 0 }

    /** Where the page ends in the window. */
    protected val pageEnd get() = onMain { IntArray(2).also(first.area::getLocationInWindow)[1] + first.area.height }

    protected enum class Rest { Whole, Small, Away }

    /** By what is drawn. */
    protected fun rest(): Rest {
        rests()
        val now = place()
        return when {
            now.top >= window -> Rest.Away
            onMain { pill.scaleX } < 0.99f -> Rest.Small
            else -> Rest.Whole
        }
    }

    /** One finger on the glass, in dp from where it came down. */
    protected inner class Finger(private var x: Float = onMain { first.area.width } / 2f, private var y: Float = window * 0.6f, private val hears: (MotionEvent) -> Unit = {}) {
        private val began = SystemClock.uptimeMillis()

        init { tell(MotionEvent.ACTION_DOWN) }

        private fun tell(action: Int, at: Long = SystemClock.uptimeMillis()) {
            val event = MotionEvent.obtain(began, at, action, x, y, 0)
            instrumentation.sendPointerSync(event)
            hears(event)
            event.recycle()
        }

        fun goes(down: Double, steps: Int, each: () -> Unit = {}): Finger {
            repeat(steps) {
                y += (down * density / steps).toFloat()
                tell(MotionEvent.ACTION_MOVE)
                frame()
                each()
            }
            return this
        }

        /** A step each 8 ms by the events' own clock, whatever the emulator takes for them: only so its speed is a flick's. */
        fun flicks(down: Double, steps: Int) {
            repeat(steps) {
                y += (down * density / steps).toFloat()
                tell(MotionEvent.ACTION_MOVE, began + (it + 1) * 8)
            }
            tell(MotionEvent.ACTION_UP, began + (steps + 1) * 8)
        }

        /** So long that its speed counts for nothing. */
        fun stands() = goes(0.0, steps = 15)
        fun leaves() = tell(MotionEvent.ACTION_UP)
    }

    protected fun tap(x: Float, y: Float) = Finger(x, y).leaves()

    protected fun picture(name: String) {
        if (!PhoneSettings.isEmulator) return
        val folder = File(checkNotNull(first.getExternalFilesDir(null)), "bar").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { check(automation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
