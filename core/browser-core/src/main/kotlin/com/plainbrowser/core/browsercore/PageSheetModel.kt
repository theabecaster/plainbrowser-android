package com.plainbrowser.core.browsercore

// What the page sheet (More) shows, and in which order (BrowserViewController.pageSheetModel, SH-063). The words and glyphs are the view's.

/**
 * Everything the page sheet can offer.
 *
 * @property id the iPhone's
 * @property waitsFor the step of the plan that builds what the item does. Until then nobody sees it. That step takes the reason away here, and that is all.
 */
enum class PageSheetItem(val id: String, val waitsFor: String? = null) {
    Back("pageSheet.back"),
    Forward("pageSheet.forward"),
    CopyLink("menu.copyLink"),
    Reload("menu.reload"),
    Stop("menu.stop"),

    Find("menu.find"),
    Reader("menu.reader", "02 7.11"),
    Summarize("menu.summarize", "02 7.23"),
    Translate("menu.translate", "02 7.22"),
    Share("menu.share"),

    Favorite("menu.favorite"),
    ReadLater("menu.readLater"),
    Package("menu.savePackage", "02 7.22"),
    Send("menu.sendInPlain", "05"),
    Comments("menu.siteComments", "03 P3-45"),

    Listen("menu.listen", "02 7.17"),
    /** Listen's own menu, while it reads this page. */
    ListenControls("menu.listenControls", "02 7.17"),
    /** Waits for nothing itself: it is there with the first of its rows ([SiteSettingsItem]). */
    SiteSettings("menu.siteSettings"),
    HideControls("menu.hideControls", "03 P3-18"),
    SavePDF("menu.savePDF", "02 7.19"),

    SwapPanes("menu.swapPanes", "03 P3-26"),
    ClosePane("menu.closePane", "03 P3-26"),
    OtherPane("menu.otherPane", "03 P3-26"),
    SidePane("menu.sidePane", "03 P3-27"),
    OtherWindows("menu.otherWindows", "03 P3-29"),

    LeavePrivate("more.leavePrivate", "03 P3-17"),
    Downloads("menu.downloads"),
    NewTab("more.newTab"),
    AllTabs("more.allTabs"),
    History("menu.history"),
    ReadingList("menu.readingList"),
    Packages("menu.packages", "03 P3-41"),
    Favorites("menu.editFavorites"),
    Settings("menu.settings"),
}

/** What the person does in the sheet. The shell decides what becomes of the sheet by it. */
interface PageSheetActions {
    fun chosen(item: PageSheetItem)
    /** The host was tapped: the field takes the page's address. */
    fun editAddress()
}

/** The rows of Site Settings. [waitsFor] is that of [PageSheetItem]. */
enum class SiteSettingsItem(val id: String, val waitsFor: String? = null) {
    ZoomOut("menu.zoomOut", "02 7.14"),
    ZoomReset("menu.zoomReset", "02 7.14"),
    ZoomIn("menu.zoomIn", "02 7.14"),
    HideItems("menu.hideItems", "03 P3-19"),
    /** In the place of [HideItems] once the site has hidden items: hide more, or show them. */
    HiddenItems("menu.hiddenItems", "03 P3-19"),
    DesktopSite("menu.desktopSite", "02 7.14"),
    Blocking("menu.blocking"),
    OpenedPages("menu.openedPages"),
    PrivacyReport("menu.privacyReport"),
    CookieBanners("menu.cookieBanners", "02 7.12"),
    Appearance("menu.pageAppearance", "02 7.14"),
    Popups("menu.popups"),
    Permissions("menu.permissions"),
}

/** What the storage says of a page. Read before the sheet opens, so that it opens complete. */
data class PageMarks(val isFavorite: Boolean, val isSaved: Boolean)

/** A page as it was when the sheet came over it: what is saved, removed or shared there is this page, whichever one has come since. */
data class HeldPage(val address: String, val title: String?, val profile: ProfileID?) {
    override fun toString() = "HeldPage"
}

/**
 * What the sheet needs beside [ControlRules].
 *
 * @property host the site as people read it, or the whole address where it has none
 * @property profile its name, once there are two or more
 * @property marks null: not read, and neither chip shows
 * @property commentsHost the key of the page's thread
 * @property listen what Listen does with this page, not with another one
 * @property runningDownloads so many are in progress as the sheet opens
 * @property arePlacesReady false while the database opens: the places are there and dimmed
 */
data class PageSheetFacts(
    val host: String = "", val isNotSecure: Boolean = false, val profile: String? = null, val marks: PageMarks? = null, val packageFace: PagePackageFace = PagePackageFace.Hidden,
    val canSend: Boolean = false, val commentsHost: String? = null, val listen: ListenFace = ListenFace.Off, val mayHideControls: Boolean = false, val hasOtherWindows: Boolean = false,
    val arePlacesReady: Boolean = true, val site: SiteFacts = SiteFacts(), val runningDownloads: Int = 0,
) {
    /** Without the site and the profile. */
    override fun toString() = "PageSheetFacts"
}

