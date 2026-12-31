package com.plainbrowser.spike.eye

import android.annotation.SuppressLint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.Surface
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Looks at the phone's screen from outside both engines and both apps: a small mirror of the display, every frame that the system puts
 * together. Runs as the shell (`app_process`), so it asks for no permission and leaves nothing installed.
 *
 * A line for each frame: `F <time the frame was put together> <time it was read> <marks seen> <colours of the page area> <shares>`, times
 * in nanoseconds of the uptime clock. A share says how much of an area, in thousandths, has the area's colour. The areas come in on a
 * line of the standard input, `x0,y0,x1,y1,<red>,<green>,<blue>,<tolerance>` each, in pixels of the mirror; `areas <count>` answers.
 * The eye ends when its standard input does.
 *
 * `columns <x>,<x>... <x>,<y>` asks for another kind of line until the next areas come: `L <time> <time> <colour at the last point> <column>;<column>`,
 * each column from top to bottom as `<y>=<colour>`, a new one wherever the colour changes. So the place of an edge is known in every frame. A third word says by how much of 255 a colour must differ to be another one.
 */
object Eye {
    private val ACROSS = intArrayOf(5, 30, 50, 70, 95)
    private val DOWN = intArrayOf(40, 60, 85)       // clear of the bars and of the mark at 47%
    private const val ROWS = 3                       // a mark is about 40 rows high in the mirror
    private const val SAMPLES = 2_500                // of one area, at most: a frame must be read long before the next one
    private const val OTHER = 24                      // of 255, in one of the three: another colour begins
    private const val MOST = 160                      // changes in one column: text would give more, and is cut there
    @Volatile private var areas = emptyList<IntArray>()
    @Volatile private var columns = IntArray(0)
    @Volatile private var corner = IntArray(2)
    @Volatile private var other = OTHER

    @SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi")
    @JvmStatic fun main(words: Array<String>) {
        val (width, height) = words.map(String::toInt)
        @Suppress("DEPRECATION") Looper.prepareMainLooper()     // nothing else makes one here
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 4)
        reader.setOnImageAvailableListener({ while (true) (it.acquireNextImage() ?: break).use(::look) }, Handler(Looper.getMainLooper()))
        // The call that screen mirrors over adb use: hidden, and allowed for the shell alone.
        DisplayManager::class.java.getMethod("createVirtualDisplay", String::class.java, Int::class.java, Int::class.java, Int::class.java, Surface::class.java)
            .invoke(null, "plain-eye", width, height, 0, reader.surface) ?: error("no mirror of the display")
        println("ready")
        thread {
            for (line in System.`in`.bufferedReader().lineSequence()) {
                if (line.startsWith("columns ")) {
                    val words = line.removePrefix("columns ").split(' ').map { it.split(',').map(String::toInt).toIntArray() }
                    val (across, point) = words
                    other = words.getOrNull(2)?.single() ?: OTHER
                    corner = point
                    columns = across
                    println("columns ${across.size}")
                    continue
                }
                columns = IntArray(0)
                areas = line.split(' ').filter { it.isNotEmpty() }.map { area -> area.split(',').map(String::toInt).toIntArray() }
                println("areas ${areas.size}")
            }
            exitProcess(0)
        }
        Looper.loop()
    }

    private fun look(image: Image) {
        val now = System.nanoTime()
        val plane = image.planes[0]
        val pixels = plane.buffer
        fun at(x: Int, y: Int) = pixels.color(y * plane.rowStride + x * plane.pixelStride)
        val across = columns
        if (across.isNotEmpty()) {
            val seen = across.joinToString(";") { x -> column(image.height) { at(x, it) } }
            return println("L ${image.timestamp} $now ${"%06x".format(at(corner[0], corner[1]))} $seen")
        }
        val marks = LinkedHashSet<String>()
        var last = ""
        var rows = 0
        for (y in 0 until image.height) {
            val mark = String(CharArray(4) { letter(at(image.width * (2 * it + 1) / 8, y)) })
            rows = if (mark == last) rows + 1 else 1
            last = mark
            if (rows == ROWS && '-' !in mark && mark.toSet().size == 4) marks += mark
        }
        val points = DOWN.joinToString(",") { y -> ACROSS.joinToString(",") { x -> "%06x".format(at(image.width * x / 100, image.height * y / 100)) } }
        val shares = areas.joinToString(",") { area -> "${share(area, image.width, image.height, ::at)}" }.ifEmpty { "-" }
        println("F ${image.timestamp} $now ${marks.joinToString("+").ifEmpty { "-" }} $points $shares")
    }

    private inline fun column(height: Int, at: (Int) -> Int): String {
        val most = other
        val text = StringBuilder()
        var last = -1
        var count = 0
        for (y in 0 until height) {
            val color = at(y)
            if (last != -1 && (0..2).all { kotlin.math.abs((color shr (8 * it) and 255) - (last shr (8 * it) and 255)) <= most }) continue
            if (++count > MOST) break
            if (count > 1) text.append(',')
            text.append(y).append('=').append("%06x".format(color))
            last = color
        }
        return text.toString()
    }

    private inline fun share(area: IntArray, width: Int, height: Int, at: (Int, Int) -> Int): Int {
        val (left, top, right, bottom) = area
        val step = maxOf(1, kotlin.math.ceil(kotlin.math.sqrt((right - left) * (bottom - top) / SAMPLES.toDouble())).toInt())
        var all = 0
        var like = 0
        for (y in maxOf(0, top) until minOf(bottom, height) step step) for (x in maxOf(0, left) until minOf(right, width) step step) {
            val color = at(x, y)
            all++
            if ((0..2).all { kotlin.math.abs((color shr (16 - 8 * it) and 255) - area[4 + it]) <= area[7] }) like++
        }
        return if (all == 0) 0 else like * 1000 / all
    }

    private fun ByteBuffer.color(at: Int) = (get(at).toInt() and 255 shl 16) or (get(at + 1).toInt() and 255 shl 8) or (get(at + 2).toInt() and 255)

    private fun letter(color: Int): Char {
        var bits = 0
        for (shift in intArrayOf(16, 8, 0)) {
            val value = color shr shift and 255
            if (value in 71..184) return '-'
            bits = bits * 2 + if (value > 184) 1 else 0
        }
        return "-BGCRMY-"[bits]
    }
}
