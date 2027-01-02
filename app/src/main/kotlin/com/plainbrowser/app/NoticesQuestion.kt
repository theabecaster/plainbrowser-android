package com.plainbrowser.app

import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.platform.android.AccessState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Whether notifications may show, asked once in all: in a window whose file takes its time, and as soon as that window is in front. Main thread.
 *
 * @param ask returns when Android's question has gone, and has written down that it was asked
 */
internal class NoticesQuestion(
    private val scope: CoroutineScope, private val up: WindowsUp, private val state: suspend (WindowID) -> AccessState?, private val ask: suspend (WindowID) -> Unit,
) {
    /** Each window waits for itself: one of them may never come back. */
    private val waits = HashMap<WindowID, Job>()
    private var asking: WindowID? = null

    fun wantedIn(window: WindowID) {
        if (waits[window]?.isActive == true) return
        waits[window] = scope.launch {
            do {
                up.until(window)
                if (state(window) != AccessState.NEVER_ASKED) return@launch
                // It may have left while that was read.
            } while (!up.isUp(window))
            if (asking != null) return@launch
            asking = window
            try { ask(window) } finally { asking = null }
        }
    }

    /** None of its files runs any more. A question that is out stays, and its answer counts. */
    fun doneIn(window: WindowID) { if (asking != window) waits.remove(window)?.cancel() }
}
