package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.LayoutPoint
import com.plainbrowser.core.browsercore.LayoutRect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The one light on Plain's paper: from the top left, in front of the sheet (iOS `PaperLight`). */
internal object PaperLight {
    private const val ambient = 0.55f
    private const val diffuse = 0.45f
    private val length = sqrt(0.35f * 0.35f + 0.55f * 0.55f + 0.75f * 0.75f)
    private val x = -0.35f / length
    private val y = -0.55f / length
    private val z = 0.75f / length

    /** The light on paper that rises by [slopeX] and [slopeY]: 1 on flat paper, more where it turns to the light. */
    fun lit(slopeX: Float, slopeY: Float): Float {
        val facing = (z - slopeX * x - slopeY * y) / sqrt(slopeX * slopeX + slopeY * slopeY + 1)
        return (ambient + diffuse * max(facing, 0f)) / (ambient + diffuse * z)
    }
}

/**
 * What the one light does to paper that a shape presses up from below (iOS `StartReliefArt`). Heights are floats from end to end: in 8 bits the walls
 * would have steps. So the shapes are filled here and not on a canvas. Never on the main thread.
 */
internal object ReliefArt {
    /** Room around a shape for its soft foot, in dp. */
    private const val margin = 12.0
    /** The walls' height in dp: small, a printer's press and not a button. */
    private const val depth = 6.4f / 3
    /** The imprint stands a little proud as the colour breaks through. The pictures are made there. */
    private const val peak = 1.22f

    /** What a shape presses into the paper, in dp of the part's own box, drawn in order. Level 1 is the height of the mark's ring. */
    sealed interface Stamp {
        /** Outlines that overlap run the same way round, a hole runs the other. */
        class Fill(val outlines: List<List<LayoutPoint>>, val level: Float) : Stamp

        /** A round hill. */
        class Dome(val center: LayoutPoint, val radius: Double, val foot: Float, val rise: Float) : Stamp
    }

    /** How an edge falls to the paper: the deviations of its blurs, in dp. */
    class Wall(val fine: Double, val soft: Double, val wide: Double) {
        companion object {
            val mark = Wall(fine = 0.5, soft = 4.0 / 3, wide = 3.0)
        }
    }

    class Part(val width: Double, val height: Double, val stamps: List<Stamp>, val wall: Wall) {
        /** What the pictures cover: the box and its margin, on whole pixels. */
        fun pictureFrame(scale: Double): LayoutRect {
            val edge = floor(-margin * scale) / scale
            return LayoutRect(edge, edge, ceil((width + margin) * scale) / scale - edge, ceil((height + margin) * scale) / scale - edge)
        }
    }

    fun interface Pixel {
        /** How far the paper turns away from the light, how far toward it, and how deep it lies in the foot of a wall. */
        fun lit(index: Int, under: Float, over: Float, foot: Float)
    }

    /** The light on [part], pixel by pixel. Flat paper is left out. [tile] is the sheet it lies on: a fibre that is lit is one that is seen. */
    fun light(part: Part, tile: IntArray, fibre: Float, scale: Double, pixel: Pixel) {
        val frame = part.pictureFrame(scale)
        val width = pixels(frame.width, scale)
        val height = pixels(frame.height, scale)
        val levels = levels(part, frame, width, height, scale)
        val fine = blurred(levels, width, height, part.wall.fine * scale)
        val soft = blurred(levels, width, height, part.wall.soft * scale)
        // The two wide ones on a quarter of the pixels: seven parts of the work in eight are saved and no eye finds the difference.
        val quarter = halved(levels, width, height)
        val far = blurredWide(quarter, width, height, part.wall.soft * 2.4 * scale)
        val around = blurredWide(quarter, width, height, part.wall.wide * scale)
        val h = levels
        for (i in h.indices) h[i] = 0.5f * fine[i] + 0.32f * soft[i] + 0.18f * far[i]

        val grain = grain(tile)
        val left = pixels(frame.x, scale)
        val top = pixels(frame.y, scale)
        // Slopes are heights over a pixel, so the walls' height is in pixels too.
        val steep = depth * scale.toFloat() * peak * 0.5f
        val stretched = fibre * peak
        for (y in 1 until height - 1) for (x in 1 until width - 1) {
            val i = y * width + x
            val near = around[i]
            if (near <= 0.002f && h[i] <= 0.002f) continue
            val pull = stretched * min(near * 1.6f, 1f)
            val row = (top + y and last) * side
            val column = left + x and last
            val slopeX = (h[i + 1] - h[i - 1]) * steep + (grain[row + (column + 1 and last)] - grain[row + (column - 1 and last)]) * pull
            val slopeY = (h[i + width] - h[i - width]) * steep +
                (grain[(top + y + 1 and last) * side + column] - grain[(top + y - 1 and last) * side + column]) * pull
            val lit = PaperLight.lit(slopeX, slopeY)
            pixel.lit(i, max(1 - lit, 0f), max(lit - 1, 0f), ((near - h[i]) * peak).coerceIn(0f, 1f) * 0.2f)
        }
    }

