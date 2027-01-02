package com.plainbrowser.ui.designsystem

import android.graphics.drawable.GradientDrawable
import android.widget.EditText
import kotlin.math.roundToInt

/** The iPhone's caret, measured on its pictures: with round ends. Every field of Plain has this one, in the accent of its ground. */
object Caret {
    /** In dp. */
    const val WIDTH = 2f

    /** Of the text's size: 22 points at 17, 30 at 23. */
    const val HEIGHT = 1.29f

    /** Takes the place of the theme's in [field], once that has its text style. Whoever asks colours it. */
    fun of(field: EditText) = GradientDrawable().apply {
        val wide = (WIDTH * field.resources.displayMetrics.density).roundToInt()
        setSize(wide, 0)
        cornerRadius = wide / 2f
        // Android draws it from the line's top to its bottom, and beyond both by its padding.
        val beyond = maxOf(0, (HEIGHT * field.textSize).roundToInt() - field.paint.fontMetricsInt.run { descent - ascent })
        setPadding(0, beyond / 2, 0, beyond - beyond / 2)
        field.textCursorDrawable = this
    }
}
