package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * How a message's sticker leaves by itself: a sheet of paper whose glue gives up (iPhone: NoticeStickerPaper.swift). A coarse
 * grid of points with stiffness, weight, damping and glue that breaks under load, solved at a fixed step.
 *
 * Solved once, off the main thread, while the sticker still lies flat; each frame then only reads the points. The same seed gives the same leaving.
 * Every sum here is in Swift's order: glue that breaks a step earlier makes another fall.
 */
class NoticePaper private constructor(
    /** x, y, z of every point, frame after frame, from the sheet's middle (y down, z toward the eye). */
    internal val points: FloatArray,
    /** Frame by frame: x, y, z of the sheet's middle. */
    internal val middle: FloatArray,
    /** Frame by frame: how high its highest point is. */
    internal val heights: FloatArray,
    /** Frame by frame: how many points still stick. */
    internal val glues: IntArray,
    /** The points as it lies. */
    internal val flat: FloatArray,
    /** When its last corner let go, in seconds from the start of the drying; 0 when it never did. */
    val free: Double,
) {
    internal val frames: Int get() = glues.size

    /** When it is off the screen, in seconds from the start of the drying. */
    val end: Double get() = (frames - 1) * FRAME

    fun height(at: Double): Float = heights[nearest(at)]

    fun glue(at: Double): Int = glues[nearest(at)]

    /** Puts x, y, z of every point, [at] seconds after it began to dry and [laid] of the way back to flat, into [out]. */
    fun points(at: Double, laid: Float, out: FloatArray) {
        val f = (at / FRAME - 1).coerceIn(0.0, (frames - 1).toDouble())
        val a = f.toInt()
        val b = min(a + 1, frames - 1)
        val part = (f - a).toFloat()
        for (k in 0 until COUNT * 3) {
            val from = points[a * COUNT * 3 + k]
            val here = from + (points[b * COUNT * 3 + k] - from) * part
            out[k] = if (laid == 0f) here else here + (flat[k] - here) * laid
        }
    }

    private fun nearest(at: Double) = (at / FRAME).coerceIn(1.0, frames.toDouble()).roundToInt() - 1

    companion object {
        const val COLUMNS = 33
        const val ROWS = 7
        const val COUNT = COLUMNS * ROWS

        /** It dries for this many seconds, the last part of its stay; then the glue fails. */
        const val DRIES = 1.3

        /** The area it is drawn on grows for the fall this many seconds before: a frame may be late then, and here it hardly moves. */
        const val ROOM_AHEAD = 0.2

        internal const val FRAME = 1.0 / 120
        internal const val MOST_FRAMES = 480

        /**
         * Null when [goOn] says no, which is asked before each frame, for a sheet without a size, and for one whose size is too much for the numbers.
         * [room]: from the sheet's middle down to the bottom of the screen.
         */
        fun solve(width: Float, height: Float, room: Float, mirrored: Boolean, seed: Long, goOn: () -> Boolean): NoticePaper? {
            if (!(width > 0 && height > 0)) return null
            val solver = NoticePaperSolver(width, height, mirrored, seed)
            val points = FloatArray(MOST_FRAMES * COUNT * 3)
            val middle = FloatArray(MOST_FRAMES * 3)
            val heights = FloatArray(MOST_FRAMES)
            val glues = IntArray(MOST_FRAMES)
            var frames = 0
            do {
                if (!goOn()) return null
                solver.frame()
                val top = solver.write(points, middle, heights, frames)
                if (top.isNaN()) return null
                glues[frames++] = solver.left
            } while (top <= room && frames < MOST_FRAMES)
            return NoticePaper(
                points.copyOf(frames * COUNT * 3), middle.copyOf(frames * 3), heights.copyOf(frames), glues.copyOf(frames), solver.flat(), solver.free
            )
        }
    }
}

/** The sheet while it is solved. x, y and z of a point lie in arrays of their own, so a step makes no objects. */
private class NoticePaperSolver(private val width: Float, height: Float, mirrored: Boolean, seed: Long) {
    var left = N
        private set
    var free = 0.0
        private set

