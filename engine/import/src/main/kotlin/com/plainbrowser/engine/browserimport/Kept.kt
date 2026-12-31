package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.importMaxKeptBytes

/** Counts what all files together leave in memory, and refuses before a made file can fill it. */
internal class Kept(private val limit: Long = FixedChoices.importMaxKeptBytes) {
    private var bytes = 0L

    fun add(vararg texts: String?) {
        bytes += cost(texts)
        if (bytes > limit) throw ImportException(ImportFailure.TooLarge)
    }

    /** One more visit to a page whose texts are here already. */
    fun addVisit() {
        bytes += VISIT
        if (bytes > limit) throw ImportException(ImportFailure.TooLarge)
    }

    fun forget(vararg texts: String?) {
        bytes -= cost(texts)
    }

    /** For [back]. */
    fun now(): Long = bytes

    /** Forgets all that was added since [then]. Whoever asks adds again what stays. */
    fun back(then: Long) { bytes = then }

    /** Text by its letters, one byte each unless there is one beyond Latin-1. For the objects around a row, and its place in the lists and maps: [ROW]. */
    private fun cost(texts: Array<out String?>): Long =
        ROW + texts.sumOf { text -> if (text == null) 0L else TEXT + text.length.toLong() * if (text.any { it > '\u00FF' }) 2 else 1 }

    private companion object {
        const val ROW = 128
        const val VISIT = 72
        const val TEXT = 48
    }
}
