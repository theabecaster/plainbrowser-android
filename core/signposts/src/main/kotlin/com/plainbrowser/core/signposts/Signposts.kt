package com.plainbrowser.core.signposts

/**
 * The names of everything a person can wait for or feel, the same 627 as on the iPhone, so that a number here and a number there measure
 * the same thing. The app marks them through [Signposter] and the measuring tools read them by these names, both from here.
 *
 * Constants, names and reasons are those of the pinned Swift (`PerfSignposts/`), one section for each of its files. The documents and types
 * they name are the iPhone repo's. An interval runs from its first moment to its last; an event is one moment. A new name comes from the
 * iPhone app: `tools/parity/signposts.py` fails when the two sets differ.
 */
object Signposts {
    /**
     * Interval from `main` entering to the first screen ready: the search field first responder, or the last tab's picture and resting bar
     * in place (message: the opening screen).
     */
    val launch get() = Signpost("launch")
    /**
     * Interval from `main` entering to the first display-link callback after the first window became visible: the run loop turn that
     * showed the window is done and the main thread runs the next frame's work. The perf gate's cold launch (`launchMs`): Apple's
     * XCTApplicationLaunchMetric records nothing for Plain on the device and only some runs on a simulator. Time before `main` (dyld,
     * static initializers) is not in it.
     */
    val launchFirstFrame get() = Signpost("launch.firstFrame")
    /** Event: the search field became first responder at launch. */
    val searchFieldReady get() = Signpost("launch.searchFieldReady")
    /** Interval: the pool creating the warm web view after the first frame. */
    val webViewWarmUp get() = Signpost("webView.warmUp")
    /** Interval: generating one paper texture tile (DesignSystem `PaperTexture`), off the main thread, once per appearance. */
    val paperTile get() = Signpost("paper.tile")
    /** Interval: making the paper's pattern color from a generated tile, on the main thread, once per appearance and display scale. */
    val paperPattern get() = Signpost("paper.pattern")
    /**
     * Interval: the user submitting the address bar, until the load is handed to the web view (parsing the input, getting a web view,
     * starting the load).
     */
    val addressSubmit get() = Signpost("address.submit")
    /** Interval from a navigation starting to its first content committing. */
    val navCommit get() = Signpost("nav.commit")
    /** Interval from a navigation starting to it finishing (or failing). */
    val navFinish get() = Signpost("nav.finish")
    /** Interval: the History screen asking for visits (opening or typing a search), until the grouped rows are ready to show. */
    val historyLoad get() = Signpost("history.load")
    /** Interval: a History "Clear" choice, until the visits are gone and the list reloaded. */
    val historyClear get() = Signpost("history.clear")
    /** Interval: Settings > Clear History and Data confirmed, until the data is cleared. */
    val clearBrowsingData get() = Signpost("settings.clearData")
    /** Event: the user changed a setting (search engine, tab layout, archive interval or appearance). */
    val settingsChange get() = Signpost("settings.change")
    /** Event: a window crossfades to new colors (Settings > Appearance). */
    val appearanceChange get() = Signpost("settings.appearance")
    /** Event: the user opened a page from History. */
    val historyOpen get() = Signpost("history.open")
    /** Interval: deleting a page from History, until it is gone from the store. */
    val historyDelete get() = Signpost("history.delete")
    /** Event: the user reordered, renamed or deleted favorites. */
    val favoritesEdit get() = Signpost("favorites.edit")
    /**
     * Event: a haptic played (message: its kind). On the same timeline as the motion intervals (`tabSwipe`, `galleryCardClose`, …), which
     * is how its sync with the picture is checked (docs/research/haptics.md §5).
     */
    val haptic get() = Signpost("haptic")

    // Shell (address bar, toolbar, page)
    /**
     * Interval from a tap on the URL pill to the field being first responder with the search sheet's layout applied (the first visual
     * response).
     */
    val urlBarFocus get() = Signpost("urlBar.focus")
    /**
     * Interval: building the focused field's content (copied link, the page, recent and closed pages) from what is already in memory,
     * before the frame that shows the field. Main thread; no disk.
     */
    val focusContent get() = Signpost("urlBar.focusContent")
    /** Interval: reading the favorites and recent pages for the focused field, off the main thread, ahead of the next focus. */
    val focusContentLoad get() = Signpost("urlBar.focusContentLoad")
    /** Event: a row the focused field offered before typing was used ("copy", "edit", "copied", "recent", "closed"). */
    val focusAction get() = Signpost("urlBar.focusAction")
    /** Event: the page sheet opened (More, or a long press on the pill). */
    val pageSheet get() = Signpost("pageSheet.open")
    /**
     * Interval from the page sheet being asked for (the tap on More) to it at rest: the popover's growth done on a wide screen
     * (`Motion.popoverOpenRest` after the first frame), the system's presentation done otherwise.
     */
    val pageSheetShow get() = Signpost("pageSheet.show")
    /**
     * Event: the page sheet's first frame is handed to the commit (its view is about to appear and, in a popover, its growth is added).
     * From `pageSheet.show`'s start: the main thread's part of the tap's dead time, not the frame reaching the glass.
     */
    val pageSheetFirstFrame get() = Signpost("pageSheet.firstFrame")
    /** Event: the page sheet's popover starts shrinking back into its button. */
    val pageSheetClose get() = Signpost("pageSheet.close")
    /** Event: editing the page's address began (the page sheet's address, or the page's row). */
    val editAddress get() = Signpost("urlBar.editAddress")
    /**
     * Interval from a tap on the URL pill to the keyboard at rest under the focused field (`keyboardDidShow`; `OpenIntervals`). The perf
     * gate's `focusMs`: the system keyboard's own rise is inside it, so the app's part is what delays the rise's start.
     */
    val urlBarReady get() = Signpost("urlBar.ready")
    /**
     * Interval: the search sheet growing from the pill ("open") or shrinking back into it ("close"), from the first frame of the motion to
     * its rest. Ends "retargeted" when the other direction took over mid-flight.
     */
    val searchSheetMorph get() = Signpost("urlBar.sheetMorph")
    /**
     * Event: how the open search sheet was closed without going anywhere ("outside": a tap on the dimmed page; "grabber"; "cancel";
     * "swipe"; "escape").
     */
    val searchSheetDismiss get() = Signpost("urlBar.sheetDismiss")
    /** Interval: a finger dragging the search sheet down, from the drag's start to its release ("collapsed" or "kept"). */
    val searchSheetDrag get() = Signpost("urlBar.sheetDrag")
    /**
     * Event: an option in the empty field was used ("mic", "micStop", "browseArm", "browseDisarm"), or the microphone acted by itself
     * ("micNudge", "micEnd").
     */
    val fieldOption get() = Signpost("urlBar.fieldOption")
    /**
     * Event: the address field's inline completion was used: "accept" (Right Arrow, End or Tab), "dismiss" (Escape or Forward Delete),
     * "backspace" (taken away), "return" (Return opened it).
     */
    val inlineCompletion get() = Signpost("urlBar.completion")
    /**
     * The part of `urlBar.ready` before the keyboard starts rising: a tap on the URL pill to `keyboardWillShow` (the shell's work, the
     * commit of that frame and the keyboard's setup). The rest of `urlBar.ready` is the system keyboard's own rise. Reported beside
     * `focusMs`.
     */
    val urlBarKeyboardStart get() = Signpost("urlBar.keyboardStart")
    /**
     * The reference screen's tap to keyboard at rest (`-PlainPerfReference`, test runs only): a bare UIKit screen with one text field and
     * a button, so `urlBar.ready` and `tab.newReady` can be read against what UIKit alone takes on the same device
     * (docs/research/perf-pass-3.md).
     */
    val referenceReady get() = Signpost("reference.ready")
    /** The reference screen's tap to `keyboardWillShow`, as `urlBar.keyboardStart`. */
    val referenceKeyboardStart get() = Signpost("reference.keyboardStart")
    /**
     * The reference field's keystroke: `.editingChanged`, a hop off the main thread and back, as `search.suggestions` without the database
     * read or the rows.
     */
    val referenceKeystroke get() = Signpost("reference.keystroke")
    /**
     * Interval from a keystroke in the address bar to its local suggestions (history and favorites) being on screen. Engine suggestions
     * arrive later and are not part of it.
     */
    val suggestionsShown get() = Signpost("search.suggestions")
    /**
     * Interval: the search sheet putting one suggestion list on screen (matching rows to suggestions, laying them out, starting their
     * animation). Main-thread work per update; a keystroke makes one or more updates (local pages, then the engine's suggestions).
     */
    val suggestionsApply get() = Signpost("search.suggestionsApply")
    /** Event: the user began scrolling the search sheet's rows (one event per drag begin). */
    val suggestionsScroll get() = Signpost("search.suggestionsScroll")
    /** Interval from the toolbar starting to collapse or expand to it settling. */
    val toolbarCollapse get() = Signpost("toolbar.collapse")
    /**
     * Interval: one toolbar snap, from the finger lifting (or a tap or load expanding the bar) to the bar at rest. Ends "settled", or
     * "grabbed" when a new drag takes over mid-snap.
     */
    val toolbarSnap get() = Signpost("toolbar.snap")
    /** Event: the page's bottom inset followed the bar's resting state (expanded or collapsed). */
    val pageInset get() = Signpost("toolbar.pageInset")
    /** Event: the bar hides while reading (the pill sinks away). Message: what hid it. */
    val toolbarHide get() = Signpost("toolbar.hide")
    /**
     * Event: a hidden or collapsed bar comes back whole. Message: what brought it back (scroll up, edge tap, status bar, page end,
     * navigation...).
     */
    val toolbarReveal get() = Signpost("toolbar.reveal")
    /** Interval: from the push let go, or More's Hide Controls, to nothing of Plain's on screen. */
    val framelessEnter get() = Signpost("frameless.enter")
    /** Interval: from frameless ending to the bars at rest. Message: why it ended. */
    val framelessLeave get() = Signpost("frameless.leave")
    /**
     * Event: the tab strip, part way under the top bar's band with the bar already out, comes the rest of the way out in its own spring
     * (another tab shown, the reader asking for the tabs).
     */
    val stripRelease get() = Signpost("toolbar.stripRelease")
    /**
     * Event: a move up the page under the top bar brings the tucked tab strip back with the bar (the reader's drag passed
     * `FixedChoices.stripRevealDragTravel`, or an upward flick let go). Message: "drag" or "flick".
     */
    val stripScrollReveal get() = Signpost("toolbar.stripScrollReveal")
    /**
     * Event: the status items fade out with the top bar's collapse, or back in as it expands ("hidden", "shown"; the Duo's inner screen).
     */
    val statusItems get() = Signpost("toolbar.statusItems")
    /**
     * Interval: the shell's work in one page scroll callback (the toolbar's tracking, pull to refresh). Emitted only while a signpost
     * recorder listens; the main-thread cost per scroll frame.
     */
    val scrollStep get() = Signpost("toolbar.scrollStep")
    /** Event: pull to refresh crossed its threshold and is armed. */
    val pullToRefreshArm get() = Signpost("ptr.arm")
    /** Event: pull to refresh was released armed and the page reloads. */
    val pullToRefresh get() = Signpost("ptr.refresh")
    /** Event: the page menu opened. */
    val pageMenu get() = Signpost("pageMenu.open")
    /** Event: Back or Forward from a button (the swipe gestures show up as navigations). */
    val navBack get() = Signpost("nav.back")
    val navForward get() = Signpost("nav.forward")
    /** Event: the share sheet opened (message: what from, where it says: "download" from the Downloads list). */
    val share get() = Signpost("share.open")
    /** Events: page menu actions. */
    val reload get() = Signpost("page.reload")
    val findOnPage get() = Signpost("page.find")
    /** Events: Hide Distracting Items ("begin", "hide", "refuse", "done", "cancel") and Show Hidden Items. */
    val hideItems get() = Signpost("page.hideItems")
    val showHiddenItems get() = Signpost("page.showHiddenItems")
    /** Interval: the screenshot editor asked for the full page, to the PDF handed back (or none). */
    val fullPage get() = Signpost("page.fullPage")
    val copyLink get() = Signpost("page.copyLink")
    val desktopSite get() = Signpost("page.desktopSite")
    /** Event: a site's Dark Pages choice changed ("on", "off", "automatic"), from the indicator in the pill or Site Settings. */
    val darkPagesToggle get() = Signpost("page.darkPages")
    /** Event: the Dark Pages switch changed ("on", "off") from outside Settings (the suggestion). */
    val darkPagesSwitch get() = Signpost("page.darkPagesSwitch")
    /** Interval: a page's crossfade between its light and dark rendering, from the snapshot to the end of the fade. */
    val darkPagesCrossfade get() = Signpost("page.darkPagesCrossfade")
    /** Event: the Dark Pages suggestion "shown", then how it went ("turnOn", "noThanks", "timedOut", "hidden"). */
    val darkPagesSuggestion get() = Signpost("page.darkPagesSuggestion")
    /** Event: the user turned cookie banner handling off ("off") or back on ("on") for a site. */
    val cookieBannersToggle get() = Signpost("page.cookieBanners")
    /** Event: the cookie banner engine answered a banner ("rejected"), only hid it ("hidden") or gave up ("failed"). */
    val cookieBannerAnswered get() = Signpost("cookieBanners.answered")
    /** Event: the cookie banner engine went into a page, and why ("site rule", "host", "page"). */
    val cookieBannerEngine get() = Signpost("cookieBanners.engine")
    /** Interval: reading the cookie banner engine and rules off the main thread after launch. */
    val cookieBannersPrepare get() = Signpost("cookieBanners.prepare")
    /**
     * Interval: Translate Page, from the menu tap until the first translated text is on screen ("translated"), or until it failed or was
     * cancelled.
     */
    val translatePage get() = Signpost("page.translate")
    /** Event: Show Original put the page back as the site wrote it. */
    val showOriginal get() = Signpost("page.showOriginal")
    /** Event: a page's language was detected (the name says whether it differs from the user's). */
    val pageLanguage get() = Signpost("page.language")
    /** Event: the page menu's Print opened the print sheet. */
    val printPage get() = Signpost("page.print")
    /** Interval: Save as PDF, from the menu tap until the share sheet has the file. */
    val exportPDF get() = Signpost("page.exportPDF")
    /** Event: Add to Favorites or Remove from Favorites in the page menu. */
    val favoriteToggle get() = Signpost("page.favorite")

