package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HostCorrection
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.correctionLookupTimeout
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.engine.web.HostLookup
import com.plainbrowser.engine.web.PageFailure
import com.plainbrowser.engine.web.PageState
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** @property isPrivate nothing of the history is looked at for it */
internal class TypedLoad(val tab: TabID, val text: String, val address: String, val isPrivate: Boolean, val state: StateFlow<PageState>)

/**
 * An address that the person typed, and whose site cannot be found: Plain goes to the one that was meant, offers those that may be meant, or searches for the words
 * ([HostCorrection]). Never for a link, a redirect or a page's own request. Main thread.
 *
 * @param online whether there is internet, from now on
 * @param known the hosts that the person knows
 * @param resultsOf the results of the chosen engine, in a private tab too. It may take a moment: a typed address does not wait for the settings
 * @param goes loads an address in place of the one that failed. `note` is what the person is told
 * @param seen returns when the tab's window is on the screen
 * @param again asks for the typed address once more. False: the person does not see its tab
 * @param mayAsk returns when a site may be asked for that tab: not while the private tabs are locked. False: the person left them
 * @param changed what [of] says of a tab is another now
 */
internal class AddressCorrections(
    private val scope: CoroutineScope, private val work: CoroutineContext, private val lookup: HostLookup, private val isOnline: () -> Boolean, private val online: () -> Flow<Boolean>,
    private val known: suspend () -> Set<String>, private val resultsOf: suspend (String) -> String?, private val goes: (TypedLoad, address: String, note: Note) -> Unit, private val seen: suspend (TabID) -> Unit, private val again: (TypedLoad) -> Boolean,
    private val mayAsk: suspend (TypedLoad) -> Boolean,
    private val changed: (TabID) -> Unit,
) {
    sealed interface Note {
        class WentTo(val host: String) : Note
        class Searched(val host: String) : Note
    }

    sealed interface Shown {
        /** Not known yet. The error does not come up for this moment. */
        data object Looking : Shown

        /** @property hosts the best one first */
        class Offer(val load: TypedLoad, val tried: String, val hosts: List<String>) : Shown {
            fun address(host: String) = HostCorrection.withHost(load.address, host)
        }
    }

    private inner class Correction(val load: TypedLoad) {
        lateinit var job: Job
        private val before = load.state.value
        var shown: Shown? = Shown.Looking

        suspend fun run() {
            val failure = load.state.first { !it.isLoading && (it.failure?.number != before.failure?.number || it.arrival != before.arrival) }.failure?.takeIf { HostCorrection.isSame(it.address, load.address) } ?: return
            val tried = if (isMeant(failure) && isOnline()) HostCorrection.normalizedHost(load.address) else null
            val outcome = tried?.let { whileFailed(failure) { if (mayAsk(load)) look(it) else null } ?: return }
            // Also when the internet went meanwhile: nothing was found for that reason.
            if (failure.reason == LoadFailure.Offline || failure.reason == LoadFailure.NotFound && !isOnline()) return waits(failure)
            if (tried != null && outcome != null) act(outcome, tried, failure)
        }

        private suspend fun act(outcome: HostCorrection.Outcome, tried: String, failure: PageFailure) {
            when (outcome) {
                is HostCorrection.Outcome.Go -> HostCorrection.withHost(load.address, outcome.host)?.let { go(it, Note.WentTo(outcome.host), failure) }
                HostCorrection.Outcome.Search -> whileFailed(failure) { resultsOf(load.text) }?.let { go(it, Note.Searched(tried), failure) }
                is HostCorrection.Outcome.Suggest -> {
                    shown = Shown.Offer(load, tried, outcome.hosts)
                    changed(load.tab)
                    val _ = load.state.first { it.failure != failure || it.isLoading }
                }
                HostCorrection.Outcome.ShowError -> Unit
            }
        }

        /** The lock may have closed during the look. */
        private suspend fun go(address: String, note: Note, failure: PageFailure) { if (whileFailed(failure) { mayAsk(load) } == true) goes(load, address, note) }

        /**
         * The address stays typed, and is asked for once more each time the internet comes back, as long as its error is there. Out of sight that waits until the window is on the
         * screen again; with another tab in front it is over.
         */
        private suspend fun waits(failure: PageFailure) {
            shown = null
            changed(load.tab)
            do {
                whileFailed(failure) {
                    val _ = online().dropWhile { it }.first { it }
                    seen(load.tab)
                } ?: return
            } while (!isOnline() || !again(load))
        }

        fun isMeant(failure: PageFailure) = failure.reason == LoadFailure.NotFound && HostCorrection.isSame(failure.address, load.address) && HostCorrection.isPublicName(load.address)

        private suspend fun look(tried: String): HostCorrection.Outcome {
            val interval = Signposter.begin(Signposts.addressCorrection)
            var end = End.Cancelled
            try {
                val visited = if (load.isPrivate) emptySet() else known()
                if (!isOnline()) return HostCorrection.Outcome.ShowError
                return withContext(work) {
                    val candidates = HostCorrection.candidates(tried, visited)
                    HostCorrection.outcome(candidates, lookup.resolving(candidates.map { it.host }, FixedChoices.correctionLookupTimeout))
                }.also { end = End.of(it) }
            } finally { Signposter.end(Signposts.addressCorrection, interval, end) }
        }

        /** Null: another load has begun in the tab, or there is no answer. */
        private suspend fun <A : Any> whileFailed(failure: PageFailure, look: suspend () -> A?): A? = coroutineScope {
            var answer: A? = null
            val looks = launch { answer = look() }
            val watch = launch {
                val _ = load.state.first { it.failure != failure || it.isLoading }
                looks.cancel()
            }
            looks.join()
            watch.cancel()
            answer
        }

        fun end() { if (open[load.tab] === this) open -= load.tab }
    }

    private enum class End {
        Go, Suggest, Search, ShowError, Cancelled;

        companion object {
            fun of(outcome: HostCorrection.Outcome) = when (outcome) {
                is HostCorrection.Outcome.Go -> Go
                is HostCorrection.Outcome.Suggest -> Suggest
                HostCorrection.Outcome.Search -> Search
                HostCorrection.Outcome.ShowError -> ShowError
            }
        }
    }

    private val open = HashMap<TabID, Correction>()

    /** The load has begun. */
    fun typed(load: TypedLoad) {
        forget(load.tab)
        val correction = Correction(load)
        open[load.tab] = correction
        correction.job = scope.launch {
            try { correction.run() } finally { correction.end() }
            changed(load.tab)
        }
    }

    /** What stands in the place of the error, if this is one of a typed address. */
    fun of(tab: TabID, failure: PageFailure): Shown? = open[tab]?.takeIf { it.isMeant(failure) }?.shown

    /** What the person typed for the load that failed so, while nobody knows yet whether there is such a site. */
    fun typedFor(tab: TabID, failure: PageFailure): TypedLoad? = open[tab]?.load?.takeIf { HostCorrection.isSame(it.address, failure.address) }

    /** The tab has gone, or loads what was not typed. */
    fun forget(tab: TabID) { open.remove(tab)?.job?.cancel() }
}
