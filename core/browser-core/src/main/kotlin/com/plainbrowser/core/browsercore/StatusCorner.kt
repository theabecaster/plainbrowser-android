package com.plainbrowser.core.browsercore


/**
 * The corner the system's status items keep to (ShellUI/TopChrome.swift): the iPhone Duo's inner screen has its clock and battery in one. Android's
 * status bar spans the width, so its shell passes no corner. The rules stay whole: a window with a corner of its own would use them.
 *
 * On iOS the corner comes from the safe area and its corner-adaptive variant, or from what the system reports as covered.
 */
object StatusCorner {
    /**
     * The corner in the root view's coordinates, or null where the status bar spans the width (the adapted guide is no shorter than the safe area,
     * or no wider at either side).
     *
     * The adapted guide's top is what the row may use beside the corner; its leading or trailing inset is how far the corner reaches in. The corner
     * then runs from that inset to the edge, from the adapted top down to the safe area's top.
     */
    fun rect(
        width: Double, safeTop: Double, safeLeft: Double, safeRight: Double, adaptedTop: Double, adaptedLeft: Double, adaptedRight: Double,
    ): LayoutRect? {
        // Half a point either way is rounding, not a corner.
        val slack = 0.5
        if (!(width > 0 && adaptedTop < safeTop - slack)) return null
        val top = swiftMax(adaptedTop, 0.0)
        val height = safeTop - top
        // The side the guide grew on more holds the corner.
        if (adaptedRight > safeRight + slack && adaptedRight - safeRight >= adaptedLeft - safeLeft) {
            return LayoutRect(width - adaptedRight, top, adaptedRight - safeRight, height)
        }
        if (adaptedLeft > safeLeft + slack) return LayoutRect(safeLeft, top, adaptedLeft - safeLeft, height)
        return null
    }

    /**
     * A covered region as the system reports it: its [frame], which includes the margins it keeps around the element, and the element's own rect
     * inside them.
     */
    class Region(val frame: LayoutRect, reserved: LayoutRect? = null) {
        val reserved: LayoutRect = reserved ?: frame
    }

    /** What the corner was read from, for the log. */
    enum class Source {
        /** The status items' own region. */
        StatusRegion,

        /** The corner-adaptive guide alone. */
        Guide,

        /** The camera the status items wrap, plus [FixedChoices.statusItemsReach]. */
        Camera,

        /** The guide's reach across, the camera's row up and down. */
        GuideAndCamera,

        /** Nothing reported yet under a safe area high enough to hold the row beside the items: assumed at the top right. */
        Assumed,
    }

    data class Reading(val rect: LayoutRect, val source: Source)

    /**
     * The corner from everything the system reports, in order:
     * 1. the status items' own region ([statusRegion]): the most direct word;
     * 2. the guide, which says how far across the status items reach; with a camera they wrap on the same side, the camera's row up and down;
     * 3. the camera alone;
     * 4. none of them under a safe area high enough to hold the row beside the items: the region assumed ([assumedRegion]), so the row never drops
     *    under the whole safe area while the regions are on their way.
     */
    fun read(
        width: Double, safeTop: Double, safeLeft: Double, safeRight: Double, adaptedTop: Double, adaptedLeft: Double, adaptedRight: Double,
        occlusions: List<Region>,
    ): Reading? {
        statusRegion(occlusions, width, safeTop)?.let { return Reading(it, Source.StatusRegion) }
        val guide = rect(width, safeTop, safeLeft, safeRight, adaptedTop, adaptedLeft, adaptedRight)
        val camera = camera(occlusions, width, safeTop)
        return when {
            guide != null && camera != null && (guide.midX > width / 2) == (camera.midX > width / 2) ->
                Reading(LayoutRect(guide.minX, camera.minY, guide.width, camera.height), Source.GuideAndCamera)
            guide != null -> Reading(guide, Source.Guide)
            camera != null -> Reading(camera, Source.Camera)
            else -> assumedRegion(width, safeTop)?.let { Reading(it, Source.Assumed) }
        }
    }

    /** The same from frames alone. */
    @JvmName("readFrames")
    fun read(
        width: Double, safeTop: Double, safeLeft: Double, safeRight: Double, adaptedTop: Double, adaptedLeft: Double, adaptedRight: Double,
        occlusions: List<LayoutRect>,
    ): Reading? = read(width, safeTop, safeLeft, safeRight, adaptedTop, adaptedLeft, adaptedRight, occlusions.map { Region(it) })