    // Sheets the shell presents
    /** Event: Settings opened from the page menu. */
    val settingsOpen get() = Signpost("settings.open")
    /** Interval: Settings asked for (the page menu, ⌘,) until its sheet is on screen and settled. */
    val settingsShow get() = Signpost("settings.show")
    /** Event: Settings' first row opened the Passport (its own `passport.open` interval follows). */
    val settingsPassport get() = Signpost("settings.passport")
    /** Event: History opened from the page menu. */
    val historyShow get() = Signpost("history.show")
    /** Event: the Privacy Report opened (the page's, from Site Settings; the last 30 days, from Settings). */
    val privacyReportOpen get() = Signpost("privacyReport.open")
    /** A page's blocked loads were matched against the tracker index, off the main thread. */
    val trackerMatch get() = Signpost("privacyReport.match")
    /** Event: the favorites strip's long-press menu opened. */
    val favoritesMenu get() = Signpost("favorites.menu")
    /** Event: the favorites editor opened from the favorites strip. */
    val favoritesEditorOpen get() = Signpost("favorites.editorOpen")

    // Reading list
    /**
     * Interval: Read Later in the page menu, from the tap until the page (and its reader copy, when it has an article) is saved. Message:
     * "copy" or "link".
     */
    val readingListSave get() = Signpost("readingList.save")
    /** Event: Remove from Reading List in the page menu. */
    val readingListRemove get() = Signpost("readingList.remove")
    /** Event: Read Later or Add to Favorites in the Share extension (another app's share sheet). Message: "reading_list" or "favorites". */
    val shareSave get() = Signpost("share.save")
    /** Event: the Reading List sheet opened from the page menu. */
    val readingListShow get() = Signpost("readingList.show")
    /** Interval: the Reading List screen reading its rows (opening or a search), until they show. */
    val readingListLoad get() = Signpost("readingList.load")
    /** Event: the user opened a saved page from the Reading List. */
    val readingListOpen get() = Signpost("readingList.open")
    /** Event: a swipe or menu marked a saved page read or unread, or deleted it. */
    val readingListEdit get() = Signpost("readingList.edit")
    /** Interval: a saved page failed to load (offline, site gone), until its saved copy is handed to the reader. */
    val readingListOfflineCopy get() = Signpost("readingList.offlineCopy")

    // Reader
    /**
     * Interval: a reader request, from asking for the page's article until it is returned (or found not readerable). Near zero for a
     * repeat open of the same page.
     */
    val readerExtract get() = Signpost("reader.extract")
    /** Interval: showing an article in the reader view, from the request until the rendered page is handed to the reader web view. */
    val readerShow get() = Signpost("reader.show")
    /** Event: the button on a page that can't show (crashed, failed, form waiting): Reload or Try Again. The message says which. */
    val pageStateAction get() = Signpost("page.stateAction")
    /** Event: the lost page on an error page ("start", "puff", "end", "pause", "resume"). */
    val lostPage get() = Signpost("page.lostPage")
    /** Interval: the lost page's still world, from the error page's first layout until it shows. */
    val lostPageMake get() = Signpost("page.lostPageMake")
    /** Interval: what only a run needs (the strips, the plane's poses), drawn right after the still world. */
    val lostPageMakeRun get() = Signpost("page.lostPageMakeRun")
    /** Interval: Play Instead or Play Again pressed, until the frame with the plane off the ground. */
    val lostPageTakeOff get() = Signpost("page.lostPageTakeOff")
    /** Event: Show Reader or Hide Reader from the page menu (or Back closing the reader). */
    val readerToggle get() = Signpost("page.reader")
    /**
     * Event: the leading edge swipe in Reader began, or was let go short ("began", "cancelled"); a committed one is `navBack` ("closes
     * reader").
     */
    val readerSwipe get() = Signpost("reader.swipe")

    // On-device AI (Browse for Me, Summarize Page)
    /**
     * Interval: a summary from the tap (Browse for Me or Summarize Page) until it is written, failed or closed. The message says which
     * ("done", "failed", "cancelled").
     */
    val summary get() = Signpost("summary")
    /** Interval: loading one results page in its hidden view and reading its links (message: the engine and how many results). */
    val summaryResults get() = Signpost("summary.results")
    /**
     * Interval: one source, from its hidden view's load to its text read and the view torn down (message: "read" or why it was skipped).
     */
    val summarySource get() = Signpost("summary.source")
    /** Interval: fitting the sources to the model's context (counting tokens off the main thread). */
    val summaryFit get() = Signpost("summary.fit")
    /** Interval: from the tap until the first words of the summary are on screen. The latency the perf test measures for summary start. */
    val summaryFirstWords get() = Signpost("summary.firstWords")
    /** Interval: the model writing, from the prompt sent until the last words. */
    val summaryWrite get() = Signpost("summary.write")
    /**
     * Event: a summary recovering before it would fail (message: "loading", the page's text read again after its load; "busy" or
     * "timeout", the model asked once more).
     */
    val summaryRecovery get() = Signpost("summary.recovery")
    /** Event: the summary screen opened for Browse for Me or Summarize Page. */
    val summaryShow get() = Signpost("summary.show")
    /** Event: Back from a source's first page brought its summary back. */
    val summaryShowAgain get() = Signpost("summary.showAgain")
    /** Event: a source opened from a summary (message: "new tab" or "background"). */
    val summaryOpenSource get() = Signpost("summary.openSource")
    /** Event: the summary's Report row opened its sheet. */
    val summaryReportOpen get() = Signpost("summary.reportOpen")
    /** Event: a reason picked on the summary's Report sheet (message: its number), or the sheet cancelled (message: "cancel"). */
    val summaryReportChoice get() = Signpost("summary.reportChoice")
    /** Interval: a summary report from Send until the server answered (message: "sent" or "failed"). */
    val summaryReportSend get() = Signpost("summary.reportSend")

    // Content blocking
    /** Interval: loading the allow-list and every bundled rule list (lookups, compiles on a miss). */
    val contentBlockingPrepare get() = Signpost("contentBlocking.prepare")
    /** Interval: compiling one rule list (first launch, or an update that changed it). */
    val contentBlockingCompile get() = Signpost("contentBlocking.compile")
    /** Interval: Turn Off / Turn On Blocking on This Site, until every web view's lists follow. */
    val contentBlockingSiteToggle get() = Signpost("contentBlocking.siteToggle")
    /**
     * Open Anyway on a page Plain blocked, or forgetting it in Site Settings: the pages list leaves (or rejoins) every page of the site.
     */
    val openPageAnyway get() = Signpost("contentBlocking.openPageAnyway")
    /**
     * Interval: the tab restored at launch waiting for its rule lists before it loads (`ContentBlocker.firstRulesAttached`): about 1 ms on
     * a normal launch; after a format change, until the priority list has compiled.
     */
    val contentBlockingFirstRules get() = Signpost("contentBlocking.firstRules")

    // Session restore
    /**
     * Interval: after the first frame, reading the last session's tab and handing it to the page (its page then restores under
     * `tab.restore`).
     */
    val launchRestoreTab get() = Signpost("launch.restoreTab")
    /** Interval: decoding the last tab's launch picture off the main thread, from the scene connecting (message: "decoded" or "none"). */
    val launchPictureDecode get() = Signpost("launch.pictureDecode")
    /** Interval: the first frame waiting for that decode to finish (message: "ready" or "timedOut"); absent when it was already done. */
    val launchPictureWait get() = Signpost("launch.pictureWait")
    /** Interval: encoding and writing the launch picture off the main thread. */
    val launchPictureSave get() = Signpost("launch.pictureSave")
    /**
     * Interval: the last tab's restored page shown under its picture, until the picture has faded and the live page is uncovered (message:
     * "loaded", "timedOut" or "dropped").
     */
    val launchPictureHandoff get() = Signpost("launch.pictureHandoff")
    /** Event: a fresh search opened over the last tab (message: "launch" or "return"). */
    val freshSearch get() = Signpost("launch.freshSearch")
    /**
     * Interval, twice a launch: the launch splash's work on the main thread before the first frame ("prepare": the icon read and starting
     * the off-main work as the scene connects; "show": its window and layers). Inside `launch.firstFrame`.
     */
    val launchSplashBuild get() = Signpost("launch.splashBuild")
    /**
     * Interval: the launch splash on screen, from the app's first frame to the splash gone (message: how it ended: "metal", "iris",
     * "crossfade", "skipped", "left", or "missed" when its pictures were not drawn in time and no splash showed).
     */
    val launchSplash get() = Signpost("launch.splash")
    /** Interval: the dive itself, from its first movement to the app filling the screen. */
    val launchSplashDive get() = Signpost("launch.splashDive")
    /** Event: the dive's frame timing (message: frames, intervals, late frames, CPU and GPU time). */
    val launchSplashFrames get() = Signpost("launch.splashFrames")
    /**
     * Interval: the first-run launch's fold before the dive, from scheduling it to the corner landing (Core Animation's completion;
     * message "landed", or "missed" as an event when its pictures were not drawn in time and the splash went on without it).
     */
    val launchSplashFold get() = Signpost("launch.splashFold")
    /**
     * Event: a haptic cue with an animation (the fold's landing, the dive's build-up). Message: the cue, its taps and how far ahead it was
     * scheduled (ms).
     */
    val hapticCue get() = Signpost("haptics.cue")

