package com.plainbrowser.ui.tabgallery

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.view.View
import com.plainbrowser.ui.designsystem.GalleryInk
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Paper
import com.plainbrowser.ui.designsystem.crossfade
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the cards stand on. In private it is Coal: a white page behind a blur reads as grey fog. Else it is the page on screen, blurred and dimmed ([PageGround]), with a
 * shade towards the bar; a page without a picture has the page's paper in its place, dimmed the same.
 */
@SuppressLint("ViewConstructor")
internal class GalleryGround(context: Context, private val isPrivate: Boolean, private val pictures: GalleryPictures, private val scope: CoroutineScope) : View(context) {
    private val density = resources.displayMetrics.density
    private val shade = Paint()
    private val dim = Paint().apply { color = Palette.galleryDim[Look.Night] }
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val all = Rect()

    /** The one on screen, as long as it has a picture. */
    private var tab: GalleryTab? = null
    private var page: Bitmap? = null
    private var work: Job? = null
    private var left = 0
    private var top = 0
    private var right = 0

    /** Off while the gallery itself fades in: a ground that comes then has no fade of its own. */
    var fades = { false }

    var pageLook = Look.Day
        set(value) {
            field = value
            if (page == null) invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (isPrivate) Paper.applyTo(this, Look.Coal)
    }

    /** @param selected the tab on screen, if it is in the list */
    fun show(selected: GalleryTab?) {
        val next = selected?.takeIf { it.picture != null && !it.isPrivate }
        if (isPrivate || next?.id == tab?.id && next?.picture == tab?.picture) return
        tab = next
        make()
    }

    /** Where the page stands in the window: under the status bar and between what is at the sides. */
    fun stand(left: Int, top: Int, right: Int) {
        if (left == this.left && top == this.top && right == this.right) return
        this.left = left
        this.top = top
        this.right = right
        make()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        all.set(0, 0, w, h)
        shade.shader = LinearGradient(0f, h * SHADE_FROM, 0f, h.toFloat(), GalleryInk.shadeBegins[Look.Night], GalleryInk.shade[Look.Night], Shader.TileMode.CLAMP)
        make()
    }

    /** The ground of before stays until this one is there. */
    private fun make() {
        work?.cancel()
        if (isPrivate || width == 0 || height == 0) return
        val tab = tab ?: return put(null)
        fun small(px: Int) = PageGround.pixels(px / density.toDouble())
        val (wide, high) = small(width) to small(height)
        val room = max(1, small(width - left - right))
        val (fromLeft, fromTop) = (left / density / PageGround.SIDE).roundToInt() to (top / density / PageGround.SIDE).roundToInt()
        work = scope.launch {
            val picture = pictures.cached(tab.id) ?: pictures.picture(tab.id)
            put(picture?.let { withContext(Dispatchers.Default) { PageGround.of(PageGround.placed(it.inSmall(room), wide, high, fromLeft, fromTop)).toBitmap() } })
        }
    }

    private fun put(next: Bitmap?) {
        if (next == null && page == null) return
        val change = {
            page = next
            invalidate()
        }
        if (fades()) crossfade(changes = change) else change()
    }

    override fun onDraw(canvas: Canvas) {
        if (isPrivate) return
        val page = page
        if (page == null) canvas.drawColor(PageGround.tone(Paper.flat(pageLook))) else canvas.drawBitmap(page, null, all, smooth)
        canvas.drawRect(all, dim)
        canvas.drawRect(0f, height * SHADE_FROM, width.toFloat(), height.toFloat(), shade)
    }

    private companion object {
        const val SHADE_FROM = 0.35f

        /** By halves, so that every pixel of the picture counts. */
        fun Bitmap.inSmall(width: Int): Pixels {
            // One that lies with the graphics chip gives no pixels.
            var now = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this
            while (now.width >= width * 2 && now.height >= 2) now = Bitmap.createScaledBitmap(now, now.width / 2, now.height / 2, true)
            now = Bitmap.createScaledBitmap(now, width, max(1, (now.height.toDouble() * width / now.width).roundToInt()), true)
            return Pixels(now.width, now.height).also { now.getPixels(it.colors, 0, it.width, 0, 0, it.width, it.height) }
        }

        fun Pixels.toBitmap(): Bitmap = Bitmap.createBitmap(colors, width, height, Bitmap.Config.ARGB_8888)
    }
}
