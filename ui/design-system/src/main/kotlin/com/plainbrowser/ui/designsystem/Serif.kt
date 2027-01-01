package com.plainbrowser.ui.designsystem

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Plain's serif: letters without an icon, initials, names over Messages and the intro's headlines, where the iPhone has New York. The file is
 * read once, off the main thread. Until it is there, and for the letters it does not have, the phone's own serif is used.
 */
object Serif {
    const val REGULAR = 400
    /** The iPhone's semibold: with the drawings below, its titles' strokes and widths at 17, 22, 28 and 36, without letter spacing. */
    const val SEMIBOLD = 620
    const val BLACK = 900

    @Volatile private var file: Font? = null
    private var asked = false
    private val waiting = mutableListOf<() -> Unit>()
    private val faces = HashMap<Int, Typeface>()

    /** Starts reading the font. On the main thread; again is free. [ready] is called on the main thread once, now if the font is there. */
    fun load(context: Context, ready: () -> Unit = {}) {
        if (file != null) return ready()
        waiting += ready
        if (asked) return
        asked = true
        val app = context.applicationContext
        thread(name = "plain-serif") {
            file = Font.Builder(app.resources, R.font.plain_serif).build()
            app.mainExecutor.execute {
                waiting.forEach { it() }
                waiting.clear()
            }
        }
    }

    /** The face for text that is drawn [size] dp large. On the main thread. */
    fun face(size: Float, weight: Int = SEMIBOLD): Typeface {
        val font = file ?: return Typeface.create(Typeface.SERIF, weight, false)
        val drawing = drawing(size)
        return faces.getOrPut(weight * 100 + drawing) {
            val cut = Font.Builder(font).setWeight(weight).setFontVariationSettings("'wght' $weight, 'opsz' $drawing").build()
            Typeface.CustomFallbackBuilder(FontFamily.Builder(cut).build()).setSystemFallback("serif").build()
        }
    }

    /** The font's drawing for a smaller size is as wide as New York at this one; from 24 on New York grows no finer than ours at 16. */
    internal fun drawing(size: Float): Int = (size * 0.7f).roundToInt().coerceIn(8, 16)
}