    // Tabs (TabStore). The shell emits these around its `TabStore` calls.
    /**
     * Interval: a new tab, from the open request (new-tab button, link, popup) to its pane showing it (or, in the background, to it being
     * in the list). Message: "shown", "background", "popup", or "reused" when New Tab found an empty tab of its kind on screen and opened
     * the field on it.
     */
    val tabOpen get() = Signpost("tab.open")
    /**
     * Interval from New Tab (a menu, the gallery, a swipe past the last tab) to the keyboard at rest under the new tab's focused search
     * field (`keyboardDidShow`; `OpenIntervals`). The perf gate's `newTabMs`.
     */
    val newTabReady get() = Signpost("tab.newReady")
    /**
     * Event: the bar's New Tab button, tapped ("tap") or its long-press menu's other kind ("menu"); the page sheet's New Tab chip where
     * the bar has none ("sheet").
     */
    val barNewTab get() = Signpost("bar.newTab")
    /** Event: Forward joined Back's capsule in the phone bar ("in") or left it ("out"), in one spring with the pill's end. */
    val barForward get() = Signpost("bar.forward")
    /**
     * The part of `tab.newReady` before the keyboard starts rising (`keyboardWillShow`), as `urlBar.keyboardStart` for the pill. Reported
     * beside `newTabMs`.
     */
    val newTabKeyboardStart get() = Signpost("tab.newKeyboardStart")
    /** Interval: closing a tab (button, flick in the gallery, `window.close()`), until the next tab is on screen. */
    val tabClose get() = Signpost("tab.close")
    /**
     * Interval: a tab's close motion from the input to rest. The message names the surface: strip, sidebar, page (the gallery's is
     * galleryCardClose).
     */
    val tabCloseMotion get() = Signpost("tab.closeMotion")
    /** Interval: choosing a tab (gallery, bar swipe, sidebar), until its page is on screen. */
    val tabSelect get() = Signpost("tab.select")
    /**
     * Interval: the auto-archive check at launch or on returning to the foreground, until the due tabs are out of the store. The message
     * holds how many moved.
     */
    val tabArchive get() = Signpost("tab.archive")
    /** Event: an archived tab restored from the archive screen or its search. */
    val tabUnarchive get() = Signpost("tab.unarchive")
    /** Event: Reopen Closed Tab. */
    val tabReopen get() = Signpost("tab.reopen")
    /** Event: Close All Tabs. */
    val tabCloseAll get() = Signpost("tab.closeAll")
    /** Event: Close Other Tabs (the surface it came from). */
    val tabCloseOthers get() = Signpost("tab.closeOthers")
    /** Interval: the tab session read at launch, off the main thread (Storage emits it). */
    val tabSessionLoad get() = Signpost("tab.sessionLoad")
    /** Interval: one batched tab write, off the main thread (Storage emits it). */
    val tabSave get() = Signpost("tab.save")
    /**
     * Interval: a swipe along the expanded address bar, from the finger starting to move until the page settles. Exclusive and without an
     * end message, so XCTOSSignpostMetric measures it.
     */
    val tabSwipe get() = Signpost("tab.swipe")
    /**
     * Interval: a bar swipe from the finger lifting until the page settles (visibly at rest, `visualSettle`) and the new tab has taken
     * over. The part Plain owns: it leaves out the finger's own travel, which in UI tests is the test's scripted drag.
     */
    val tabSwipeSettle get() = Signpost("tab.swipeSettle")
    /**
     * Interval inside `tab.swipeSettle`: the page at rest on the neighbour, its web view moving into the page container
     * (`completeTabSwipe`). A live neighbour takes touches when it ends; a restored one keeps its picture over the page until it has
     * loaded (up to 1.5 s).
     */
    val tabSwipeHandoff get() = Signpost("tab.swipeHandoff")
    /**
     * Event right after `tab.swipe` ends: where it landed, "switched" (the neighbour tab), "stayed", "newTab" (past the last tab) or
     * "cancelled".
     */
    val tabSwipeEnd get() = Signpost("tab.swipeEnd")
    /** Event: Previous Tab or Next Tab picked from the tabs menu ("previous" or "next"). */
    val tabsMenuSwitch get() = Signpost("tab.menuSwitch")
    /** Event: Previous Tab or Next Tab run from the pill's accessibility actions ("previous" or "next"). */
    val pillAccessibilitySwitch get() = Signpost("tab.pillAccessibilitySwitch")
    /**
     * Event: the tab gallery opened from the tabs button ("button") or a swipe up from the address bar ("swipe"); the page then zooms into
     * its card under `gallery.show`.
     */
    val galleryOpen get() = Signpost("gallery.open")
    /** Event: the archive screen opened from the gallery. */
    val archiveShow get() = Signpost("archive.show")
    /** Event: the switcher said "N tabs archived · Show" after an archive pass (the count). */
    val archiveNotice get() = Signpost("archive.notice")
    /** Interval: the Archive screen reads its tabs and puts them in their sections (open, search). */
    val archiveLoad get() = Signpost("archive.load")
    /**
     * Interval inside `search.suggestions`: the open tabs matched against the typed text (in memory, on the keystroke). The message holds
     * how many matched.
     */
    val tabSearchMatch get() = Signpost("tabSearch.match")
    /**
     * Event: a "Switch to Tab" row picked in the address bar ("here", or "window" for a tab of another window), or refused ("gone": the
     * tab closed or moved meanwhile).
     */
    val tabSearchSwitch get() = Signpost("tabSearch.switch")
    /** Event: the Search Tabs sheet opened over the switcher (More → Search Tabs, or ⌘F). */
    val tabSearchOpen get() = Signpost("tabSearch.open")
    /** Interval: the Search Tabs sheet's results for one query (open tabs and the archive). */
    val tabSearchLoad get() = Signpost("tabSearch.load")
    /** Event: a Search Tabs result picked ("open" or "archived"). */
    val tabSearchPick get() = Signpost("tabSearch.pick")
    /** Event: private browsing turned on or off (the gallery, the wide tab list's switch, a split ended by it). */
    val privateMode get() = Signpost("tab.privateMode")
    /**
     * Interval: the screen changing mode ("in": to private, "out": to regular), from the change to the end of its fold
     * (`Motion.paperDuration`) or crossfade (`Motion.modeChangeDuration`).
     */
    val privateModeSwitch get() = Signpost("tab.privateModeSwitch")
    /**
     * Event: the private tabs locked ("left app", "left private"), or an unlock ended ("unlocked", "cancelled", "failed"); "leave" is
     * Leave Private from the locked screen.
     */
    val privateLock get() = Signpost("tab.privateLock")
    /** Event: the gallery switched to another profile's tabs from its profile switcher. */
    val profileShow get() = Signpost("profile.show")
    /**
     * Event: a way to another profile's tab that is not an explicit pick was refused, and the window kept its profile (F14 of the tab
     * model).
     */
    val profileKept get() = Signpost("profile.kept")
    /** Event: a profile was made, from the gallery's More menu or the switcher. */
    val profileCreate get() = Signpost("profile.create")
    /** Event: a profile was renamed. */
    val profileRename get() = Signpost("profile.rename")
    /** Event: a profile and everything in it were deleted. */
    val profileDelete get() = Signpost("profile.delete")
    /** Interval: a profile's history database opening, off the main thread, the first time the window shows one of its tabs in a launch. */
    val profileDataOpen get() = Signpost("profile.dataOpen")
    /**
     * Interval: the open databases (the main one and every open profile's) freeing SQLite's memory and their statement caches, on a memory
     * warning or on entering the background.
     */
    val databaseMemoryRelease get() = Signpost("storage.releaseMemory")
    /** Event: a short toast over the chrome (Reopen Tab after a close, a finished download). */
    val toast get() = Signpost("toast.show")
    /** Event: a one-time tip showed (message: which, "tabsMenu" for the tabs button's long press). */
    val tipShow get() = Signpost("tip.show")
    /**
     * Event: a tip retired for good (message: which, then why: "used" when its gesture ran, "dismissed" when it closed or TipKit stopped
     * offering it).
     */
    val tipRetire get() = Signpost("tip.retire")
    /**
     * Event: a line saying a feature is off for Plain (a site's camera, microphone or location request, Save Image, cellular data). The
     * message says which.
     */
    val systemAccessNotice get() = Signpost("systemAccess.notice")
    /** Event: Settings from such a line, or a Site Settings row that is off in Settings: Plain's page in the Settings app opens. */
    val openSettings get() = Signpost("systemAccess.openSettings")
    /** Event: Site Settings changed a site's camera, microphone, location or motion answer. */
    val sitePermissionChange get() = Signpost("site.permission")

    // Tab gallery (TabGalleryUI emits these)
    /**
     * Interval: opening the gallery, from the tabs button or the swipe up (the shell getting the gallery ready and the page's snapshot,
     * since 2026-11-27) until the page visibly rests on its card (`visualSettle`; Core Animation finishes the spring's tail a few hundred
     * ms later).
     */
    val galleryShow get() = Signpost("gallery.show")
    /**
     * Interval: a card zooming into its page, until the page visibly rests there (`visualSettle`, the same rule as `gallery.show`, since
     * 2026-11-27); the live page takes over then.
     */
    val galleryOpenTab get() = Signpost("gallery.openTab")
    /**
     * Interval: the dead time before the page moves into its card, from where `gallery.show` starts (the tabs button's action, or the
     * swipe up's pan starting) to the first frame whose page has moved at least a quarter point. A late start reads as lag however quick
     * the spring is (docs/research/motion-audit.md); the gallery perf test reports it, unbudgeted. Not under Reduce Motion (nothing
     * moves).
     */
    val galleryShowFirstFrame get() = Signpost("gallery.showFirstFrame")
    /** Interval: the same for `gallery.openTab`, from the card's tap to its first moved frame. */
    val galleryOpenTabFirstFrame get() = Signpost("gallery.openTabFirstFrame")
    /**
     * Interval: a picked card's face over its page, from the zoom's rest until the page takes over (message: `LaunchHoldRules.Reason`, or
     * "dropped" when another tab took the screen).
     */
    val galleryFaceHold get() = Signpost("gallery.faceHold")
    /** Interval: a card flicked away (or closed from its button or menu), until the card has left and the cards reflow. */
    val galleryCardClose get() = Signpost("gallery.cardClose")
    /** Interval: one scroll of the gallery, from the finger down until it stops moving. */
    val galleryScroll get() = Signpost("gallery.scroll")
    /** Interval: applying a new tab list to the gallery (diff and layout). */
    val galleryReload get() = Signpost("gallery.reload")
    /** Events: gallery actions with no motion of their own. */
    val galleryNewTab get() = Signpost("gallery.newTab")
    val galleryReopen get() = Signpost("gallery.reopen")
    val galleryCloseAll get() = Signpost("gallery.closeAll")
    val galleryReorder get() = Signpost("gallery.reorder")
    /**
     * A tab list read its tabs again: "strip" when it showed a change, "strip.skip" when nothing it shows had changed (items, focus,
     * mode), so it applied nothing.
     */
    val tabListReload get() = Signpost("tabList.reload")
    val galleryMenu get() = Signpost("gallery.menu")
    val galleryCopyLink get() = Signpost("gallery.copyLink")
    val galleryShare get() = Signpost("gallery.share")
    val galleryOtherPane get() = Signpost("gallery.otherPane")
    /** Event: a swipe on a gallery card that let go before closing it. */
    val galleryCardKept get() = Signpost("gallery.cardKept")
    /** Event: tap or swipe up on the gallery's empty space, back to the tab on screen. */
    val galleryBack get() = Signpost("gallery.back")
    /** Event: a finger spun the mark on the start screen. */
    val startMarkSpin get() = Signpost("start.markSpin")
    /**
     * Interval: putting a tab's page on screen (tab switch). Restoring a discarded tab starts here too; its page coming back is
     * `tab.restore`.
     */
    val tabAttach get() = Signpost("tab.attach")
    /**
     * Interval, Android's own: a cover lies over a page that came back to its window, until the engine says that it is drawn. The message says how it ended: a page that
     * had to be asked again, or that never answered, is what this is for.
     */
    val tabCover get() = Signpost("tab.cover")
    /** Interval from a discarded tab's restore starting to its page committing. */
    val tabRestore get() = Signpost("tab.restore")
    /**
     * Interval: checking that WebKit still has a store's session cookies (launch, return from the background) and putting the saved ones
     * back when it lost them. Page loads in that store wait for it (`SessionCookieKeeper`).
     */
    val sessionCookiesCheck get() = Signpost("sessionCookies.check")
    /** Interval from a tab's discard starting (reading its state) to its web view being released. */
    val tabDiscard get() = Signpost("tab.discard")
    /** Interval of a tab thumbnail snapshot, until WebKit returns the image. */
    val tabSnapshot get() = Signpost("tab.snapshot")
    /**
     * Interval: drawing an empty tab's card, its mode's resting start screen, off screen (the first card of a look: a mode, appearance,
     * text size, profile name or shortcuts). The message is the mode ("regular", "private").
     */
    val startPictureDraw get() = Signpost("startPicture.draw")
    /**
     * Interval: fetching a site's icon, from the page's answer to the icon stored (or none found). Off the main thread but for the page's
     * answer. The message is "stored" or "none".
     */
    val faviconFetch get() = Signpost("favicon.fetch")
    /** Interval: decoding a stored icon at a view's size, off the main thread. */
    val faviconDecode get() = Signpost("favicon.decode")
    /**
     * Interval from the engine asking the shell (dialog, sign-in, certificate warning, permission, external app, universal link) to the
     * answer. The kind is the interval's message.
     */
    val enginePrompt get() = Signpost("engine.prompt")
    /** Event: a download started or ended; the message says which and how. */
    val download get() = Signpost("download")
    /**
     * Interval: a long press on a link or image, from WebKit asking for the menu until the menu is built (it includes one round trip to
     * the page to find a pressed image).
     */
    val linkMenu get() = Signpost("linkMenu.build")
    /** Event: a link menu action; the message names it. */
    val linkMenuAction get() = Signpost("linkMenu.action")
    /** Interval: a link preview's web view being made and its load started. */
    val linkPreview get() = Signpost("linkMenu.preview")
    /** Event: page zoom changed from the page menu; the message is the new percentage. */
    val pageZoom get() = Signpost("page.zoom")
    /** Event: the page's file (a PDF) was handed to Downloads. */
    val savePage get() = Signpost("page.save")
    /** Event: the Downloads list opened. */
    val downloadsShow get() = Signpost("downloads.show")
    /** Event: Show in Files from the Downloads list. */
    val downloadShowInFiles get() = Signpost("download.showInFiles")
    /** Event: a finished download opened in Quick Look. */
    val downloadPreview get() = Signpost("download.preview")
    /** Event: Retry on a failed or cancelled download. */
    val downloadRetry get() = Signpost("download.retry")
    /** Event: Delete File on a finished download (the file and its row go). */
    val downloadDelete get() = Signpost("download.delete")
    /** Event: Clear List in the Downloads sheet (the rows go, the files stay). */
    val downloadsClear get() = Signpost("downloads.clear")
    /**
     * Interval: PassKit loaded, off the main thread, the first time a page serves a Wallet pass (once per process; it is never loaded at
     * launch); the message is "loaded" or "missing".
     */
    val walletLoad get() = Signpost("wallet.load")
    /**
     * Interval: a downloaded Wallet pass (or bundle) read off the main thread, from the finished download to the passes PassKit read; the
     * message is "read" or "unreadable".
     */
    val walletRead get() = Signpost("wallet.read")
    /** Event: the system's Add to Wallet sheet shown for a pass a page sent. */
    val walletShow get() = Signpost("wallet.show")
    /**
     * Interval: EventKit or Contacts (with their UI frameworks) loaded, off the main thread, the first time a page sends a calendar file
     * or a contact card (once per process each); the message is the kind and "loaded" or "missing".
     */
    val systemFileLoad get() = Signpost("systemFile.load")
    /**
     * Interval: a downloaded calendar file, contact card or 3D model read off the main thread; the message is the kind and "read" or
     * "unreadable".
     */
    val systemFileRead get() = Signpost("systemFile.read")
    /** Event: the system's sheet shown for a file a page sent (Add to Calendar, New Contact, AR Quick Look); the message is the kind. */
    val systemFileShow get() = Signpost("systemFile.show")
    /**
     * Event: tracking parameters removed from a link; the message is where ("copy", "share", "open": a link from another app or the
     * address field).
     */
    val linkTrackingRemoved get() = Signpost("linkTracking.removed")
    /** Event: a tab's web content process terminated. */
    val tabCrash get() = Signpost("tab.crash")
    /**
     * Event: a page's passkey request failed because Plain can't use passkeys yet (no web-browser entitlement); the message says whether
     * the shell was told.
     */
    val passkeyUnavailable get() = Signpost("signIn.passkeyUnavailable")
    /** Event: another app opened a web link in Plain (as the default browser); its tab's open is the `tab.open` interval that follows. */
    val linkFromOtherApp get() = Signpost("link.fromOtherApp")
    /**
     * Interval: Plain asked iOS to open a link in the app that claims it (universal links only), from the call to the answer. Message:
     * `<source> opened|web|late` (source: otherApp, redirect, chat, comments, card, frameExit; late: the answer came after the arrival
     * wait).
     */
    val appLinkCheck get() = Signpost("appLink.check")
    /** Event: a link came back from an app within the return window and loaded in Plain. */
    val appLinkReturn get() = Signpost("appLink.return")
    /** Event: an app took a redirect hop and the tab Plain made for the link closed. */
    val appLinkTabClosed get() = Signpost("appLink.tabClosed")
    /** Event: a deferred side-pane change finished after a newer pane request and was dropped (message: the door). */
    val staleIntentDropped get() = Signpost("Stale intent dropped")
    /**
     * Event: Shortcuts, Siri, a widget, a control or a Spotlight action asked for a command (search, a tab, the tab switcher); the message
     * names it. Its tab or gallery interval follows.
     */
    val systemCommand get() = Signpost("system.command")

