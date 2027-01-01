package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.AppIconChoice
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashTheme
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.time.DurationUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The numbers that the shaders get, beside those of the pinned iPhone (`parity/held/vectors/browser/splash.json`: every hundredth of a second, on its first screen). */
class PaperTimelineTests {
    private val json = File("../../parity/held/vectors/browser/splash.json").readText()
    private val layout = SplashLayout(LayoutSize(393.0, 852.0), 3.0)
    private val dive = PaperDive(layout, SplashTheme.of(AppIconChoice.Dawn))

    private val fold = json.substringAfter("\"fold\": {").substringBefore("\"dive\": {")
    private val diving = json.substringAfter("\"dive\": {").substringBefore("\"felt\": [")
    private fun frames(part: String) = Regex("\\{([^{}]*)}").findAll(part.substringAfter("\"frames\": [")).map { it.groupValues[1] }.filter { "\"at\"" in it }.toList()
    private fun String.numbers(name: String) = substringAfter("\"$name\": ").let { if (it.startsWith("[")) it.substringBefore("]") else it.substringBefore(",").substringBefore("}") }
        .let { Regex("-?\\d[\\d.e-]*").findAll(it).map { found -> found.value.toDouble() }.toList() }

    private fun faults(frame: String, names: List<String>, all: List<String>, ours: FloatArray) = names.flatMap { name ->
        val theirs = frame.numbers(name)
        assertEquals(4, theirs.size)
        theirs.indices.mapNotNull { i ->
            val mine = ours[all.indexOf(name) * 4 + i].toDouble()
            if (abs(mine - theirs[i]) <= 2e-5 * max(abs(theirs[i]), 1.0)) null else "$name $i at ${frame.numbers("at")}: $mine, not ${theirs[i]}"
        }
    }

    @Test fun `the fold is the iPhone's at every time`() {
        val frames = frames(fold)
        assertEquals(41, frames.size)
        assertEquals("", frames.flatMap { frame ->
            val at = frame.numbers("at").single()
            // Core Animation's curve is worked out to seven places.
            assertEquals(frame.numbers("progress").single(), PaperFold.progress(at), 2e-7)
            faults(frame, listOf("rect", "peel", "curl", "shade"), PaperFold.names, PaperFold.numbers(at, layout))
        }.joinToString("\n"))
    }

    @Test fun `the dive is the iPhone's at every time`() {
        val frames = frames(diving)
        assertEquals(71, frames.size)
        assertEquals("", frames.flatMap { frame ->
            faults(frame, listOf("cam", "curl", "shade", "depth", "lip", "grain"), PaperDive.names, dive.numbers(frame.numbers("at").single()))
        }.joinToString("\n"))
    }

    /** Before the dive the mark lies still, whatever the fold's clock says. */
    @Test fun `the still mark does not depend on the time`() {
        assertArrayEquals(dive.numbers(-1.0), dive.numbers(-0.1), 0f)
        assertEquals(1f, dive.numbers(-0.1)[PaperDive.names.indexOf("shade") * 4 + 3], 0f)
    }

    @Test fun `the rings are the iPhone's`() {
        val mesh = diving.substringAfter("\"mesh\": {")
        fun near(theirs: List<Double>, ours: FloatArray) {
            assertEquals(theirs.size, ours.size)
            for (i in ours.indices) assertEquals("$i", theirs[i], ours[i].toDouble(), 2e-5 * max(abs(theirs[i]), 1.0))
        }
        near(mesh.numbers("radii"), PaperMesh.radii(mesh.numbers("far").single()))
        near(mesh.numbers("shares"), PaperMesh.shares())
    }

    /** A sheet that ended within the screen would show its edge. */
    @Test fun `the sheet reaches beyond the corners`() {
        val vertices = PaperMesh.vertices(layout)
        assertEquals(vertices.size / 3 - 1, PaperMesh.ringIndices().max().toInt())
        assertTrue(vertices.filterIndexed { i, _ -> i % 3 == 0 }.max() >= 938f)
        assertEquals(PaperFold.grid * PaperFold.grid - 1, PaperMesh.gridIndices().max().toInt())
    }

    @Test fun `the dive begins when the fold has settled`() = assertEquals(
        (FixedChoices.splashFoldDuration + FixedChoices.splashFoldSettle).toDouble(DurationUnit.SECONDS), PaperFold.added, 1e-12,
    )
}
