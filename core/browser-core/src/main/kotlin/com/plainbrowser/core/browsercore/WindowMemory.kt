package com.plainbrowser.core.browsercore

/** What stands in a text field, and which part of it is chosen. */
data class FieldText(val text: String, val from: Int = text.length, val to: Int = from) {
    override fun toString() = "FieldText"
}

/** An open sheet: which one, and the stop it rests at, where it has more than one. */
data class OpenSheet(val id: String, val stop: String = "") {
    override fun toString() = "OpenSheet"
}

/** What one window shows and no store holds, in one of its two modes. */
class WindowValues internal constructor(address: FieldText? = null, sheet: OpenSheet? = null) {
    private class Composed(val of: ProfileID?, val values: Map<String, List<Any?>>)
    private val composed = HashMap<String, Composed>()
    private var isGone = false
    var address = address
        set(value) { if (!isGone) field = value }
    var sheet = sheet
        set(value) { if (!isGone) field = value }
    /** The open search is a launch's: an address entered there leaves the page under it as it is. */
    var isFreshSearch = false

    /**
     * What Compose remembered in [host], under Compose's own keys.
     *
     * @param of the profile whose things [host] lists. The window may have another one by now, and what was typed over a row of the first is nothing for the second
     */
    fun composed(host: String, of: ProfileID? = null): Map<String, List<Any?>>? = composed[host]?.takeIf { it.of == of }?.values
    fun keep(host: String, values: Map<String, List<Any?>>, of: ProfileID? = null) { if (!isGone) composed[host] = Composed(of, values) }
    fun forget(host: String) { composed -= host }

    /** An old screen may still hold these, and writes once more as it goes. */
    internal fun end() {
        address = null
        sheet = null
        composed.clear()
        isGone = true
    }
}

/**
 * What windows show and no store holds, for as long as the process lives (docs/plan/01, 2.3), so that an Activity made anew loses nothing. Main thread.
 *
 * It goes when its window closes, and what belongs to private browsing with the window's last private tab. Whoever still holds private
 * [WindowValues] that went finds nothing in them and writes into nothing.
 */
class WindowMemory {
    private val regular = HashMap<WindowID, WindowValues>()
    private val secret = HashMap<WindowID, WindowValues>()
    private val folds = HashMap<WindowID, List<LayoutFold>>()
    private var stop: (() -> Unit)? = null

    fun values(window: WindowID, isPrivate: Boolean): WindowValues = (if (isPrivate) secret else regular).getOrPut(window, ::WindowValues)

    /** The window's folds as last told, for both modes: an Activity made anew hears of them only after its first frame. */
    fun folds(window: WindowID): List<LayoutFold> = folds[window].orEmpty()
    fun keep(window: WindowID, folds: List<LayoutFold>) { this.folds[window] = folds }

    /** After the process died. What this process knows of the window itself is newer. */
    fun restore(saved: SavedWindow) {
        if (!saved.isPrivate && saved.id !in regular) regular[saved.id] = WindowValues(saved.address, saved.sheet)
    }

    /** From now on windows and private tabs that go from [store] take their values along; the store before it counts no more. */
    fun follow(store: TabStore) {
        stop?.invoke()
        stop = store.observe { _, change ->
            for (window in change.windows) {
                if (window.after == null) {
                    regular -= window.id
                    folds -= window.id
                }
                if (window.after == null || window.privateTabsChanged && window.after.privateTabIDs.isEmpty()) secret.remove(window.id)?.end()
            }
        }
    }
}

/** Whether a window shows a private tab; null while it shows none of either kind. */
val TabWindow.showsPrivate: Boolean? get() = selectedTabID?.let { it in privateTabIDs }

/** All that a window hands to Android, which keeps it outside Plain's reach: of private browsing only the word itself. */
data class SavedWindow(val id: WindowID, val isPrivate: Boolean, val address: FieldText? = null, val sheet: OpenSheet? = null) {
    override fun toString() = "SavedWindow"

    companion object {
        /** @param isPrivate null: not known, and then it is written as for private */
        fun of(id: WindowID, isPrivate: Boolean?, memory: WindowMemory): SavedWindow {
            if (isPrivate != false) return SavedWindow(id, isPrivate = true)
            val values = memory.values(id, isPrivate = false)
            return SavedWindow(id, isPrivate = false, values.address?.takeIf { it.text.length in 1..FixedChoices.savedTextLimit }, values.sheet)
        }
    }
}
