package com.plainbrowser.ui.designsystem

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The fine paper under Plain's paper surfaces: one seamless, opaque tile, drawn in code by the iPhone's recipe and with its seeds, so both
 * phones show the same sheet. Three faint layers are added to the paper's colour: formation (soft cloudiness, like pulp settling unevenly), tooth
 * (fine grain at the size of a pixel) and fibres (short, thin, gently curved strands). Every layer wraps around the tile's edges.
 */
object PaperTexture {
    enum class Sheet { Day, Night, Coal }

    /** The tile's side in pixels. */
    const val side = 256

    /** The recipe of one sheet. Strengths are in steps of an 8-bit colour. */
    private class Recipe(
        val base: Rgb,
        /** How much each channel moves with a step. */
        val channel: Rgb,
        /** The standard deviation of the two noises. */
        val formation: Double, val tooth: Double,
        /** Fibres on a tile, a square number so that the grid they start on is full. */
        val fibres: Int,
        /** From, to; below zero darkens. */
        val strength: Pair<Double, Double>,
        /** The share of fibres that go the other way. */
        val contrary: Double,
    )

    /** A colour in 8-bit steps, with fractions. */
    class Rgb(val r: Double, val g: Double, val b: Double)

    private fun recipe(sheet: Sheet) = when (sheet) {
        Sheet.Day -> Recipe(Rgb(255.0, 246.0, 230.0), Rgb(0.45, 1.0, 1.2), 0.45, 2.2, 625, -5.2 to -2.05, 0.4)
        Sheet.Night -> Recipe(Rgb(10.0, 33.0, 51.0), Rgb(0.75, 0.9, 1.0), 0.28, 1.1, 529, 1.98 to 4.25, 0.25)
        Sheet.Coal -> Recipe(Rgb(18.0, 18.0, 18.0), Rgb(1.0, 1.0, 1.0), 0.2, 1.7, 676, 3.2 to 5.2, 0.2)
    }

    /** The tile, row by row, as Android's colours. A few milliseconds of work: never on the main thread. [dyed]: the same paper in another colour. */
    fun pixels(sheet: Sheet, dyed: Rgb? = null): IntArray {
        val recipe = recipe(sheet)
        val base = dyed ?: recipe.base
        // Coal shares night's seed: the same sheet of paper, dyed black.
        val random = SplitMix(if (sheet == Sheet.Day) 0x5041_5045_5201 else 0x4E49_4748_5401)
        val coarse = normalized(valueNoise(16, random), 0.6)
        val fine = normalized(valueNoise(8, random), 0.4)
        val formation = DoubleArray(coarse.size) { coarse[it] + fine[it] }
        val tooth = normalized(softGrain(random), 1.0)
        val fibres = fibreField(recipe, random)
        val formationScale = recipe.formation / max(deviation(formation), 1e-9)
        return IntArray(side * side) { i ->
            val level = formation[i] * formationScale + tooth[i] * recipe.tooth + fibres[i]
            // A dither of one step either way hides the 8-bit steps of the gentle formation.
            val dither = random.unit() - random.unit()
            (0xFF shl 24) or (channel(base.r + level * recipe.channel.r + dither) shl 16) or
                (channel(base.g + level * recipe.channel.g + dither) shl 8) or channel(base.b + level * recipe.channel.b + dither)
        }
    }

    // --- Layers ---

    /** Smooth noise on a lattice of squares of [cell] pixels that wraps at the tile's edge. */
    private fun valueNoise(cell: Int, random: SplitMix): DoubleArray {
        val cells = side / cell
        val lattice = DoubleArray(cells * cells) { random.unit() * 2 - 1 }
        return DoubleArray(side * side) { i ->
            val fy = (i / side).toDouble() / cell
            val fx = (i % side).toDouble() / cell
            val y0 = fy.toInt() % cells
            val x0 = fx.toInt() % cells
            val y1 = (y0 + 1) % cells
            val x1 = (x0 + 1) % cells
            val tx = smooth(fx - fx.toInt())
            val top = lerp(lattice[y0 * cells + x0], lattice[y0 * cells + x1], tx)
            val bottom = lerp(lattice[y1 * cells + x0], lattice[y1 * cells + x1], tx)
            lerp(top, bottom, smooth(fy - fy.toInt()))
        }
    }

    /** White noise softened by a wrapping 1 2 1 blur both ways: it reads as tooth instead of digital static. */
    private fun softGrain(random: SplitMix): DoubleArray {
        val n = side
        val white = DoubleArray(n * n) { random.unit() * 2 - 1 }
        val rows = DoubleArray(n * n) {
            val y = it / n
            val x = it % n
            (white[y * n + (x + n - 1) % n] + 2 * white[it] + white[y * n + (x + 1) % n]) / 4
        }
        return DoubleArray(n * n) {
            val y = it / n
            val x = it % n
            (rows[(y + n - 1) % n * n + x] + 2 * rows[it] + rows[(y + 1) % n * n + x]) / 4
        }
    }

