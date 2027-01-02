package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What More shows in each state. The first part has every item built, as the iPhone has; the last says what stands today. */
class PageSheetModelTests {
    private val page = ChromeState(hasTab = true, hasPage = true, isWebPage = true, isRecordable = true, canGoBack = true, listCount = 1)
    private val article = page.copy(isReaderAvailable = true, isAIAvailable = true)
    private val start = ChromeState(hasTab = true, listCount = 1)
    private val marks = PageMarks(isFavorite = false, isSaved = false)
    private val everything = PageSheetFacts("example.com", marks = marks, packageFace = PagePackageFace.Unsaved, canSend = true, commentsHost = "example.com", mayHideControls = true, hasOtherWindows = true)

    private fun built(state: ChromeState, facts: PageSheetFacts = PageSheetFacts("example.com", marks = marks)) = PageSheetModel.of(ControlRules(state), facts, { true }, { true })
    private fun today(state: ChromeState, facts: PageSheetFacts = everything) = PageSheetModel.of(ControlRules(state), facts)

    /** Its rows as one line each: chips joined, an item that is on in capitals, one that is dimmed in brackets. */
    private fun PageSheetModel.said() = rows.map { row ->
        when (row) {
            is PageSheetRow.One -> row.cell.said()
            is PageSheetRow.Chips -> row.cells.joinToString(" ") { it.said() }
        }
    }
    private fun PageSheetCell.said() = item.name.let { if (isOn) it.uppercase() else it }.let { if (isEnabled) it else "($it)" }
    private fun PageSheetModel.tiles() = tiles.joinToString(" ") { it.said() }
    private fun PageSheetModel.head() = address?.run { listOf(back, forward, copy, reload).map { it?.said() } }

    private val places = "History ReadingList Packages Favorites Settings"
    private val foot = listOf("NewTab AllTabs", places)

    @Test fun aPlainPage() {
        val sheet = built(page)
        assertEquals(listOf("Back", null, "CopyLink", "Reload"), sheet.head())
        assertEquals("Find Share", sheet.tiles())
        assertEquals(listOf("Favorite ReadLater", "SiteSettings") + foot, sheet.said())
    }

    @Test fun everythingInItsOrder() {
        val sheet = built(article.copy(isForeignLanguage = true, isPrivate = false, hasDownloads = true, canSplit = true, canShowSidePane = true, usesTopBar = true, isPDF = false), everything)
        assertEquals("Find Reader Summarize Share", sheet.tiles(), "three beside Share")
        assertEquals(
            listOf("Favorite ReadLater Package Send Comments", "Listen", "SiteSettings", "HideControls", "OtherPane SidePane OtherWindows", "Downloads", places), sheet.said(),
            "a wide window's bar has New Tab and Tabs itself",
        )
    }

    @Test fun aPageInAnotherLanguage() {
        val foreign = article.copy(isForeignLanguage = true, isUnreadLanguage = true)
        assertEquals("Find Reader Translate Share", built(foreign).tiles())
        assertEquals("Find Reader TRANSLATE Share", built(foreign.copy(isTranslated = true)).tiles())
    }

    @Test fun aPageThatLoadsCanBeStopped() {
        val sheet = built(page.copy(condition = PageCondition.Loading))
        assertEquals(listOf("Back", null, "CopyLink", "Stop"), sheet.head())
        assertEquals(listOf("SiteSettings") + foot, sheet.said(), "nothing to keep yet")
    }

    @Test fun aPageThatFailedKeepsItsAddressAndTheSitesChoices() {
        val sheet = built(page.copy(condition = PageCondition.Failed), PageSheetFacts("example.com", marks = null))
        assertEquals(listOf("Back", null, "CopyLink", "Reload"), sheet.head())
        assertEquals("Share", sheet.tiles())
        assertEquals(listOf("SiteSettings") + foot, sheet.said())
        assertEquals(listOf(listOf(SiteSettingsItem.DesktopSite, SiteSettingsItem.Blocking)), sheet.siteSettings)
    }

    @Test fun theReaderIsOnAndHasNothingOfTheSite() {
        val sheet = built(article.copy(isReaderOpen = true, canGoForward = true))
        assertEquals(listOf("Back", "(Forward)", "CopyLink", null), sheet.head())
        assertEquals("Find READER Summarize Share", sheet.tiles())
        assertEquals(listOf("Favorite ReadLater", "Listen") + foot, sheet.said())
    }

