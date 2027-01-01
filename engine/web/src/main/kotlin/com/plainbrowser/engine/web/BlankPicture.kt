package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.blankPictureTolerance
import com.plainbrowser.core.browsercore.drawnPictureShare
import kotlin.math.abs

/** Whether a picture is one colour and nothing else: no average of its 32 by 32 parts is further from the first than the tolerance (iOS: `ThumbnailService.isFlat`). */
internal object BlankPicture {
    private const val SIDE = 32

    /**
     * @param isNearly so much of it may be something else ([drawnPictureShare]), and the colour is that of its middle, where such a page has its map or its game
     * @param row puts the pixels of a line, as 0xAArrggbb, into the array
     */
    fun isBlank(width: Int, height: Int, isNearly: Boolean, row: (y: Int, into: IntArray) -> Unit): Boolean {
        val line = IntArray(width)
        val across = minOf(SIDE, width)
        val down = minOf(SIDE, height)
        val averages = ArrayList<IntArray>(across * down)
        for (part in 0 until down) {
            val sums = LongArray(across * CHANNELS)
            val from = part * height / down
            val until = (part + 1) * height / down
            for (y in from until until) {
                row(y, line)
                for (x in 0 until width) {
                    val at = x * across / width * CHANNELS
                    for (channel in 0 until CHANNELS) sums[at + channel] += (line[x] ushr 8 * channel and 0xFF).toLong()
                }
            }
            for (cell in 0 until across) {
                // As many pixels as lead to this part above.
                val count = ((cell + 1) * width + across - 1) / across - (cell * width + across - 1) / across
                val average = IntArray(CHANNELS) { (sums[cell * CHANNELS + it] / (count.toLong() * (until - from))).toInt() }
                if (!isNearly && averages.isNotEmpty() && average.isFarFrom(averages.first())) return false
                averages += average
            }
        }
        if (!isNearly) return true
        val middle = averages[down / 2 * across + across / 2]
        return averages.count { it.isFarFrom(middle) } < averages.size * FixedChoices.drawnPictureShare
    }

    private fun IntArray.isFarFrom(other: IntArray) = indices.any { abs(this[it] - other[it]) > FixedChoices.blankPictureTolerance }

    private const val CHANNELS = 3
}