/**
 * What a site's rows need beside [ControlRules].
 *
 * @property report null: no tracker was stopped on the page
 * @property popups whether the site may open them; null: it never tried
 * @property permissions what it asked for
 */
data class SiteFacts(
    val zoom: Double = PageZoom.ACTUAL_SIZE, val isDesktop: Boolean = false, val isBlocking: Boolean = true, val wasOpenedAnyway: Boolean = false, val report: PageReport? = null,
    val appearance: SiteAppearance = SiteAppearance(), val popups: Boolean? = null, val permissions: Map<SitePermission, SitePermissionValue> = emptyMap(),
)

/** @property isOn it holds: a favorite, the reader that is open. It shows in the accent, and a tap takes it back @property running so many are in progress. 0 says nothing */
data class PageSheetCell(val item: PageSheetItem, val isOn: Boolean = false, val isEnabled: Boolean = true, val running: Int = 0)

sealed interface PageSheetRow {
    /** One action, or one menu, over the whole width. */
    data class One(val cell: PageSheetCell) : PageSheetRow
    /** Small ones side by side in one card, two or more. */
    data class Chips(val cells: List<PageSheetCell>) : PageSheetRow
}

data class PageSheetAddress(
    val host: String, val isNotSecure: Boolean, val profile: String?, val back: PageSheetCell?, val forward: PageSheetCell?, val copy: PageSheetCell, val reload: PageSheetCell?,
) {
    override fun toString() = "PageSheetAddress"
}

/**
 * One order in every state. A block is there where it applies, and none ever moves: the address, the tiles, the page's chips, its rows, the window's chips, Leave Private, Downloads, the tabs and
 * the places.
 *
 * @property siteSettings the menu of [PageSheetItem.SiteSettings], in its sections
 */