    // First-run intro (FeatureUI emits these)
    /**
     * Animation interval: the Stem mark assembling on the splash (ring draws, dawn rises, fold folds), until it lands or a tap skips it.
     * Instruments shows its frame rate and hitches.
     */
    val introSplash get() = Signpost("intro.splash")
    /**
     * Animation interval: one step of the intro handing over to the next (blur dissolve, staggered entrance). The message names the step
     * it goes to.
     */
    val introStep get() = Signpost("intro.step")
    /** Animation interval: the blocking demo's page going clean or cluttered (the toggle). */
    val introBlockingDemo get() = Signpost("intro.blockingDemo")
    /**
     * Animation interval: the Browse for Me demo playing (a question, its sources, the cited points), by itself on arrival or again from a
     * tap on its row.
     */
    val introBrowseDemo get() = Signpost("intro.browseDemo")
    /**
     * Animation interval: the default-browser step's demo (a link opening in Plain), by itself on arrival or again from a tap on its
     * message.
     */
    val introLinkDemo get() = Signpost("intro.linkDemo")
    /**
     * Interval: back from Settings on the default-browser step, from the scene's activation to the turn that changes the page (on screen
     * with the next frame); the message is the answer.
     */
    val introDefaultAnswer get() = Signpost("intro.defaultAnswer")
    /** Event: Turn On Apple Intelligence was tapped on the intro's Browse for Me step. */
    val introAISettings get() = Signpost("intro.aiSettings")
    /** Event: the intro's Browse for Me step re-read the model's availability; the message names the answer. */
    val introAIAvailability get() = Signpost("intro.aiAvailability")
    /** Animation interval: the intro dissolving into the search field, until it is gone. */
    val introFinish get() = Signpost("intro.finish")
    /** Event: the intro was skipped; the message names the step it was skipped from. */
    val introSkip get() = Signpost("intro.skip")
    /**
     * Interval (off the main thread): the intro soundtrack starting, from the decision to the players started; the message says "audio" or
     * "clock" (no sound: VoiceOver, a failure).
     */
    val soundtrackStart get() = Signpost("soundtrack.start")
    /**
     * Event: the soundtrack moved to a slide's scene; the message names the scene and how long after the tap its figure lands, in ms
     * ("none" when tapping fast skipped it).
     */
    val soundtrackScene get() = Signpost("soundtrack.scene")
    /**
     * Interval: the soundtrack ending (the fade, or the ending chord ringing out) until its engine is released; the message names the
     * ending.
     */
    val soundtrackEnd get() = Signpost("soundtrack.end")
    /** Interval (off the main thread): the intro's haptic engine starting. */
    val introHapticsStart get() = Signpost("introHaptics.start")
    /** Event: a haptic pattern was scheduled; the message names its kind (scene, ending), the scene, its touches and its lead in ms. */
    val introHapticsSegment get() = Signpost("introHaptics.segment")
    /** Event: a UI haptic quieted the haptic music; the message is how long the message took to reach the companion, in ms. */
    val introHapticsDuck get() = Signpost("introHaptics.duck")
    /** Event: touches were dropped because their moment had passed; the message is how many. */
    val introHapticsDrop get() = Signpost("introHaptics.drop")
    /** Interval: the haptic engine stopping, until it is released. */
    val introHapticsStop get() = Signpost("introHaptics.stop")
    /** Event: the music glyph was tapped (the music and the haptic music); the message is the new choice ("on" or "off"). */
    val introMusicToggle get() = Signpost("introMusic.toggle")
    /** Interval: an app icon change, from the pick until the system confirms it. */
    val appIconChange get() = Signpost("appIcon.change")
    /** Event: Set as Default Browser was tapped (intro step or the empty-tab card). */
    val defaultBrowserPrompt get() = Signpost("defaultBrowser.open")
    /** The start screen's default-browser card was closed. */
    val defaultBrowserCardClose get() = Signpost("defaultBrowser.cardClose")
    /** Interval (off the main thread): asking the system whether Plain is the default browser; the end's message is the answer. */
    val defaultBrowserCheck get() = Signpost("defaultBrowser.check")

    // Duo layouts (M3)
    /** Interval: a split opening (page menu, link menu, gallery, sidebar), until both panes show. */
    val splitOpen get() = Signpost("split.open")
    /** Interval: a pane closing, until the remaining page fills the window. */
    val splitClose get() = Signpost("split.close")
    /** Event: the panes traded places. */
    val splitSwap get() = Signpost("split.swap")
    /** Event: Separate Tabs on a split's entry (the strip, the sidebar): its two tabs are tabs of their own again. */
    val splitSeparate get() = Signpost("split.separate")
    /**
     * Event: a tab dragged in the sidebar armed to combine with the row it is onto (message: "arm", or "refused" for a row it can't pair
     * with).
     */
    val sidebarCombine get() = Signpost("sidebar.combine")
    /** Interval: a pinch apart on a split's row in the sidebar, from its start until it lifts (message: "separate" or "cancelled"). */
    val sidebarSeparatePinch get() = Signpost("sidebar.separatePinch")
    /**
     * Event: a tab dragged in the strip armed to combine with the tab it is onto (message: "arm", or "refused" for an entry it can't pair
     * with).
     */
    val stripCombine get() = Signpost("strip.combine")
    /** Interval: a pinch apart on a split's entry in the strip, from its start until it lifts (message: "separate" or "cancelled"). */
    val stripSeparatePinch get() = Signpost("strip.separatePinch")
    /** Event: the focused pane changed (a touch on the other pane, or a tab chosen in it). */
    val paneFocus get() = Signpost("pane.focus")
    /**
     * Interval: the side pane opening (More, the edge swipe, History, Find on Page), from the request until its spring settles. The
     * message says what it shows.
     */
    val sidePaneOpen get() = Signpost("sidePane.open")
    /** Interval: the side pane closing, until the page has its width back. */
    val sidePaneClose get() = Signpost("sidePane.close")
    /** Event: the side pane switched what it shows (Reader, Find, History). */
    val sidePaneSection get() = Signpost("sidePane.section")
    /**
     * Interval: the side pane's picker moving to a new section, from the tap to the spring at rest (or the Reduce Motion crossfade's end).
     */
    val sidePanePicker get() = Signpost("sidePane.picker")
    /** Interval: Find in the side pane, from a query to its list of matches. */
    val sidePaneFind get() = Signpost("sidePane.find")
    /**
     * Interval: a finger on the side pane's divider, from the drag's start until it lifts. The message says where it settles ("narrow",
     * "half", "wide", "full", "close", "cancelled").
     */
    val sidePaneDrag get() = Signpost("sidePane.drag")
    /**
     * Interval: the divider settling (after a drag, a double tap, the menu, a key, VoiceOver or the expand button) until it rests and the
     * page and the pane have their new frames.
     */
    val sidePaneSettle get() = Signpost("sidePane.settle")
    /**
     * Interval: one commit of a new width to the page's web views or the pane's content: the layout pass that gives them their new frames
     * (one per side per settle).
     */
    val sidePaneCommit get() = Signpost("sidePane.commit")
    /** Event: the divider came to rest at a new width ("narrow", "half", "wide", "full"). */
    val sidePaneWidth get() = Signpost("sidePane.width")
    /** Event: a new window was asked for (Open in New Window, New Window). */
    val windowOpen get() = Signpost("window.open")
    /** Event: a command from the keyboard or the menu bar (message: which, never a page). */
    val command get() = Signpost("command")
    /** Event: a tab dragged out of the strip or the sidebar (message: whether it carries its link). */
    val tabDragOut get() = Signpost("tab.dragOut")
    /** Event: links dropped on the strip or the sidebar (message: how many), each opening a tab. */
    val linkDrop get() = Signpost("tab.linkDrop")
    /** Event: another window was brought forward from the tabs menu. */
    val windowSwitch get() = Signpost("window.switch")
    /**
     * Interval: a size change of the window (fold, unfold, rotation), from `viewWillTransition(to:with:)` to its completion. The page
     * insets apply with each pane's new frame within it. The message is the target size.
     */
    val foldTransition get() = Signpost("fold.transition")
    /** Event: a page back at the size it was read at after a turn went back to exactly that place (`PageTurnAnchor`). */
    val pageTurnKept get() = Signpost("page.turnKept")
    /**
     * Interval: the page on screen changing to desktop or mobile after its pane changed size, from the reload to the crossfade onto the
     * new page. The message is the new mode.
     */
    val contentModeSwitch get() = Signpost("contentMode.switch")
    /**
     * Event: a page kept its mode after its pane changed size, and why (`typedInput`, `media`, ...); its next navigation gets the new
     * mode.
     */
    val contentModeKept get() = Signpost("contentMode.kept")
    /**
     * Event: a pane starts to change size (a fold, a split, the side pane), at its first notice: "may" (the safe area or the layout
     * changed) or "will" (a window resize, a divider drag).
     */
    val contentModePaneChange get() = Signpost("contentMode.paneChange")
    /**
     * Event: the reader's place being read when a pane starts to change size, before the page reflows ("request", then "reply" when the
     * page answered).
     */
    val contentModePlace get() = Signpost("contentMode.place")
    /** Event: the reloaded page was scrolled back to the reader's place. The message is the scroll position it ended at. */
    val contentModeRestore get() = Signpost("contentMode.restore")
    /** Interval: the sidebar moving between Hidden, Rail and Expanded, until it rests. The message is the state it rests in. */
    val sidebarState get() = Signpost("sidebar.state")
    /**
     * Event: a control of the sidebar's footer or its edge swipe was used ("all tabs", "more", "edge swipe"); the Private switch is
     * `privateMode` ("sidebar in", "sidebar out").
     */
    val sidebarFooter get() = Signpost("sidebar.footer")
    /** The tab list (the strip or the sidebar) came in with the second tab, or left with the last but one ("shown" or "hidden"). */
    val tabListPresence get() = Signpost("tabList.presence")
    /** Event: a hardware keyboard shortcut acted (message: which one, `KeyShortcut.identifier`). */
    val keyShortcut get() = Signpost("key.shortcut")
    /** Event: a long press on Back or Forward listed the tab's history (message: back or forward). */
    val historyMenu get() = Signpost("nav.historyMenu")
    /** Event: a page picked from that list (message: the offset, negative is back). */
    val historyJump get() = Signpost("nav.historyJump")
    /** Event: a pinch in on a page at its smallest zoom, lifted past the line, summarizes it. */
    val summaryPinch get() = Signpost("summary.pinch")
    /** Event: the system's undo (shake, three-finger swipe, ⌘Z) reopened the last closed tab. */
    val undoCloseTab get() = Signpost("tab.undoClose")
    /** Interval: the refresh arrow spinning after a pull, until the page's load ends. */
    val pullRefreshing get() = Signpost("ptr.refreshing")
    /** Interval: one fetch of iCloud changes, from the sync engine's will-fetch to did-fetch. */
    val syncFetch get() = Signpost("sync.fetch")
    /** Interval: one send of local changes to iCloud. */
    val syncSend get() = Signpost("sync.send")
    /** Interval: fetched records written into the databases (message: count). */
    val syncApply get() = Signpost("sync.apply")
    /** Interval: a first sync queued every entity of the databases (message: count). */
    val syncInitialUpload get() = Signpost("sync.initialUpload")
    /** Event: the iCloud account changed (message: "signIn", "signOut", "switch", "unavailable"). */
    val syncAccount get() = Signpost("sync.account")
    /** Event: a tab from another device was opened here. */
    val syncOpenRemoteTab get() = Signpost("sync.openRemoteTab")
    /** Interval: reading the files picked for an import (unzip, parse) off the main thread, until the summary's contents are ready. */
    val importRead get() = Signpost("import.read")
    /** Interval: an import writing into the profile's database, from Import to its result. */
    val importWrite get() = Signpost("import.write")
    /** Event: an import ended (message: how much it added). */
    val importDone get() = Signpost("import.done")
    /** Event: the import screen asked for files or the system's import sheet (message: which). */
    val importChoose get() = Signpost("import.choose")

