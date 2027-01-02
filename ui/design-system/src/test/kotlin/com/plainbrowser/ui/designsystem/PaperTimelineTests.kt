package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.AppIconChoice
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.JsonText
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.SplashFold
import com.plainbrowser.core.browsercore.SplashGeometry
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashRise
import com.plainbrowser.core.browsercore.SplashTheme
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.time.DurationUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The numbers that the shaders get, beside those of the pinned iPhone (`contract/vectors/browser/splash.json`, on its first screen). */
@Suppress("UNCHECKED_CAST")
class PaperTimelineTests {
    private val json = fields(JsonText(File("../../contract/vectors/browser/splash.json").readText()).read())
    private val theme = SplashTheme.of(AppIconChoice.Dawn)
    private val layout = SplashLayout(LayoutSize(393.0, 852.0), 3.0)
    private val dive = PaperDive(layout, theme)
    private val fold = PaperFold(layout, theme)

    private fun fields(value: Any?) = value as Map<String, Any?>
    private fun list(value: Any?) = value as List<Any?>
    private fun number(value: Any?) = value.toString().toDouble()

    private fun faults(name: String, theirs: List<Any?>, ours: List<Float>, most: Double = 2e-5) = theirs.indices.mapNotNull { i ->
        // The iPhone's infinity is null here.
        val wanted = theirs[i]?.let(::number) ?: Float.MAX_VALUE.toDouble()
        if (abs(ours[i] - wanted) <= most * max(abs(wanted), 1.0)) null else "$name $i: ${ours[i]}, not $wanted"
    }

    private fun FloatArray.four(names: List<String>, name: String) = (names.indexOf(name) * 4).let { slice(it..it + 3) }

    @Test fun `the corner is the iPhone's at every stage`() {
        val sheets = list(fields(json["fold"])["sheet"]).map(::fields)
        assertEquals(21, sheets.size)
        assertEquals("", sheets.flatMap { sheet ->
            val frame = fold.frame(number(sheet["progress"]))
            assertEquals(number(sheet["strip_rows"]).toInt(), frame.rows.size / 4)
            // At the end the bend has no length: its rows lie on one another, and how far each has turned, and which stands upright, is the last bit's.
            val isPressed = number(sheet["progress"]) == 1.0
            assertEquals("${sheet["progress"]}", number(sheet["rising"]), frame.rising.toDouble(), if (isPressed) 1.0 else 0.0)
            assertTrue(frame.rows.size / 4 <= SplashFold.MOST_ROWS && frame.casters.size / 4 == SplashFold.CASTERS)
            // The vector's strip begins two points before the bend, for a screen of one pixel a point. Only its first row hangs on that.
            val flat = SplashFold.strip(SplashFold.shape(number(sheet["progress"])), pixel = 1.0).rows
                .flatMap { (paper, place) -> listOf(paper, place.along, place.height, place.turned) }.map { it.toFloat() }.toFloatArray()
            assertEquals(flat.drop(4), frame.rows.drop(4))
            assertEquals((SplashGeometry.bendsFrom * SplashLayout.unit - 2 / 3.0).toFloat(), frame.rows[0], 1e-4f)
            fun rows(name: String, ours: FloatArray, step: Int) = list(sheet[name]).flatMapIndexed { i, row ->
                faults("$name $i at ${sheet["progress"]}", list(row), ours.slice(i * step * 4..i * step * 4 + 3), most = 2e-4)
            }
            listOf("shade", "span", "ring", "bend", "deep").flatMap {
                faults("$it at ${sheet["progress"]}", list(sheet[it]), frame.numbers.four(PaperFold.names, it))
            } + list(sheet["strip"]).flatMapIndexed { i, row ->
                val ours = flat.slice(i * 24..i * 24 + 3)
                faults("strip $i at ${sheet["progress"]}", list(row).take(3), ours, most = 2e-4) +
                    faults("turn $i at ${sheet["progress"]}", list(row).drop(3), ours.drop(3), most = if (isPressed) 0.1 else 2e-4)
            } + rows("cast_rows", frame.casters, 1)
        }.joinToString("\n"))
    }

