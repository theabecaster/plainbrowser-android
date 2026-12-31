package com.plainbrowser.core.browsercore

/**
 * Which controls show in a [ChromeState] (docs/state-rules.md of iOS, §3 to §5 and §8; ControlRules.swift). The shell describes the state it
 * is in and applies the answer; every "is this control on screen?" is decided here. The Messages, Packages, Listen and Site Comments parts
 * are in files of their own.
 *
 * Wrapping a state costs nothing, and no answer but [startShortcuts] allocates: a drag may ask on every frame.
 */
@JvmInline
value class ControlRules(val state: ChromeState) {
    /** Start mode: no page in the tab on screen. */
    val isStart: Boolean get() = !state.hasPage

    /** The page shows and can be read, scrolled and zoomed (loading or loaded). */
    private val isPageShowing: Boolean
        get() = state.hasPage && (state.condition == PageCondition.Loading || state.condition == PageCondition.Loaded)

    // The bar (§3)

    /** Editing hides the button bar (the keyboard and the field take the bottom), and so do Find on Page and Hide Items with their own bars. */
    val barShown: Boolean get() = !state.isEditing && !state.isFindOpen && !state.isHidingItems

    /**
     * Start with the field closed: the bar holds at most Tabs and More, so it shrinks to a round glass button beside the pill instead of a
     * full-width bar with one button at its end. Start is its own mode, so the bar may change shape (principle 5).
     */
    val barBesidePill: Boolean get() = isStart && !state.isEditing && !state.usesVerticalBar

    /** The phone's own bottom bar holds the buttons in one row: Back, the pill, then Messages and More. */
    val usesPhoneBar: Boolean get() = !state.usesVerticalBar && !state.usesTopBar

    /**
     * The bar may leave the screen while the user reads: only on a loaded page. Not while it loads (the pill carries the progress), not on a
     * failed, crashed or resend page (its button is the next step), not while editing or finding, and never for TalkBack or Switch Access,
     * which need the bar in reach. The page must also be long enough, which the shell checks.
     */
    val chromeMayHide: Boolean
        get() = isPageShowing && state.condition == PageCondition.Loaded && !state.isEditing && !state.isFindOpen && !state.usesAssistiveTech

    /**
     * Leftmost; dim on a page, so its place stays muscle memory. Hidden on Start, except in the wide top bar, where Back and Forward are
     * always in the row (owner, 2026-11-29). This is the button; system Back is [BackRules].
     */
    val back: ControlVisibility
        get() = when {
            isStart -> if (state.usesTopBar) ControlVisibility.Dimmed else ControlVisibility.Hidden
            // A narrow phone's bar has one place for history: with nowhere back, Forward has it.
            narrowPhoneBar && !state.canGoBack && forward.isVisible && state.canGoForward -> ControlVisibility.Hidden
            state.canGoBack -> ControlVisibility.Shown
            else -> ControlVisibility.Dimmed
        }

    /** The phone bar of a window narrower than `FixedChoices.phoneBarForwardMinWidth`: one place for Back or Forward. */
    val narrowPhoneBar: Boolean get() = usesPhoneBar && state.isNarrowWindow

    /**
     * Hidden until there is somewhere forward; dim in the wide top bar, which always shows it. In the reader it does nothing, so a Forward
     * already showing dims. In the phone bar a hidden Forward gives its slot to the pill, and the change waits while a finger is on the bar
     * ([forwardHeld]).
     */
    val forward: ControlVisibility
        get() {
            if (isStart) return if (state.usesTopBar) ControlVisibility.Dimmed else ControlVisibility.Hidden
            val rule = when {
                !state.canGoForward -> ControlVisibility.Hidden
                state.isReaderOpen -> ControlVisibility.Dimmed
                else -> ControlVisibility.Shown
            }
            return rule.dimmingInsteadOfHiding(state.usesVerticalBar || state.usesTopBar)
        }

    /**
     * Forward in the phone bar's row: always, except on a narrow phone while Back can act. There it is in Back's long press and the page
     * sheet's address row; with nowhere back it takes Back's place, so the history place is never empty and never two wide.
     */
    val forwardInPhoneBar: Boolean get() = !narrowPhoneBar || !state.canGoBack

    /**
     * New Tab in the wide top bar, in every state: New Tab always adds a tab, so there is always one to add (owner, 2026-11-29). Never in the
     * phone bar: there it is the tabs menu's first item, the page sheet's chip ([moreNewTab]), the swipe past the last tab and the
     * switcher's "+".
     */
    val newTab: ControlVisibility get() = if (usesPhoneBar || usesSkinnyBar) ControlVisibility.Hidden else ControlVisibility.Shown

    /**
     * No tab of the user's on screen: none at all (before the saved tabs are in), or a fallback tab alone in its list (principle 1), whatever
     * the other list holds (owner, 2026-12-07): no New Tab card and no Close Tab, which would each only make another one like it. The Tabs
     * slot stays while the other list has tabs ([galleryHasCards]): the switcher is the way to them.
     */
    val standsForNoTab: Boolean get() = !state.hasTab || (state.isFallback && state.listCount <= 1)

    /**
     * The wide top bar beside the sidebar: Back, Forward, the pill and the sidebar's toggle only (owner, 2026-12-01). New Tab lives in the
     * sidebar's header, the mode, All Tabs and More in its footer.
     */
    val usesSkinnyBar: Boolean get() = state.usesTopBar && state.sideTabs

    /** History, Settings and Edit Favorites apply everywhere: in the bar's More, or in the sidebar's More beside the skinny bar. */
    val more: ControlVisibility get() = if (usesSkinnyBar) ControlVisibility.Hidden else ControlVisibility.Shown

    /**
     * Tabs whenever the switcher has a card, the swipe up's predicate (owner, 2026-11-27). With side tabs the slot shows and hides the
     * sidebar, which is always there to toggle.
     */
    val tabsSlot: TabsSlotFace get() = if (state.sideTabs || opensGallery) TabsSlotFace.Tabs else TabsSlotFace.Hidden

    /**
     * The switcher can open: it has a card, or the wide top bar shows, whose buttons each keep a place of their own. With nothing open Tabs
     * stays there and opens the empty switcher, so the bar has no hole.
     */
    val opensGallery: Boolean get() = state.usesTopBar || galleryHasCards

    /**
     * The phone bar draws the tabs slot as the grabber inside the pill, not as a button (owner, 2026-12-11: the bottom bar was overloaded).
     * The grabber says the bar pulls up and takes no touch: the bar's swipe up opens the switcher, More's hold the tabs menu.
     */
    val tabsSlotIsGrabber: Boolean get() = usesPhoneBar && !state.sideTabs

    /** The Tabs button in the bar: wherever the slot shows, except where the grabber is its face. */
    val tabsButton: ControlVisibility
        get() = if (tabsSlot == TabsSlotFace.Hidden || tabsSlotIsGrabber) ControlVisibility.Hidden else ControlVisibility.Shown

    /** The grabber inside the phone bar's pill, while the bar shows (it steps aside with the bar for editing, Find and Hide Items). */
    val barGrabber: ControlVisibility
        get() = if (tabsSlotIsGrabber && tabsSlot == TabsSlotFace.Tabs && barShown) ControlVisibility.Shown else ControlVisibility.Hidden

    /** The gallery has a card to show: another tab, or the tab on screen, an empty one too. Only with no tab at all is there nothing. */
    val galleryHasCards: Boolean get() = state.others >= 1 || !standsForNoTab

    /** The swipe up from the bar opens the gallery whenever it has a card; otherwise it bumps. Off with side tabs: the sidebar is the switcher. */
    val swipeUpOpensGallery: Boolean get() = !state.sideTabs && galleryHasCards

    /** The bar's gestures run; Find on Page owns the bottom while it is open (§7). [barShown] says so for Find and Hide Items too. */
    val acceptsBarGestures: Boolean get() = barShown

    /** A sideways bar swipe moves between tabs. With no tab at all it only bumps. */
    val barSwipeSwitchesTabs: Boolean get() = !standsForNoTab

    /** The New Tab card past the last tab: from any tab, an empty one too (New Tab always adds). */
    val offersNewTabCard: Boolean get() = !standsForNoTab && !state.hasNext

    /** Off on Start, in the reader, and on failed, crashed or resend pages (their button owns it). */
    val pullToRefresh: Boolean get() = isPageShowing && !state.isReaderOpen

    /**
     * The reload glyph at the resting pill's trailing end, with pull to refresh's predicate, so the button and the gesture never disagree
     * (principle 3): Reload, or Stop while the page loads. Not while editing (the pill is the field).
     */
    val pillReload: PillReloadFace
        get() = when {
            !pullToRefresh || state.isEditing -> PillReloadFace.Hidden
            state.condition == PageCondition.Loading -> PillReloadFace.Stop
            else -> PillReloadFace.Reload
        }

    /** Reload Without Cache, the pill reload's long press: wherever Reload itself shows. */
    val reloadFromOrigin: Boolean get() = pillReload == PillReloadFace.Reload

    // The tabs menu (§5)

    /** Always: New Tab adds a tab, on an empty tab too (owner, 2026-11-29). */
    val menuNewTab: Boolean get() = true

    /** Always, as New Tab. */
    val menuNewPrivateTab: Boolean get() = true

    /** A pair shown with 2 or more tabs in the list; each dims at its end unless a tab switch is running or queued. */
    val menuPreviousTab: ControlVisibility get() = neighbour(state.hasPrevious)

    val menuNextTab: ControlVisibility get() = neighbour(state.hasNext)

    private fun neighbour(isThere: Boolean) = when {
        state.listCount < 2 -> ControlVisibility.Hidden
        isThere || state.isSwitchingTabs -> ControlVisibility.Shown
        else -> ControlVisibility.Dimmed
    }

    /** The gallery from the menu, with the swipe up's predicate. The sidebar already lists a lone tab, so there it needs another. */
    val menuShowAllTabs: Boolean get() = if (state.sideTabs) state.others >= 1 else galleryHasCards

    /**
     * Tab undo (Reopen Closed Tab, Ctrl+Z, the start screen's Reopen) is off in private: it would leave private to bring back a regular tab,
     * and a private close keeps nothing to bring back.
     */
    val offersTabUndo: Boolean get() = state.hasClosed && !state.isPrivate
    val menuReopenClosedTab: Boolean get() = offersTabUndo
    val menuArchivedTabs: Boolean get() = state.hasArchived

    /** Any tab on screen, an empty one too: it is a tab (its close offers no Reopen). */
    val menuCloseTab: Boolean get() = !standsForNoTab

    /**
     * Close All Private Tabs, on a private tab with another one open: the private session ends in one step, and the window stays private on a
     * fresh empty private tab (owner D3, D10). Confirmed first. With one, Close Tab does the same.
     */
    val menuCloseAllPrivateTabs: Boolean get() = state.isPrivate && state.listCount >= 2

    /** Close All Tabs on a regular tab, with two or more tabs it would close (one is Close Tab's job). Confirmed first ([CloseAllWording]). */
    val menuCloseAllTabs: Boolean get() = !state.isPrivate && state.closableInList >= 2

    /** Close Other Tabs, while the tab's own list has another tab it would close (its split partner and pinned tabs stay). */
    val menuCloseOtherTabs: Boolean get() = !standsForNoTab && state.closableOthers >= 1

    // The page menu (§4)

    /** Stop in Reload's place while loading; nothing to reload on Start or in the reader. */
    val reload: ReloadItem
        get() = when {
            !state.hasPage || state.isReaderOpen -> ReloadItem.Hidden
            state.condition == PageCondition.Loading -> ReloadItem.Stop
            else -> ReloadItem.Reload
        }

    /** Nothing to find on an error; in the reader it finds in the article. */
    val findOnPage: Boolean get() = (isPageShowing && !state.isPostFrame) || (state.hasPage && state.isReaderOpen)

    val reader: ReaderItem
        get() = when {
            state.isReaderOpen -> ReaderItem.Hide
            state.hasPage && state.condition == PageCondition.Loaded && state.isReaderAvailable -> ReaderItem.Show
            else -> ReaderItem.Hidden
        }

    val savePDF: Boolean get() = state.hasPage && state.condition == PageCondition.Loaded && state.isPDF && !state.isReaderOpen

    /** Share and Copy Link: any page, the failed one's address included. */
    val shareAndCopy: Boolean get() = state.hasPage

    /** Zoom acts on the page, which is hidden under the reader. */
    val zoom: Boolean get() = isPageShowing && !state.isReaderOpen && !state.isPostFrame

    /** Stays on a failed page: a remembered Desktop Site choice can be why it failed. */
    val desktopSite: Boolean
        get() = state.hasPage && state.isWebPage && !state.isReaderOpen && (isPageShowing || state.condition == PageCondition.Failed)

    /** Like Desktop Site. In a private tab the choice is kept for the private session only. */
    val blockingToggle: Boolean get() = desktopSite

    /** Site Settings' "Page Appearance" (Dark, Light, Off) on every web page itself: not under the reader, not on an error page. */
    val pageAppearanceMenu: Boolean get() = isPageShowing && state.isWebPage && !state.isReaderOpen

    /**
     * The control in the resting pill, while Plain chooses how the page looks, or Off when the user chose that for this site against a default
     * (so the way back is where it was left). Absent when nothing is applied, while editing, under the reader and on error pages.
     */
    val pageAppearanceIndicator: PageAppearanceIndicator
        get() = when {
            !pageAppearanceMenu || state.isEditing -> PageAppearanceIndicator.Hidden
            state.pageAppearance == PageAppearance.Dark -> PageAppearanceIndicator.Dark
            state.pageAppearance == PageAppearance.Light -> PageAppearanceIndicator.Light
            state.pageAppearanceIsOwn -> PageAppearanceIndicator.Off
            else -> PageAppearanceIndicator.Hidden
        }

    /**
     * Translate Page on a loaded page in a language the user doesn't read; Show Original while it is translated (also while loading). Under the
     * reader too, which follows the page's translation: its article has finished, so the page's load state doesn't gate it, nor does an error
     * under it. Never on an error page without the reader.
     */
    val translate: TranslateItem
        get() = when {
            !state.isWebPage || !(if (state.isReaderOpen) state.hasPage else isPageShowing) -> TranslateItem.Hidden
            state.isTranslated -> TranslateItem.ShowOriginal
            (state.condition == PageCondition.Loaded || state.isReaderOpen) && state.isForeignLanguage -> TranslateItem.Translate
            else -> TranslateItem.Hidden
        }

    /** Print and Save as PDF act on what finished loading: the page, a PDF, or the reader's article (instead of the page under it). */
    val print: Boolean
        get() = state.hasPage && (state.isReaderOpen || (state.condition == PageCondition.Loaded && (state.isWebPage || state.isPDF)))

    /** As Print, except on a PDF, which is already one: "Save PDF to Files" keeps the original. */
    val saveAsPDF: Boolean get() = print && (state.isReaderOpen || !state.isPDF)

    /** A picture of the full page: the whole page that finished loading, or the reader's article. Not on a PDF, and not mid-pick. */
    val fullPage: Boolean get() = print && (state.isReaderOpen || (state.isWebPage && !state.isPDF)) && !state.isHidingItems

    /** Hide Distracting Items: on a web page that finished loading, itself (not under the reader, not while editing). */
    val hideItems: Boolean
        get() = isPageShowing && state.isWebPage && state.condition == PageCondition.Loaded && !state.isReaderOpen && !state.isEditing &&
            !state.isPDF

    /** Show Hidden Items: where Hide Distracting Items is, once the site has hidden items. */
    val showHiddenItems: Boolean get() = hideItems && state.hiddenItemCount > 0

    /** The switch for the site sits with the other per-site choices, on the page itself only. In private it is kept for the session. */
    val cookieBanners: CookieBannersItem
        get() = when {
            !isPageShowing || !state.isWebPage || state.isReaderOpen -> CookieBannersItem.Hidden
            state.isCookieBannersOff -> CookieBannersItem.TurnOn
            else -> CookieBannersItem.TurnOff
        }

    /** A page that never loaded is not a favorite; the reader's page is. */
    val favorite: Boolean
        get() = state.hasPage && state.isRecordable && (state.isReaderOpen || state.condition == PageCondition.Loaded)

    /** Read Later follows Add to Favorites: a failed page is not saved (there is nothing to read later). */
    val readLater: Boolean get() = favorite

    /**
     * Summarize Page: an article (the reader's own, or a loaded page Reader can read), where the on-device model can run; without it the item
     * is left out, never dimmed. Not on a page in a language the user doesn't read (the summary is in the page's language, so Translate Page
     * helps there), nor in one the model doesn't write.
     */
    val summarizePage: Boolean
        get() = state.isAIAvailable && state.hasPage && !state.isUnreadLanguage && state.isSummaryLanguage &&
            (state.isReaderOpen || (state.condition == PageCondition.Loaded && state.isReaderAvailable && !state.isPDF))

    /** Downloads: while the list isn't empty. */
    val downloads: Boolean get() = state.hasDownloads

    /** Open in Other Pane: a page that shows, where a split can show and none does yet. */
    val openInOtherPane: Boolean
        get() = state.canSplit && !state.isSplit && !state.isSidePaneOpen && isPageShowing && !state.isReaderOpen

    /** Swap Panes and Close Pane while a split shows. The side pane takes the second pane's place while it is open. */
    val paneItems: Boolean get() = state.canSplit && state.isSplit && !state.isSidePaneOpen

    /** Show or Hide Side Pane wherever the pane can show, page or start screen: History is useful on either. */
    val sidePane: SidePaneItem
        get() = when {
            !state.canShowSidePane || state.isEditing -> SidePaneItem.Hidden
            state.isSidePaneOpen -> SidePaneItem.Hide
            else -> SidePaneItem.Show
        }

    /** History and Find on Page open in the side pane where it can show, and as a sheet and the find bar elsewhere. */
    val historyInSidePane: Boolean get() = state.canShowSidePane
    val findInSidePane: Boolean get() = state.canShowSidePane && !state.isReaderOpen

    /**
     * Whether the start screen's first shortcut opens a private tab rather than leaving private. In private the page sheet has Leave Private
     * too: the way out where every private tab can reach it (owner D2 = B, 2026-11-30).
     */
    val moreNewTabOpensPrivate: Boolean get() = !state.isPrivate

    /** New Tab, first among the page sheet's places: where the bar has no "+" (the phone bar), on a page and on Start alike (principle 8). */
    val moreNewTab: Boolean get() = usesPhoneBar

    /**
     * Show All Tabs in the page sheet, where the tabs slot is the phone bar's grabber: the one way to the switcher that is neither a gesture
     * nor a small target. The swipe up's predicate (principle 3).
     */
    val moreShowAllTabs: Boolean get() = tabsSlotIsGrabber && swipeUpOpensGallery

    // The search field (§6)

    /** Browse for Me beside the field: while the text would search, where the on-device model can run. Private tabs too: it leaves no trace. */
    val browseForMe: Boolean get() = state.isEditing && state.queryIsSearch && state.isAIAvailable

    // The start screen (§3)

    /**
     * While a query is typed on the start screen, or the empty field shows rows of its own, the mark, sentence and shortcuts recede, so rows
     * never draw over them (owner, 2026-11-26).
     */
    val startScreenRecedes: Boolean get() = isStart && state.isEditing && (state.hasQuery || state.showsFocusRows)

    /**
     * Small shortcuts under the mark on the start screen, only the ones that apply. No Messages: the bar's button is on the start screen too
     * (owner, 2026-12-07). Makes a list.
     */
    val startShortcuts: List<StartShortcut>
        get() = if (!isStart) emptyList() else buildList {
            add(if (moreNewTabOpensPrivate) StartShortcut.PrivateTab else StartShortcut.RegularTab)
            if (offersTabUndo) add(StartShortcut.ReopenClosedTab)
            if (state.hasArchived) add(StartShortcut.ArchivedTabs)
            if (state.offersImport && !state.isPrivate) add(StartShortcut.ImportData)
        }

    companion object {
        /**
         * What the phone bar's Forward shows while a finger rests on the bar: its place is kept until the finger lifts, so nothing changes
         * width under a touch. A Forward that stays but can no longer act dims; one that would arrive waits, hidden.
         */
        fun forwardHeld(rule: ControlVisibility, isPlaced: Boolean, fingerOnBar: Boolean): ControlVisibility = when {
            !fingerOnBar || rule.isVisible == isPlaced -> rule
            isPlaced -> ControlVisibility.Dimmed
            else -> ControlVisibility.Hidden
        }

        /**
         * A saved page whose load failed for want of the network opens its saved copy in the reader. Not on a certificate error: the site
         * answered, and its warning must stay in front. The iPhone asks with NSURLError's codes, which Android does not have; the codes it
         * names are exactly these failures.
         */
        fun opensSavedCopy(failure: LoadFailure): Boolean = FixedChoices.readingListOpensCopyWhenOffline && when (failure) {
            LoadFailure.Offline, LoadFailure.NotFound, LoadFailure.TimedOut, LoadFailure.Refused, LoadFailure.NotAnswering -> true
            LoadFailure.NotPrivate, LoadFailure.BadAddress, LoadFailure.RedirectLoop, LoadFailure.BadResponse, LoadFailure.BlockedPort,
            LoadFailure.Restricted, LoadFailure.LocalNetwork, LoadFailure.BlockedByPlain, LoadFailure.Other,
            -> false
        }
    }
}

