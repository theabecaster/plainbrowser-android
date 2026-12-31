package com.plainbrowser.ui.designsystem

/** Steps of space, in dp. Layout uses these, not numbers of its own. */
object Spacing {
    const val xxs = 2f
    const val xs = 4f
    const val s = 8f
    const val m = 12f
    const val l = 16f
    const val xl = 24f
}

/** Corner radii, in dp. */
object Radius {
    const val small = 6f
    const val medium = 8f
    const val large = 10f
}

/** The thin line round a card. */
object Edge {
    /** In dp: the iPhone's paper cards have a border of half a point. */
    const val hairline = 0.5f

    /** The line in whole pixels at a screen's [density], one at least: Views and Compose each round a width their own way. */
    fun pixels(density: Float): Int = Math.round(hairline * density).coerceAtLeast(1)
}

/** Fixed sizes of the shell's controls, in dp. */
object Metrics {
    /** The least a finger is offered. The iPhone's is 44; Android asks for 48. What is drawn keeps the iPhone's size (docs/plan/03, TD-038). */
    const val tapTarget = 48f
    /** What is drawn where the iPhone uses its 44 pt tap target as a size. */
    const val controlSize = 44f
    /** A suggestion row's height. */
    const val rowHeight = 52f
    /** A favorite's tile above the keyboard. */
    const val favoriteTile = 52f
}

/** The edge around a tab's plate in the tab lists, in dp. */
object TabPlateEdge {
    /** A tab not on screen. */
    const val hairline = 0.5f
    /** The tab of a split's other pane. */
    const val otherPane = 1f
    /** The tab on screen: its Lagoon ring. */
    const val onScreen = 1.5f
}
