package com.plainbrowser.core.browsercore

/**
 * What a window's one toast shows (DesignSystem/Toast.swift, `showPendingToast` in ShellUI/BrowserViewController+Gallery.swift): one toast in one
 * place, and those that stay (a closed account, work going on) come back once another has gone.
 */
class ToastPlace<Element> {
    /**
     * @property id what it is about: a later one about the same thing takes its place
     * @property stays it goes only when it is over or touched; every other goes after its time
     */
    data class Toast<Element>(val element: Element, val id: String? = null, val stays: Boolean = false) {
        override fun toString() = "Toast"
    }

    /** On screen, not on its way out. */
    var shown: Toast<Element>? = null
        private set

    /** Those that stay, put aside by another or by [hide]. */
    private val aside = mutableListOf<Toast<Element>>()

    /** It shows one that goes by itself: another that waited lets it finish. */
    val isBusy: Boolean get() = shown?.stays == false

    /** Nothing shows, and nothing waits to come back. */
    val isFree: Boolean get() = shown == null && aside.isEmpty()

    /** Shows [toast], in place of one already up. */
    fun show(toast: Toast<Element>) {
        putAside()
        if (toast.id != null) aside.removeAll { it.id == toast.id }
        shown = toast
    }

    /** A screen comes over it. One that stays is put aside for [resume]. */
    fun hide() {
        putAside()
        shown = null
    }

    private fun putAside() {
        shown?.takeIf { it.stays }?.let { aside += it }
    }

    /** Its time is over, or it was touched, swiped or answered. What waited may come. */
    fun left() {
        shown = null
    }

    /** What [id] tells is over, wherever it waits. True when it was on screen. */
    fun remove(id: String): Boolean {
        aside.removeAll { it.id == id }
        if (shown?.id != id) return false
        shown = null
        return true
    }

    /** The first one put aside is back, where nothing else is up. It was heard and felt the first time. */
    fun resume(): Toast<Element>? {
        if (shown != null) return null
        shown = aside.removeFirstOrNull()
        return shown
    }

    companion object {
        /**
         * What covered the page has closed, or the toast before is gone: the next that waited, one after another while they show nothing (one whose
         * page has gone), and then one that was put aside, never over the search ([isSearchOpen]).
         *
         * @param next shows the next of [WaitingToasts], false when none waits
         */
        fun <Element> goOn(place: ToastPlace<Element>, isCovered: Boolean, isSearchOpen: Boolean, next: () -> Boolean): Toast<Element>? {
            if (isCovered) return null
            while (!place.isBusy && next()) continue
            return if (isSearchOpen) null else place.resume()
        }
    }
}
