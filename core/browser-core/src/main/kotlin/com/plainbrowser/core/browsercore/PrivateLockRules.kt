package com.plainbrowser.core.browsercore

/** Locked private browsing (PrivateLockRules.swift): on by default, with no setting. */
object PrivateLockRules {
    /** The title over the locked private tabs. */
    val lockedTitle = Localized("Private Browsing is Locked")

    /**
     * The unlock button. iOS names Face ID, Touch ID or Optic ID on it and shows that one's symbol. Android's own sheet says what asks, and an
     * app cannot tell a face from a finger beforehand, so here it is always this, with one lock glyph (docs/plan/04, D8).
     */
    val unlockTitle = Localized("Unlock")

    /** What the system's sheet says it is for. */
    val unlockReason = Localized("Unlock your private tabs.")

    /** The line under the title: how many private tabs the unlock shows, so the screen says what it keeps. */
    fun hiddenTabs(count: Int): Localized = Localized("%lld tabs hidden", count)

    /**
     * Whether leaving locks the private tabs now: only with a private page to hide, and a screen lock that can open them again
     * (`KeyguardManager.isDeviceSecure`).
     */
    fun locks(hasPrivatePages: Boolean, canAuthenticate: Boolean): Boolean = FixedChoices.privateTabsLock && hasPrivatePages && canAuthenticate
}