    /**
     * The status items' row where the system has reported nothing yet but the safe area's top is high enough to hold the row beside them. Null under
     * a status bar that spans the width.
     */
    fun assumedRegion(width: Double, safeTop: Double): LayoutRect? {
        if (!(width > 0 && safeTop >= FixedChoices.statusZoneAssumedMinimumTop)) return null
        val region = FixedChoices.statusRegionAssumedWidth
        return statusRegion(listOf(Region(LayoutRect(width - region, 0.0, region, safeTop))), width, safeTop)
    }

    /**
     * Which side a region that can hold a corner element is on: inside the top safe area and wholly within [reach] of one side edge (true for the
     * trailing side, false for the leading one). Null for anything below the safe area's top or further toward the middle.
     */
    private fun cornerSide(region: Region, width: Double, safeTop: Double, reach: Double): Boolean? {
        val frame = region.frame
        // A point or two past the safe area's top is rounding.
        if (!(frame.height > 0 && frame.minY < safeTop && frame.maxY <= safeTop + FixedChoices.statusZoneRounding)) return null
        return if (frame.minX >= width - reach) true else if (frame.maxX <= reach) false else null
    }

    /** The row a corner element sits on: centered on it, at least a row high, never above the top. */
    private fun band(rect: LayoutRect): Lane {
        val half = swiftMax(rect.height, TopChromeGeometry.rowHeight) / 2
        return swiftMax(0.0, rect.midY - half)..(rect.midY + half)
    }

    /**
     * The status items' own region: a corner region that reaches the screen's side edge. Its frame includes margins kept for interactive content; the
     * items start [FixedChoices.statusRegionPadding] inside it, or where the region's own margins say, whichever is further in. The row is centered
     * on the items: on the region's reserved rect where its margins make that shorter than the frame, else a row high,
     * [FixedChoices.statusRegionBottomPadding] above the region's bottom.
     */
    fun statusRegion(regions: List<Region>, width: Double, safeTop: Double): LayoutRect? {
        val padding = FixedChoices.statusRegionPadding
        for (region in regions) {
            val trailing = cornerSide(region, width, safeTop, reach = width / 2) ?: continue
            val frame = region.frame
            val reserved = region.reserved
            val rowHeight = TopChromeGeometry.rowHeight
            val items =
                if (reserved.height < frame.height - 0.5) reserved
                else LayoutRect(reserved.minX, frame.maxY - FixedChoices.statusRegionBottomPadding - rowHeight, reserved.width, rowHeight)
            val band = band(items)
            if (trailing && frame.maxX >= width - 0.5) {
                val left = swiftMin(swiftMax(reserved.minX, frame.minX + padding), width)
                return LayoutRect(left, band.start, width - left, band.width)
            }
            if (!trailing && frame.minX <= 0.5) {
                val right = swiftMax(swiftMin(reserved.maxX, frame.maxX - padding), 0.0)
                return LayoutRect(0.0, band.start, right, band.width)
            }
        }
        return null
    }

    /**
     * The corner around a camera the status items wrap: a corner region clear of the side edge, in the window's outer quarter (a camera never
     * widens). It reaches [FixedChoices.statusItemsReach] past the camera toward the middle and is centered on the camera's row, at least a row high.
     */
    fun camera(regions: List<Region>, width: Double, safeTop: Double): LayoutRect? {
        val reach = FixedChoices.statusItemsReach
        for (region in regions) {
            val trailing = cornerSide(region, width, safeTop, reach = width * 0.25) ?: continue
            val camera = region.reserved
            val band = band(camera)
            return if (trailing) LayoutRect(camera.minX - reach, band.start, width - camera.minX + reach, band.width)
            else LayoutRect(0.0, band.start, camera.maxX + reach, band.width)
        }
        return null
    }

    /** The corner from covered frames alone (no guide): the status items' region, else a camera. */
    fun rect(aroundOcclusions: List<LayoutRect>, width: Double, safeTop: Double): LayoutRect? {
        val regions = aroundOcclusions.map { Region(it) }
        return statusRegion(regions, width, safeTop) ?: camera(regions, width, safeTop)
    }
}
