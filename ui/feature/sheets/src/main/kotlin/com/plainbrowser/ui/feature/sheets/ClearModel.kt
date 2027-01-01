package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * @property hasFailed something is left, and the person has not been told
 * @property teller the one Settings that says so: the one that started it, else the first that comes
 * @property count how many have begun in this process. A question that was opened at another count has been answered elsewhere
 */
data class ClearState(val isClearing: Boolean = false, val hasFailed: Boolean = false, val teller: Any? = null, val count: Int = 0)

/**
 * Clear History and Data as its row shows it (SettingsModel.swift). The app has one: a clear goes on when its window has gone, and the row of every window shows
 * it. On the main thread.
 *
 * @param scope the app's
 * @param clear false when something is left
 * @param cleared all of it has gone
 */
class ClearModel(private val scope: CoroutineScope, private val clear: suspend () -> Boolean, private val cleared: () -> Unit = {}) {
    private val shown = MutableStateFlow(ClearState())
    val state: StateFlow<ClearState> = shown.asStateFlow()

    /** Whether [who] may ask for a clear. Not while one runs, and not before somebody has read that the last one failed: then [who] says that instead. */
    fun mayAsk(who: Any): Boolean {
        shown.update { if (it.hasFailed) it.copy(teller = who) else it }
        return shown.value.run { !isClearing && !hasFailed }
    }

    /** [by]: the Settings that asked. Nothing unless it [mayAsk]. */
    fun start(by: Any) {
        if (!mayAsk(by)) return
        shown.value = ClearState(isClearing = true, teller = by, count = shown.value.count + 1)
        scope.launch {
            val isDone = Signposter.interval(Signposts.clearBrowsingData) {
                try { clear() } catch (_: Exception) {
                    // Only the app's own end is one. What was cancelled inside the clear is a failure as any other.
                    currentCoroutineContext().ensureActive()
                    false
                }
            }
            shown.update { if (isDone) ClearState(count = it.count) else ClearState(hasFailed = true, teller = it.teller, count = it.count) }
            if (isDone) cleared()
        }
    }

    /** [who] would say that it failed, unless another one does. */
    fun offers(who: Any) = shown.update { if (it.hasFailed && it.teller == null) it.copy(teller = who) else it }

    /** [who] has gone. What it has not said, another one says. */
    fun leaves(who: Any) = shown.update { if (it.teller === who) it.copy(teller = null) else it }

    /** [who] has said it, and it was read. */
    fun told(who: Any) = shown.update { if (it.hasFailed && it.teller === who) ClearState(count = it.count) else it }
}
