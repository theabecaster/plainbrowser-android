package com.plainbrowser.ui.designsystem.compose

import android.graphics.Bitmap
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import com.plainbrowser.ui.designsystem.GlassForTests
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import org.junit.rules.ExternalResource

/** The pictures of a window for the glass over it. Once a test holds them, the work on each waits until the test lets it go on. */
class WindowCopies : ExternalResource(), Executor {
    private val waiting = LinkedBlockingQueue<Runnable>()
    private val made = LinkedBlockingQueue<Bitmap>()

    /** How many were asked for. */
    @Volatile var count = 0
        private set

    /** The pictures that were begun, in the turn of the request already. */
    val begun get() = made.size

    override fun execute(work: Runnable) {
        count++
        waiting += work
    }

    override fun before() { GlassForTests.pictures = { made += it } }

    override fun after() {
        letGo()
        GlassForTests.copies = null
        GlassForTests.pictures = null
    }

    fun hold() { GlassForTests.copies = this }
    fun letGo() = generateSequence { waiting.poll() }.forEach { it.run() }

    /** None that was made is still in memory. */
    fun areGone() = made.isNotEmpty() && made.all { it.isRecycled }
}

/** The window goes off the screen and keeps its views, so Android has nothing to copy. */
internal fun ComponentActivity.losesItsSurface() {
    onMain { moveTaskToBack(true) }
    eventually("no surface", true) { try { PixelCopy.Request.Builder.ofWindow(window.decorView).build(); false } catch (_: IllegalArgumentException) { true } }
}