    private var state = seed * -0x61c8864680b583ebL or 1

    private val hx = width / (NX - 1)
    private val hy = height / (NY - 1)

    // The points, the place each lies at, their speeds, where they were a step ago, and the sheet's normals.
    private val restX = FloatArray(N)
    private val restY = FloatArray(N)
    private val x: FloatArray
    private val y: FloatArray
    private val z = FloatArray(N)
    private val vx = FloatArray(N)
    private val vy = FloatArray(N)
    private val vz = FloatArray(N)
    private val wasX = FloatArray(N)
    private val wasY = FloatArray(N)
    private val wasZ = FloatArray(N)
    private val normalX = FloatArray(N)
    private val normalY = FloatArray(N)
    private val normalZ = FloatArray(N) { 1f }

    // How much of each of the three dry places a point has; its glue.
    private val dry = Array(3) { FloatArray(N) }
    private val patch = FloatArray(N)
    private val lift = FloatArray(N)
    private val slide = FloatArray(N)
    private val rim = BooleanArray(N)
    private val dried = BooleanArray(N)
    private val stuck = BooleanArray(N) { true }
    private val worn = FloatArray(N)
    private val loose = FloatArray(N)
    private val gone = IntArray(N)

    private val waysX = FloatArray(3)
    private val waysY = FloatArray(3)
    private val dryings: List<Curls>
    private val lazy: Float
    private val twist: Float
    private val hold: Float
    private val gustX: Float
    private val gustY: Float
    private val last = if (mirrored) NX - 1 else 0

    private val diagonal = sqrt(hx * hx + hy * hy)
    private val giveX: Float
    private val giveY: Float
    private val giveShear = SHEAR / (DT * DT)
    private val giveGlue = 1 / (1 + GLUE_GIVE / (DT * DT))
    private var time = 0f
    private var alone = 0f

    /** The curl comes in small uneven steps. */
    private class Curls(val at: FloatArray, val share: FloatArray)

    init {
        // It goes first where the words end, and holds last where they begin.
        val far = if (mirrored) -1f else 1f
        val halfX = 0.5f * width
        val halfY = 0.5f * height
        val firstY = if (random(0f, 1f) < 0.65f) -1f else 1f
        val near = random(0f, 1f) < 0.7f
        val secondX = if (near) far else -far
        val secondY = if (near) -firstY else 1f
        // And a stretch of one long edge, somewhere along it.
        val edgeX = far * random(-0.24f, 0.16f) * width
        val edgeY = if (random(0f, 1f) < 0.5f) -1f else 1f
        slope(0, far, firstY)
        slope(1, secondX, secondY)
        waysY[2] = edgeY
        dryings = listOf(curls(5, 0f, 0.85f, 1f), curls(4, 0.18f, 0.7f, 0.85f), curls(3, 0.25f, 0.55f, 1.3f))
        lazy = LOOSE_CURL * random(0.8f, 1.25f)
        twist = random(-0.35f, 0.35f)
        hold = HOLDS * random(0.8f, 1.18f) * G
        gustX = random(0f, 6.28f)
        gustY = random(0f, 6.28f)

        // Spread unevenly along it too, so the peel hurries and hesitates.
        val spread = FloatArray(NX) { sqrt(uneven()) }
        val from = FloatArray(3)
        val close = FloatArray(3)
        for (j in 0 until NY) for (i in 0 until NX) {
            val k = j * NX + i
            val qx = i * hx - halfX
            val qy = j * hy - halfY
            restX[k] = qx
            restY[k] = qy
            // How far each of the three is.
            from[0] = (far * halfX - qx) * waysX[0] + (firstY * halfY - qy) * waysY[0]
            from[1] = (secondX * halfX - qx) * waysX[1] + (secondY * halfY - qy) * waysY[1]
            val aside = abs(qx - edgeX) / 55
            from[2] = halfY - edgeY * qy + aside * aside * 14
            for (c in 0 until 3) {
                dry[c][k] = min(max(1 - from[c] / DRY_REACH[c], 0f), 1f)
                close[c] = min(max(from[c] / TIRED_REACH[c], 0f), 1f)
            }
            patch[k] = uneven() * spread[i]
            val tired = min(min(0.22f + 0.78f * close[0], 0.24f + 0.76f * close[1]), 0.12f + 0.88f * close[2])
            lift[k] = LIFTS * G * patch[k] * (1.05f - 0.1f * (0.5f + far * qx / width)) * tired
            slide[k] = SLIDES * G * patch[k]
            dried[k] = min(min(close[0], close[1]), close[2]) < 0.8f
            rim[k] = (i == 0 || j == 0 || i == NX - 1 || j == NY - 1) && min(min(from[0], from[1]), from[2]) < 22
        }
        x = restX.copyOf()
        y = restY.copyOf()
        val bends = 4 * G * power(STIFF, 3)
        giveX = power(hx, 4) / (bends * DT * DT)
        giveY = power(hy, 4) / (bends * DT * DT)
    }

