package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.ToastPlace.Toast
import org.junit.jupiter.api.Test

/** One toast in one place, and those that stay (DesignSystem/Toast.swift; docs/state-rules.md, "Toasts"). */
class ToastPlaceTests {
    private val place = ToastPlace<String>()
    private val work = Toast("saving", id = "save", stays = true)
    private val offer = Toast("closed", id = "reopen")

    @Test fun oneThatStaysComesBackAfterAnother() {
        place.show(work)
        expect(!place.isBusy && !place.isFree)
        place.show(offer)
        expect(place.shown == offer && place.isBusy)
        expect(place.resume() == null, "never over another")
        place.left()
        expect(!place.isFree, "one waits to come back")
        expect(place.resume() == work && place.shown == work)
        place.left()
        expect(place.isFree && place.resume() == null)
    }

    @Test fun oneThatGoesByItselfIsGone() {
        place.show(offer)
        place.hide()
        expect(place.isFree)
        place.show(offer)
        place.show(Toast("copied"))
        place.left()
        expect(place.isFree)
    }

    /** A screen comes over them: they come back in the order they came. */
    @Test fun aScreenPutsThemAside() {
        val account = Toast("account", stays = true)
        place.show(work)
        place.show(account)
        place.hide()
        expect(place.shown == null && !place.isFree)
        expect(place.resume() == work)
        place.left()
        expect(place.resume() == account)
    }

    /** News about the same thing takes the place of the old, also of one put aside. */
    @Test fun aNewerOneAboutTheSameThingReplacesIt() {
        place.show(work)
        place.show(Toast("saved", id = "save"))
        place.left()
        expect(place.isFree)
    }

    @Test fun whatIsOverGoesWhereverItWaits() {
        place.show(work)
        expect(place.remove("save") && place.isFree)
        place.show(work)
        place.show(offer)
        expect(!place.remove("save") && place.shown == offer)
        place.left()
        expect(place.isFree)
    }

    // MARK: What comes next (`showPendingToast`)

    private val waiting = ArrayDeque<Toast<String>?>()

    /** Shows the next that waited; null in the line: its page has gone, and it shows nothing. */
    private fun next(): Boolean {
        if (waiting.isEmpty()) return false
        waiting.removeFirst()?.let(place::show)
        return true
    }

    private fun goOn(isCovered: Boolean = false, isSearchOpen: Boolean = false) =
        ToastPlace.goOn(place, isCovered = isCovered, isSearchOpen = isSearchOpen, next = ::next)

    @Test fun whatWaitedComesOneByOne() {
        place.show(work)
        place.hide()
        waiting += listOf(null, offer, Toast("copied"))
        expect(goOn(isCovered = true) == null && waiting.size == 3 && place.shown == null, "nothing over a sheet")
        expect(goOn() == null && place.shown == offer, "the first with something to show")
        expect(goOn() == null && place.shown == offer && waiting.size == 1, "it finishes first")
        place.left()
        goOn()
        expect(place.shown?.element == "copied")
        place.left()
        expect(goOn(isSearchOpen = true) == null && place.shown == null, "one that stays never comes back over the search")
        expect(goOn() == work)
    }
}
