package com.plainbrowser.core.browsercore

/** What of the system's bars is away, and how it comes back when somebody pulls it in. */
data class SystemBars(val hidesStatus: Boolean, val hidesNavigation: Boolean, val comesBack: ComesBack) {
    enum class ComesBack {
        /** Over the page, and it leaves by itself (`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`). */
        ForAMoment,

        /** To stay, until Plain hides it again (`BEHAVIOR_DEFAULT`). The swipe home and Back work at the first try. */
        ToStay,
    }
}

/**
 * The one answer for the window's system bars, so the turn of a phone and frameless never work against each other.
 *
 * @property width the window's, and [height]; in dp like the screen's
 * @property hasButtons the system shows its three buttons: Back and Home stay one tap away
 */
data class SystemBarsRule(
    val width: Double, val height: Double, val screenWidth: Double, val screenHeight: Double, val isFrameless: Boolean = false,
    val hasButtons: Boolean = false,
) {
    /** A tablet and an open fold keep the clock, as does a window that shares the screen. */
    private val isPhoneOnItsSide: Boolean
        get() = width > height && width == screenWidth && height == screenHeight && height < tabletLeast

    val bars: SystemBars
        get() = SystemBars(
            hidesStatus = isFrameless || isPhoneOnItsSide, hidesNavigation = isFrameless && !hasButtons,
            comesBack = if (isFrameless) SystemBars.ComesBack.ToStay else SystemBars.ComesBack.ForAMoment
        )

    private companion object {
        /** Android's own line between phones and tablets, for the shorter side. */
        const val tabletLeast = 600.0
    }
}