    private fun random(a: Float, b: Float): Float {
        state = state * 6364136223846793005L + 1442695040888963407L
        return a + (b - a) * ((state ushr 40) and 0xFFFF).toFloat() / 65535
    }

    private fun uneven(): Float {
        val size = sqrt(-2 * PaperMath.log(max(random(0f, 1f), 1e-4f)))
        return PaperMath.exp(0.38f * size * PaperMath.cos(random(0f, 2 * PaperMath.PI)))
    }

    private fun slope(way: Int, cornerX: Float, cornerY: Float) {
        val a = random(0.75f, 1.10f)
        waysX[way] = PaperMath.cos(a) * cornerX
        waysY[way] = PaperMath.sin(a) * cornerY
    }

    private fun curls(k: Int, from: Float, span: Float, whole: Float): Curls {
        val at = FloatArray(k) { from + random(0f, span) }
        at.sort()
        val share = FloatArray(k) { random(0.6f, 1.4f) }
        var sum = 0f
        for (s in share) sum += s
        return Curls(FloatArray(k) { if (it == 0 && from == 0f) 0f else at[it] * DRIES }, FloatArray(k) { whole * share[it] / sum })
    }

    fun flat() = FloatArray(N * 3) { if (it % 3 == 0) restX[it / 3] else if (it % 3 == 1) restY[it / 3] else 0f }

    fun frame() = repeat(STEPS) { step() }

    /** Writes what frame [at] looks like, and returns how high on the screen its topmost point is, or NaN once a point is nowhere. */
    fun write(points: FloatArray, middle: FloatArray, heights: FloatArray, at: Int): Float {
        var sumX = 0f
        var sumY = 0f
        var sumZ = 0f
        var high = 0f
        var top = Float.POSITIVE_INFINITY
        var p = at * N * 3
        for (k in 0 until N) {
            points[p++] = x[k]
            points[p++] = y[k]
            points[p++] = z[k]
            sumX += x[k]
            sumY += y[k]
            sumZ += z[k]
            high = max(high, z[k])
            top = min(top, y[k])
        }
        middle[at * 3] = sumX / N
        middle[at * 3 + 1] = sumY / N
        middle[at * 3 + 2] = sumZ / N
        heights[at] = high
        return if ((sumX + sumY + sumZ).isFinite()) top else Float.NaN
    }

    private fun step() {
        time += DT
        val late = time - DRIES
        move(late)
        curl()
        for (j in 0 until NY - 1) for (i in 0 until NX - 1) {
            val k = j * NX + i
            keep(k, k + NX + 1, diagonal, giveShear)
            keep(k + 1, k + NX, diagonal, giveShear)
        }
        for (k in 0 until N - NX) keep(k, k + NX, hy, 0f)
        // Both ways along the sheet by turns: one way alone would drag it.
        for (j in 0 until NY) {
            for (i in 0 until NX - 1 step 2) keep(j * NX + i, j * NX + i + 1, hx, 0f)
            for (i in 1 until NX - 1 step 2) keep(j * NX + i, j * NX + i + 1, hx, 0f)
        }
        stick(late)
        calm()
    }

