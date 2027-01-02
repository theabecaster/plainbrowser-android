package com.plainbrowser.engine.web

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.tabPicturePixelsPerDp
import com.plainbrowser.core.browsercore.tabPictureQuality
import com.plainbrowser.core.browsercore.tabPictureWait
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Why a picture is taken. */
enum class PictureMoment {
    /** The page leaves the screen, or all tabs are about to be shown. */
    PageLeaves,

    /** Something else has come to the front, and the window may still be seen. A copy or nothing: the page is not drawn for it. */
    WindowPauses,

    /** Nobody sees the window any more, and it may have given its surface away: one flat colour says nothing of the page. */
    WindowStops,
}

/** What [EnginePool] tells of tabs for their pictures. Main thread. */
interface TabCamera {
    /**
     * [page] is still on the screen, in [parent], and may leave it in this very turn.
     *
     * @param address of the page that the tab shows
     * @param ended whether the page was taken, in this very turn or later
     */
    fun take(id: TabID, isPrivate: Boolean, address: String, page: EngineView, parent: PageParent, moment: PictureMoment, ended: (isTaken: Boolean) -> Unit)

    /** [page] as it is in [parent] now, at most [width] pixels wide, for whoever keeps it: it is in no list and no file of the tabs' pictures. Null: it did not come in time, or is one flat colour. */
    suspend fun capture(page: EngineView, parent: PageParent, width: Int): Bitmap?

    /** What the tab shows is no page: the picture of the one before goes. */
    fun showsNone(id: TabID)

    /** The tab is closed. A regular one may come back, from the list of closed tabs or from the archive. */
    fun closed(id: TabID)
    fun endPrivateSession()
    fun giveBackMemory()

    /** For a pool whose tabs nobody lists. */
    object None : TabCamera {
        override fun take(id: TabID, isPrivate: Boolean, address: String, page: EngineView, parent: PageParent, moment: PictureMoment, ended: (isTaken: Boolean) -> Unit) = Unit
        override suspend fun capture(page: EngineView, parent: PageParent, width: Int): Bitmap? = null
        override fun showsNone(id: TabID) = Unit
        override fun closed(id: TabID) = Unit
        override fun endPrivateSession() = Unit
        override fun giveBackMemory() = Unit
    }
}

/** Takes the pictures of [pictures] from the window (docs/plan/02, WE-029 and WE-064). */
class WindowCamera(private val pictures: TabPictures<Bitmap>, private val later: Later) : TabCamera {
    private val main = Handler(Looper.getMainLooper())

    /** How often a page had to be drawn once more, for tests: that is work of the main thread. */
    var drawn = 0
        private set

    /** How often the window's own pixels became a picture, for tests. */
    var copied = 0
        private set

    private enum class Way { drawn, copied, none }

    override fun take(id: TabID, isPrivate: Boolean, address: String, page: EngineView, parent: PageParent, moment: PictureMoment, ended: (isTaken: Boolean) -> Unit) {
        val shown = if (isPrivate) parent.showing(page) else parent.showingRegular(page)
        if (!page.view.canBeTaken || shown == PageShown.NotYet) return ended(false)
        val mayDraw = moment != PictureMoment.WindowPauses
        // A drawn one beside a copy would be thrown away, and it is work of the main thread.
        if (shown == PageShown.Apart && (!mayDraw || pictures.hasCopy(id, isPrivate, address))) return ended(false)
        val capture = pictures.begin(id, isPrivate, address, keepsOld = moment != PictureMoment.PageLeaves)
        val most = FixedChoices.thumbnailWidth * minOf(FixedChoices.tabPicturePixelsPerDp, page.view.resources.displayMetrics.density.toDouble())
        shoot(page.view, shown, most, mayDraw) { picture, isCopy ->
            pictures.take(capture, picture, isCopy)
            ended(picture != null)
        }
    }

    override suspend fun capture(page: EngineView, parent: PageParent, width: Int): Bitmap? {
        if (!page.view.canBeTaken) return null
        val picture = suspendCancellableCoroutine<Bitmap?> { waits -> shoot(page.view, parent.showingRegular(page), width.toDouble(), mayDraw = true) { picture, _ -> waits.resume(picture) } } ?: return null
        return picture.takeUnless { withContext(Dispatchers.Default) { BitmapForm.isBlank(picture, isNearly = false) } }
    }