/** Close All's words (D8): one question in both modes, the same on every surface, naming what it closes. */
object CloseAllWording {
    /** The menu item and the confirmation's button. */
    fun title(count: Int, isPrivate: Boolean): Localized = when {
        count == 1 -> if (isPrivate) Localized("Close 1 Private Tab") else Localized("Close 1 Tab")
        isPrivate -> Localized("Close All %lld Private Tabs", count)
        else -> Localized("Close All %lld Tabs", count)
    }
}

/** Close Other Tabs' words, in Close All's style, the same on every surface. */
object CloseOthersWording {
    /** The menu item and the confirmation's button. */
    fun title(count: Int, isPrivate: Boolean): Localized = when {
        count == 1 -> if (isPrivate) Localized("Close 1 Other Private Tab") else Localized("Close 1 Other Tab")
        isPrivate -> Localized("Close %lld Other Private Tabs", count)
        else -> Localized("Close %lld Other Tabs", count)
    }

    /** The Reopen offer for a batch of [count] tabs. */
    fun reopen(count: Int): Localized = if (count == 1) Localized("Reopen Tab") else Localized("Reopen %lld Tabs", count)

    /** Whether Close Other Tabs asks first: when it would close more than one tab. */
    fun asks(count: Int): Boolean = count >= FixedChoices.closeOthersAsksFrom
}