    /** Weight and air. */
    private fun move(late: Float) {
        val airX = if (late > 0) DRAUGHT * PaperMath.sin(5 * time + gustX) else 0f
        val airZ = if (late > 0) DRAUGHT * PaperMath.sin(7 * time + gustY) else 0f
        for (j in 0 until NY) for (i in 0 until NX) {
            val k = j * NX + i
            val right = j * NX + min(i + 1, NX - 1)
            val before = j * NX + max(i - 1, 0)
            val below = min(j + 1, NY - 1) * NX + i
            val above = max(j - 1, 0) * NX + i
            val ax = x[right] - x[before]
            val ay = y[right] - y[before]
            val az = z[right] - z[before]
            val dx = x[below] - x[above]
            val dy = y[below] - y[above]
            val dz = z[below] - z[above]
            val crossX = PaperMath.fused(ay, dz, -(az * dy))
            val crossY = PaperMath.fused(az, dx, -(ax * dz))
            val crossZ = PaperMath.fused(ax, dy, -(ay * dx))
            val one = PaperMath.inverseRoot(crossX * crossX + crossY * crossY + crossZ * crossZ)
            normalX[k] = crossX * one
            normalY[k] = crossY * one
            normalZ[k] = crossZ * one
            val throughX = vx[k] - airX
            val throughY = vy[k]
            val throughZ = vz[k] - airZ
            val broad = throughX * normalX[k] + throughY * normalY[k] + throughZ * normalZ[k]
            val push = BROAD * abs(broad) * broad
            vx[k] += (0f - push * normalX[k] - ALONG * throughX) * DT
            vy[k] += (G - push * normalY[k] - ALONG * throughY) * DT
            vz[k] += (0f - push * normalZ[k] - ALONG * throughZ) * DT
            wasX[k] = x[k]
            wasY[k] = y[k]
            wasZ[k] = z[k]
        }
        for (k in 0 until N) {
            x[k] += vx[k] * DT
            y[k] += vy[k] * DT
            z[k] += vz[k] * DT
            if (!stuck[k]) loose[k] = min(loose[k] + DT / 0.12f, 1f)
        }
    }

    /** Dry corners curl tightly, loose paper lazily. */
    private fun curl() {
        val one = curled(0)
        val two = curled(1)
        val three = curled(2)
        for (k in 0 until N) {
            val i = k % NX
            val j = k / NX
            val a = one * dry[0][k]
            val b = two * dry[1][k]
            val c = three * dry[2][k]
            val down = j.toFloat() / (NY - 1) * 2 - 1
            if (i > 0 && i < NX - 1) {
                bend(k - 1, k, k + 1, a * waysX[0] * waysX[0] + b * waysX[1] * waysX[1] + loose[k] * lazy * (1 + twist * down), hx, giveX)
            }
            if (j > 0 && j < NY - 1) {
                bend(k - NX, k, k + NX, a * waysY[0] * waysY[0] + b * waysY[1] * waysY[1] + c + loose[k] * lazy * 0.25f, hy, giveY)
            }
        }
    }

    private fun curled(way: Int): Float {
        val curls = dryings[way]
        var sum = 0f
        for (s in curls.at.indices) sum += curls.share[s] * min(max((time - curls.at[s]) / 0.09f, 0f), 1f)
        return sum * DRY_CURL
    }

    /** Two points stay as far apart as the paper between them is long. */
    private fun keep(a: Int, b: Int, length: Float, give: Float) {
        val dx = x[b] - x[a]
        val dy = y[b] - y[a]
        val dz = z[b] - z[a]
        val l = sqrt(dx * dx + dy * dy + dz * dz)
        val share = (l - length) / ((l + 1e-6f) * (2 + give))
        x[a] += share * dx
        y[a] += share * dy
        z[a] += share * dz
        x[b] -= share * dx
        y[b] -= share * dy
        z[b] -= share * dz
    }

