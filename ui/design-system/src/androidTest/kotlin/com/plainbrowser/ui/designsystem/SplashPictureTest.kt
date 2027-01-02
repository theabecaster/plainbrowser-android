package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Picture
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.SplashFold
import com.plainbrowser.core.browsercore.SplashGeometry
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashRise
import com.plainbrowser.core.browsercore.StemGeometry
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The layer lies over a view that shows the same: what the view draws as the splash stands still is the layer's picture to the eye, so nobody sees the one
 * take the other's place. With the argument `keep` the layer's pictures of the whole splash are kept in the app's files.
 */
@RunWith(AndroidJUnit4::class)
class SplashPictureTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val density = 2.625
    private val width = 1080
    private val height = 2400
    private val set = splashSet(File(instrumentation.targetContext.cacheDir, "splash-view-test"), SplashLayout(LayoutSize(width / density, height / density), density))

    private fun <T> layer(rises: Boolean, body: (PaperGl, PaperSplash) -> T): T {
        val gl = PaperGl(null, width, height, PaperFaults())
        try { return body(gl, PaperSplash(gl, set, rises, folds = true)) } finally { gl.release() }
    }

    private fun view(rises: Boolean, t: Double): ByteArray {
        val picture = Picture()
        SplashPicture(set, rises).draw(picture.beginRecording(width, height) as Canvas, t)
        picture.endRecording()
        // The phone's own renderer, as in a window.
        val bitmap = Bitmap.createBitmap(picture, width, height, Bitmap.Config.HARDWARE).copy(Bitmap.Config.ARGB_8888, false)
        return ByteArray(width * height * 4).also { bitmap.copyPixelsToBuffer(ByteBuffer.wrap(it)) }
    }

    /** How many channels are off by more than [most], and the worst of them. */
    private fun off(ours: ByteArray, theirs: ByteArray, most: Int): Pair<Int, Int> {
        var count = 0
        var worst = 0
        for (i in ours.indices) {
            val off = abs((ours[i].toInt() and 255) - (theirs[i].toInt() and 255))
            if (off > most) count++
            worst = maxOf(worst, off)
        }
        return count to worst
    }

    @Test fun whatStandsStillIsTheSameInBoth() {
        val pieces = PaperPieces(rises = true, folds = true)
        val still = listOf("the imprint" to 0.0, "the mark with its corner flat" to SplashRise.duration + 0.1, "the folded mark" to pieces.dive - 0.01)
        val faults = layer(rises = true) { gl, splash ->
            still.mapNotNull { (what, t) ->
                splash.draw(t)
                val (count, worst) = off(gl.read(), view(rises = true, t), most = 3)
                if (count == 0) null else "$what: $count channels, at most $worst"
            }
        }
        assertEquals("", faults.joinToString("\n"))
    }

    /** The most that a square of 6 by 6 pixels is off by, and the most of an area: an edge is smoothed by the samples in the one and by the shader in the other. */
    private fun jump(ours: ByteArray, theirs: ByteArray): Pair<Double, Double> {
        val side = 6
        val columns = width / side
        val sums = IntArray(columns * (height / side) * 4)
        for (i in ours.indices) sums[(i / 4 / width / side * columns + i / 4 % width / side) * 4 + i % 4] += (ours[i].toInt() and 255) - (theirs[i].toInt() and 255)
        val offs = DoubleArray(sums.size / 4) { at -> (0 until 4).maxOf { abs(sums[at * 4 + it]) } / (side * side).toDouble() }
        return offs.max() to together(offs, columns)
    }

    /** From one piece to the next nothing jumps: the last picture of each is the first of the one after it. */
    @Test fun noPieceBeginsWithAJump() {
        val pieces = PaperPieces(rises = true, folds = true)
        val seams = listOf("rise to rest" to SplashRise.duration, "rest to fold" to pieces.fold, "fold to rest" to pieces.fold + SplashFold.duration, "rest to dive" to pieces.dive)
        val faults = layer(rises = true) { gl, splash ->
            seams.mapNotNull { (what, t) ->
                splash.draw(t - 1e-6)
                val before = gl.read()
                splash.draw(t + 1e-6)
                val (edge, area) = jump(before, gl.read())
                Log.i("PaperPoses", "$what: an edge jumps by %.1f, an area by %.1f".format(edge, area))
                if (edge <= EDGE && area <= AREA) null else "$what: $edge, $area"
            }
        }
        assertEquals("", faults.joinToString("\n"))
    }

    /** As the window opens, past the crease the ring's paper is folded away: the field is there, and nothing of the app. */
    @Test fun theViewsOpenOnlyUnderTheMark() {
        val layout = set.layout
        val pieces = PaperPieces(rises = true, folds = true)
        for (d in listOf(0.0, 0.11, 0.2, 0.3)) {
            val seen = view(rises = true, pieces.dive + d)
            val zoom = PaperDive.zoom(d, layout.zoomEnd)
            var beyond = 0
            var open = 0
            for (y in 0 until height) for (x in 0 until width) {
                val qx = layout.pivot.x + ((x + 0.5) / density - layout.pivot.x) / zoom - layout.center.x
                val qy = layout.pivot.y + ((y + 0.5) / density - layout.pivot.y) / zoom - layout.center.y
                val along = (qx * StemGeometry.normal.x + qy * StemGeometry.normal.y) / SplashLayout.unit
                val isClear = (seen[(y * width + x) * 4 + 3].toInt() and 255) < 250
                if (isClear && along > (SplashGeometry.flapReach + StemGeometry.creaseDistance) / 2 + 8) beyond++
                if (isClear) open++
            }
            assertEquals("clear past the fold at $d", 0, beyond)
            assertEquals("the app is seen at $d", d > 0.0, open > 0)
        }
    }

    @Test fun keepsAFilm() {
        val kept = InstrumentationRegistry.getArguments().getString("keep")?.let { instrumentation.targetContext.getExternalFilesDir("splash") } ?: return
        fun write(name: String, rgba: ByteArray) {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(ByteBuffer.wrap(rgba)) }
            File(kept, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val times = listOf(0, 120, 250, 340, 370, 400, 430, 500, 600, 800, 860, 900, 940, 980, 1020, 1060, 1100, 1150, 1250, 1280, 1320, 1380, 1440, 1520, 1600, 1700, 1800, 1880)
        layer(rises = true) { gl, splash -> for (ms in times) { splash.draw(ms / 1000.0); write("layer-%04d".format(ms), gl.read()) } }
        for (ms in listOf(0, 370, 430, 1000, 1380, 1520, 1700)) write("view-%04d".format(ms), view(rises = true, ms / 1000.0))
    }
}