    // Messages phase 0 proofs (Debug only; docs/research/messages-proofs.md)
    /** Event: a proof screen opened (message: which). */
    val proofOpen get() = Signpost("proof.open")
    /** Interval: an embed's host page shown, until the embed's iframe fired `load` (message: platform). */
    val proofEmbedLoad get() = Signpost("proof.embedLoad")
    /** Event: the first real tap on an embed. */
    val proofEmbedTap get() = Signpost("proof.embedTap")
    /** Interval: the first tap on an embed, until WebKit reports media playing. */
    val proofEmbedPlay get() = Signpost("proof.embedPlay")
    /** Event: the lead's verdict on a link (message: the verdict). */
    val proofVerdict get() = Signpost("proof.verdict")
    /** Event: an embed's web content process was killed on purpose (memory proof). */
    val proofEmbedKill get() = Signpost("proof.embedKill")
    /** Interval: "Tap to reload" tapped on a crashed embed, until its iframe loaded again. */
    val proofEmbedRecover get() = Signpost("proof.embedRecover")
    /** Event: a message deleted in the mock conversation. */
    val proofDeleteMessage get() = Signpost("proof.deleteMessage")

    // Site Comments' signposts (docs/research/site-comments.md, "Signposts").
    /**
     * Interval: the page sheet's row tapped, until the first rows, the empty state, a failure or an off state is on screen.
     * `commentsSheet` is its first part, without the network.
     */
    val commentsOpen get() = Signpost("comments.open")
    /** Interval: the row tapped, until the sheet's first frame (budget `commentsSheetMs`). */
    val commentsSheet get() = Signpost("comments.sheet")
    /** Interval: a later page of top-level comments, from the last row showing to its rows. */
    val commentsPage get() = Signpost("comments.page")
    /** Interval: a sub-thread's replies, from the tap to its rows. */
    val commentsReplies get() = Signpost("comments.replies")
    /** Interval: Post tapped, until the server answers. */
    val commentsPost get() = Signpost("comments.post")
    /** Interval: the heart tapped, until the server answers. */
    val commentsLike get() = Signpost("comments.like")
    /** Interval: the friends lookup (matching the index and the `get`). */
    val commentsFriends get() = Signpost("comments.friends")
    /** Event: a link in a comment was tapped (the new tab's load has its own intervals). */
    val commentsLink get() = Signpost("comments.link")
    /**
     * Interval: a commenter's username tapped, until their card's first frame (or, for one's own, the sign-in and the setup, until the
     * Passport is asked for). Its message names where the tap went: `card`, `own`, `signIn`, `setup`.
     */
    val commentsPerson get() = Signpost("comments.person")
    /** Interval: the hidden row tapped, until the hidden comments, or why not, are on screen. */
    val commentsHidden get() = Signpost("comments.hidden")
    /** Interval: Hide or Unhide tapped, until the server answers. The row leaves at the tap. */
    val commentsHide get() = Signpost("comments.hide")
    /** Interval: Pin or Unpin tapped, until the server answers. */
    val commentsPin get() = Signpost("comments.pin")
    /** Interval: Slow Mode, Turn Off or Turn On Comments tapped, until the server answers. */
    val commentsOwnerMode get() = Signpost("comments.ownerMode")
    /** Interval: a site's claim screen asked for, until its record, or why not, is on screen. */
    val claimOpen get() = Signpost("claim.open")
    /** Interval: one look at the record, until the server answers. */
    val claimCheck get() = Signpost("claim.check")
    /** Event: Copy or Send to Someone on the claim screen; its message says which. */
    val claimShare get() = Signpost("claim.share")
    /** Interval: Stop Managing confirmed, until the server answers. */
    val claimStop get() = Signpost("claim.stop")
    /** Interval: the commenter's card's button (Add, Message, Accept, Unblock), until it answers. */
    val commentsPersonAction get() = Signpost("comments.person.action")

    // Add Friends' signposts (docs/research/add-friends-redesign.md).
    /** Interval: Add Friends asked for, until its first frame (message: where it opened from). */
    val addFriendsOpen get() = Signpost("addFriends.open")
    /** Interval: a typed username looked up, until its row shows (message: auto or return). */
    val addFriendsLookup get() = Signpost("addFriends.lookup")
    /** Interval: Add on a row, until it says Requested or its line (message: search, nearby, card). */
    val addFriendsAdd get() = Signpost("addFriends.add")
    /** Event: People Nearby turned on or off from Add Friends (message: on, off). */
    val addFriendsNearby get() = Signpost("addFriends.nearby")

    // AutoFill for addresses and cards (docs/decisions.md, "AutoFill").
    /** Event: a recognized field took the keyboard and the engine made an offer; the message is the group (address, card). */
    val autoFillOffer get() = Signpost("autoFill.offer")
    /** Event: the suggestion bar came on screen or left it (show, hide). */
    val autoFillBar get() = Signpost("autoFill.bar")
    /**
     * Interval: from the tap on a suggestion to the fields filled, the Keychain's ask for a card included. Its end message is the group
     * and how many fields took a value, or why not (cancelled, failed).
     */
    val autoFillTap get() = Signpost("autoFill.tap")
    /** Interval: the engine's part of a fill, from the plan to the page's answer. */
    val autoFillFill get() = Signpost("autoFill.fill")
    /** Event: a sent form held something to keep; the message is how many. */
    val autoFillSent get() = Signpost("autoFill.sent")
    /** Event: the offer to save showed, and what became of it (shown, saved, passed). */
    val autoFillSave get() = Signpost("autoFill.save")
    /** Interval: a read or a write of the AutoFill store (the Keychain), off the main thread. */
    val autoFillStore get() = Signpost("autoFill.store")
    /** Event: Settings > AutoFill: a card opened behind Face ID, a row added, changed or deleted. */
    val autoFillSettings get() = Signpost("autoFill.settings")
    /** Interval: the card scanner, from the camera up to a card read or Cancel. */
    val autoFillScan get() = Signpost("autoFill.scan")

    // A chat's gallery in Info (docs/research/chat-gallery-design.md §9).
    /** Interval: a tab asked for, to its first items on screen (Info's opening, or a tab change). */
    val messagesGalleryOpen get() = Signpost("messages.gallery.open")
    /** A tab picked (event; the tab's name). */
    val messagesGalleryTab get() = Signpost("messages.gallery.tab")
    /** Interval: one page read and applied. */
    val messagesGalleryPage get() = Signpost("messages.gallery.page")
    /** Interval: one tile's picture decoded. */
    val messagesGalleryDecode get() = Signpost("messages.gallery.decode")
    /** Interval: a drag of the gallery, to rest. */
    val messagesGalleryScroll get() = Signpost("messages.gallery.scroll")
    /** Interval: the link finder's pass over a chat's waiting messages. */
    val messagesGalleryLinks get() = Signpost("messages.gallery.links")
    /** Pin and Unpin on an item (events). */
    val messagesGalleryPin get() = Signpost("messages.gallery.pin")
    val messagesGalleryUnpin get() = Signpost("messages.gallery.unpin")
    /** Interval: a Pin or Unpin tap, to the first display frame showing the move's first motion (fade-out or crossfade), or its cancel. */
    val messagesGalleryPinTapToMotion get() = Signpost("messages.gallery.pinTapToMotion")
    /** A phase along a Pin or Unpin tap's path to its first motion frame (event; phase name). */
    val messagesGalleryPinTapPhase get() = Signpost("messages.gallery.pinTapPhase")
    /** An item opened: the viewer, Post View, a tab, Quick Look (event; which). */
    val messagesGalleryOpenItem get() = Signpost("messages.gallery.openItem")
    /** Save, Share or Copy Link from an item's menu (event; which). */
    val messagesGalleryAction get() = Signpost("messages.gallery.action")
    /** Show in Chat (event). */
    val messagesGalleryShowInChat get() = Signpost("messages.gallery.showInChat")
    /**
     * Interval: an action on an item held at the gate (a tap during a read again), to when it runs or is refused. A tap must never feel
     * slow: its length is the wait the user feels.
     */
    val messagesGalleryGateHold get() = Signpost("messages.gallery.gateHold")
    /**
     * Interval: a read again landing, on the main thread: the visit told, the list worked out and applied. A scroll frame is dropped if it
     * passes one frame.
     */
    val messagesGalleryReadAgainApply get() = Signpost("messages.gallery.readAgainApply")
    /** The cover's Show All (event). */
    val messagesGalleryShowAll get() = Signpost("messages.gallery.showAll")
    /** Interval: preparing section steps or a snapshot on the main thread during a landing. */
    val messagesGalleryLandingSteps get() = Signpost("messages.gallery.landing.steps")
    /** Interval: each diffable data source apply call on the main thread during a landing. */
    val messagesGalleryLandingApply get() = Signpost("messages.gallery.landing.apply")
    /** Interval: the collection view layout pass following a landing apply. */
    val messagesGalleryLandingLayout get() = Signpost("messages.gallery.landing.layout")
    /** Interval: redrawing visible cells and section headers on the main thread during a landing. */
    val messagesGalleryLandingRedraw get() = Signpost("messages.gallery.landing.redraw")
    /** Interval: enqueueing and delivering visit notes on the main thread during a landing. */
    val messagesGalleryLandingNotes get() = Signpost("messages.gallery.landing.notes")
    /** Interval: cover rule, chrome, and landing state work on the main thread. */
    val messagesGalleryLandingCover get() = Signpost("messages.gallery.landing.cover")
    /** Interval: checking the open viewer, Quick Look, or Share lease after a landing apply. */
    val messagesGalleryLandingLease get() = Signpost("messages.gallery.landing.lease")
    /** Interval: resuming apply waiters and opening deferred actions or gate-held taps after a landing. */
    val messagesGalleryLandingDeferred get() = Signpost("messages.gallery.landing.deferred")
    /** A ready landing yielded on main for in-flight gate-held actions to finish first (event). */
    val messagesGalleryLandingWaitForHold get() = Signpost("messages.gallery.landing.waitForHold")
    /** A landing's one-frame display-link bound expired while waiting on in-flight gate-held actions (event). */
    val messagesGalleryLandingWaitBound get() = Signpost("messages.gallery.landing.waitBound")

    // Comment mentions (docs/research/comment-mentions-design.md §5, "Signposts"). The field's signposts (`suggest`, `pick`, `leaveOutPage`)
    // and the tap's (`open`) are the UI's; the engine's are the deliveries, the removal and the take-back.
    /**
     * The strip above the comment field: from the keystroke that opened it to its first frame at rest (interval, with how many friends
     * show).
     */
    val commentsMentionSuggest get() = Signpost("comments.mention.suggest")
    /** A friend picked from the strip (event: "tap" or "key"). */
    val commentsMentionPick get() = Signpost("comments.mention.pick")
    /** The post's answer, until every card it authorizes is in the outbox (interval; message: the count). */
    val commentsMentionSend get() = Signpost("comments.mention.send")
    /**
     * A mention row or card tapped, until the comment is on screen (interval; message `notification` or `card`, and `found`, `gone`, `off`
     * or `chat`).
     */
    val commentsMentionOpen get() = Signpost("comments.mention.open")
    /** Leave Out Page: the page capsule's `xmark` took the page out of this draft (event). */
    val commentsMentionLeaveOutPage get() = Signpost("comments.mention.leaveOutPage")
    /** Remove My Name: the menu tap until the server's answer (interval). */
    val commentsMentionRemove get() = Signpost("comments.mention.remove")
    /** Your Name in Comments (Passport, design §1.4a): the list opened, until its first rows (interval). */
    val commentsNamesList get() = Signpost("comments.names.list")
    /** Your Name in Comments: the next page (its last rows on screen, or Try Again) until its answer, failures included (interval). */
    val commentsNamesPage get() = Signpost("comments.names.page")
    /** A Delete within the window, from its answer until every unsend is queued (interval; message: the count). */
    val commentsMentionUnsend get() = Signpost("comments.mention.unsend")

