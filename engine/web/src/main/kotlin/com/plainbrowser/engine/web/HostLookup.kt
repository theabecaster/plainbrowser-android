package com.plainbrowser.engine.web

import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Asks the phone's DNS whether names have an address, before Plain offers them as the site that a typed address meant (`HostCorrection`; docs/plan/02, WE-031).
 *
 * @param asks has a thread for each name
 * @param has asks for one name, and holds its thread until it knows: `InetAddress.getAllByName`, where no answer and a phone that forbids to ask are both "no". The app
 *   brings it, and it has its line in docs/data-safety/native-calls.txt
 */
class HostLookup(asks: CoroutineDispatcher = Dispatchers.IO, private val has: (String) -> Boolean) {
    /** Nothing ends a question that is on its way. So it belongs to nobody who waits: a late one ends by itself, unheard. */
    private val questions = CoroutineScope(SupervisorJob() + asks)

    private class Question(val answer: CompletableDeferred<Boolean> = CompletableDeferred(), var waiting: Int = 0)

    /** Those on their way, and those whose turn has not come. */
    private val open = HashMap<String, Question>()

    /** Those of [hosts] that are known within [timeout]. A name that answers late counts as not there. */
    suspend fun resolving(hosts: Collection<String>, timeout: Duration): Set<String> = coroutineScope {
        hosts.toSet().map { host -> async { host.takeIf { resolves(it, timeout) } } }.awaitAll().filterNotNull().toSet()
    }

    private suspend fun resolves(host: String, timeout: Duration): Boolean {
        val question = synchronized(open) { open.getOrPut(host) { Question().also { ask(host, it) } }.also { it.waiting++ } }
        try { return withTimeoutOrNull(timeout) { question.answer.await() } == true } finally { synchronized(open) { question.waiting-- } }
    }

    /** Whoever wants the name while it is being asked for hears the same answer. Where nobody waits any more as its turn comes, it is not asked for. */
    private fun ask(host: String, question: Question) {
        questions.launch {
            if (synchronized(open) { question.waiting == 0 && open.remove(host) != null }) return@launch
            // Gone from the list before anybody hears: who asks after an answer asks anew.
            val isThere = try { has(host) } finally { synchronized(open) { open -= host } }
            question.answer.complete(isThere)
        }
    }
}
