package com.plainbrowser.core.browsercore

/**
 * How Site Settings shows a permission that a site asked for.
 *
 * @property isFixed nothing in Plain changes it, nor its page in the phone's settings: the row is dimmed
 */
enum class SitePermissionValue(val label: Localized, val isFixed: Boolean = false) {
    ALLOWED(Localized("sitePermission.allowed")),
    NOT_ALLOWED_HERE(Localized("Not Allowed Here")),
    /** No site can use it. */
    OFF_IN_SETTINGS(Localized("Off in Settings")),
    RESTRICTED(Localized("Restricted"), isFixed = true),
    /** For the whole phone. */
    LOCATION_OFF(Localized("sitePermission.locationOff"), isFixed = true),
}

/** How a site is shown, and whose choice that is. */
data class SiteAppearance(
    val current: PageAppearance = PageAppearance.Off, /** The site has a choice of its own. */ val isOwn: Boolean = false, /** There is a default for all sites. */ val hasDefault: Boolean = false,
)

/**
 * What the person chose in Site Settings, for the site that this was opened for.
 *
 * @property haptic what is felt as it is done; null where something opens instead, or where that waits for the disk
 */
sealed class SiteChoice(val haptic: HapticKind? = HapticKind.Selection) {
    /** A tick for each step, and the commit at the page's own size. */
    data class Zoom(val to: Double) : SiteChoice(if (PageZoom.percent(to) == PageZoom.percent(PageZoom.ACTUAL_SIZE)) HapticKind.Tap else HapticKind.Selection)
    data class Desktop(val isOn: Boolean) : SiteChoice()
    data class Blocking(val isOn: Boolean) : SiteChoice()
    /** The pages that were opened although Plain blocks them are blocked again. */
    data object ForgetOpenedPages : SiteChoice()
    /** That of the page that the sheet was opened for, also when the tab has gone on. */
    data class PrivacyReport(val page: PageReport) : SiteChoice(null)
    data class CookieBanners(val isOn: Boolean) : SiteChoice()
    data class Appearance(val pick: PageAppearance) : SiteChoice()
    data object AppearanceForAllSites : SiteChoice()
    data class Popups(val isAllowed: Boolean) : SiteChoice()
    data class Permission(val of: SitePermission, val isAllowed: Boolean) : SiteChoice(null) {
        fun felt(isSaved: Boolean) = if (isSaved) HapticKind.Selection else HapticKind.NothingThere
    }
    /** The phone keeps [of] from Plain, and only its settings change that. */
    data class PhoneSettings(val of: SitePermission) : SiteChoice(null)
    data object HideItems : SiteChoice(null)
    data object ShowHiddenItems : SiteChoice()
}
