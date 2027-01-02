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
import com.plainbrowser.core.browsercore.SplashFold
import com.plainbrowser.core.browsercore.SplashLayout
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The rise, the fold and the dive at 24 times beside the iPhone's (contract-android/paper/, made by tools/parity/paper-poses.py), drawn through our own buffer. */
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
            .map { (name, t) -> name to t + SplashFold.added }

    /** Seconds from the start of the press: it strains, breaks free, is up, and comes down. */
    private val rises = listOf("r01" to 0.0, "r02" to 0.12, "r03" to 0.30, "r04" to 0.355, "r05" to 0.37, "r06" to 0.39, "r07" to 0.43, "r08" to 0.52)

    /** With the argument `keep`, ours are kept as RGBA in the app's files, to look at one that is red. */
    private fun drawn(kind: String, shaders: (String) -> String, hasRise: Boolean, body: (Int, String, ByteArray) -> Unit) {
        val gl = PaperGl(null, width, height, PaperFaults())
        val kept = InstrumentationRegistry.getArguments().getString("keep")?.let { instrumentation.targetContext.getExternalFilesDir("poses") }
        try {
            Log.i("PaperPoses", "drawn by ${GLES30.glGetString(GLES30.GL_RENDERER)}")
            fun draw(splash: PaperSplash, poses: List<Pair<String, Double>>, first: Int) = poses.forEachIndexed { i, (name, t) ->
                splash.draw(t)
                val ours = gl.read()
                if (kept != null) GZIPOutputStream(File(kept, "$name-$kind.gl.gz").outputStream()).use { it.write(ours) }
                body(first + i, name, ours)
            }
            draw(PaperSplash(gl, set, rises = false, folds = true, shaders), poses, 0)
            if (hasRise) draw(PaperSplash(gl, set, rises = true, folds = true, shaders), rises, poses.size)
        } finally {
            gl.release()
        }
    }

    private fun asset(name: String) = instrumentation.context.assets.open(name).use { it.readBytes() }

    @Test fun everyEdgeLiesWithinOneDpOfTheIPhones() {
        val bytes = asset("edges.png")
        val sheet = checkNotNull(BitmapRegionDecoder.newInstance(bytes, 0, bytes.size))
        val strays = mutableListOf<String>()
        drawn("class", ::flat, hasRise = false) { i, name, ours ->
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
        assertEquals(emptyList<String>(), strays)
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
     * Over grey, each a sixth of its size. A wrong light or shape covers an area, and four squares that touch are off together; an edge that another graphics chip
     * smooths otherwise is one square wide. In g06 long edges of light on dark lie up to half a pixel beside the iPhone's. In the rise a closed form stands for the
     * blurred shadow of the mark, and it is a little too light in the corner between ring and stem.
     */
    @Test fun everyPoseHasTheIPhonesColours() {
        val sheet = asset("looks.png").let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        val faults = mutableListOf<String>()
        drawn("look", { it }, hasRise = true) { i, name, ours ->
            var sum = 0.0
            val columns = width / small
            val offs = DoubleArray(columns * (height / small))
            for (y in 0 until height / small) for (x in 0 until columns) {
                val theirs = sheet.getPixel(i % 4 * (width / small) + x, i / 4 * (height / small) + y)
                for (channel in 0 until 3) {
                    var mine = 0.0
                    for (dy in 0 until small) for (dx in 0 until small) {
                        val at = ((y * small + dy) * width + x * small + dx) * 4
                        mine += (ours[at + channel].toInt() and 255) + 128 * (1 - (ours[at + 3].toInt() and 255) / 255.0)
                    }
                    val off = abs(mine / (small * small) - (theirs shr (16 - 8 * channel) and 255))
                    sum += off
                    offs[y * columns + x] = maxOf(offs[y * columns + x], off)
                }
            }
            val mean = sum / (width / small * (height / small) * 3)
            val most = offs.max()
            val area = together(offs, columns)
            Log.i("PaperPoses", "$name: colours off by %.2f, an edge at most %.1f, an area at most %.1f".format(mean, most, area))
            if (mean > 1 || most > EDGE || area > (if (name == "g06" || name[0] == 'r') 10.0 else AREA)) faults += "$name $mean $most $area"
        }
        assertEquals("", faults.joinToString("\n"))
    }

    /** Blue lies flat, green is lifted, red its underside. */
    private fun flat(source: String): String = listOf(
        "color = vec4(c * cover, cover);" to "color = vec4(0.0, 0.0, cover, cover);",
        "color = rho < r0 + 1.5 ? m : vec4(m.rgb + f * (1.0 - m.a), 1.0);" to "color = rho < r0 + 1.5 ? vec4(0.0, 0.0, m.a, m.a) : vec4(0.0, 0.0, 1.0, 1.0);",
        "color = exactly(dawn, (at - vtile.xy) / vtile.zw);" to "color = vec4(0.0);",
        "color = vec4(v.rgb, v.a + (1.0 - v.a) * shade.z * 0.28 * (1.0 - lit));" to "color = vec4(0.0);",
        "color = exactly(paper, uvOf(lies));" to "color = vec4(0.0, 0.0, 1.0, 1.0) * exactly(paper, uvOf(lies)).a;",
        "color = vec4(mix(clamp(c.rgb / max(c.a, 0.004), 0.0, 1.0), shadow.rgb, 0.62 * clamp(1.0 - lit, 0.0, 1.0)) * cover, cover);" to "color = vec4(0.0, cover, 0.0, cover);",
        "color = vec4(mix(b, deep.rgb, clamp(1.0 - lit, 0.0, 1.0)) * cover, cover);" to "color = vec4(cover, 0.0, 0.0, cover);",
        "color = vec4(shadow.rgb * a, a);" to "color = vec4(0.0);",
        "color = exactly(resting, uv) * shade.y;" to "color = vec4(0.0);",
    ).fold(source) { text, (from, to) -> text.replace(from, to) }
}

/** What an edge may be off by, one square wide, and what an area may. */
internal const val EDGE = 18.0
internal const val AREA = 3.0

/** The most that four squares which touch are all off by. */
internal fun together(offs: DoubleArray, columns: Int): Double =
    (columns until offs.size).filter { it % columns > 0 }.maxOf { minOf(offs[it], offs[it - 1], offs[it - columns], offs[it - columns - 1]) }

/** The pictures of a splash as the app makes them, in memory of its own. */
internal fun splashSet(folder: File, layout: SplashLayout, presses: Boolean = true): SplashSet {
    val made = SplashPictures({ folder })
    made.begin(SplashPictures.Request(AppIconChoice.Dawn, layout, isStill = false) { presses }, isFirstRun = true)
    while (made.state == Pictures.Missing) Thread.sleep(1)
    folder.deleteRecursively()
    return checkNotNull(made.take())
}
