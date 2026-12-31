package com.plainbrowser.ui.designsystem

import com.plainbrowser.ui.designsystem.PaperTexture.Sheet
import kotlin.math.max
import kotlin.math.min

/**
 * The paper's grain on an icon's field (iOS `SplashGrain`): one tile that lightens or darkens what lies under it. It is laid from the mark's corner, so
 * the pressed-up fibres of the imprint are the fibres that are seen.
 */
internal object SplashGrain {
    private const val side = PaperTexture.side

    /**
     * [tile] of [sheet] over a field whose colour is about [field]. A lighter spot adds light: colour without opacity. A darker one takes some of the
     * field's own away, so the grain is never grey.
     */
    fun tile(sheet: Sheet, tile: IntArray, field: Tone): SplashPixels {
        val day = sheet == Sheet.Day
        // Green moves one level for one level of grain, a little less on night paper.
        val base = if (day) 246f else 33f
        val step = if (day) 1f else 0.9f
        // Where fibres cross, a fleck stands out that the eye finds again one tile over.
        val most = if (day) 6f else 3.5f
        val levels = fine(FloatArray(tile.size) { (((tile[it] shr 8 and 255) - base) / step).coerceIn(-most, most) })
        val tint = SplashImprintLook.lit(field)
        val mean = max((field.r + field.g + field.b) / 3, 0.2f)
        return SplashPixels(side, side, IntArray(tile.size) {
            val level = levels[it]
            fun part(tint: Float) = (tint * level + 0.5f).toInt()
            if (level > 0) part(tint.r) or (part(tint.g) shl 8) or (part(tint.b) shl 16) else min(-level / mean + 0.5f, 255f).toInt() shl 24
        })
    }

    /** Without their mean over 21 pixels each way, across the tile's edges: a patch a little darker than the next would be found again too. */
    private fun fine(levels: FloatArray): FloatArray {
        val reach = 10
        val soft = levels.copyOf()
        val line = FloatArray(side)
        for ((step, next) in listOf(1 to side, side to 1)) for (row in 0 until side) {
            val at = row * next
            for (i in 0 until side) line[i] = soft[at + i * step]
            var sum = 0f
            for (i in -reach..reach) sum += line[i and side - 1]
            for (i in 0 until side) {
                soft[at + i * step] = sum / (2 * reach + 1)
                sum += line[i + reach + 1 and side - 1] - line[i - reach and side - 1]
            }
        }
        return FloatArray(levels.size) { levels[it] - soft[it] }
    }
}
