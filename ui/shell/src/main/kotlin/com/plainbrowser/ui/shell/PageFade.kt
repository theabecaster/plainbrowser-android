package com.plainbrowser.ui.shell

import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderNode
import android.graphics.drawable.BitmapDrawable
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.View
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.CurveDriver
import com.plainbrowser.ui.designsystem.ViewStage
import kotlin.time.Duration

/**
 * A page changes its look under a picture of how it was, which then fades away (`crossfadeDarkPages` in the iPhone's shell). Every change that is asked for is made, exactly
 * once: at the latest when a picture does not come in time, or when this is thrown away. Main thread.
 */
class PageFade<P : Any> internal constructor(private val stage: Stage<P>) {
    internal interface Stage<P> {
        /** @param then null: there is none */
        fun picture(pane: Int, then: (P?) -> Unit)
        fun lay(pane: Int, picture: P)
        fun fade(then: () -> Unit)
        /** Takes the pictures away, also in the middle of their fade. */
        fun clear()
        /** @return takes it back */
        fun after(time: Duration, run: () -> Unit): () -> Unit
    }

    private class Turn(val change: (drawn: (Boolean) -> Unit) -> Unit) {
        val interval = Signposter.begin(Signposts.darkPagesCrossfade)
        var open = 0
        var hasChanged = false
        var isLeaving = false
        var cancel: () -> Unit = {}
    }

    private var turn: Turn? = null

    /**
     * @param panes those whose pages change
     * @param change makes the change, and says when every page shows it; false: it cannot tell, and then the time decides
     */
    fun begin(panes: List<Int>, change: (drawn: (Boolean) -> Unit) -> Unit) {
        drop()
        val mine = Turn(change).also { turn = it }
        if (panes.isEmpty()) return change(mine)
        mine.cancel = stage.after(FixedChoices.darkPagesCrossfadeTimeout) { change(mine) }
        mine.open = panes.size
        for (pane in panes) stage.picture(pane) { picture ->
            if (turn !== mine || mine.hasChanged) return@picture
            if (picture != null) stage.lay(pane, picture)
            if (--mine.open == 0) change(mine)
        }
    }

    private fun change(of: Turn) {
        if (of.hasChanged) return
        of.hasChanged = true
        of.cancel()
        if (turn === of) of.cancel = stage.after(FixedChoices.darkPagesCrossfadeTimeout) { leave(of) }
        of.change { isDrawn -> if (isDrawn) leave(of) }
    }

    private fun leave(of: Turn) {
        if (turn !== of || of.isLeaving) return
        of.isLeaving = true
        of.cancel()
        stage.fade { if (turn === of) end(of) }
    }

    /** The page went elsewhere, or its place changed: the picture of before must not stay. A change that still waits is made now. */
    fun drop() {
        val was = turn ?: return
        end(was)
        change(was)
    }

    private fun end(of: Turn) {
        turn = null
        of.cancel()
        stage.clear()
        Signposter.end(Signposts.darkPagesCrossfade, of.interval)
    }
}

/**
 * Each page is drawn once more, alone, by a renderer of its own, so what lies over it is not in the picture: a menu may still be leaving. The main thread only hands it over.
 * The pictures lie in the overlay of [area], so no touch and no screen reader finds them, and they are kept nowhere else.
 */
internal class PicturesOfPages(private val area: PageArea) : PageFade.Stage<BitmapDrawable> {
    private val main = Handler(Looper.getMainLooper())
    private val laid = ArrayList<BitmapDrawable>()
    private val drawing = ArrayList<Drawing>()
    private val leaves = CurveDriver()

    override fun picture(pane: Int, then: (BitmapDrawable?) -> Unit) {
        val place = area.place(pane)
        val page = area.page(pane)
        // One that has not been laid out in its new pane yet has no picture either.
        if (page == null || place.isEmpty || Rect(page.left, page.top, page.right, page.bottom) != place || !page.isHardwareAccelerated) return then(null)
        val (x, y) = page.scrollX to page.scrollY
        // Whatever the phone refuses here, the page changes without a picture.
        val mine = try { Drawing(page) } catch (_: RuntimeException) { return then(null) }
        drawing += mine
        val asked = runCatching { mine.start { picture ->
            drawing -= mine
            // One that has moved since would stand beside itself.
            val isSame = area.page(pane) === page && area.place(pane) == place && page.scrollX == x && page.scrollY == y
            then(picture?.takeIf { isSame }?.let { BitmapDrawable(area.resources, it).apply { bounds = place } })
        } }
        if (asked.getOrDefault(false)) return
        mine.end()
        drawing -= mine
        then(null)
    }

    /** One picture of [page] as it stands now. */
    private inner class Drawing(private val page: View) {
        private val reader = ImageReader.newInstance(page.width, page.height, PixelFormat.RGBA_8888, 1, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        private val node = RenderNode("page").apply { setPosition(0, 0, page.width, page.height) }
        private val renderer = HardwareRenderer().apply {
            isOpaque = false
            setSurface(reader.surface)
            setContentRoot(node)
        }

        private var isOver = false

        /** False: it cannot be drawn, and nothing comes. */
        fun start(then: (Bitmap?) -> Unit): Boolean {
            // A page draws itself where it is scrolled to, and its parent takes that back.
            page.draw(node.beginRecording().apply { translate(-page.scrollX.toFloat(), -page.scrollY.toFloat()) })
            node.endRecording()
            reader.setOnImageAvailableListener({
                // Its word was on its way as the picture was given up.
                if (isOver) return@setOnImageAvailableListener
                val picture = try {
                    it.acquireNextImage()?.use { image -> image.hardwareBuffer?.use { pixels -> Bitmap.wrapHardwareBuffer(pixels, null) } }
                } catch (_: RuntimeException) { null }
                end()
                then(picture)
            }, main)
            renderer.start()
            val said = renderer.createRenderRequest().setVsyncTime(System.nanoTime()).syncAndDraw()
            return said and (HardwareRenderer.SYNC_LOST_SURFACE_REWARD_IF_FOUND or HardwareRenderer.SYNC_CONTEXT_IS_STOPPED or HardwareRenderer.SYNC_FRAME_DROPPED) == 0
        }

        fun end() {
            if (isOver) return
            isOver = true
            renderer.destroy()
            reader.close()
            node.discardDisplayList()
        }
    }

    override fun lay(pane: Int, picture: BitmapDrawable) {
        laid += picture
        area.overlay.add(picture)
    }

    override fun fade(then: () -> Unit) = leaves.run(FixedChoices.darkPagesCrossfade, Curve.EaseInOut, ViewStage(area), then) { gone ->
        for (picture in laid) picture.alpha = ((1 - gone) * 255).toInt()
    }

    override fun clear() {
        leaves.stop()
        drawing.forEach { it.end() }
        drawing.clear()
        laid.forEach(area.overlay::remove)
        laid.clear()
    }

    override fun after(time: Duration, run: () -> Unit): () -> Unit {
        val later = Runnable(run)
        main.postDelayed(later, time.inWholeMilliseconds)
        return { main.removeCallbacks(later) }
    }
}
