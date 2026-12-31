package com.plainbrowser.engine.web.scripts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The answers the app is working on for a view's scripts. They end with the document that asked. Main thread only. */
class OpenReplies(private val scope: CoroutineScope) {
    private val jobs = HashMap<FrameDocument, Job>()

    /** [reply] begins at once: what it does before its first wait is done in any case. [done] hears once, null for no answer. */
    fun start(document: FrameDocument, reply: suspend () -> String, done: (String?) -> Unit) {
        val job = jobs.getOrPut(document) { SupervisorJob(scope.coroutineContext[Job]) }
        scope.launch(job, CoroutineStart.UNDISPATCHED) {
            val answer = try {
                reply()
            } catch (error: CancellationException) {
                done(null)
                throw error
            } catch (_: Exception) {
                null
            }
            done(answer)
        }
    }

    /** For a document that went before its message came: the beginning, and nobody hears the answer. */
    fun begin(document: FrameDocument, reply: suspend () -> String) {
        start(document, reply) {}
        end(document)
    }

    fun end(document: FrameDocument) { jobs.remove(document)?.cancel() }
}
