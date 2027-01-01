package com.plainbrowser.engine.web

/**
 * A pick from the history menu that goes by a script, for as long as nothing newer has come. The script counts entries from where the page is when it runs, so it must
 * first see that the page is where it was at the pick.
 */
class PagePick {
    /** @property stands is true in a page of [address] whose list has [size] entries: what the page itself knows at once, before the engine tells the app */
    class Pick internal constructor(val step: HistoryStep, private val address: String, private val size: Int) {
        private val stands get() = "location.href === ${quoted(address)} && history.length === $size"

        /** Asks the page for the name of its entry, which no other entry has. Null: it is somewhere else. */
        val question get() = "$stands ? $KEY : null"

        /** Its answer is true if it went. @param key the page's answer, as it came. @param until on the clock of this device: a script that comes later goes nowhere */
        fun move(key: String, until: Long) = "$stands && $KEY === $key && Date.now() < $until && (history.go(${step.offset}), true)"
    }

    private var open: Pick? = null

    /** The next step in the list may be its own, though a page's script began it. */
    val isOpen get() = open != null

    fun begin(step: HistoryStep, address: String, size: Int) = Pick(step, address, size).also { open = it }

    /** Any newer command, and any change of the list. */
    fun drop() { open = null }

    fun isOpen(pick: Pick) = open === pick

    private companion object {
        /** A page without an origin has none. */
        const val KEY = "String(globalThis.navigation?.currentEntry?.key)"

        fun quoted(text: String) = buildString {
            append('"')
            for (letter in text) if (letter in ' '..'~' && letter != '"' && letter != '\\') append(letter) else append("\\u").append(letter.code.toString(16).padStart(4, '0'))
            append('"')
        }
    }
}