    /** Three in a row want the curl the paper has there. */
    private fun bend(a: Int, b: Int, c: Int, curl: Float, h: Float, give: Float) {
        val out = curl * h * h * 0.5f
        val offX = (0.5f * (x[a] + x[c]) - x[b] - normalX[b] * out) / (1.5f + give)
        val offY = (0.5f * (y[a] + y[c]) - y[b] - normalY[b] * out) / (1.5f + give)
        val offZ = (0.5f * (z[a] + z[c]) - z[b] - normalZ[b] * out) / (1.5f + give)
        x[a] -= 0.5f * offX
        y[a] -= 0.5f * offY
        z[a] -= 0.5f * offZ
        x[c] -= 0.5f * offX
        y[c] -= 0.5f * offY
        z[c] -= 0.5f * offZ
        x[b] += offX
        y[b] += offY
        z[b] += offZ
    }

    /** The glue holds, wears and breaks. */
    private fun stick(late: Float) {
        var count = 0
        // The more of it hangs, the harder it pulls at what still holds: the peel runs away.
        val hangs = (N - left).toFloat() / N
        val gives = GIVES * (1 + URGES * power(hangs, 3) + LAST * power(hangs, 8))
        for (k in 0 until N) {
            if (stuck[k]) {
                x[k] -= (x[k] - restX[k]) * giveGlue
                y[k] -= (y[k] - restY[k]) * giveGlue
                z[k] -= z[k] * giveGlue
                val offX = x[k] - restX[k]
                val offY = y[k] - restY[k]
                val up = abs(z[k]) / GLUE_GIVE
                val aside = sqrt(offX * offX + offY * offY) / GLUE_GIVE
                if (k == last) {
                    if (left == 1) {
                        alone += DT
                        if (aside > hold || alone > TIRES) gone[count++] = k
                    }
                    continue
                }
                // Only the line where it is already loose gives, and the edge at a dry corner. Until it all fails, only where it has dried.
                if (!(rim[k] || isOpen(k)) || !(late > 0 || dried[k])) continue
                val load = up / lift[k] + aside / slide[k]
                if (late > 0) worn[k] += gives * DT * (1 + load) * (1 + load) * min(late / 0.1f, 1f)
                if (load > 1 || worn[k] > patch[k]) gone[count++] = k
            }
            // The page is behind it.
            z[k] = max(z[k], 0f)
        }
        for (g in 0 until count) stuck[gone[g]] = false
        left -= count
        if (left == 0 && free == 0.0) free = time.toDouble()
    }

    /** A neighbour is loose. */
    private fun isOpen(k: Int): Boolean {
        val i = k % NX
        val j = k / NX
        return (i > 0 && !stuck[k - 1]) || (i < NX - 1 && !stuck[k + 1]) || (j > 0 && !stuck[k - NX]) || (j < NY - 1 && !stuck[k + NX])
    }

    /** The paper's own damping takes the shiver out of a bend, not the speed of a fall. */
    private fun calm() {
        calm(vx, x, wasX)
        calm(vy, y, wasY)
        calm(vz, z, wasZ)
    }

    private val speed = FloatArray(N)

    private fun calm(v: FloatArray, now: FloatArray, was: FloatArray) {
        for (k in 0 until N) speed[k] = (now[k] - was[k]) / DT
        for (j in 0 until NY) for (i in 0 until NX) {
            val k = j * NX + i
            var s = 0f
            if (i > 0 && i < NX - 1) s += speed[k - 1] + speed[k + 1] - 2 * speed[k]
            if (j > 0 && j < NY - 1) s += speed[k - NX] + speed[k + NX] - 2 * speed[k]
            v[k] = (speed[k] + DAMPING * s) * (if (stuck[k]) 1 - 60 * DT else 1f)
        }
    }

