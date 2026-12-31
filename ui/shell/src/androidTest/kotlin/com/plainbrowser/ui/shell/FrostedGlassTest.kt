package com.plainbrowser.ui.shell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The bar's glass in a real window, over a page of black and white stripes. Frost lets a little of them through, evenly and without a blur, and under the bar's
 * there is a glow of paper that keeps back most of that; a phone that allows no see-through glass gets the full tint. It is the tier of every phone below
 * Android 17, and of a page's glass everywhere.
 */
@RunWith(AndroidJUnit4::class)
class FrostedGlassTest {
    // The ink of the glass's tint, and of the glow under it.
    @Test fun byDay() = glass("day", 0.88, 0.92)
    @Test fun byNight() = glass("night", 0.97, 0.95, isDark = true)
    @Test fun inPrivate() = glass("private", 0.99, 0.95, isPrivate = true)

    private class Stripes(context: Context) : View(context) {
        private val black = Paint().apply { color = Color.BLACK }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.WHITE)
            for (x in 0 until width step 2 * STRIPE) canvas.drawRect(x.toFloat(), 0f, (x + STRIPE).toFloat(), height.toFloat(), black)
        }
    }

    /** Both forms on every phone, whatever it allows. By night and in private the bar lets through less than one step of 255: there the glass alone shows it. */
    private fun glass(name: String, tint: Double, glow: Double, isDark: Boolean = false, isPrivate: Boolean = false) {
        try {
            for (isOpaque in listOf(false, true)) {
                onMain { GlassForTests.set(isOpaque) }
                glass(name, tint, glow, isDark, isPrivate, isOpaque)
            }
        } finally { onMain { GlassForTests.set(isOpaque = null) } }
    }

    private fun glass(name: String, tint: Double, glow: Double, isDark: Boolean, isPrivate: Boolean, isOpaque: Boolean) = inWindow { activity ->
        val (bar, alone) = onMain {
            val place = activity.looking(isDark, isPrivate)
            val bar = PhoneBarView(place).apply { show(onPage("a.io")) }
            val alone = GlassView(place)
            activity.setContentView(FrameLayout(place).apply {
                addView(Stripes(place)); addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)); addView(alone, FrameLayout.LayoutParams(600, 120, Gravity.CENTER).apply { topMargin = 600 })
            })
            bar to alone
        }
        eventually("the bar stands", true) { bar.pill.width > 0 && activity.hasWindowFocus() }
        frames(30)
        val picture = activity.picture()
        picture.keep(if (isOpaque) "stripes-$name-opaque" else "stripes-$name")
        val density = activity.resources.displayMetrics.density
        val at = onMain { IntArray(2).also(bar.pill::getLocationInWindow) }
        val y = at[1] + bar.pill.height / 2
        // Beside the short name, inside the light at the edge.
        val inside = lights(picture, at[0] + (16 * density).toInt(), y)
        assertEquals("the page itself", 255, lights(picture, at[0] + (16 * density).toInt(), y - bar.pill.height).let { it.last - it.first })
        val through = inside.last - inside.first
        val throughGlass = onMain { IntArray(2).also(alone::getLocationInWindow) }.let { lights(picture, it[0] + 240, it[1] + 60) }.let { it.last - it.first }
        val said = "$throughGlass of 255 come through the glass, $through through the bar, opaque: $isOpaque"
        println("FrostedGlassTest $name: $said")
        assertEquals(said, if (isOpaque) 0.0 else 255 * (1 - tint), throughGlass.toDouble(), if (isOpaque) 0.0 else 2.0)
        assertEquals(said, if (isOpaque) 0.0 else 255 * (1 - tint) * (1 - glow), through.toDouble(), if (isOpaque) 0.0 else 1.0)
    }

    @Test fun theOpaqueBarIsTheSameBarByDay() = edge("day")
    @Test fun theOpaqueBarIsTheSameBarByNight() = edge("night", isDark = true)
    @Test fun theOpaqueBarIsTheSameBarInPrivate() = edge("private", isPrivate = true)

    /**
     * On Plain's own paper the glass has the paper's colour, and the light and the shade at its edge alone show the bar. They stay when Battery Saver makes it
     * opaque: nothing of the bar jumps.
     */
    private fun edge(name: String, isDark: Boolean = false, isPrivate: Boolean = false) = try {
        onMain { GlassForTests.set(isOpaque = false) }
        inWindow { activity ->
            val bar = onMain {
                val place = activity.looking(isDark, isPrivate)
                PhoneBarView(place).apply { show(onPage("a.io")) }.also {
                    val paper = (if (isPrivate) Palette.privateBackground else Palette.background)[Look(isDark || isPrivate, isPrivate)]
                    activity.setContentView(FrameLayout(place).apply { clipChildren = false; setBackgroundColor(paper); addView(it, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)) })
                }
            }
            eventually("the bar stands", true) { bar.pill.width > 0 && activity.hasWindowFocus() }
            frames(30)
            val frost = activity.picture()
            frost.keep("edge-$name-frost")
            onMain { GlassForTests.set(isOpaque = true) }
            frames(30)
            val opaque = activity.picture()
            opaque.keep("edge-$name-opaque")
            val density = activity.resources.displayMetrics.density
            val (left, top) = onMain { IntArray(2).also(bar.pill::getLocationInWindow) }.let { it[0] to it[1] }
            val x = left + bar.pill.width / 4
            val near = (3 * density).toInt()
            val paper = opaque.getPixel(x, top - (12 * density).toInt())
            fun seen(y: Int) = (y - near..y + near).maxOf { ColorUtils.calculateContrast(opaque.getPixel(x, it), paper) }
            val said = "$name: the edge has ${seen(top)} at the top and ${seen(top + bar.pill.height)} at the bottom"
            println("FrostedGlassTest $said")
            assertTrue(said, seen(top) >= 1.08 && seen(top + bar.pill.height) >= 1.08)
            val jump = (top - near..top + bar.pill.height + near).maxOf { y ->
                val (a, b) = frost.getPixel(x, y) to opaque.getPixel(x, y)
                maxOf(abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)))
            }
            assertTrue("$name: $jump of 255 change as the glass gets opaque", jump <= 3)
        }
    } finally { onMain { GlassForTests.set(isOpaque = null) } }

    @Test fun theNightEdgeIsTheIPhonesOverPaper() = nightEdge("paper", Palette.background[Look(isDark = true, isPrivate = false)], seen = 2.16)
    @Test fun theNightEdgeIsTheIPhonesOverADarkPage() = nightEdge("page", 0xFF0D1117.toInt(), seen = 2.35)

    /** The brightest row at the pill's top against what lies behind it, in the iPhone's pictures and in ours. Opaque glass keeps it. */
    private fun nightEdge(name: String, page: Int, seen: Double) = try {
        for (isOpaque in listOf(false, true)) {
            onMain { GlassForTests.set(isOpaque) }
            inWindow { activity ->
                val bar = onMain {
                    val place = activity.looking(isDark = true)
                    PhoneBarView(place).apply { show(onPage("a.io").copy(isOverDark = true)) }.also {
                        activity.setContentView(FrameLayout(place).apply { clipChildren = false; setBackgroundColor(page); addView(it, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)) })
                    }
                }
                eventually("the bar stands", true) { bar.pill.width > 0 && activity.hasWindowFocus() }
                frames(30)
                val picture = activity.picture()
                picture.keep(if (isOpaque) "night-$name-opaque" else "night-$name")
                val near = (3 * activity.resources.displayMetrics.density).toInt()
                val (left, top) = onMain { IntArray(2).also(bar.pill::getLocationInWindow) }.let { it[0] to it[1] }
                val ours = (top - near..top + near).maxOf { ColorUtils.calculateContrast(picture.getPixel(left + bar.pill.width / 4, it), page) }
                println("FrostedGlassTest night edge on $name, opaque $isOpaque: $ours")
                assertEquals("$name, opaque: $isOpaque", seen, ours, 0.15)
            }
        }
    } finally { onMain { GlassForTests.set(isOpaque = null) } }

    @Test fun theWarmLineByDayIsTheIPhonesOverPaper() = warmLine("paper", Palette.background[Look(false, false)], above = 1.11, below = 1.13)
    @Test fun theWarmLineByDayIsTheIPhonesOverAWhitePage() = warmLine("white", Color.WHITE, above = 1.15, below = 1.17)

    /**
     * The fine line just outside the pill's top and bottom, against the page, as the iPhone's pictures have it. The iPhone's lets a little of the page through
     * and ours has one colour over every page, so none can meet all four numbers: ours is a little fainter over paper and a little stronger over white.
     */
    private fun warmLine(name: String, page: Int, above: Double, below: Double) = inWindow { activity ->
        val bar = onMain {
            val place = activity.looking()
            PhoneBarView(place).apply { show(onPage("a.io")) }.also {
                activity.setContentView(FrameLayout(place).apply { clipChildren = false; setBackgroundColor(page); addView(it, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)) })
            }
        }
        eventually("the bar stands", true) { bar.pill.width > 0 && activity.hasWindowFocus() }
        frames(30)
        val picture = activity.picture()
        picture.keep("line-$name")
        val near = (3 * activity.resources.displayMetrics.density).toInt()
        val (left, top) = onMain { IntArray(2).also(bar.pill::getLocationInWindow) }.let { it[0] to it[1] }
        fun seen(y: Int) = (y - near..y + near).maxOf { ColorUtils.calculateContrast(picture.getPixel(left + bar.pill.width / 4, it), page) }
        val said = "line on $name: ${seen(top)} above and ${seen(top + bar.pill.height)} below"
        println("FrostedGlassTest $said")
        assertEquals(said, above, seen(top), 0.04)
        assertEquals(said, below, seen(top + bar.pill.height), 0.04)
    }

    @Test fun glassThatFadesIsOnePictureByDay() = fades("day")
    @Test fun glassThatFadesIsOnePictureByNight() = fades("night", isDark = true)
    @Test fun glassThatFadesIsOnePictureInPrivate() = fades("private", isPrivate = true)

    /**
     * As the bar goes behind the search and comes back: at half its opacity each point is half way between the page and the whole glass, as if one layer held all
     * of it. A shadow that is cut off until the last frame would jump into it, and parts that fade each for itself would show one another.
     */
    private fun fades(name: String, isDark: Boolean = false, isPrivate: Boolean = false) = inWindow { activity ->
        val paper = (if (isPrivate) Palette.privateBackground else Palette.background)[Look(isDark || isPrivate, isPrivate)]
        val far = ArrayList<String>()
        for ((pageName, page) in listOf("paper" to paper, "white" to Color.WHITE, "black" to Color.BLACK)) {
            val glass = onMain {
                GlassView(activity.looking(isDark, isPrivate)).also {
                    activity.setContentView(FrameLayout(activity).apply { clipChildren = false; setBackgroundColor(page); addView(it, FrameLayout.LayoutParams(600, 120, Gravity.CENTER)) })
                }
            }
            eventually("the window stands", true) { glass.width > 0 && activity.hasWindowFocus() }
            val margin = (12 * activity.resources.displayMetrics.density).toInt()
            val (left, top) = onMain { IntArray(2).also(glass::getLocationInWindow) }.let { it[0] to it[1] }
            val wide = 600 + 2 * margin
            val high = 120 + 2 * margin
            fun seen(alpha: Float): IntArray {
                onMain { glass.ink = alpha }
                frames(10)
                val picture = activity.picture()
                if (alpha == 0.5f) picture.keep("fade-$name-$pageName")
                return IntArray(wide * high).also { picture.getPixels(it, 0, wide, left - margin, top - margin, wide, high) }
            }
            val (none, whole, half) = listOf(0f, 1f, 0.5f).map(::seen)
            fun off(at: Int) = listOf<(Int) -> Int>(Color::red, Color::green, Color::blue).maxOf { abs(it(half[at]) - (it(none[at]) + it(whole[at])) / 2) }
            fun rows(rows: IntRange) = rows.maxOf { off((it + margin) * wide + wide / 2) }
            val shade = (121..120 + margin).maxOf { y -> abs(Color.blue(none[(y + margin - 1) * wide + wide / 2]) - Color.blue(whole[(y + margin - 1) * wide + wide / 2])) }
            val most = half.indices.maxBy(::off)
            val said = "$name over $pageName: the middle is ${rows(50..70)} off, the rim ${maxOf(rows(0..12), rows(107..119))}, the shadow ${rows(120 until 120 + margin)} of $shade, " +
                "and the most is ${off(most)} at ${most % wide - margin}, ${most / wide - margin}"
            println("FrostedGlassTest fades $said")
            far += said
            if (pageName == "white" && !isPrivate) assertTrue("the control: it has a shadow, $said", shade > 6)
            if (off(most) > 3) far += "TOO FAR $pageName"
        }
        assertTrue("$far", far.none { it.startsWith("TOO FAR") })
    }

    /** The darkest and the lightest green over three pairs of stripes. */
    private fun lights(picture: Bitmap, from: Int, y: Int): IntRange {
        val all = (from until from + 6 * STRIPE).map { Color.green(picture.getPixel(it, y)) }
        return all.min()..all.max()
    }

    private companion object { const val STRIPE = 8 }
}
