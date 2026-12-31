package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.ui.designsystem.PaperTexture.Sheet
import java.lang.ref.WeakReference
import kotlin.concurrent.thread

/**
 * The paper ground with its fine texture: the one way a paper surface gets its background. The texture is a tile already in the paper's
 * colour, so it costs no second layer and no blending. A tile (day, night, Coal) is made once, off the main thread, when a surface first needs
 * it, and kept: 256 KB. Until then, and always under higher contrast, the surface has the flat colour, which the texture averages to, so the
 * change cannot be seen.
 *
 * Never on web content and never animated.
 */
object Paper {
    /** The flat colour of the ground in [look]. */
    fun flat(look: Look): Int = (if (look.isPrivate) Palette.privateBackground else Palette.background)[look]

    /** Gives [view] the paper of its own look, and keeps it current while the view lives. */
    fun applyTo(view: View) {
        if ((view.background as? PaperDrawable)?.follows == true) return
        val paper = PaperDrawable(Look.of(view.context), follows = true)
        view.background = paper
        view.followLook { paper.look = it }
    }

    /** Gives [view] the paper of [look], whatever the phone does: a sample, or a surface that is dark in a light app. */
    fun applyTo(view: View, look: Look) { view.background = PaperDrawable(look) }

    /** Null where the ground is flat: under higher contrast, and in private's light step, a strip behind the status bar. */
    internal fun sheet(look: Look): Sheet? = when {
        look.isHighContrast -> null
        look.isPrivate -> if (look.isDark) Sheet.Coal else null
        else -> if (look.isDark) Sheet.Night else Sheet.Day
    }

    // --- The tiles, on the main thread ---

    private val shaders = arrayOfNulls<Shader>(Sheet.entries.size)
    private val waiting = Array(Sheet.entries.size) { mutableListOf<WeakReference<Drawable>>() }

    /** The tile, or null while it is being made: then [drawable] is drawn again when it is there. */
    internal fun shader(sheet: Sheet, drawable: Drawable): Shader? {
        val at = sheet.ordinal
        shaders[at]?.let { return it }
        if (waiting[at].isEmpty()) make(sheet)
        if (waiting[at].none { it.get() === drawable }) waiting[at] += WeakReference(drawable)
        return null
    }

    private fun make(sheet: Sheet) {
        thread(name = "plain-paper") {
            val interval = Signposter.begin(Signposts.paperTile)
            val side = PaperTexture.side
            val tile = Bitmap.createBitmap(PaperTexture.pixels(sheet), side, side, Bitmap.Config.ARGB_8888)
            Signposter.end(Signposts.paperTile, interval)
            // On its way to the graphics chip before the first frame that needs it.
            tile.prepareToDraw()
            Handler(Looper.getMainLooper()).post {
                Signposter.interval(Signposts.paperPattern) { shaders[sheet.ordinal] = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
                val drawables = waiting[sheet.ordinal]
                drawables.forEach { it.get()?.invalidateSelf() }
                drawables.clear()
            }
        }
    }
}

/** One paper surface. A pixel of the tile is a pixel of the screen. */
class PaperDrawable internal constructor(look: Look, internal val follows: Boolean) : Drawable() {
    constructor(look: Look) : this(look, follows = false)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Paper.flat(look) }
    /** Not the whole of its view, but this. */
    internal var shape: Path? = null

    var look = look
        set(value) {
            if (value == field) return
            field = value
            paint.shader = null
            paint.color = Paper.flat(value)
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        val sheet = Paper.sheet(look)
        if (sheet != null && paint.shader == null) paint.shader = Paper.shader(sheet, this)
        shape?.let { canvas.drawPath(it, paint) } ?: canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Android no longer asks") override fun getOpacity() = PixelFormat.OPAQUE
}