    /** Short, gently curving strands, already in steps of colour. */
    private fun fibreField(recipe: Recipe, random: SplitMix): DoubleArray {
        val n = side
        val field = DoubleArray(n * n)
        // They start on a jittered grid: even spacing leaves no cluster for the eye to find again one tile over.
        val grid = ceil(sqrt(recipe.fibres.toDouble())).toInt()
        val cell = n.toDouble() / grid
        val (from, to) = recipe.strength
        for (index in 0 until recipe.fibres) {
            var x = (index % grid + random.unit()) * cell
            var y = (index / grid + random.unit()) * cell
            var angle = random.unit() * 2 * PI
            // 8 to 32 pixels, mostly short: a long one is the one the eye finds again.
            val length = 8 + 24 * random.unit().let { it * it }
            var strength = from + random.unit() * (to - from)
            if (random.unit() < recipe.contrary) strength *= -0.6
            val bend = (random.unit() - 0.5) * 0.036
            var travelled = 0.0
            while (travelled < length) {
                // They fade in and out at their ends.
                splat(field, x, y, strength * sin(travelled / length * PI))
                angle += bend + (random.unit() - 0.5) * 0.15
                x += cos(angle) * 0.5
                y += sin(angle) * 0.5
                travelled += 0.5
            }
        }
        // Where strands gather the field has a soft cloud that repeats with the tile. A wide blur taken away leaves the strands alone.
        val cloud = boxBlur(boxBlur(field, 12), 12)
        return DoubleArray(n * n) { field[it] - cloud[it] }
    }

    private fun splat(field: DoubleArray, x: Double, y: Double, amount: Double) {
        val fx = floor(x)
        val fy = floor(y)
        val tx = x - fx
        val ty = y - fy
        val x0 = wrap(fx.toInt())
        val y0 = wrap(fy.toInt())
        val x1 = wrap(x0 + 1)
        val y1 = wrap(y0 + 1)
        field[y0 * side + x0] += amount * (1 - tx) * (1 - ty)
        field[y0 * side + x1] += amount * tx * (1 - ty)
        field[y1 * side + x0] += amount * (1 - tx) * ty
        field[y1 * side + x1] += amount * tx * ty
    }

    // --- Helpers ---

    /** A box blur both ways, wrapping at the tile's edges. */
    private fun boxBlur(values: DoubleArray, radius: Int): DoubleArray {
        val n = side
        val width = (2 * radius + 1).toDouble()
        val rows = DoubleArray(n * n)
        for (y in 0 until n) {
            var sum = 0.0
            for (dx in -radius..radius) sum += values[y * n + wrap(dx)]
            for (x in 0 until n) {
                rows[y * n + x] = sum / width
                sum += values[y * n + wrap(x + radius + 1)] - values[y * n + wrap(x - radius)]
            }
        }
        val out = DoubleArray(n * n)
        for (x in 0 until n) {
            var sum = 0.0
            for (dy in -radius..radius) sum += rows[wrap(dy) * n + x]
            for (y in 0 until n) {
                out[y * n + x] = sum / width
                sum += rows[wrap(y + radius + 1) * n + x] - rows[wrap(y - radius) * n + x]
            }
        }
        return out
    }

    private fun deviation(values: DoubleArray): Double {
        val mean = values.sum() / values.size
        var sum = 0.0
        for (value in values) sum += (value - mean) * (value - mean)
        return sqrt(sum / values.size)
    }

    /** The values around zero with a standard deviation of [weight]. */
    private fun normalized(values: DoubleArray, weight: Double): DoubleArray {
        val mean = values.sum() / values.size
        val centered = DoubleArray(values.size) { values[it] - mean }
        val deviation = max(deviation(centered), 1e-9)
        return DoubleArray(values.size) { centered[it] / deviation * weight }
    }

    private fun wrap(i: Int) = ((i % side) + side) % side
    private fun smooth(t: Double) = t * t * (3 - 2 * t)
    private fun lerp(a: Double, b: Double, t: Double) = a + (b - a) * t
    private fun channel(value: Double) = floor(value + 0.5).toInt().coerceIn(0, 255)

    /** SplitMix64: small, fast, and the same numbers for a seed on every phone. */
    internal class SplitMix(private var state: Long) {
        fun next(): Long {
            state += -0x61C8_8646_80B5_83EBL
            var z = state
            z = (z xor (z ushr 30)) * -0x40A7_B892_E31B_1A47L
            z = (z xor (z ushr 27)) * -0x6B2F_B644_ECCE_EE15L
            return z xor (z ushr 31)
        }

        /** From 0 up to, but never, 1. */
        fun unit(): Double = (next() ushr 11).toDouble() / (1L shl 53)
    }
}
