package com.plainbrowser.core.browsercore

/**
 * Every setting Plain has. "Clear History and Data" is an action and no stored value, so it is not here. Nothing else belongs in this type.
 */
data class BrowserSettings(
    val searchEngine: SearchEngine = FixedChoices.defaultSearchEngine,
    val tabLayout: TabLayout = FixedChoices.defaultTabLayout,
    val archiveAfter: ArchiveAfter = FixedChoices.defaultArchiveAfter,
    val appearance: Appearance = FixedChoices.defaultAppearance,
    /**
     * How every website looks by default. Null until the person chooses one for all sites; it then behaves as Off. A pick on a page is that
     * site's own, which beats it. Never Plain's own colors.
     */
    val pageAppearance: PageAppearance? = null,
) {
    override fun toString() = "BrowserSettings"
}
