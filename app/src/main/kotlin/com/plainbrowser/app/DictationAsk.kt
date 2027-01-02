package com.plainbrowser.app

import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.ui.shell.DictationDoor
import com.plainbrowser.ui.shell.DictationDoor.Verdict
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * May one window listen? An Allow here is Plain's own and gives no site anything. Android's question takes the window's one place for such questions, the one that a page's
 * takes too: two never stand over each other.
 *
 * @param read what the phone allows now
 * @param ask Android's question, to its end
 * @param answered what the phone allows after it. Its argument: the question was seen
 */
internal class DictationAsk(
    private val scope: CoroutineScope, private val read: suspend () -> AccessState, private val ask: suspend () -> BrowserActivity.Asked, private val answered: suspend (Boolean) -> AccessState,
) : DictationDoor {
    override fun mayListen(question: DictationDoor.Question, answer: (Verdict) -> Unit) {
        scope.launch {
            val verdict = verdict(question) ?: return@launch
            // The window may have gone meanwhile.
            ensureActive()
            answer(verdict)
        }
    }

    /** Null: nobody waits for it any more. */
    private suspend fun verdict(question: DictationDoor.Question): Verdict? {
        known(read())?.let { return it }
        if (!question.mayCome()) return null
        // To its end, also when the window has gone meanwhile: the answer counts for the sites too.
        return withContext(NonCancellable) {
            val how = ask()
            question.isOver()
            if (how == BrowserActivity.Asked.Nobody) return@withContext Verdict.Unavailable
            val wasShown = how == BrowserActivity.Asked.Shown
            known(answered(wasShown)) ?: if (wasShown) Verdict.Refused else Verdict.Off
        }
    }

    /** Null: Android has to be asked. Also where it said no for good: it then answers at once, and the person may have put "ask every time" back. */
    private fun known(state: AccessState) = when (state) {
        AccessState.ALLOWED -> Verdict.Allowed
        AccessState.BLOCKED_BY_POLICY -> Verdict.Restricted
        AccessState.NEVER_ASKED, AccessState.DENIED, AccessState.DENIED_FOR_GOOD, AccessState.SWITCHED_OFF -> null
    }
}