    // Lengths in points, times in seconds, loads in weights of one grid point.
    private companion object {
        const val NX = NoticePaper.COLUMNS
        const val NY = NoticePaper.ROWS
        const val N = NoticePaper.COUNT
        const val STEPS = 8
        const val DT = NoticePaper.FRAME.toFloat() / STEPS
        const val DRIES = NoticePaper.DRIES.toFloat()

        /** A phone's true gravity would take a sheet off the screen in 0.17 s: this is a sheet as large as it looks. */
        const val G = 3300f

        /** How far a strip of it stands out before its own weight bends it down. */
        const val STIFF = 95f

        /** The air: on its broad side by the square of its speed, along it a little, and never still. */
        const val BROAD = 0.0045f
        const val ALONG = 1.05f
        const val DRAUGHT = 190f

        /** The glue: how soft, how strong against lifting and sliding, how fast it gives when loaded. */
        const val GLUE_GIVE = 2.5e-5f
        const val LIFTS = 9f
        const val SLIDES = 60f
        const val GIVES = 4.6f

        /** How much faster it gives the more of it hangs, and the last of it. */
        const val URGES = 38f
        const val LAST = 150f

        /** What the last corner holds, in weights of one point: more than the sheet's, so it swings. */
        const val HOLDS = 265f

        /** However softly it swings, that corner is tired after this long. */
        const val TIRES = 0.45f

        /** How tightly a dry corner curls, how far in, and how lazily all loose paper does. */
        const val DRY_CURL = 1f / 30
        const val LOOSE_CURL = 1f / 170
        val DRY_REACH = floatArrayOf(56f, 48f, 38f)

        /** How far in the glue at a dry corner is weak. */
        val TIRED_REACH = floatArrayOf(52f, 42f, 34f)
        const val SHEAR = 4e-7f
        const val DAMPING = 0.05f

        fun power(v: Float, times: Int): Float {
            var out = 1.0
            repeat(times) { out *= v }
            return out.toFloat()
        }
    }
}

/**
 * Where the last bit is a library's or the processor's. The cross product and the root are the iPhone's to the bit: with plain ones, one of 76 leavings let go
 * half a frame later and fell another way. Its sines and powers differ in rare last bits, which moves no point by half a point. `StrictMath` has the same bits on every phone.
 */
internal object PaperMath {
    /** Swift's `Float.pi` is rounded toward zero, Kotlin's to the nearest. */
    const val PI = 3.1415925f

    fun sin(v: Float) = StrictMath.sin(v.toDouble()).toFloat()
    fun cos(v: Float) = StrictMath.cos(v.toDouble()).toFloat()
    fun exp(v: Float) = StrictMath.exp(v.toDouble()).toFloat()
    fun log(v: Float) = StrictMath.log(v.toDouble()).toFloat()

    /** a * b + c, rounded once: the iPhone's cross product is made of these. */
    fun fused(a: Float, b: Float, c: Float) = (a.toDouble() * b + c).toFloat()

    /** 1 / sqrt(v) as `simd_normalize` has it: the processor's first guess, made better twice. Not always the nearest Float. */
    fun inverseRoot(v: Float): Float {
        val bits = v.toRawBits()
        val exponent = bits ushr 23
        val guess = GUESSES[(bits ushr 15 and 0xFF) or (exponent and 1 shl 8)]
        var r = Float.fromBits(((380 - exponent) / 2 shl 23) or (guess shl 15))
        repeat(2) { r *= fused(-v, r * r, 3f) / 2 }
        return r
    }

    /** The first guess's eight bits (Arm's FRSQRTE), by the last bit of the exponent and the first eight of the fraction. */
    private val GUESSES = IntArray(512) { at ->
        val a = if (at < 256) (at / 2 * 2 + 257) * 2 else (at - 256) / 2 * 2 + 257
        var b = 512
        while (a * (b + 1) * (b + 1) < 1 shl 28) b++
        (b + 1) / 2 and 0xFF
    }
}
