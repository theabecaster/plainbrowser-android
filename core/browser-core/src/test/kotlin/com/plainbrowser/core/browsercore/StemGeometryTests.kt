package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/** The mark's outlines, the opening the dive goes through and their places on a screen, held against the pinned iPhone's numbers. */
class StemGeometryTests {
    private val file = contractFile("splash.json")
    private val mark = fields(file["mark"])

    private fun same(theirs: Any?, ours: Double, what: String) = assertEquals(theirs.toString().toDouble(), ours, 1e-9, what)

    private fun same(theirs: Any?, ours: List<Double>, what: String) {
        val list = theirs as List<*>
        assertEquals(list.size, ours.size, what)
        for ((i, value) in ours.withIndex()) same(list[i], value, "$what $i")
    }

    private fun samePoints(theirs: Any?, ours: List<LayoutPoint>, what: String) {
        val list = theirs as List<*>
        assertEquals(list.size, ours.size, what)
        for ((i, point) in ours.withIndex()) same(list[i], listOf(point.x, point.y), "$what $i")
    }

    private fun LayoutPoint.list() = listOf(x, y)
    private fun LayoutRect.list() = listOf(x, y, width, height)

    @Test fun theMarkHasTheIconsNumbers() {
        val numbers = mapOf(
            "outer" to StemGeometry.outer, "inner" to StemGeometry.inner, "crease_angle" to StemGeometry.creaseAngle,
            "crease_distance" to StemGeometry.creaseDistance, "stem_width" to StemGeometry.stemWidth, "stem_drop" to StemGeometry.stemDrop,
            "foot_radius" to StemGeometry.footRadius, "web" to StemGeometry.web, "horizon_y" to StemGeometry.horizonY,
            "sun_radius" to StemGeometry.sunRadius, "flap_reach" to SplashGeometry.flapReach, "pivot_radius" to SplashGeometry.pivotRadius,
        )
        for ((name, value) in numbers) same(mark.getValue(name), value, name)
        same(mark["center"], StemGeometry.center.list(), "center")
        same(mark["box"], StemGeometry.box.list(), "box")
        same(mark["normal"], StemGeometry.normal.list(), "normal")
        same(mark["crease_point"], StemGeometry.creasePoint.list(), "crease_point")
        same(mark["sun_center"], StemGeometry.sunCenter.list(), "sun_center")
        same(mark["pivot"], SplashGeometry.pivot.list(), "pivot")
        expect(SplashGeometry.flapReach == 144.0 && SplashGeometry.pivotRadius == 178.0)
        assertEquals(600.0 / 620.0, StemGeometry.aspect)
    }

    /** Point by point, so also the way round of each outline: the window is a hole only while it runs against the ring. */
    @Test fun theOutlinesAreTheIcons() {
        samePoints(mark["paper"], StemGeometry.paper.flatten(), "paper")
        samePoints(mark["cap"], StemGeometry.cap, "cap")
        samePoints(mark["flap"], StemGeometry.flap, "flap")
        expect(StemGeometry.paper.size == 4)
    }

    @Test fun theOpeningIsTheWindowLessTheFold() {
        val probed = fields(mark["probed"])
        val steps = probed.number("from")!!..probed.number("to")!! step probed.number("step")!!
        val probes = steps.flatMap { y -> steps.map { x -> LayoutPoint(x.toDouble(), y.toDouble()) } }
        samePoints(mark["open"], probes.filter(SplashGeometry::opens), "open")

        val c = StemGeometry.center
        val n = StemGeometry.normal
        fun along(d: Double) = LayoutPoint(c.x + n.x * d, c.y + n.y * d)
        // The fold lies over the window's top right, from 144 to the crease at 222.
        expect(SplashGeometry.opens(along(143.0)) && !SplashGeometry.opens(along(145.0)))
        expect(SplashGeometry.flapContains(along(145.0)) && SplashGeometry.flapContains(along(221.0)))
        expect(!SplashGeometry.flapContains(along(223.0)) && !SplashGeometry.flapContains(along(143.0)))
        expect(SplashGeometry.opens(along(-211.0)) && !SplashGeometry.opens(along(-213.0)))
    }

