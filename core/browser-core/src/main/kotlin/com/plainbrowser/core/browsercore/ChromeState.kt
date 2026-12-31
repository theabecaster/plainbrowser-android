package com.plainbrowser.core.browsercore

// What the rules of ControlRules.kt are asked about, and what they answer (ControlRules.swift).

/** How a control appears in the current state. */
enum class ControlVisibility {
    /** Shown and working. */
    Shown,
    /** Shown but disabled: it applies, but cannot act right now. */
    Dimmed,
    /**
     * Not on screen. Under the top bar's and the phone bar's capsules it gives up its slot (the capsule holds what shows); the anchored
     * buttons (Back, Tabs, More) never move for it.
     */
    Hidden,
    ;

    val isVisible: Boolean get() = this != Hidden
    val isEnabled: Boolean get() = this == Shown

    /** Hidden in place becomes dimmed, where a bar keeps its shape inside a mode (principle 5). */
    fun dimmingInsteadOfHiding(dims: Boolean): ControlVisibility = if (dims && this == Hidden) Dimmed else this
}

/** The bar's third slot (§3). Its long press is always the tabs menu. */
enum class TabsSlotFace {
    /** The switcher has a card to show: a tap opens the gallery, as the swipe up does. */
    Tabs,
    /** On the start screen with nothing else open: you are already in a new tab. */
    Hidden,
}

/** What the page in the tab on screen is doing (§7, item 7). */
enum class PageCondition { Loading, Loaded, Failed, Crashed, AwaitingResubmit }

/** What the page menu's first item is (§4). */
enum class ReloadItem { Reload, Stop, Hidden }

/** The reload control inside the resting pill (§3). Its long press offers Reload Without Cache. */
enum class PillReloadFace { Reload, Stop, Hidden }

/** The reader item in the page menu (§4). */
enum class ReaderItem { Show, Hide, Hidden }

/** The side pane item in the page menu (§4), or nothing where the pane can't show (phones, a foldable's outer screen). */
enum class SidePaneItem { Show, Hide, Hidden }

/**
 * The page appearance control inside the resting pill (§3): the glyph of what the page shows, [Off] by the user's choice, or [Hidden] while
 * Plain changes nothing. One enum where Swift has `shown(PageAppearance)`, so an answer allocates nothing.
 */
enum class PageAppearanceIndicator { Dark, Light, Off, Hidden }

/** What page appearance is doing on the page on screen, toward the colors it shows in (dark in dark colors, light in light). */
enum class DarkPagesPage {
    /** A page that already shows that way by its own design, or not checked yet. */
    None,
    /** The page could be converted, and nothing is chosen (Off by default). */
    Available,
    /** Plain converts the page (darkens a light one, lightens a dark one). */
    Converted,
    /** The page could be converted, and the user chose Off for this site. */
    Off,
}

/** The translate item in the page menu (§4). */
enum class TranslateItem { Translate, ShowOriginal, Hidden }

/** The cookie banner item in Site Settings (§4). */
enum class CookieBannersItem {
    /** Plain answers the site's cookie banner (rejecting where it can): offer to stop. */
    TurnOff,
    /** The user stopped it for this site: offer to start again. */
    TurnOn,
    Hidden,
}

/** A shortcut under the start screen's mark. */
enum class StartShortcut { PrivateTab, RegularTab, ReopenClosedTab, ArchivedTabs, ImportData, Messages }

