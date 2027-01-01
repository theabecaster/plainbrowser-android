package com.plainbrowser.core.signposts

/** A place that reads what a person keeps when Plain starts. Only [ReadSites] makes one, as [WriteSites] does a [WriteSite]. */
@JvmInline value class ReadSite internal constructor(internal val text: String)

/** The places that report a failed read to [ReadFailures], under the iPhone's texts. */
object ReadSites {
    val settings get() = ReadSite("settings.read")
    val downloads get() = ReadSite("downloads.read")
    val allowList get() = ReadSite("contentBlocking.allowList")
    val openedPages get() = ReadSite("contentBlocking.openedPages")
    val contentModes get() = ReadSite("siteChoices.readContentModes")
    val pageZooms get() = ReadSite("siteChoices.readZooms")
    val pageAppearances get() = ReadSite("siteChoices.readAppearances")
    val hiddenItems get() = ReadSite("siteChoices.readHiddenItems")
    val popups get() = ReadSite("siteChoices.readPopups")
    val cookieBanners get() = ReadSite("siteChoices.readCookieBanners")

    // The iPhone keeps quiet about these.
    val tabSession get() = ReadSite("tabs.session")
    val privateTabs get() = ReadSite("tabs.readPrivate")
    val pageAppearanceSuggestion get() = ReadSite("hints.readPageAppearance")
}