    /** From a window that has shown a private page it draws itself. [PageShown.NotYet] here would leave its tab without a picture instead. */
    private fun PageParent.showingRegular(page: EngineView) = if (mayHoldPrivate) PageShown.Apart else showing(page)

    private val View.canBeTaken get() = isAttachedToWindow && width > 0 && height > 0

    /** The window's pixels are copied beside the main thread, before the next frame is drawn, so the page may leave at once. A page that is [PageShown.Apart] draws itself once more, on the main thread. */
    private fun shoot(view: View, shown: PageShown, most: Double, mayDraw: Boolean, done: (Bitmap?, isCopy: Boolean) -> Unit) {
        if (shown == PageShown.NotYet) return done(null, false)
        val at = shown as? PageShown.At
        val place = at?.place?.run { Rect(left, top, right, bottom - at.softRows) }
        val scale = minOf(1.0, most / view.width)
        val picture = Bitmap.createBitmap(maxOf(1, (view.width * scale).roundToInt()), maxOf(1, (view.height * scale).roundToInt()), Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
        val window = view.context.activity()?.window
        val began = Signposter.begin(Signposts.tabSnapshot)
        var isOver = false
        fun ends(way: Way) {
            if (isOver) return
            isOver = true
            Signposter.end(Signposts.tabSnapshot, began, way)
            done(picture.takeIf { way != Way.none }, way == Way.copied)
        }
        if (place == null || window == null) {
            draw(view, picture, scale.toFloat())
            return ends(Way.drawn)
        }
        val wait = later.after(FixedChoices.tabPictureWait) { ends(Way.none) }
        val high = picture.height
        val clear = (high - ceil(at.softRows * scale).toInt()).coerceAtLeast(1)
        try {
            // Its upper rows alone are written: the memory stays the same.
            picture.isHigh(clear)
            PixelCopy.request(window, place, picture, { result ->
                wait.cancel()
                if (!isOver && result == PixelCopy.SUCCESS) {
                    picture.goesOn(clear, high)
                    copied++
                }
                ends(if (result == PixelCopy.SUCCESS) Way.copied else Way.none)
            }, main)
        } catch (_: IllegalArgumentException) {
            // The window has lost its surface, as it does when it is left. The page is still there and draws itself.
            wait.cancel()
            if (!mayDraw) return ends(Way.none)
            picture.isHigh(high)
            draw(view, picture, scale.toFloat())
            ends(Way.drawn)
        }
    }

    private fun Bitmap.isHigh(rows: Int) {
        if (rows == height) return
        reconfigure(width, rows, Bitmap.Config.ARGB_8888)
        // It forgets that.
        setHasAlpha(false)
    }

    /** From row [clear] on, a few rows up to [high]: each is as the last one above them. */
    private fun Bitmap.goesOn(clear: Int, high: Int) {
        if (clear == high) return
        isHigh(high)
        val row = IntArray(width).also { getPixels(it, 0, width, 0, clear - 1, width, 1) }
        for (y in clear until high) setPixels(row, 0, width, 0, y, width, 1)
    }

    private fun draw(view: View, into: Bitmap, scale: Float) {
        drawn++
        val canvas = Canvas(into)
        canvas.scale(scale, scale)
        canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
        view.draw(canvas)
    }

    override fun showsNone(id: TabID) = pictures.remove(id)
    override fun closed(id: TabID) = pictures.forget(id)
    override fun endPrivateSession() = pictures.endPrivateSession()
    override fun giveBackMemory() = pictures.giveBackMemory()

    private tailrec fun Context.activity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }
}

/** Pictures as Android has them. What is handed out is in the memory of the graphics chip already, so nothing is loaded there while a list scrolls. Nobody recycles one. */
object BitmapForm : PictureForm<Bitmap> {
    override fun bytes(picture: Bitmap) = picture.width.toLong() * picture.height * 4

    override fun isBlank(picture: Bitmap, isNearly: Boolean) = BlankPicture.isBlank(picture.width, picture.height, isNearly) { y, into -> picture.getPixels(into, 0, picture.width, 0, y, picture.width, 1) }

    override fun ready(picture: Bitmap): Bitmap = picture.copy(Bitmap.Config.HARDWARE, false) ?: picture

    override fun write(picture: Bitmap, to: OutputStream) {
        if (!picture.compress(Bitmap.CompressFormat.JPEG, FixedChoices.tabPictureQuality, to)) throw IOException("no picture")
    }

    override fun read(file: File): Bitmap? = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE })
}