    /** The pivot is the centre of the largest circle in the opening: no edge is nearer than its radius. */
    @Test fun thePivotSitsInTheMiddleOfTheOpening() {
        same(mark["extent"], SplashGeometry.extent.toList(), "extent")
        assertEquals(SplashGeometry.pivotRadius, SplashGeometry.extent.min(), 1.5)
    }

    /** From the mark's corner, for the density of the contract's first screen. */
    @Test fun theCornersPictureHasTheIPhonesPlace() {
        val fold = fields(file["fold"])
        same(fold["bends_from"], SplashGeometry.bendsFrom, "bends_from")
        same(fold["cap"], SplashLayout.capFrame(places.first().second.scale).list(), "cap")
    }

    private val places = file.list("places").map { place ->
        val (width, height) = place.texts("size").map(String::toDouble)
        place to SplashLayout(LayoutSize(width, height), place.getValue("scale").toString().toDouble())
    }

    @Test fun everyScreenHasTheIPhonesPlaces() {
        expect(places.any { (_, layout) -> layout.scale == 2.625 })
        for ((place, layout) in places) {
            val name = "${layout.size} "
            same(place["unit"], SplashLayout.unit, name + "unit")
            same(place["mark"], layout.markRect.list(), name + "mark")
            same(place["tile"], layout.tileRect.list(), name + "tile")
            same(place["view"], layout.viewRect.list(), name + "view")
            same(place["center"], layout.center.list(), name + "center")
            same(place["pivot"], layout.pivot.list(), name + "pivot")
            same(place["hole_radius"], SplashLayout.holeRadius, name + "hole_radius")
            same(place["zoom_end"], layout.zoomEnd, name + "zoom_end")
        }
    }

    /** At the dive's end the opening covers the whole screen, whichever way it is held. */
    @Test fun theOpeningClearsEveryScreen() {
        for ((_, layout) in places) {
            for ((i, reach) in SplashGeometry.extent.withIndex()) {
                val angle = 2 * Math.PI * i / SplashGeometry.extent.size
                val edge = SplashGeometry.edgeDistance(layout.pivot, layout.size, cos(angle), sin(angle))
                expect(reach * SplashLayout.unit * layout.zoomEnd >= edge, "${layout.size} direction $i")
            }
        }
    }

    /** They are drawn before the window has a size, so only the density may count, and every edge is on a whole pixel. */
    @Test fun thePicturesDependOnlyOnTheDensity() {
        for (scale in listOf(2.0, 2.625, 2.75, 3.0, 3.5)) {
            val upright = SplashLayout(LayoutSize(411.0, 914.0), scale)
            val wide = SplashLayout(LayoutSize(951.0, 669.0), scale)
            for (layout in listOf(upright, wide)) {
                val tile = SplashLayout.tileFrame(scale)
                val view = SplashLayout.viewFrame(scale)
                expect(layout.tileRect.width == tile.width && layout.tileRect.height == tile.height)
                expect(layout.viewRect.width == view.width && layout.viewRect.height == view.height)
                for (value in listOf(layout.markRect.minX, layout.markRect.minY, view.minX, view.minY, view.width, view.height, tile.width, tile.height)) {
                    expect(abs(value * scale - rounded(value * scale)) < 1e-6, "$scale: $value")
                }
            }
        }
    }

    /** Past the crease the ring's paper is folded away, so a hole there would show the app beside the mark. */
    @Test fun theFieldOpensOnlyUnderTheMark() {
        fun along(q: LayoutPoint) = (q.x - StemGeometry.center.x) * StemGeometry.normal.x + (q.y - StemGeometry.center.y) * StemGeometry.normal.y
        val hole = SplashGeometry.fieldHole
        assertEquals((SplashGeometry.flapReach + StemGeometry.creaseDistance) / 2 + 7, hole.maxOf(::along), 1e-9)
        assertEquals((StemGeometry.inner + StemGeometry.outer) / 2, hole.maxOf { hypot(it.x - StemGeometry.center.x, it.y - StemGeometry.center.y) }, 1e-9)
    }

    @Test fun aLayoutIsItsSizeAndDensity() {
        assertEquals(SplashLayout(LayoutSize(400.0, 800.0), 2.0), SplashLayout(LayoutSize(400.0, 800.0), 2.0))
        assertNotEquals(SplashLayout(LayoutSize(400.0, 800.0), 2.0), SplashLayout(LayoutSize(400.0, 801.0), 2.0))
    }
}