    fun pixels(length: Double, scale: Double): Int = floor(length * scale + 0.5).toInt()

    private const val side = PaperTexture.side
    private const val last = side - 1

    /** The paper's own grain as heights: an eighth of a height for one standard deviation. */
    private fun grain(tile: IntArray): FloatArray {
        val heights = FloatArray(tile.size) { ((tile[it] shr 16 and 255) + (tile[it] shr 8 and 255) + (tile[it] and 255)) / 3f }
        var sum = 0.0
        for (value in heights) sum += value
        val mean = (sum / heights.size).toFloat()
        var squares = 0.0
        for (value in heights) squares += (value - mean) * (value - mean)
        val strength = (0.125 / max(sqrt(squares / heights.size), 1e-6)).toFloat()
        for (i in heights.indices) heights[i] = (heights[i] - mean) * strength
        return heights
    }

    // --- Heights ---

    /** A round hill from its top to its foot, in the iPhone's steps: straight between them, so its foot is less steep than a ball's. */
    private val hill = DoubleArray(25) { sqrt(1 - it / 24.0 * (it / 24.0)) }

    private fun levels(part: Part, frame: LayoutRect, width: Int, height: Int, scale: Double): FloatArray {
        val field = FloatArray(width * height)
        val cover = Coverage(width, height)
        for (stamp in part.stamps) when (stamp) {
            is Stamp.Fill -> {
                for (outline in stamp.outlines) cover.add(outline, frame, scale)
                cover.fill(field, stamp.level)
            }
            is Stamp.Dome -> {
                val x0 = (stamp.center.x - frame.x) * scale
                val y0 = (stamp.center.y - frame.y) * scale
                val radius = stamp.radius * scale
                for (y in floor(y0 - radius).toInt()..ceil(y0 + radius).toInt()) for (x in floor(x0 - radius).toInt()..ceil(x0 + radius).toInt()) {
                    val dx = (x + 0.5 - x0) / radius
                    val dy = (y + 0.5 - y0) / radius
                    val at = sqrt(dx * dx + dy * dy) * hill.lastIndex
                    if (at > hill.lastIndex) continue
                    val step = min(at.toInt(), hill.lastIndex - 1)
                    field[y * width + x] = stamp.foot + stamp.rise * (hill[step] + (hill[step + 1] - hill[step]) * (at - step)).toFloat()
                }
            }
        }
        return field
    }

    /** How much of each pixel some outlines cover, exactly. Each edge adds its signed area to the pixels right of it. */
    private class Coverage(private val width: Int, private val height: Int) {
        // Two more in each row: an edge may write one past its pixel.
        private val row = width + 2
        private val areas = FloatArray(row * height)

        fun add(outline: List<LayoutPoint>, frame: LayoutRect, scale: Double) {
            var from = outline.last()
            for (to in outline) {
                edge((from.x - frame.x) * scale, (from.y - frame.y) * scale, (to.x - frame.x) * scale, (to.y - frame.y) * scale)
                from = to
            }
        }

        private fun edge(fromX: Double, fromY: Double, toX: Double, toY: Double) {
            if (fromY == toY) return
            val sign = if (fromY < toY) 1 else -1
            val top = min(fromY, toY)
            val bottom = max(fromY, toY)
            val run = (toX - fromX) / (toY - fromY)
            var x = if (fromY < toY) fromX else toX
            for (y in top.toInt() until min(ceil(bottom).toInt(), height)) {
                val high = min(y + 1.0, bottom) - max(y.toDouble(), top)
                val next = x + run * high
                span(y * row, min(x, next), max(x, next), high * sign)
                x = next
            }
        }