    @Test fun whatIsKeptIsOn() {
        val sheet = built(page, everything.copy(marks = PageMarks(isFavorite = true, isSaved = true), packageFace = PagePackageFace.Saved, listen = ListenFace.Paused))
        assertEquals(listOf("FAVORITE READLATER PACKAGE Send Comments", "ListenControls", "SiteSettings", "HideControls", "OtherWindows") + foot, sheet.said())
    }

    @Test fun marksThatWereNotReadShowNoChip() = assertEquals(listOf("SiteSettings") + foot, built(page, PageSheetFacts("example.com")).said())

    @Test fun oneChipAloneIsARow() {
        val sheet = built(page, PageSheetFacts("example.com", canSend = true))
        assertEquals(PageSheetRow.One(PageSheetCell(PageSheetItem.Send)), sheet.rows.first())
    }

    @Test fun aPrivatePageGivesNothingAway() {
        val sheet = built(page.copy(isPrivate = true), everything)
        assertEquals(listOf("Favorite ReadLater", "SiteSettings", "HideControls", "OtherWindows", "LeavePrivate") + foot, sheet.said())
    }

    @Test fun aDocument() {
        val sheet = built(page.copy(isWebPage = false, isPDF = true))
        assertEquals("Find Share", sheet.tiles())
        assertEquals(listOf("Favorite ReadLater", "SiteSettings", "SavePDF") + foot, sheet.said())
        assertEquals(listOf(listOf(SiteSettingsItem.ZoomOut, SiteSettingsItem.ZoomReset, SiteSettingsItem.ZoomIn)), sheet.siteSettings)
    }

    @Test fun withoutAPage() {
        val sheet = built(start, everything)
        assertEquals(null, sheet.address)
        assertEquals("", sheet.tiles())
        assertEquals(listOf("OtherWindows") + foot, sheet.said())
        assertEquals(listOf("LeavePrivate") + foot, built(start.copy(isPrivate = true)).said())
    }

    /** The switcher has no card, so there is nothing to show all of. */
    @Test fun aLoneNewTabStandsAboveTheFivePlaces() = assertEquals(listOf("NewTab", places), built(start.copy(isFallback = true)).said())

    @Test fun withFewerPlacesALoneNewTabLeadsThem() {
        val sheet = PageSheetModel.of(ControlRules(start.copy(isFallback = true)), PageSheetFacts(), { it != PageSheetItem.Packages })
        assertEquals(listOf("NewTab History ReadingList Favorites Settings"), sheet.said())
    }

    @Test fun thePlacesAreDimmedUntilTheDatabaseIsOpen() {
        val sheet = built(start, PageSheetFacts(arePlacesReady = false))
        assertEquals(listOf("NewTab AllTabs", "(History) (ReadingList) (Packages) (Favorites) (Settings)"), sheet.said())
    }

    @Test fun twoPanes() {
        val split = page.copy(canSplit = true, isSplit = true, canShowSidePane = true, usesTopBar = true)
        assertEquals("SwapPanes ClosePane SidePane", built(split).said()[2])
        assertEquals("SIDEPANE", built(split.copy(isSidePaneOpen = true)).said()[2])
        assertEquals("SwapPanes ClosePane SidePane", built(start.copy(canSplit = true, isSplit = true, canShowSidePane = true, usesTopBar = true)).said().first(), "an empty pane too")
    }

    private val report = PageReport("news.test", PageTrackers(mapOf("t.example" to setOf("t.example"))), isPrivate = false)