    // Countdowns on messages (docs/research/chat-timer-plan.md §5.2; docs/state-rules.md, "Messages: countdowns").
    /** A countdown was put on the message in the composer: the hold on Send or + › Countdown (event, with the way and the minutes). */
    val messagesCountdownAttach get() = Signpost("messages.countdown.attach")
    /** The hold on Send, from the press to its menu on screen (interval). */
    val messagesCountdownHold get() = Signpost("messages.countdown.hold")
    /** A message with a countdown went into the outbox (event). */
    val messagesCountdownSend get() = Signpost("messages.countdown.send")
    /** An answer: In, Late, Can't or taken back, from the bubble, the menu or a notification (event, with where). */
    val messagesCountdownAnswer get() = Signpost("messages.countdown.answer")
    /** The sender's +5 Min (event). */
    val messagesCountdownExtend get() = Signpost("messages.countdown.extend")
    /** The sender's Cancel Countdown (event). */
    val messagesCountdownCancel get() = Signpost("messages.countdown.cancel")
    /** Nudge filled the composer with mentions (event, with how many). */
    val messagesCountdownNudge get() = Signpost("messages.countdown.nudge")
    /** A reminder was armed, moved or removed (event, with which). */
    val messagesCountdownReminder get() = Signpost("messages.countdown.reminder")
    /**
     * A Live Activity card's answer stopped before it was sent (event, with a fixed reason and the app state; never a key, tag or words:
     * V5).
     */
    val messagesCountdownAnswerDropped get() = Signpost("messages.countdown.answerDropped")
    /**
     * An answer waiting on its card or in the bubble, from the tap to the answer shown (interval, ends "taken" or "refused"); "ignored"
     * (event) for a tap while one waits.
     */
    val messagesCountdownAnswerPending get() = Signpost("messages.countdown.answerPending")
    /** A Live Activity started (event, local or push). */
    val messagesCountdownActivityStart get() = Signpost("messages.countdown.activityStart")
    /** A Live Activity ended (event, with why). */
    val messagesCountdownActivityEnd get() = Signpost("messages.countdown.activityEnd")
    /** One second's tick of the visible countdowns: the main thread's whole cost of counting (interval, with how many rows it touched). */
    val messagesCountdownTick get() = Signpost("messages.countdown.tick")
    /** A bubble reached zero on screen: the ring closed and "Now" took the time's place (event). */
    val messagesCountdownZero get() = Signpost("messages.countdown.zero")
    /** One serial pass of `CountdownEffectsRunner` (interval, with key count; event on triggers). */
    val messagesCountdownPass get() = Signpost("messages.countdown.pass")
    /** A Can't stop fast path or R5 wait/deadline event (message: core rule tag). */
    val messagesCountdownStop get() = Signpost("messages.countdown.stop")
    /** A lock-free at-once reminder removal (event, message: core rule tag). */
    val messagesCountdownAtOnce get() = Signpost("messages.countdown.atOnce")
    /** A delivered reminder row removed (event, message: core rule tag). */
    val messagesCountdownRowRemove get() = Signpost("messages.countdown.rowRemove")
    /** A Live Activity updated, retimed or redrawn (event, message: core rule tag). */
    val messagesCountdownActivityUpdate get() = Signpost("messages.countdown.activityUpdate")
    /** Sign-out countdown cleanup from `signOutOpen` until clean (interval/event). */
    val messagesCountdownSignOut get() = Signpost("messages.countdown.signOut")
    /** The on-device model shortening a countdown's message for its Live Activity. */
    val countdownShortLabelModel get() = Signpost("messages.countdown.shortLabel")

    // A typed address whose site can't be found (docs/decisions.md, "An address that can't be found: correct, suggest or search").
    /**
     * Interval: from the failed load to what Plain does about it, the history read and the lookups off the main thread. Its end message is
     * the outcome (go, suggest, search, showError) or `cancelled`.
     */
    val addressCorrection get() = Signpost("address.correction")
    /** Event: a tap on the "Did you mean" page; the message names the row (pick, search, retry). */
    val didYouMeanAction get() = Signpost("address.didYouMean")
    /** Event: the device came back online and the page that failed offline loads again. */
    val reconnectRetry get() = Signpost("page.reconnectRetry")

    // FramelessMotion
    /**
     * Interval: the paper frame moving, from the call to rest. Begins with "in" or "back"; ends with what was drawn (frames, the first
     * one's wait, the longest gap, the encoding's time).
     */
    val framelessFold get() = Signpost("frameless.fold")
    /** Interval: the main thread's own work to start it, in the tap's turn. */
    val framelessFoldStart get() = Signpost("frameless.foldStart")
    /** Interval, off the main thread: its pipelines and grain made, as the icon shows. */
    val framelessFoldKit get() = Signpost("frameless.foldKit")

    // A group's photo in its Info (docs/decisions.md, "Messages: group photos").
    /** Event: the photo menu's Choose Photo, Take Photo or Remove Photo (message: which). */
    val messagesGroupPhotoMenu get() = Signpost("messages.groupPhoto.menu")
    /** Interval: a photo picked or taken, until it shows in the crop circle (decoded off the main thread). */
    val messagesGroupPhotoLoad get() = Signpost("messages.groupPhoto.load")
    /** Interval: Choose in the crop circle, until the square is made. */
    val messagesGroupPhotoCrop get() = Signpost("messages.groupPhoto.crop")
    /** Interval: the photo sent (uploaded sealed and stored) or removed, until Info shows it. */
    val messagesGroupPhotoSet get() = Signpost("messages.groupPhoto.set")

    // A group's "who has read it" (docs/state-rules.md, "Messages: who has read a group message").
    /** The faces under a message were tapped: their list opens (event, with how many). */
    val messagesSeenList get() = Signpost("messages.seen.list")
    /** Faces moved to newer messages as people read on, from the new rows to the faces at rest (interval, with how many moved). */
    val messagesSeenMove get() = Signpost("messages.seen.move")
    /** This account's read position went into the outbox for a group (event). */
    val messagesSeenSend get() = Signpost("messages.seen.send")

    // Hidden messages (docs/state-rules.md, "Messages: hidden messages").
    /** Hide on a message (event). */
    val messagesHiddenHide get() = Signpost("messages.hidden.hide")
    /** Unhide on a message (event). */
    val messagesHiddenUnhide get() = Signpost("messages.hidden.unhide")
    /** A cover's tap showed its message (event). */
    val messagesHiddenShow get() = Signpost("messages.hidden.show")
    /** Show All (event). */
    val messagesHiddenShowAll get() = Signpost("messages.hidden.showAll")
    /** Everything covered again: Hide Again, leaving, the background (event, with why). */
    val messagesHiddenCover get() = Signpost("messages.hidden.cover")
    /** Hide Media turned on or off (event). */
    val messagesHiddenMedia get() = Signpost("messages.hidden.media")
    /** A cover opening off its message (or several, Show All), from the layout to rest (interval). */
    val messagesHiddenRevealMove get() = Signpost("messages.hidden.revealMove")
    /** A cover closing over its message (Hide, Hide Again), from the layout to rest (interval). */
    val messagesHiddenCoverMove get() = Signpost("messages.hidden.coverMove")
    /** The device owner's ask, from the tap to the answer (interval, with the answer). */
    val messagesHiddenAsk get() = Signpost("messages.hidden.ask")

    // The card for a message that arrives while Plain is in front (docs/research/in-app-notices.md).
    /** Event: the card showed ("show"), took a newer message ("update"), or went, and how: "tap", "swipe", "time", "screen". */
    val inAppNotice get() = Signpost("messages.inAppNotice")

    // Use Another Device (docs/research/key-recovery-design.md §4): the signposts of its interactions.
    /** Interval: the new device's code is on screen, from Use Another Device to the screen closing or the key arriving. */
    val joinCodeShown get() = Signpost("join.codeShown")
    /** Event: a new code replaced the one on screen (every 9.5 minutes). */
    val joinCodeRenewed get() = Signpost("join.codeRenewed")
    /** Event: the answer did not open or check; the screen shows a new code. */
    val joinFailed get() = Signpost("join.failed")
    /** Event: the new device enrolled with the key the scan brought. */
    val joinDone get() = Signpost("join.done")
    /** Event: the old device scanned a join code (message: how it was answered). */
    val joinScanned get() = Signpost("join.scanned")
    /** Event: the old device's person allowed; the sealed key was sent. */
    val joinAllowed get() = Signpost("join.allowed")
    /** Event: the Use Another Device button was tapped. */
    val joinOpen get() = Signpost("join.open")

    // Listen to Page (docs/decisions.md, "Listen to Page").
    /**
     * Interval: from Listen to Page (the page sheet's row) to the first word, the text read and cut into sentences and the voice picked
     * off the main thread. Its end message is `spoken`, `empty` (no text), `failed` (no audio session) or `replaced`/`stopped` before a
     * word.
     */
    val listenStart get() = Signpost("listen.start")
    /**
     * Event: a control acted (play, pause, back, forward, speed, stop); the message names it and where it came from (pill, sheet, remote).
     */
    val listenControl get() = Signpost("listen.control")
    /** Event: Listen ended; the message says why (finished, stopped, closed, navigated, failed). */
    val listenEnd get() = Signpost("listen.end")
    /** Event: the system paused or resumed it (interrupted, resumed, routeLost, pageAudio). */
    val listenAudio get() = Signpost("listen.audio")
    /** Event: the pill's Listen glyph arrived or left (in, out), or changed face (playing, paused). */
    val listenGlyph get() = Signpost("listen.glyph")

    // Group mentions (docs/research/group-mentions-design.md; docs/state-rules.md, "Messages: mentions").
    /**
     * The suggestions above the composer: from the keystroke that opened them to their first frame at rest (interval, with how many people
     * show).
     */
    val messagesMentionSuggest get() = Signpost("messages.mention.suggest")
    /** A person picked from the suggestions (event: "tap" or "key"). */
    val messagesMentionPick get() = Signpost("messages.mention.pick")
    /** A mention in a bubble tapped: their card, or one's own Passport (event). */
    val messagesMentionOpen get() = Signpost("messages.mention.open")

    // Messages: notifications and the Share extension (docs/state-rules.md, "Messages: notifications and sharing").
    /** Interval: Reply on a notification, from the text arriving to the message handed to the outbox and accepted (or the wait ending). */
    val messagesNotificationReply get() = Signpost("messages.notification.reply")
    /** Event: a tap on a message notification opened its conversation. */
    val messagesNotificationOpen get() = Signpost("messages.notification.open")
    /** Interval: the Share extension appearing, until its recipients are on screen. */
    val messagesShareOpen get() = Signpost("messages.share.open")
    /**
     * Interval: Send (or Try Again) in the Share extension, until every pick is sent or has its reason: the records, the sealing and the
     * server's answers.
     */
    val messagesShareSend get() = Signpost("messages.share.send")
    /** Event: Send Later from Plain, after a send that did not go. */
    val messagesShareLater get() = Signpost("messages.share.later")
    /**
     * Event: the Share extension's card closed without sending: Cancel ("cancel"), a tap above the card ("outside") or a swipe down
     * ("swipe").
     */
    val messagesShareDismiss get() = Signpost("messages.share.dismiss")

    // Messages' safety interactions (docs/messages-moderation.md): every one is user-visible.
    /** The report sheet opened, to its first frame of candidates. */
    val messagesReportOpen get() = Signpost("messages.report.open")
    /** Send in the report sheet, to the engine's answer (sent or queued). */
    val messagesReportSend get() = Signpost("messages.report.send")
    /** Block confirmed, to the server's answer. */
    val messagesBlock get() = Signpost("messages.block")
    /** Unblock, to the server's answer. */
    val messagesUnblock get() = Signpost("messages.unblock")
    /** The Blocked list read. */
    val messagesBlockedLoad get() = Signpost("messages.blocked.load")
    /** Read Receipts switched. */
    val messagesReadReceipts get() = Signpost("messages.readReceipts")
    /** The ban notice shown. */
    val messagesBanNotice get() = Signpost("messages.banNotice")

