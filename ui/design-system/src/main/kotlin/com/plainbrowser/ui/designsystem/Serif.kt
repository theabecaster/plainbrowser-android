package com.plainbrowser.ui.designsystem

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import kotlin.concurrent.thread

/**
 * Plain's serif: letters without an icon, initials, names over Messages and the intro's headlines, where the iPhone has New York. The file is
 * read once, off the main thread. Until it is there, and for the letters it does not have, the phone's own serif is used.
 */
object Serif {
    const val REGULAR = 400
    const val SEMIBOLD = 600
    const val BLACK = 900

    /** The sizes the font has its own drawing for; between them the next smaller one. New York follows the size in the same way. */
    private val drawings = intArrayOf(8, 12, 16, 20, 24, 28, 34, 44, 60)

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

    /** The face for text of [size] sp or dp. On the main thread. */
    fun face(size: Float, weight: Int = SEMIBOLD): Typeface {
        val font = file ?: return Typeface.create(Typeface.SERIF, weight, false)
        val drawing = drawing(size)
        return faces.getOrPut(weight * 100 + drawing) {
            val cut = Font.Builder(font).setWeight(weight).setFontVariationSettings("'wght' $weight, 'opsz' $drawing").build()
            Typeface.CustomFallbackBuilder(FontFamily.Builder(cut).build()).setSystemFallback("serif").build()
        }
    }

    internal fun drawing(size: Float): Int = drawings.lastOrNull { it <= size } ?: drawings.first()
}
