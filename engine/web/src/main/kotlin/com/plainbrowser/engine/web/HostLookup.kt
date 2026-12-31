package com.plainbrowser.engine.web

import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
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
 * @param has asks for one name, and holds its thread until it knows: `InetAddress.getAllByName`, where no answer and a phone that forbids to ask are both "no". The call comes
 *   with the first caller (docs/plan/03, P3-15), because until then no code of the app may ask the DNS (gradle/native-traffic.tsv)
 */
class HostLookup(private val has: (String) -> Boolean) {
    /** Nothing ends a question that is on its way. So it belongs to nobody who waits: a late one ends by itself, unheard. */
    private val questions = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Those of [hosts] that are known within [timeout]. A name that answers late counts as not there. */
    suspend fun resolving(hosts: Collection<String>, timeout: Duration): Set<String> = coroutineScope {
        hosts.toSet().map { host -> async { host.takeIf { resolves(it, timeout) } } }.awaitAll().filterNotNull().toSet()
    }

    private suspend fun resolves(host: String, timeout: Duration): Boolean {
        val answer = CompletableDeferred<Boolean>()
        questions.launch { answer.complete(has(host)) }
        return withTimeoutOrNull(timeout) { answer.await() } == true
    }
}
