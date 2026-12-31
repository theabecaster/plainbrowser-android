package com.plainbrowser.core.browsercore

/**
 * What New Tab and New Private Tab do (docs/state-rules.md, principle 7: "New Tab always adds a tab, from an empty tab too"). The one
 * exception is the window's fallback on screen (principle 1 of the tab model): the empty tab Plain made where a list's last tab closed stands
 * for "nothing open", so a New Tab of its mode takes it as the user's, and one of the other mode adds its tab and lets the fallback go with
 * no trace. Neither leaves an empty tab beside it. What the new tab's field does next never removes it.
 */
enum class NewTabRule {
    /** The fallback on screen becomes the user's empty tab; no tab is added. */
    TakeFallback,
    /** A new empty tab. */
    AddTab,
    /** A new empty tab, and the other mode's fallback that was on screen goes. */
    AddTabAndDropFallback;

    companion object {
        /**
         * @param isPrivate New Private Tab rather than New Tab
         * @param fallbackOnScreenIsPrivate when the tab on screen is its list's untouched fallback, whether that fallback is private; null for
         *   any other tab (a page, or an empty tab the user made) or none
         */
        fun newTab(isPrivate: Boolean, fallbackOnScreenIsPrivate: Boolean?): NewTabRule = when (fallbackOnScreenIsPrivate) {
            null -> AddTab
            isPrivate -> TakeFallback
            else -> AddTabAndDropFallback
        }
    }
}
