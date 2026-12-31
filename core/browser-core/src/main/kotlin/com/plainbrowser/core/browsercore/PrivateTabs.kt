package com.plainbrowser.core.browsercore

/** The private tabs of all windows, as they are shown or as their files have them (docs/plan/04, D8). */
data class PrivateTabsPicture(val windows: Map<WindowID, List<TabEntry>> = emptyMap(), val splits: List<TabSplit> = emptyList()) {
    override fun toString() = "PrivateTabsPicture"
}