    @Test fun `the dive is the iPhone's at every time`() {
        val frames = list(fields(json["dive"])["frames"]).map(::fields)
        assertEquals(71, frames.size)
        assertEquals("", frames.flatMap { frame ->
            val ours = dive.numbers(number(frame["at"]))
            listOf("cam", "shade", "depth", "edge", "grain").flatMap { faults("$it at ${frame["at"]}", list(frame[it]), ours.four(PaperDive.names, it)) }
        }.joinToString("\n"))
    }

    /** Before the dive the mark lies still, whatever the fold's clock says. */
    @Test fun `the still mark does not depend on the time`() {
        assertArrayEquals(dive.numbers(-1.0), dive.numbers(-0.1), 0f)
        assertEquals(1f, dive.numbers(-0.1).four(PaperDive.names, "shade")[3], 0f)
    }

    /** What the last moment of the rise draws is what the fold begins with: the mark in its own size, whole, with no light and no shadow of the rise. */
    @Test fun `the rise ends as the still mark`() {
        val end = PaperRise(layout, theme, SplashLayout.capFrame(3.0)).numbers(SplashRise.duration)
        fun four(name: String) = end.four(PaperRise.names, name)
        assertEquals(listOf(1f, 1f, 1f, 0f), four("look"))
        // The last is the density.
        assertEquals(listOf(0f, 0f, 0f, 3f), four("light"))
        assertEquals(0f, four("thrown")[3], 0f)
        assertEquals(four("grain"), dive.numbers(-1.0).four(PaperDive.names, "grain"))
    }

    /** One of them as a name, and no driver takes the shader. */
    @Test fun `no name is a word that the shaders' language keeps`() {
        val kept = ("attribute varying coherent volatile restrict readonly writeonly resource atomic_uint noperspective patch sample subroutine common partition active asm class union enum " +
            "typedef template this goto inline noinline public static extern external interface long short double half fixed unsigned superp input output hvec2 hvec3 hvec4 dvec2 " +
            "dvec3 dvec4 fvec2 fvec3 fvec4 filter sizeof cast namespace using uniform buffer shared const in out inout centroid flat smooth layout precision").split(" ")
        assertEquals(emptyList<String>(), (PaperDive.names + PaperFold.names + PaperRise.names).filter { it in kept })
    }

    @Test fun `each piece follows the one before`() {
        val settled = (FixedChoices.splashFoldDuration + FixedChoices.splashFoldSettle).toDouble(DurationUnit.SECONDS)
        val whole = PaperPieces(rises = true, folds = true)
        assertEquals(SplashRise.duration + FixedChoices.splashFoldHandoff.toDouble(DurationUnit.SECONDS), whole.fold, 1e-12)
        assertEquals(whole.fold + settled, whole.dive, 1e-12)
        assertEquals(whole.dive + PaperDive.duration, whole.length, 1e-12)
        assertEquals(settled, PaperPieces(rises = false, folds = true).dive, 1e-12)
        assertEquals(PaperDive.duration, PaperPieces(rises = false, folds = false).length, 1e-12)
    }

    /** iOS: the last 15% of the way that the camera moves, not of the whole dive. */
    @Test fun theViewsPictureFadesAtTheVeryEnd() {
        assertEquals(1.0, strength(0.575), 0.0)
        assertEquals(0.5, strength(0.618), 1e-9)
        assertEquals(0.0, strength(0.66), 1e-9)
    }

    @Test fun aPlaceLeftOfTheWindowIsRoundedLikeAnyOther() {
        for ((at, near) in listOf(-8.0 to -8f, -7.6 to -8f, -7.4 to -7f, -0.4 to 0f, 7.4 to 7f, 7.5 to 8f)) assertEquals("$at", near, pixel(at), 0f)
    }
}