    // The Messages interface's signposts (lane `msg-ui`; docs/research/messages.md §8, "Signposts"). One per user-visible interaction.
    /** Interval: the Messages chip tapped (or the pane's section picked), until the list has drawn. */
    val messagesOpen get() = Signpost("messages.open")
    /**
     * Interval: the one-time repair of every conversation's list time from its messages (storage migration `m15.list-time`;
     * docs/state-rules.md, "Messages: list order").
     */
    val messagesListTimeRepair get() = Signpost("messages.listTimeRepair")
    /**
     * Event: the list's order changed under the person: a conversation moved up with new activity (message: how many rows moved), or the
     * move waited for a scroll or swipe to end.
     */
    val messagesListReorder get() = Signpost("messages.listReorder")
    /**
     * Event: a pinned chat held and moved among the pinned (owner, 2026-12-18): "lift", then "moved" (dropped in a new place), "home"
     * (dropped where it was) or "cancel" (let go away from the grid); "voiceOver" for a VoiceOver Move Before or Move After.
     */
    val messagesPinReorder get() = Signpost("messages.pinReorder")
    /**
     * Interval: a pinned chat carried, from the lift (the finger moved off the menu's hold) until it has landed in its place, or back home
     * (fix-pinned-drop-fade, 2026-12-18).
     */
    val messagesPinCarry get() = Signpost("messages.pinCarry")
    /** Event: Messages closed (Done, or the pane left its section). */
    val messagesClose get() = Signpost("messages.close")
    /** Event: an entry point to Messages tapped ("pill", "start"); the open's own interval follows. */
    val messagesEntry get() = Signpost("messages.entry")
    /** Event: a link from a thread opened beside the pane, which made way for it ("narrowed", "arrival"; owner, 2026-12-07). */
    val messagesLinkBeside get() = Signpost("messages.linkBeside")
    /** Interval: a row tapped, until the conversation's bubbles have drawn. */
    val messagesOpenConversation get() = Signpost("messages.openConversation")
    /** Event: a conversation left (Back, the edge swipe). */
    val messagesLeaveConversation get() = Signpost("messages.leaveConversation")
    /**
     * Interval: one window of a conversation measured off the main thread (message: the count), or a send's tail measured on the main
     * thread ("tail N").
     */
    val messagesMeasure get() = Signpost("messages.measure")
    /**
     * Interval: measured rows shown on the main thread (message: the row count): the diff, the layout's heights, the cells. What one
     * arrival, a send or an earlier page costs a frame.
     */
    val messagesApply get() = Signpost("messages.apply")
    /** Interval: an earlier page asked for near the top of a conversation, until its rows show. */
    val messagesLoadEarlier get() = Signpost("messages.loadEarlier")
    /** Interval: Send tapped, until the new bubble is on screen. */
    val messagesSend get() = Signpost("messages.send")
    /** Event: Retry on a message that did not leave. */
    val messagesRetry get() = Signpost("messages.retry")
    /** A tap on a message that did not go: its menu (Retry, Delete) shows. */
    val messagesFailedMenu get() = Signpost("messages.failedMenu")
    /** Event: Delete on a message that never left (failed, or held for an accept). */
    val messagesDiscard get() = Signpost("messages.discard")
    /** Event: a reaction set or taken back (message: the emoji). */
    val messagesReact get() = Signpost("messages.react")
    /** Event: a reply started (message: "swipe" or "menu"). */
    val messagesReply get() = Signpost("messages.reply")
    /** Event: an edit sent. */
    val messagesEdit get() = Signpost("messages.edit")
    /** Event: a message unsent. */
    val messagesUnsend get() = Signpost("messages.unsend")
    /** Event: Delete for Me on a message that left (message: "chat" or "gallery"). */
    val messagesDeleteForMe get() = Signpost("messages.deleteForMe")
    /** Event: a message's text or link copied. */
    val messagesCopy get() = Signpost("messages.copy")
    /** Event: jump to the latest message. */
    val messagesJumpToLatest get() = Signpost("messages.jumpToLatest")
    /**
     * Event: a conversation that follows its newest message found it below the view after a change (message: the change and how far below,
     * in points). Never expected: a bug's trace.
     */
    val messagesFollowBroken get() = Signpost("messages.followBroken")
    /** Event: a quote tapped, the conversation jumps to the original. */
    val messagesJumpToQuote get() = Signpost("messages.jumpToQuote")
    /** Event: "Not delivered to … · Review" tapped, the conversation goes to the key change row. */
    val messagesJumpToKeyChange get() = Signpost("messages.jumpToKeyChange")
    /** Event: the timestamps pulled into view. */
    val messagesTimestamps get() = Signpost("messages.timestamps")
    /** Interval: a link in the composer, until its card's text shows. */
    val messagesComposerCard get() = Signpost("messages.composerCard")
    /** Event: a card's picture decoded and faded in. */
    val messagesCardPicture get() = Signpost("messages.cardPicture")
    /** Event: a conversation pinned or unpinned, muted or unmuted, marked unread, deleted (message: which). */
    val messagesListAction get() = Signpost("messages.listAction")
    /** Event: the list's search changed. */
    val messagesSearch get() = Signpost("messages.search")
    /** Event: New Message opened; a conversation or group started (message: which). */
    val messagesNew get() = Signpost("messages.new")
    /** Event: group or person info opened; a member added or removed; the group left (message: which). */
    val messagesInfo get() = Signpost("messages.info")
    /** Interval: a card tapped in a conversation, until its tab has grown out of the card and rests (the switcher's card-to-tab zoom). */
    val messagesOpenPost get() = Signpost("messages.openPost")
    /** Interval: the tap on a card, until the moving page first moves (dead time). */
    val messagesOpenPostFirstFrame get() = Signpost("messages.openPost.firstFrame")
    /**
     * Interval: Back or the edge swipe on a post tab's first page, until the page rests in its card (or has faded, when the card is gone).
     */
    val messagesBackToConversation get() = Signpost("messages.backToConversation")
    /** Interval: Back on a post tab, until the page first moves. */
    val messagesBackFirstFrame get() = Signpost("messages.backToConversation.firstFrame")
    /** Event: Send in Plain opened from the page sheet (message: "row" or "share"). */
    val messagesSendPage get() = Signpost("messages.sendPage")
    /** Event: the page sent from the Send in Plain composer. */
    val messagesSendPageSent get() = Signpost("messages.sendPage.sent")
    /** Event: Accept on a key change row ("Ana's identity changed."). */
    val messagesAcceptKey get() = Signpost("messages.acceptKey")
    /** Event: Check Code on a key change row (the Passport's scanner opens). */
    val messagesCheckCode get() = Signpost("messages.checkCode")
    /**
     * Event: the composer's attach menu picked a source (message: photos, camera, files), or photos or videos were pasted into the field
     * or dropped on it (message: paste, drop).
     */
    val messagesAttach get() = Signpost("messages.attach")
    /** Interval: picked items made ready for the tray (copies, small pictures), from the picker's close, the paste or the drop. */
    val messagesPick get() = Signpost("messages.pick")
    /** Event: photos, videos or files sent (message: how many). */
    val messagesSendMedia get() = Signpost("messages.sendMedia")
    /** Interval: a bubble's or a tile's picture decoded off the main thread. */
    val messagesMediaDecode get() = Signpost("messages.mediaDecode")
    /** Interval: a bubble's photo zooming into the viewer, from the tap to rest. */
    val messagesViewerOpen get() = Signpost("messages.viewer.open")
    /** Interval: the viewer closing back into its bubble (a tap or the swipe down's release). */
    val messagesViewerClose get() = Signpost("messages.viewer.close")
    /** Event: the viewer moved to another photo (the carousel). */
    val messagesViewerPage get() = Signpost("messages.viewer.page")
    /** Event: Share or Save in the viewer (message: which). */
    val messagesViewerAction get() = Signpost("messages.viewer.action")
    /** Event: a stack's top card sent to the back by a swipe, or the stack opened as a grid. */
    val messagesStack get() = Signpost("messages.stack")
    /** Event: a download asked for by a tap (a large video, a file), or a file opened in Quick Look. */
    val messagesLoadMedia get() = Signpost("messages.loadMedia")
    /** Event: Cancel on an upload in progress. */
    val messagesCancelUpload get() = Signpost("messages.cancelUpload")
    /** Event: a double tap opened the quick reactions. */
    val messagesTapback get() = Signpost("messages.tapback")
    /** Interval: a hold on a message, from the press that lifts it until its menu is up. */
    val messagesMenuLift get() = Signpost("messages.menu.lift")
    /** Interval: a message's menu closing, until the message is back in its row. */
    val messagesMenuDrop get() = Signpost("messages.menu.drop")
    /** Event: "Edited" opened or closed a message's earlier versions. */
    val messagesEditHistory get() = Signpost("messages.editHistory")
    /** Interval: the conversation scrolled in the media scroll test (UI tests read it). */
    val messagesMediaScroll get() = Signpost("messages.mediaScroll")
    /** Interval: one card build, fetches and image included (message: host). */
    val proofCardBuild get() = Signpost("proof.cardBuild")
    /** Interval: a card build's fetch (the page's head or the oEmbed JSON). */
    val proofCardFetch get() = Signpost("proof.cardFetch")
    /** Interval: a card build's parse. */
    val proofCardParse get() = Signpost("proof.cardParse")
    /** Interval: a card build's image fetch and decode. */
    val proofCardImage get() = Signpost("proof.cardImage")
    /** Event: a card's text is ready to show (the picture follows). */
    val proofCardText get() = Signpost("proof.cardText")
    /** Interval: one typing signal sealed and posted (off the main thread). */
    val messagesTypingSend get() = Signpost("messages.typingSend")
    /** Event: a typing signal from someone else opened and applied. */
    val messagesTypingReceive get() = Signpost("messages.typingReceive")
    /**
     * Interval: the typing bubble arriving in the conversation on screen, or leaving it (message: "in", "out", or "message" when the
     * person's message takes its place).
     */
    val messagesTypingBubble get() = Signpost("messages.typingBubble")

    // People Nearby's signposts (docs/research/nearby.md).
    /** Event: the nearby drop-down opened or closed (message: open, close, allow). */
    val nearbyToggle get() = Signpost("nearby.toggle")
    /** Interval: a token sealed and published, until the server answered (message: the outcome). */
    val nearbyPublish get() = Signpost("nearby.publish")
    /** Interval: heard tokens asked about, until the people they name are on screen. */
    val nearbyResolve get() = Signpost("nearby.resolve")
    /** Interval: Add on a nearby person, until the conversation opens or the line shows. */
    val nearbyAdd get() = Signpost("nearby.add")
    /** Event: someone added this phone from People Nearby, shown live. */
    val nearbyIncoming get() = Signpost("nearby.incoming")

    // Moderation notices and appeals (docs/research/mod-notices-design.md §4): every one is user-visible.
    /**
     * Notices opened (the Passport's row, the toast's Show, the account push), to the first frame with its entries acknowledged and drawn.
     */
    val noticesOpen get() = Signpost("notices.open")
    /** An appeal's send, to the server's answer (sent, or the line that says why not). */
    val noticesAppeal get() = Signpost("notices.appeal")
    /** The list read from the server (each activation with a session, at most every 30 s). */
    val noticesLoad get() = Signpost("notices.load")
    /**
     * A notice's toast shown, after the server agreed to its acknowledgment (a claim of this open, or one owed from an earlier open), as
     * the shell shows it.
     */
    val noticesToast get() = Signpost("notices.toast")
    /** Appeal (or "Ask for a Review") opened its field in place. */
    val noticesAppealOpen get() = Signpost("notices.appeal.open")
    /** Cancel closed an appeal's field. */
    val noticesAppealCancel get() = Signpost("notices.appeal.cancel")
    /** A removed comment's quote opened in full or closed again (a tap, or VoiceOver's action). */
    val noticesQuote get() = Signpost("notices.quote")

    // Package tracking codes (docs/research/tracking-codes.md).
    /** Interval: Plain's rules over one message's text, in the measurer (off the main thread). */
    val packageRecognize get() = Signpost("package.recognize")
    /** Interval: Apple's detector asked about the texts that need its agreement (weak codes). */
    val packageAgreement get() = Signpost("package.agreement")
    /** A code tapped, or Track from a menu, the strip or the detail (event; where). */
    val packageTrack get() = Signpost("package.track")
    /** The strip's save glyph tapped, to the naming card on screen (interval). */
    val packageSaveCard get() = Signpost("package.saveCard")
    /** Interval: a save written and the list read again. */
    val packageSave get() = Signpost("package.save")
    /** Copy Tracking Number (event; where). */
    val packageCopy get() = Signpost("package.copy")
    /** A package renamed, marked received or not, deleted (events). */
    val packageRename get() = Signpost("package.rename")
    val packageReceived get() = Signpost("package.received")
    val packageDelete get() = Signpost("package.delete")
    /** Interval: Packages opened, to its list on screen. */
    val packagesShow get() = Signpost("packages.show")
    /** A package's detail opened (event; from where). */
    val packageDetail get() = Signpost("package.detail")
    /** Interval: Add Package opened from Packages (the empty list's button or the list's "+"), to its field on screen. */
    val packageAddShow get() = Signpost("package.addShow")
    /** Interval: a typed or pasted code read by Plain's rules (off the main thread). */
    val packageAddRecognize get() = Signpost("package.addRecognize")
    /** Event: the system Paste button handed Add Package the clipboard's text. */
    val packageAddPaste get() = Signpost("package.addPaste")
    /** Event: Add Package saved a code (carrier, or "other" for a code with no carrier). */
    val packageAddSave get() = Signpost("package.addSave")
    /** Interval: the mentions of one key read for the detail. */
    val packageMentions get() = Signpost("package.mentions")
    /** A mention tapped: the chat opens at its message (event). */
    val packageMentionOpen get() = Signpost("package.mentionOpen")
    /**
     * Interval: a page's address read for a carrier's tracking code (`PackagePages`, off the main thread; the carrier found, or "none").
     */
    val packagePageRead get() = Signpost("package.pageRead")
    /** The pill's package glyph tapped (event): "add" opens Add Package with the page's code, "saved" opens the saved package. */
    val packagePagePill get() = Signpost("package.pagePill")
    /** Interval: one status request to Plain's server. */
    val packageStatus get() = Signpost("package.status")

