package com.plainbrowser.core.browsercore

import kotlin.math.abs

// The side tabs sidebar's states and the drag of its edge (TabGalleryUI/SidebarModel.swift). Where a dragged tab lands comes with the sidebar.

/** The sidebar's resting states, narrowest first. Hidden shows no sidebar; Rail shows favicons only; Expanded shows favicons and titles. */
enum class SidebarState {
    Hidden, Rail, Expanded;

    /** The sidebar's width at rest. */
    val width: Double
        get() = when (this) {
            Hidden -> 0.0
            Rail -> FixedChoices.sidebarRailWidth
            Expanded -> FixedChoices.sidebarExpandedWidth
        }
}

/**
 * How a drag on the sidebar's edge moves it between states: the edge follows the finger 1:1 between Hidden and the widest allowed state and
 * rubber-bands past it; on release it springs to the state nearest the width the release velocity projects to.
 *
 * @property widest the widest state the sidebar may rest in now (Rail while a split shows or the screen is partly folded)
 */
class SidebarDrag(val widest: SidebarState) {
    /** The sidebar's width while the finger has moved it to [proposed]. */
    fun trackedWidth(proposed: Double): Double {
        val maximum = widest.width
        return if (proposed > maximum) maximum + (proposed - maximum) * RUBBER_BAND else swiftMax(0.0, proposed)
    }

    /** Where the sidebar rests when the finger lifts at [width] moving at [velocity] dp a second (positive widens). */
    fun restingState(width: Double, velocity: Double): SidebarState {
        val projected = width + velocity * PROJECTION
        return SidebarState.entries.filter { it <= widest }.minBy { abs(it.width - projected) }
    }

    companion object {
        /** How far ahead the release velocity projects, in seconds: a flick reaches the next state, a slow release stays. */
        const val PROJECTION = 0.18

        /** Past the widest state the edge moves at this share of the finger. */
        const val RUBBER_BAND = 0.25
    }
}