    @Test fun theSitesRows() {
        val site = SiteFacts(wasOpenedAnyway = true, report = report, popups = false, permissions = mapOf(SitePermission.Camera to SitePermissionValue.ALLOWED))
        val zoom = listOf(SiteSettingsItem.ZoomOut, SiteSettingsItem.ZoomReset, SiteSettingsItem.ZoomIn)
        val all = listOf(
            SiteSettingsItem.DesktopSite, SiteSettingsItem.Blocking, SiteSettingsItem.OpenedPages, SiteSettingsItem.PrivacyReport, SiteSettingsItem.CookieBanners, SiteSettingsItem.Appearance,
            SiteSettingsItem.Popups,
        )
        assertEquals(listOf(zoom, listOf(SiteSettingsItem.HideItems), all, listOf(SiteSettingsItem.Permissions)), built(page, PageSheetFacts(site = site)).siteSettings)
        assertEquals(
            listOf(zoom, listOf(SiteSettingsItem.HiddenItems), all - SiteSettingsItem.OpenedPages - SiteSettingsItem.PrivacyReport, listOf(SiteSettingsItem.Permissions)),
            built(page.copy(hiddenItemCount = 2), PageSheetFacts(site = site.copy(isBlocking = false))).siteSettings,
            "the lists are off for this site",
        )
    }

    // --- Today ---

    /** A step that builds an item takes its reason away and changes what these say. */
    @Test fun todayAPageHasItsAddressShareAndTheTabs() {
        val sheet = today(article.copy(isForeignLanguage = true, hasDownloads = true, canGoForward = true))
        assertEquals(listOf("Back", "Forward", "CopyLink", "Reload"), sheet.head())
        assertEquals("Find Share", sheet.tiles())
        assertEquals(listOf("Favorite ReadLater", "SiteSettings", "Downloads", "NewTab AllTabs", "History ReadingList Favorites Settings"), sheet.said())
        assertEquals(false, sheet.isEmpty)
    }

    @Test fun todayANewTabHasTheTabsAndThePlaces() {
        for (state in listOf(start, start.copy(isPrivate = true))) assertEquals(listOf("NewTab AllTabs", "History ReadingList Favorites Settings"), today(state).said())
        assertEquals(listOf("NewTab History ReadingList Favorites Settings"), today(ChromeState()).said(), "no tab, no card")
        assertEquals(listOf("Downloads", "NewTab AllTabs", "History ReadingList Favorites Settings"), today(start.copy(hasDownloads = true)).said())
        assertEquals(true, PageSheetModel.of(ControlRules(start), PageSheetFacts(), { false }).isEmpty)
    }

    @Test fun downloadsSaysHowManyRun() {
        fun row(running: Int) = PageSheetModel.of(ControlRules(start.copy(hasDownloads = true)), PageSheetFacts(runningDownloads = running)).rows.filterIsInstance<PageSheetRow.One>().map { it.cell }.single { it.item == PageSheetItem.Downloads }
        assertEquals(listOf(0, 2), listOf(0, 2).map { row(it).running })
    }

    @Test fun siteSettingsIsThereWithTheFirstOfItsRows() {
        assertEquals(listOf(listOf(SiteSettingsItem.DesktopSite, SiteSettingsItem.Blocking, SiteSettingsItem.Appearance)), today(page).siteSettings)
        fun rows(site: SiteFacts) = PageSheetModel.of(ControlRules(page), PageSheetFacts(site = site)).siteSettings.flatten()
        assertEquals(listOf(SiteSettingsItem.DesktopSite, SiteSettingsItem.Blocking, SiteSettingsItem.PrivacyReport, SiteSettingsItem.Appearance), rows(SiteFacts(report = report)))
        assertEquals(listOf(SiteSettingsItem.DesktopSite, SiteSettingsItem.Blocking, SiteSettingsItem.Appearance), rows(SiteFacts(isBlocking = false, report = report)))
        assertEquals(listOf("NewTab AllTabs", "History ReadingList Favorites Settings"), PageSheetModel.of(ControlRules(page), PageSheetFacts(), isBuiltForSite = { false }).said())
        val sheet = PageSheetModel.of(ControlRules(page), PageSheetFacts(), isBuiltForSite = { it == SiteSettingsItem.DesktopSite })
        assertEquals(listOf("SiteSettings", "NewTab AllTabs", "History ReadingList Favorites Settings"), sheet.said())
        assertEquals(listOf(listOf(SiteSettingsItem.DesktopSite)), sheet.siteSettings)
    }

    /** Else a test, or a place mark, would find one of them as the other. */
    @Test fun everyIdIsItsOwn() {
        val ids = PageSheetItem.entries.map { it.id } + SiteSettingsItem.entries.map { it.id }
        assertEquals(ids.toSet().size, ids.size)
    }
}