data class PageSheetModel(
    val address: PageSheetAddress? = null, val tiles: List<PageSheetCell> = emptyList(), val rows: List<PageSheetRow> = emptyList(), val siteSettings: List<List<SiteSettingsItem>> = emptyList(),
) {
    /** Then there is no sheet to open, and no More in the bar. */
    val isEmpty: Boolean get() = address == null && tiles.isEmpty() && rows.isEmpty()

    companion object {
        /**
         * @param isBuilt whether Plain can do it yet
         * @param isBuiltForSite the same for a row of Site Settings
         */
        fun of(
            rules: ControlRules, facts: PageSheetFacts, isBuilt: (PageSheetItem) -> Boolean = { it.waitsFor == null }, isBuiltForSite: (SiteSettingsItem) -> Boolean = { it.waitsFor == null },
        ): PageSheetModel {
            fun cell(item: PageSheetItem, applies: Boolean, isOn: Boolean = false, isEnabled: Boolean = true) = if (applies && isBuilt(item)) PageSheetCell(item, isOn, isEnabled) else null
            fun history(item: PageSheetItem, rule: ControlVisibility) = cell(item, rule.isVisible, isEnabled = rule.isEnabled)

            val tail = tail(rules, facts, ::cell)
            if (!rules.shareAndCopy) return PageSheetModel(rows = tail)

            val address = PageSheetAddress(
                facts.host, facts.isNotSecure, facts.profile, history(PageSheetItem.Back, rules.back), history(PageSheetItem.Forward, rules.forward), PageSheetCell(PageSheetItem.CopyLink),
                when (rules.reload) {
                    ReloadItem.Reload -> PageSheetCell(PageSheetItem.Reload)
                    ReloadItem.Stop -> PageSheetCell(PageSheetItem.Stop)
                    ReloadItem.Hidden -> null
                },
            )
            val tiles = listOfNotNull(
                cell(PageSheetItem.Find, rules.findOnPage),
                cell(PageSheetItem.Reader, rules.reader != ReaderItem.Hidden, isOn = rules.reader == ReaderItem.Hide),
                cell(PageSheetItem.Summarize, rules.summarizePage),
                cell(PageSheetItem.Translate, rules.translate != TranslateItem.Hidden, isOn = rules.translate == TranslateItem.ShowOriginal),
            ).take(TILES_BESIDE_SHARE) + PageSheetCell(PageSheetItem.Share)
            val chips = listOfNotNull(
                cell(PageSheetItem.Favorite, rules.favorite && facts.marks != null, isOn = facts.marks?.isFavorite == true),
                cell(PageSheetItem.ReadLater, rules.readLater && facts.marks != null, isOn = facts.marks?.isSaved == true),
                cell(PageSheetItem.Package, !rules.state.isPrivate && facts.packageFace != PagePackageFace.Hidden, isOn = facts.packageFace == PagePackageFace.Saved),
                cell(PageSheetItem.Send, rules.sendInPlain && facts.canSend),
                cell(PageSheetItem.Comments, rules.siteComments(facts.commentsHost)),
            )
            val site = siteSettings(rules, facts.site).map { it.filter(isBuiltForSite) }.filter { it.isNotEmpty() }
            val isRead = facts.listen != ListenFace.Off
            val page = listOfNotNull(
                cell(PageSheetItem.ListenControls, isRead),
                cell(PageSheetItem.Listen, !isRead && rules.listenToPage),
                cell(PageSheetItem.SiteSettings, site.isNotEmpty()),
                cell(PageSheetItem.HideControls, facts.mayHideControls),
                cell(PageSheetItem.SavePDF, rules.savePDF),
            )
            return PageSheetModel(address, tiles, listOfNotNull(row(chips)) + page.map(PageSheetRow::One) + tail, site)
        }

        /** What stands below the page's own, and alone where there is no page. */
        private fun tail(rules: ControlRules, facts: PageSheetFacts, cell: (PageSheetItem, Boolean, Boolean, Boolean) -> PageSheetCell?): List<PageSheetRow> {
            fun plain(item: PageSheetItem, applies: Boolean = true) = cell(item, applies, false, true)
            fun place(item: PageSheetItem) = cell(item, true, false, facts.arePlacesReady)
            val window = listOfNotNull(
                plain(PageSheetItem.SwapPanes, rules.paneItems),
                plain(PageSheetItem.ClosePane, rules.paneItems),
                plain(PageSheetItem.OtherPane, rules.shareAndCopy && rules.openInOtherPane),
                cell(PageSheetItem.SidePane, rules.sidePane != SidePaneItem.Hidden, rules.sidePane == SidePaneItem.Hide, true),
                plain(PageSheetItem.OtherWindows, facts.hasOtherWindows),
            )
            val tabs = listOfNotNull(plain(PageSheetItem.NewTab, rules.moreNewTab), plain(PageSheetItem.AllTabs, rules.moreShowAllTabs))
            val places = listOf(PageSheetItem.History, PageSheetItem.ReadingList, PageSheetItem.Packages, PageSheetItem.Favorites, PageSheetItem.Settings).mapNotNull(::place)
            // Six do not fit side by side.
            val isApart = tabs.size > 1 || tabs.size + places.size > FixedChoices.placesChipsPerRow
            return listOfNotNull(
                row(window),
                plain(PageSheetItem.LeavePrivate, !rules.moreNewTabOpensPrivate)?.let(PageSheetRow::One),
                plain(PageSheetItem.Downloads, rules.downloads)?.copy(running = facts.runningDownloads)?.let(PageSheetRow::One),
            ) + if (isApart) listOfNotNull(row(tabs), row(places)) else listOfNotNull(row(tabs + places))
        }

        /** Zoom first, for it answers in place. Then what is hidden, the site's choices and what it asked for. */
        private fun siteSettings(rules: ControlRules, site: SiteFacts): List<List<SiteSettingsItem>> {
            val zoom = if (rules.zoom) listOf(SiteSettingsItem.ZoomOut, SiteSettingsItem.ZoomReset, SiteSettingsItem.ZoomIn) else emptyList()
            val hidden = if (rules.hideItems) listOf(if (rules.showHiddenItems) SiteSettingsItem.HiddenItems else SiteSettingsItem.HideItems) else emptyList()
            if (!rules.desktopSite) return listOf(zoom, hidden)
            val choices = buildList {
                add(SiteSettingsItem.DesktopSite)
                if (rules.blockingToggle) {
                    add(SiteSettingsItem.Blocking)
                    if (site.isBlocking && site.wasOpenedAnyway) add(SiteSettingsItem.OpenedPages)
                    if (site.isBlocking && site.report != null) add(SiteSettingsItem.PrivacyReport)
                }
                if (rules.cookieBanners != CookieBannersItem.Hidden) add(SiteSettingsItem.CookieBanners)
                if (rules.pageAppearanceMenu) add(SiteSettingsItem.Appearance)
                if (site.popups != null) add(SiteSettingsItem.Popups)
            }
            return listOf(zoom, hidden, choices, if (site.permissions.isNotEmpty()) listOf(SiteSettingsItem.Permissions) else emptyList())
        }

        private fun row(cells: List<PageSheetCell>): PageSheetRow? = when (cells.size) {
            0 -> null
            1 -> PageSheetRow.One(cells.single())
            else -> PageSheetRow.Chips(cells)
        }

        /** Share is always there, and always last. */
        private const val TILES_BESIDE_SHARE = 3
    }
}
