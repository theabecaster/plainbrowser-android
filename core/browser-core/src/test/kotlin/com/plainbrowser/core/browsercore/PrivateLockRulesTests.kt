package com.plainbrowser.core.browsercore

import kotlin.time.Instant
import org.junit.jupiter.api.Test

/** docs/state-rules.md, "Private lock". */
class PrivateLockRulesTests {
    /** The iPhone names Face ID, Touch ID or Optic ID on the button. Android's own sheet says what asks, so the button is "Unlock" (D8). */
    @Test fun buttonNamesWhatAsks() {
        expect(english(PrivateLockRules.unlockTitle) == "Unlock")
        expect(english(PrivateLockRules.lockedTitle) == "Private Browsing is Locked")
        expect(english(PrivateLockRules.unlockReason) == "Unlock your private tabs.")
    }

    @Test fun locksOnlyWithAPrivatePageAndAPasscode() {
        expect(PrivateLockRules.locks(hasPrivatePages = true, canAuthenticate = true))
        // An empty private tab has nothing to hide (Safari leaves it unlocked).
        expect(!PrivateLockRules.locks(hasPrivatePages = false, canAuthenticate = true))
        // No passcode: nothing could open it again.
        expect(!PrivateLockRules.locks(hasPrivatePages = true, canAuthenticate = false))
    }

    @Test fun countSaysWhatIsHidden() {
        expect(english(PrivateLockRules.hiddenTabs(1)) == "1 tab hidden")
        expect(english(PrivateLockRules.hiddenTabs(3)) == "3 tabs hidden")
    }

    /**
     * Private tabs from the last launch come back off screen, at the end of their window's private list (the first window when theirs is
     * gone), never into the regular list, and a tab already open stays as it is.
     */
    @Test fun restoredPrivateTabsJoinTheirWindowOffScreen() {
        val store = TabStore(now = { Instant.fromEpochSeconds(0) })
        val window = store.windows[0].id
        val regular = store.open("https://a.example/")
        val early = store.open("https://b.example/", isPrivate = true)
        store.select(regular)
        val kept = (0 until 2).map {
            TabEntry(
                url = "https://kept$it.example/", title = "Kept $it", isPrivate = true,
                createdAt = Instant.fromEpochSeconds(1), lastActiveAt = Instant.fromEpochSeconds(2),
            )
        }
        store.restorePrivateTabs(kept, newID())
        store.restorePrivateTabs(listOf(kept[0]), window)
        expect(store.windows[0].privateTabIDs == listOf(early) + kept.map { it.id })
        expect(store.windows[0].tabIDs == listOf(regular))
        expect(store.selectedTabID(window) == regular, "a launch is never private")
        expect(store.tabs[kept[1].id]?.lastActiveAt == Instant.fromEpochSeconds(2))
    }
}
