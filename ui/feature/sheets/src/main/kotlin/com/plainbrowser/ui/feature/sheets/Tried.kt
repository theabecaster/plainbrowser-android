package com.plainbrowser.ui.feature.sheets

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Null when [what] failed, also by something that was cancelled inside it. Whoever was cancelled meanwhile goes no further: a store may answer a cancelled read
 * with a failure of its own, and that would stand over the next read's rows.
 */
internal suspend fun <T : Any> tried(what: suspend () -> T): T? = try { what() } catch (_: Exception) {
    currentCoroutineContext().ensureActive()
    null
}
