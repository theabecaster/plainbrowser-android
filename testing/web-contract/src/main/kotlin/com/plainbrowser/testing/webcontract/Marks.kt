package com.plainbrowser.testing.webcontract

import android.view.KeyCharacterMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Loads `typed.html` and types into it as a keyboard with keys does. The [number] stands in the address, the title and both fields, so that `scripts/held-by.py`
 * finds in a memory dump what is left of this page. Says whether the page had the whole word; what the engine heard of it is another matter.
 */
suspend fun ContractTab.leaveMarks(origin: String, number: Int): Boolean {
    suspend fun isTitled(limit: Duration, what: (String) -> Boolean) = withTimeoutOrNull(limit) { while (!what(title)) delay(20.milliseconds) } != null
    load("$origin/typed.html?addressofpage$number")
    holds(isTitled(10.seconds) { it.startsWith("titleofpage") }) { "no page, its title is $title" }
    view.requestFocus()
    if (isTitled(3.seconds) { it.endsWith("ready") }) {
        for (key in KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents("typedofpage$number".toCharArray())) view.dispatchKeyEvent(key)
    }
    return isTitled(3.seconds) { it.endsWith("typed") }
}
