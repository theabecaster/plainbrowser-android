package com.plainbrowser.ui.designsystem

import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.opengl.GLES30
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.AppIconChoice
import com.plainbrowser.core.browsercore.LaunchDecision.Pictures
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.SplashLayout
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The fold and the dive at 16 times beside the pinned iPhone's (contract-android/paper/, made by tools/parity/paper-poses.py), drawn through our own buffer. */
@RunWith(AndroidJUnit4::class)
class PaperPosesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val density = 2.25
    private val width = 1008
    private val height = 2244
    private val small = 6
    private val set = splashSet(File(instrumentation.targetContext.cacheDir, "paper-test"), SplashLayout(LayoutSize(width / density, height / density), density))

    /** Seconds from the start of the fold, and from the start of the dive. */
    private val poses = listOf("f01" to 0.0, "f02" to 0.08, "f03" to 0.16, "f04" to 0.22, "f05" to 0.29, "f06" to 0.35, "f07" to 0.3599) +
        listOf("g00" to -0.05, "g01" to 0.0, "g02" to 0.04, "g03" to 0.10, "g04" to 0.18, "g05" to 0.26, "g06" to 0.40, "g07" to 0.55, "g08" to 0.6517)
            .map { (name, t) -> name to t + PaperFold.added }

    /** With the argument `keep`, ours are kept as RGBA in the app's files, to look at one that is red. */
    private fun drawn(kind: String, shaders: (String) -> String, body: (Int, String, ByteArray) -> Unit) {
        val gl = PaperGl(null, width, height, PaperFaults())
        val kept = InstrumentationRegistry.getArguments().getString("keep")?.let { instrumentation.targetContext.getExternalFilesDir("poses") }
        try {
            Log.i("PaperPoses", "drawn by ${GLES30.glGetString(GLES30.GL_RENDERER)}")
            val splash = PaperSplash(gl, set, folds = true, shaders)
            poses.forEachIndexed { i, (name, t) ->
                splash.draw(t)
                val ours = gl.read()
                if (kept != null) GZIPOutputStream(File(kept, "$name-$kind.gl.gz").outputStream()).use { it.write(ours) }
                body(i, name, ours)
            }
        } finally {
            gl.release()
        }
    }

    private fun asset(name: String) = instrumentation.context.assets.open(name).use { it.readBytes() }

    /** One pixel in f07 and three in g06 are tips of slivers, where paper vanishes behind paper. Any other one is a fault. */
    @Test fun everyEdgeLiesWithinOneDpOfTheIPhones() {
        val bytes = asset("edges.png")
        val sheet = checkNotNull(BitmapRegionDecoder.newInstance(bytes, 0, bytes.size))
        val strays = mutableListOf<String>()
        drawn("class", ::flat) { i, name, ours ->
            val x = i % 4 * width
            val y = i / 4 * height
            val bitmap = checkNotNull(sheet.decodeRegion(Rect(x, y, x + width, y + height), null))
            val theirs = IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
            fun mine(at: Int, channel: Int) = ours[at * 4 + channel].toInt() and 255
            // The opening; the underside; all that is lifted.
            val parts = listOf<Triple<String, (Int) -> Boolean, (Int) -> Boolean>>(
                Triple("opening", { theirs[it] and 0xFFFFFF == 0 }, { mine(it, 3) < 128 }),
                Triple("underside", { theirs[it] and 0xFF0000 != 0 }, { mine(it, 0) >= 128 }),
                Triple("lifted", { theirs[it] and 0xFFFF00 != 0 }, { mine(it, 0) + mine(it, 1) >= 128 }),
            )
            for ((part, a, b) in parts) (outside(a, b) + outside(b, a)).let { if (it > 0) strays += "$name $part $it" }
        }
        assertEquals(listOf("f07 underside 1", "f07 lifted 1", "g06 opening 1", "g06 underside 2"), strays)
    }

    private val near = (-2..2).flatMap { dy -> (-2..2).map { dx -> dx to dy } }.filter { (dx, dy) -> dx * dx + dy * dy <= density * density }

    /** How many pixels of [region] have none of [other] within 1 dp. */
    private fun outside(region: (Int) -> Boolean, other: (Int) -> Boolean) = (0 until width * height).count { at ->
        region(at) && !other(at) && near.none { (dx, dy) ->
            val x = at % width + dx
            val y = at / width + dy
            x in 0 until width && y in 0 until height && other(y * width + x)
        }
    }

    /**
     * Over grey, each a sixth of its size, so that one pixel of an edge does not count and a wrong light does.
     * In g06 long edges of light on dark lie up to half a pixel beside the iPhone's: 14.9 there, 7.0 at most in the others.
     */
    @Test fun everyPoseHasTheIPhonesColours() {
        val sheet = asset("looks.png").let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        val faults = mutableListOf<String>()
        drawn("look", { it }) { i, name, ours ->
            var sum = 0.0
            var most = 0.0
            for (y in 0 until height / small) for (x in 0 until width / small) {
                val theirs = sheet.getPixel(i % 4 * (width / small) + x, i / 4 * (height / small) + y)
                for (channel in 0 until 3) {
                    var mine = 0.0
                    for (dy in 0 until small) for (dx in 0 until small) {
                        val at = ((y * small + dy) * width + x * small + dx) * 4
                        mine += (ours[at + channel].toInt() and 255) + 128 * (1 - (ours[at + 3].toInt() and 255) / 255.0)
                    }
                    val off = abs(mine / (small * small) - (theirs shr (16 - 8 * channel) and 255))
                    sum += off
                    most = maxOf(most, off)
                }
            }
            val mean = sum / (width / small * (height / small) * 3)
            Log.i("PaperPoses", "$name: colours off by %.2f, at most %.1f".format(mean, most))
            if (mean > 1 || most > (if (name == "g06") 16 else 8)) faults += "$name $mean $most"
        }
        assertEquals("", faults.joinToString("\n"))
    }

    /** Blue lies flat, green is lifted, red its underside. */
    private fun flat(source: String): String = listOf(
        "color = vec4(c * cover, cover);" to "color = vec4((behind > 0.0 && lifted > 0.002 ? vec3(0.0, 1.0, 0.0) : vec3(0.0, 0.0, 1.0)) * cover, cover);",
        "color = vec4(b * min(litBy(-n), 1.04) * cover, cover);" to "color = vec4(cover, 0.0, 0.0, cover);",
        "color = m;" to "color = vec4(0.0, 0.0, m.a, m.a);",
        "color = vec4(m.rgb + f * (1.0 - m.a), 1.0);" to "color = vec4(0.0, 0.0, 1.0, 1.0);",
        "color = exactly(dawn, (at - vtile.xy) / vtile.zw);" to "color = vec4(0.0);",
        "color = vec4(v.rgb, v.a + (1.0 - v.a) * shade.z * 0.42 * (1.0 - lit));" to "color = vec4(0.0);",
        "color = exactly(paper, uv);" to "color = vec4(0.0, 0.0, 1.0, 1.0) * exactly(paper, uv).a;",
        "color = vec4(c.rgb * litBy(n), c.a);" to "color = vec4(0.0, c.a, 0.0, c.a);",
        "color = vec4(c.rgb * min(litBy(-n), 1.04) * deep, c.a);" to "color = vec4(c.a, 0.0, 0.0, c.a);",
        "color = vec4(0.0, 0.0, 0.0, o);" to "color = vec4(0.0);",
        "color = exactly(contact, uv) * shade.z;" to "color = vec4(0.0);",
    ).fold(source) { text, (from, to) -> text.replace(from, to) }
}

/** The pictures of a splash as the app makes them, in memory of its own. */
internal fun splashSet(folder: File, layout: SplashLayout): SplashSet {
    val made = SplashPictures(folder)
    made.begin(SplashPictures.Request(AppIconChoice.Dawn, layout, isStill = false), maySplash = true, isFirstRun = false)
    while (made.state == Pictures.Missing) Thread.sleep(1)
    folder.deleteRecursively()
    return checkNotNull(made.take())
}
