package com.plainbrowser.core.browsercore

// What the pill and the page sheet offer beside the page: Packages, Listen and Site Comments (ControlRules+Packages.swift, +Listen.swift,
// +SiteComments.swift).

/** The pill's package glyph on a carrier's tracking page (owner, 2026-12-19). */
enum class PagePackageFace {
    /** Not a carrier's tracking page with a code, or not read yet. */
    Hidden,
    /** The page's code is not in Packages: a tap opens Add Package with it filled in. */
    Unsaved,
    /** The page's code is saved: a tap opens that package. */
    Saved,
}

/** What Listen to Page is doing, as the chrome shows it: the pill's glyph and the page sheet's row. */
enum class ListenFace {
    Off,
    /** Speaking, or reading the page's text before the first word: the glyph in the accent. */
    Playing,
    /** Paused (by the user, a call, headphones pulled): the glyph in the ink. */
    Paused,
}

/** The page is there to act on: loading or loaded, or the reader's article over whatever became of it. */
private val ControlRules.holdsAPage: Boolean
    get() = when (state.condition) {
        PageCondition.Loaded, PageCondition.Loading -> true
        PageCondition.Failed, PageCondition.Crashed, PageCondition.AwaitingResubmit -> state.isReaderOpen
    }

/**
 * The package glyph in the resting pill: [face] is the page's answer, worked out off the main thread from its address. Never in a private tab
 * (Packages are the profile's data), on the start screen, on failed and crashed pages, while the field is open and while Hide Items picks.
 */
fun ControlRules.pillPackage(face: PagePackageFace): PagePackageFace =
    if (state.hasPage && !state.isPrivate && !state.isEditing && !state.isHidingItems && holdsAPage) face else PagePackageFace.Hidden

/**
 * The page sheet's Listen to Page row: a loaded article Reader can read (it is what is read aloud), or the reader's own article. Private tabs
 * too: nothing about the page leaves the phone.
 */
val ControlRules.listenToPage: Boolean
    get() = state.hasPage && !state.isPostFrame &&
        (state.isReaderOpen || (state.isWebPage && state.condition == PageCondition.Loaded && state.isReaderAvailable && !state.isPDF))

/**
 * The pill's Listen glyph: on every page of the window while Listen is on (it is the one control in Plain for a voice that goes on over every
 * page). Not on the start screen (the pill is the search field's there), while the field is open or Hide Items picks.
 */
fun ControlRules.pillListen(face: ListenFace): ListenFace =
    if (state.hasPage && !state.isEditing && !state.isHidingItems) face else ListenFace.Off

/**
 * The page sheet's Site Comments row: a regular tab whose page is loaded, or whose Reader is open, and whose address has a thread. The key is
 * passed in: it is worked out when the sheet opens.
 */
fun ControlRules.siteComments(hostKey: String?): Boolean =
    hostKey != null && state.hasPage && !state.isPrivate && (state.condition == PageCondition.Loaded || state.isReaderOpen)

/**
 * The Site Comments glyph in the resting pill (owner, 2026-12-07): on every web page whose address has a thread. A loading page keeps it, so a
 * navigation between sites never takes it away and brings it back. None in private tabs: a private page's address never leaves the phone.
 */
val ControlRules.pillComments: Boolean
    get() = state.offersMessages && state.hasCommentThread && state.hasPage && !state.isPrivate && !state.isEditing && !state.isHidingItems &&
        holdsAPage
