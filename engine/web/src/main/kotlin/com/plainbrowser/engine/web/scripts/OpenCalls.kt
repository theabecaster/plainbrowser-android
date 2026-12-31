package com.plainbrowser.engine.web.scripts

import com.plainbrowser.engine.web.scripts.ScriptAnswer.Why
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** The calls into a web view that wait for their answer. An answer counts once, and only from the document and world that were asked. */
class OpenCalls {
    private class Call(val document: FrameDocument, val world: ScriptWorld) {
        val answer = CompletableDeferred<ScriptAnswer>()
    }

    private val open = HashMap<Long, Call>()
    private var last = 0L

    /** [over] hears in any case that nobody waits any more: what was not sent by then is not to be sent. */
    suspend fun ask(document: FrameDocument, world: ScriptWorld, within: Duration?, over: (Long) -> Unit = {}, send: (Long) -> Unit): ScriptAnswer {
        val id = ++last
        val call = Call(document, world)
        open[id] = call
        try {
            send(id)
            return if (within == null) call.answer.await() else withTimeoutOrNull(within) { call.answer.await() } ?: ScriptAnswer.Failed(Why.LATE)
        } finally {
            open -= id
            over(id)
        }
    }

    /** Whether it was waited for. */
    fun answer(id: Long, document: FrameDocument, world: ScriptWorld, answer: ScriptAnswer): Boolean {
        val call = open[id]?.takeIf { it.document === document && it.world == world } ?: return false
        return call.answer.complete(answer)
    }

    /** The document is gone, and with it every answer. */
    fun end(document: FrameDocument) = open.values.filter { it.document === document }.forEach { it.answer.complete(ScriptAnswer.Failed(Why.GONE)) }
}