/** The state of the browser screen, in the terms of docs/state-rules.md §2 (iOS). A new one is the first run, before any tab. */
data class ChromeState(
    /** A tab is on screen. An empty tab counts; no tab at all (first run) does not. */
    val hasTab: Boolean = false,
    /**
     * The tab on screen is its list's fallback (`TabStore.fallbackTabIDs`): the empty tab Plain made where the last tab closed, or at launch
     * with none. Alone, it stands where "no tab" stood ([ControlRules.standsForNoTab]).
     */
    val isFallback: Boolean = false,
    /** The tab on screen has an address: loaded, loading, failed or crashed. False is Start. */
    val hasPage: Boolean = false,
    val condition: PageCondition = PageCondition.Loaded,
    val isPrivate: Boolean = false,
    /** Back has something to do on the page: history, the reader to close, or an opener to return to ([BackRules.pageStep]). */
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isReaderOpen: Boolean = false,
    val isFindOpen: Boolean = false,
    /** The search field is open (Editing mode). */
    val isEditing: Boolean = false,
    /** The Downloads list has a row: one running, or one kept whose file is still there. */
    val hasDownloads: Boolean = false,
    /** The search field holds a query (not only spaces). */
    val hasQuery: Boolean = false,
    /** The empty field shows rows of its own (recent pages, closed tabs, a copied link). */
    val showsFocusRows: Boolean = false,
    /** Open tabs besides the one on screen, regular and private together. An empty tab is a tab and counts (principle 7). */
    val others: Int = 0,
    /** Tabs in the on-screen tab's own list (regular or private), itself included. */
    val listCount: Int = 0,
    /** Tabs of that list Close All Tabs would close: pinned tabs stay (`closeAllKeepsPinnedTabs`). */
    val closableInList: Int = 0,
    /** Tabs of that list Close Other Tabs would close (`TabStore.otherTabs`). */
    val closableOthers: Int = 0,
    /** The bar swipe has a neighbour on that side in the list. */
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    /** A tab switch runs or presses wait behind it: Next and Previous Tab still reach the queue and resolve when their turn comes. */
    val isSwitchingTabs: Boolean = false,
    /** The recently closed stack holds a batch. */
    val hasClosed: Boolean = false,
    /** The archive holds at least one tab. */
    val hasArchived: Boolean = false,
    /** The window's profile keeps nothing yet and the import offer was never retired. */
    val offersImport: Boolean = false,
    /** The buttons sit in the system's vertical bar. Never set on Android, which has none (SH-052): only the shared cases set it. */
    val usesVerticalBar: Boolean = false,
    /** The buttons sit in the top bar of a wide window: Back and Forward are always in its row, dimmed when they have nothing to do. */
    val usesTopBar: Boolean = false,
    // Facts about the page, for the page menu.
    val isWebPage: Boolean = false,
    /** The tab shows a shared post in Plain's post frame: never a web page, and the page's own tools have nothing to act on. */
    val isPostFrame: Boolean = false,
    val isReaderAvailable: Boolean = false,
    val isPDF: Boolean = false,
    /** What page appearance is doing on the page. */
    val darkPages: DarkPagesPage = DarkPagesPage.None,
    /** The page appearance the page's site gets (its own choice, else the default), and whether it is the site's own. */
    val pageAppearance: PageAppearance = PageAppearance.Off,
    val pageAppearanceIsOwn: Boolean = false,
    /** The page's language is known, can be translated on the device, and is not one the user reads. */
    val isForeignLanguage: Boolean = false,
    /** The page's language is known and is not one the user reads, whether or not the device can translate it. */
    val isUnreadLanguage: Boolean = false,
    /** The on-device model writes in the page's language, or the language isn't known yet. False only for a known language it lacks. */
    val isSummaryLanguage: Boolean = true,
    /** The page shows translated text, or a translation is on its way. */
    val isTranslated: Boolean = false,
    /** The user turned cookie banner handling off for this site. */
    val isCookieBannersOff: Boolean = false,
    /** Items the user hid on this site, for the kind of tab on screen. */
    val hiddenItemCount: Int = 0,
    /** Hide Distracting Items is picking on the page: the bar stands aside, as for Find. */
    val isHidingItems: Boolean = false,
    /** Messages exists in this app. */
    val offersMessages: Boolean = false,
    /** Messages is the side pane's section, on screen. */
    val isMessagesInPane: Boolean = false,
    /** The window is narrower than `FixedChoices.phoneBarForwardMinWidth`. */
    val isNarrowWindow: Boolean = false,
    /** Messages fills the window, the page under it. */
    val isMessagesSurfaceOpen: Boolean = false,
    /** The page's address has a Site Comments thread. False in a private tab, where there is none. */
    val hasCommentThread: Boolean = false,
    /** The page can be a favorite (an address that history records). */
    val isRecordable: Boolean = false,
    /** A split can show (width and height both regular). */
    val canSplit: Boolean = false,
    /** Two panes show; the rules describe the focused one. */
    val isSplit: Boolean = false,
    /** The side pane can show here (the top bar's windows). */
    val canShowSidePane: Boolean = false,
    /** The side pane is open in this window. */
    val isSidePaneOpen: Boolean = false,
    /** The sidebar (Tab Layout Left or Right) is in effect: it is the tab list. */
    val sideTabs: Boolean = false,
    /** TalkBack or Switch Access runs: the bar stays reachable, never hidden. */
    val usesAssistiveTech: Boolean = false,
    /** The on-device model can run now. */
    val isAIAvailable: Boolean = false,
    /** The search field holds text that would search, not an address. */
    val queryIsSearch: Boolean = false,
)
