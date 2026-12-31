package com.plainbrowser.ui.designsystem.compose

import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Paper
import com.plainbrowser.ui.designsystem.Serif
import com.plainbrowser.ui.designsystem.withPrivateLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** One window, and the phone changes around it. */
@RunWith(AndroidJUnit4::class)
class FollowingOnThePhoneTest {
    @get:Rule val phone = PhoneByDay()

    @Test fun surfacesFollowThePhoneWhileTheWindowStays() = inWindow { activity ->
        val (paper, private, fixed, compose) = onMain { surfaces(activity) }
        fun grounds() = listOf(paper, private, fixed, compose).map { it.middle() }
        fun expect(what: String, vararg colors: Int) = eventually(what, colors.map(::parts)) { grounds().mapIndexed { i, ground -> near(ground, colors[i]) } }
        expect("day", DAY, COAL, DAY, DAY)
        setNight("yes")
        expect("night", NIGHT, COAL, DAY, NIGHT)
        setContrast("1.0")
        // Flat now, not only as an average.
        eventually("no texture under higher contrast", 1) { colors(paper) }
        expect("night, high contrast", NIGHT, COAL, DAY, NIGHT)
        setNight("no")
        expect("day, high contrast", DAY, COAL, DAY, DAY)
        setContrast("0.0")
        eventually("the texture is back", true) { colors(paper) > 1 }
        assertTrue("the window was made anew", !activity.isDestroyed && !activity.isFinishing)
        assertEquals(activity, onMain { paper.context })
    }

    /** A view that was out of the window while the phone changed. */
    @Test fun aSurfaceCatchesUpWhenItComesBack() = inWindow { activity ->
        val (paper) = onMain { surfaces(activity) }
        val column = paper.parent as LinearLayout
        onMain { column.removeView(paper) }
        setNight("yes")
        eventually("night", true) { Look.of(activity).isDark }
        onMain { column.addView(paper) }
        eventually("ground", parts(NIGHT)) { if (paper.width > 0) near(paper.middle(), NIGHT) else null }
    }

    private fun surfaces(activity: ComponentActivity): List<View> {
        val paper = View(activity).apply { Paper.applyTo(this) }
        val private = activity.withPrivateLook(true).let { View(it).apply { Paper.applyTo(this) } }
        val fixed = View(activity).apply { Paper.applyTo(this, Look.Day) }
        val compose = ComposeView(activity).apply { setContent { PlainTheme { Box(Modifier.fillMaxSize().background(Palette.background.color)) } } }
        val all = listOf(paper, private, fixed, compose)
        activity.setContentView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            for (view in all) addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        })
        return all
    }

    // --- The serif ---

    /** The file is read elsewhere, and has the letters Spanish adds: the phone's own serif draws none of them. */
    @Test fun theSerifIsOursInThreeWeights() {
        val paint = Paint().apply { textSize = 100f }
        var isThere = false
        onMain { Serif.load(instrumentation.targetContext) { isThere = Thread.currentThread() == instrumentation.targetContext.mainLooper.thread } }
        eventually("the font", true) { isThere }
        fun wide(face: Typeface) = SPANISH.map { paint.apply { typeface = face }.measureText(it.toString()) }
        val ours = onMain { listOf(Serif.REGULAR, Serif.SEMIBOLD, Serif.BLACK).map { wide(Serif.face(20f, it)) } }
        assertEquals("three weights", 3, ours.toSet().size)
        assertNotEquals("a small and a large drawing", ours[0], onMain { wide(Serif.face(60f, Serif.REGULAR)) })
        assertNotEquals("the phone's own", ours[0], wide(Typeface.create(Typeface.SERIF, Serif.REGULAR, false)))
    }

    private fun parts(color: Int) = Triple(color shr 16 and 255, color shr 8 and 255, color and 255)

    /** [color] if the ground is it but for one step in a part, which the texture's average may be off; else the ground. */
    private fun near(ground: Triple<Int, Int, Int>, color: Int): Triple<Int, Int, Int> {
        val wanted = parts(color)
        val isNear = listOf(ground.first - wanted.first, ground.second - wanted.second, ground.third - wanted.third).all { it in -1..1 }
        return if (isNear) wanted else ground
    }

    private fun colors(view: View): Int {
        val picture = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(picture))
        return (0 until 200).map { picture.getPixel(it % view.width, it % view.height) }.toSet().size
    }

    private companion object {
        const val DAY = 0xFFF6E6
        const val NIGHT = 0x0A2133
        const val COAL = 0x121212
        const val SPANISH = "ñáéíóúü¿¡Ñ"
    }
}