    // Passport's signposts (docs/research/messages-share-profile.md §11, and the account screens).
    /** Interval: Passport asked for, until its first frame. */
    val passportOpen get() = Signpost("passport.open")
    /** Interval: Continue with Apple or the test sign-in tapped, until the account state is known (message: the method and the outcome). */
    val passportSignIn get() = Signpost("passport.signIn")
    /** Interval: a handle typed, until its availability shows. */
    val passportHandleCheck get() = Signpost("passport.handleCheck")
    /** Interval: Continue on the handle step, until the handle is set. */
    val passportHandleSet get() = Signpost("passport.handleSet")
    /** Animation interval: the print, from the card's rise to the stamp. */
    val passportPrint get() = Signpost("passport.print")
    /** Animation interval: a tap or a drag's release, until the card is at rest. */
    val passportFlip get() = Signpost("passport.flip")
    /** The Passport card is shown live, not by its renderer (an event; the reason is logged). */
    val passportCardLive get() = Signpost("passport.cardLive")
    /** Interval: My Code tapped, until the card's first frame. */
    val passportMyCode get() = Signpost("passport.myCode")
    /** Interval: one QR render, on a utility queue. */
    val passportCodeRender get() = Signpost("passport.codeRender")
    /** Event: Share My Link, Share Plain or Invite a Friend opened the share sheet (message: which). */
    val passportShare get() = Signpost("passport.share")
    /** Event: the sign-in opened its next part in place (message: email, code, profile, or change for the address again). */
    val passportReveal get() = Signpost("passport.reveal")
    /** Event: Open Mail opened a mail app from the email code step. */
    val passportOpenMail get() = Signpost("passport.openMail")
    /** Interval: the profile saved. */
    val passportProfileSave get() = Signpost("passport.profileSave")
    /** Interval: a photo picked or taken, until it shows in the crop circle (decoded off the main thread). */
    val passportPhotoLoad get() = Signpost("passport.photoLoad")
    /** Interval: Choose in the crop circle, until the square shows on the profile. */
    val passportPhotoCrop get() = Signpost("passport.photoCrop")
    /** Event: the photo menu's Choose Photo, Take Photo or Remove Photo (message: which). */
    val passportPhotoMenu get() = Signpost("passport.photoMenu")
    /** Interval: Sign Out or Delete Account confirmed, until the signed-out screen. */
    val passportLeave get() = Signpost("passport.leave")
    /**
     * Event: the fresh sign-in's code alert answered (message: code or cancel), or Delete Account stopped by Cancel or closing the
     * Passport (message: cancel).
     */
    val passportCode get() = Signpost("passport.code")
    /**
     * Setting up a phone without the account key (review B3): Keep Waiting (event) and Set Up on This iPhone (interval, the fresh sign-in
     * included).
     */
    val passportSetUp get() = Signpost("passport.setUp")
    /** Event: Update Plain under "Update Plain to use Messages.". */
    val passportUpdate get() = Signpost("passport.update")
    /** Event: the Messages list's setup banner tapped (review N4): the Passport opens on it. */
    val messagesSetupBanner get() = Signpost("messages.setupBanner")
    /** Event: a request accepted or deleted from the Passport (message: which). */
    val passportRequest get() = Signpost("passport.request")
    /** Event: a Plain link arrived (message: add or join). */
    val passportLink get() = Signpost("passport.link")
    /**
     * Event: the notifications ask (message: turnOn or notNow on the card after sign-up; line, lineTurnOn or lineClose for the
     * conversation's second chance).
     */
    val passportNotifications get() = Signpost("passport.notifications")
    /** Interval: Scan a Code tapped, until the first camera frame shows. */
    val scannerOpen get() = Signpost("scanner.open")
    /** Interval: a code decoded, until the found card's first frame. */
    val scannerFound get() = Signpost("scanner.found")
    /** Interval: found, until the verdict. */
    val scannerCheck get() = Signpost("scanner.check")
    /** Interval: Add, Message or Accept tapped, until the scanner has gone. */
    val scannerAction get() = Signpost("scanner.action")
    /** Interval: Done, until the camera runs again or the scanner has gone. */
    val scannerDismiss get() = Signpost("scanner.dismiss")
    /** Event: this phone matched a one-time number someone's scan sent back. */
    val metMatched get() = Signpost("met.matched")

    // The phone bar's grabber and the swipe up's teaching (owner, 2026-12-11; docs/decisions.md, "The phone bar's grabber").
    /**
     * Interval: the swipe up's first points on the phone bar, from the finger crossing the start line to the pan taking over ("swipe") or
     * the page going back to rest ("lift", "sideways", "bump", "state", "pan", "down").
     */
    val barPreLift get() = Signpost("bar.preLift")
    /**
     * Interval: the taught motion, from the lift's start to the page at rest again. The message is how it ended: "shown", or what cut it
     * short ("touch", "cut").
     */
    val switcherHint get() = Signpost("tab.switcherHint")
    /** Event: the taught motion's moment came and passed without it ("window"), or it retired for good ("swiped", "count"). */
    val switcherHintSkip get() = Signpost("tab.switcherHintSkip")

    // Plain Team (docs/research/team-friend-design.md §6.3): every user-visible step it takes.
    /** A question to its answer on screen; the metadata says which layer answered (`1` the help on the phone, `2` the cloud). */
    val teamAnswer get() = Signpost("team.answer")
    /** A tap on a place card to the place marked. */
    val teamPlaceOpen get() = Signpost("team.place.open")
    /** Send to Abe: the tap to the report taken by the server. */
    val teamReportSend get() = Signpost("team.report.send")
    /** A tap on the AI card's Privacy Policy link (an event: the tab it opens has its own). */
    val teamPrivacyOpen get() = Signpost("team.privacy.open")
    /** Allow or Not Now on the AI card (an event; the answers that follow have `teamAnswer`). */
    val teamAIChoice get() = Signpost("team.ai.choice")
    /**
     * Share or Not Now on a device card to the answer that follows it on screen; the metadata says which layer answered (`1` the phone,
     * `2` the cloud).
     */
    val teamDevice get() = Signpost("team.device")

    // Pop-ups a page opens without a tap (docs/decisions.md, "Pop-ups: held back without a tap, said once, allowed per site").
    /**
     * Event: the browser refused a page's pop-up for want of a tap. The message is what Plain did: "opened: site allowed", "told N" (the
     * notice showed), "not shown N" (nothing could show it: another tab, a sheet), "held N" (the notice already showed for this page
     * load).
     */
    val popupHeld get() = Signpost("popup.held")
    /** Event: the notice's Open, the last pop-up held back opening as a child tab. */
    val popupOpen get() = Signpost("popup.open")
    /** Event: a site's pop-ups were allowed or taken back (Site Settings, the notice's menu). */
    val popupsAllowedChange get() = Signpost("popup.allowSite")
    /** Event: the notice showed over the chrome ("Pop-up blocked · Open"). */
    val popupNotice get() = Signpost("popup.notice")

    // The post frame's signposts (docs/research/messages.md §4, "Opening a shared post").
    /**
     * Interval: a post frame's embed asked for, until it shows the post or the fallback takes its place (message at the end: the phase).
     */
    val postFrameLoad get() = Signpost("postFrame.load")
    /** Event: the embed loaded again (message: "reload", "tap" for Tap to reload, "retry"). */
    val postFrameReload get() = Signpost("postFrame.reload")
    /**
     * Event: the tab went from the frame to a page (message: "open" for Open in <platform>, "link" for a link tapped in the embed,
     * "navigation" for anything else).
     */
    val postFrameLeave get() = Signpost("postFrame.leave")
    /** Event: Back on the full site's first page showed the frame again. */
    val postFrameReturn get() = Signpost("postFrame.return")
    /**
     * Event: Post View took the place of a post's page in a tab (message: the platform, and "over" a page the link was tapped on or "new"
     * in an empty tab).
     */
    val postViewShow get() = Signpost("postView.show")
    /**
     * Interval: Post View decided (a tab's answer, a card's tap) until its embed shows the post, so it can be played with one tap, or the
     * real page takes its place (message at the end: "shown", "unavailable", "left"). The tap-to-playable time.
     */
    val postViewPlayable get() = Signpost("postView.playable")
    /** Event: a link tapped inside the embed went to the very post on screen; Post View stayed and its Show Website drew the eye. */
    val postViewSamePost get() = Signpost("postView.samePost")
    /** Event: Open in <platform> handed the post to the platform's app. */
    val postFrameOpenInApp get() = Signpost("postFrame.openInApp")
    /**
     * Interval: Post View reads a Facebook video's or a Threads post's embed document, to learn whether it shows the post (message: the
     * platform; at the end "shows" or "refused").
     */
    val postViewDocument get() = Signpost("postView.document")

    // The post viewer's signposts (docs/research/post-viewing.md): a card's post over the chat.
    /**
     * Interval: a card tapped, until the viewer rests over the chat (the zoom from the card, or the fade beside the side pane). Message at
     * the start: "load", "warm" (the page kept from the last close) or "replace".
     */
    val postViewerOpen get() = Signpost("postViewer.open")
    /** Interval: the tap on a card, until the moving viewer first moves (dead time). */
    val postViewerOpenFirstFrame get() = Signpost("postViewer.open.firstFrame")
    /**
     * Interval: a card tapped, until its post can be watched: the page's load ended, or the platform's embed shows the post. Message at
     * the end: "page", "frame", "warm", "failed", or "left" (closed or opened as a tab first). The tap-to-ready time.
     */
    val postViewerReady get() = Signpost("postViewer.ready")
    /** Interval: Close or a swipe down, until the viewer rests in its card. */
    val postViewerClose get() = Signpost("postViewer.close")
    /** Interval: Close, until the viewer first moves. */
    val postViewerCloseFirstFrame get() = Signpost("postViewer.close.firstFrame")
    /** Interval: "Open as Tab", until the same page is a tab's on screen (no load in it). */
    val postViewerPromote get() = Signpost("postViewer.promote")
    /** Event: the warm page was released (message: "expired", "memory", "replaced", "window"). */
    val postViewerWarmDrop get() = Signpost("postViewer.warmDrop")
    /** Event: the viewer's menu acted (message: "share", "copy"). */
    val postViewerMenu get() = Signpost("postViewer.menu")

    // Who reacted with what (reaction-who; docs/state-rules.md, "Messages: who reacted").
    /** A message's reactions were tapped: the reactions' card opens (event, with how many people). */
    val messagesReactionsCard get() = Signpost("messages.reactions.card")
    /** From the tap on the reactions to the card's first frame, its people read (interval). */
    val messagesReactionsOpen get() = Signpost("messages.reactions.open")
    /** A filter of the reactions' card was picked: All or one emoji (event, with the count it shows; reaction-details). */
    val messagesReactionsFilter get() = Signpost("messages.reactions.filter")
    /** From a tap on the quick reactions' emoji button to the emoji keyboard on screen (interval; any-emoji-reactions). */
    val messagesReactPicker get() = Signpost("messages.react.picker")
    /** A reaction picked on the emoji keyboard (event; `messages.react` follows it). */
    val messagesReactAny get() = Signpost("messages.react.any")

    // The people grid of Send in Plain and the Share extension (docs/state-rules.md, "Send in Plain and the share sheet: the people grid").
    /** Event: a tap on a person or group in the grid picked or unpicked them ("pick", "unpick"). */
    val messagesSharePick get() = Signpost("messages.share.pick")
    /** Event: the grid's search field changed what it shows. */
    val messagesShareSearch get() = Signpost("messages.share.search")

    // Short tab titles (docs/decisions.md, "Short tab titles").
    /**
     * Interval: Apple's model shortening one title, off the main thread. The end message is `answered`, `unavailable` or `failed` (whether
     * the answer passed the guard is not here).
     */
    val shortTitleModel get() = Signpost("shortTitle.model")
    /** Event: a cut title row changed to a short title (message: `rules` or `model`). */
    val shortTitleShown get() = Signpost("shortTitle.shown")

    // Update intros (lane msg-update-intro, docs/research/update-intro.md §12.1). Every message starts with the intro's id.
    /** Event: before the first frame, an update intro might show (`UpdateIntroRules.mightShow`). */
    val updateIntroEligible get() = Signpost("updateIntro.eligible")
    /** Event: the browser took the update intro's keyboard hold beside the splash's. */
    val updateIntroHold get() = Signpost("updateIntro.hold")
    /** Interval (off the main thread): the intro's eligibility check, from start to its answer. */
    val updateIntroChecks get() = Signpost("updateIntro.checks")
    /**
     * Event: the check missed its wait after the splash; the keyboard is given back and the attempt goes on waiting for the answer
     * (`UpdateIntroAttempt.checkIsLate`).
     */
    val updateIntroLate get() = Signpost("updateIntro.late")
    /** Event: once per eligible attempt, `show` or the reason it was abandoned. */
    val updateIntroDecide get() = Signpost("updateIntro.decide")
    /** Interval: from the splash's end to the update intro's window on screen. */
    val updateIntroBuild get() = Signpost("updateIntro.build")
    /** Animation interval: the update intro arriving, until its last part settled. */
    val updateIntroShow get() = Signpost("updateIntro.show")
    /** Event: the update intro closed; the message names how (done, notNow, skip, command...). */
    val updateIntroEnd get() = Signpost("updateIntro.end")
    /** Event: a tap on the Messages step's sign-in buttons (onboarding or an update intro); the message names the button. */
    val introMessagesAction get() = Signpost("intro.messagesAction")
    /** Animation interval: the Packages slide's demo (the strip's glyph filling in, the status moving on), by itself on arrival. */
    val introPackagesDemo get() = Signpost("intro.packagesDemo")

    // WriteFailures
    /** Event: a database write failed; [WriteFailures] sends it, with the place and the error's code. */
    val writeFailed get() = Signpost("db.writeFailed")
}
