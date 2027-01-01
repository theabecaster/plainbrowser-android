package com.plainbrowser.core.signposts

/** A place that writes. Only [WriteSites] makes one, as [Signposts] does a [Signpost]. */
@JvmInline value class WriteSite internal constructor(internal val text: String)

/** The places that report a failed write to [WriteFailures], under the iPhone's texts. The step that ports a write adds its place. */
object WriteSites {
    val historyBatch get() = WriteSite("history.batch")
    val storageCompact get() = WriteSite("storage.compact")
    val storageDailyMaintenance get() = WriteSite("storage.dailyMaintenance")
    val storageHistoryIndexMove get() = WriteSite("storage.historyIndexMove")
    val tabSession get() = WriteSite("tabs.session")
    val tabRestorationState get() = WriteSite("tabs.restorationState")
    val orphanedTabStates get() = WriteSite("tabs.removeOrphanedStates")
    val faviconSave get() = WriteSite("favicons.save")
    val faviconRemove get() = WriteSite("favicons.remove")
    val downloadSave get() = WriteSite("downloads.save")
    val downloadRemove get() = WriteSite("downloads.remove")
    val downloadClear get() = WriteSite("downloads.clear")
    val contentMode get() = WriteSite("siteChoices.contentMode")
    val pageZoom get() = WriteSite("siteChoices.zoom")
    val pageAppearance get() = WriteSite("siteChoices.appearance")
    val hiddenItems get() = WriteSite("siteChoices.hiddenItems")
    val popups get() = WriteSite("siteChoices.popups")
    val cookieBanners get() = WriteSite("siteChoices.cookieBanners")

    // The iPhone keeps quiet about these.
    val allowList get() = WriteSite("contentBlocking.allowList")
    val openedPages get() = WriteSite("contentBlocking.openedPages")
    val pageAppearanceSuggestion get() = WriteSite("hints.pageAppearance")

    /** The sealed file of the private tabs. */
    val privateTabs get() = WriteSite("tabs.private")

    /** What the disk of Messages had refused, or the first try of it, and that no try can write: a fault of Plain's. */
    val messagesOwed get() = WriteSite("messages.owed")

    /** Clear History and Data: the settings say that it failed, and here is why. */
    val clearData get() = WriteSite("storage.clearData")

    /** A step of a sign-in, a sign-out or a deletion that is done later. The iPhone has a place for each step; here the error of the secrets says as much. */
    val accountLife get() = WriteSite("messages.accountLife")

    /** The favorites in the file that the widget reads. */
    val widgetFavorites get() = WriteSite("systemSync.favorites")
}