        /** The part of an edge within one row of pixels: from [x0] to [x1], [area] high. */
        private fun span(at: Int, x0: Double, x1: Double, area: Double) {
            val first = x0.toInt()
            val end = ceil(x1).toInt()
            if (end <= first + 1) {
                val right = (x0 + x1) / 2 - first
                areas[at + first] += (area * (1 - right)).toFloat()
                areas[at + first + 1] += (area * right).toFloat()
                return
            }
            // The share of the row that lies right of the edge, up to and with each pixel.
            var before = 0.0
            for (pixel in first until end) {
                val a = max(x0, pixel.toDouble())
                val b = min(x1, pixel + 1.0)
                val passed = (b - a) / (x1 - x0)
                val full = (a - x0) / (x1 - x0)
                val covered = full + passed * (1 - ((a + b) / 2 - pixel))
                areas[at + pixel] += (area * (covered - before)).toFloat()
                before = covered
            }
            areas[at + end] += (area * (1 - before)).toFloat()
        }

        /** Lays [level] over [field] where the outlines are, and forgets them. */
        fun fill(field: FloatArray, level: Float) {
            for (y in 0 until height) {
                var sum = 0f
                for (x in 0 until width) {
                    sum += areas[y * row + x]
                    val share = min(abs(sum), 1f)
                    // What is left of a sum that came back to nothing.
                    if (share > 1e-5f) field[y * width + x] += (level - field[y * width + x]) * share
                }
            }
            areas.fill(0f)
        }
    }

    /** A Gaussian blur, [sigma] in pixels. Nothing lies past the edges: the margin is as wide as the widest blur reaches. */
    private fun blurred(field: FloatArray, width: Int, height: Int, sigma: Double): FloatArray {
        val reach = max(1, ceil(sigma * 3).toInt())
        val weights = FloatArray(reach + 1) { exp(-(it * it) / (2 * sigma * sigma)).toFloat() }
        val sum = 2 * weights.sum() - weights[0]
        for (i in weights.indices) weights[i] /= sum
        // Whole rows at a time, one weight after another: loops that the compiler turns into vector code.
        val across = FloatArray(field.size)
        val line = FloatArray(width + 2 * reach)
        for (y in 0 until height) {
            field.copyInto(line, reach, y * width, (y + 1) * width)
            val row = y * width
            for (i in 0 until width) across[row + i] = weights[0] * line[reach + i]
            for (d in 1..reach) {
                val weight = weights[d]
                val before = reach - d
                val after = reach + d
                for (i in 0 until width) across[row + i] += weight * (line[before + i] + line[after + i])
            }
        }
        val out = FloatArray(field.size)
        for (y in 0 until height) {
            val row = y * width
            for (i in row until row + width) out[i] = weights[0] * across[i]
            for (d in 1..reach) {
                val weight = weights[d]
                val shift = d * width
                if (y >= d) for (i in row until row + width) out[i] += weight * across[i - shift]
                if (y + d < height) for (i in row until row + width) out[i] += weight * across[i + shift]
            }
        }
        return out
    }

    /** The means of two by two pixels. */
    private fun halved(field: FloatArray, width: Int, height: Int): FloatArray {
        val half = (width + 1) / 2
        val out = FloatArray(half * ((height + 1) / 2))
        for (y in 0 until height) for (x in 0 until width) out[y / 2 * half + x / 2] += field[y * width + x] / 4
        return out
    }

    /** A blur of the whole field from [quarter]. */
    private fun blurredWide(quarter: FloatArray, width: Int, height: Int, sigma: Double): FloatArray {
        val half = (width + 1) / 2
        val rows = (height + 1) / 2
        val soft = blurred(quarter, half, rows, sigma / 2)
        val out = FloatArray(width * height)
        for (y in 0 until height) {
            // Three parts of the nearer mean and one of the next.
            val near = y / 2 * half
            val next = (y / 2 + (y and 1) * 2 - 1).coerceIn(0, rows - 1) * half
            for (x in 0 until width) {
                val beside = (x / 2 + (x and 1) * 2 - 1).coerceIn(0, half - 1)
                out[y * width + x] = (9 * soft[near + x / 2] + 3 * soft[near + beside] + 3 * soft[next + x / 2] + soft[next + beside]) / 16
            }
        }
        return out
    }
}
