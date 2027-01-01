package com.plainbrowser.app

import com.plainbrowser.core.browsercore.AddressBarInput
import com.plainbrowser.core.browsercore.LinkTracking
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.TabID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * What is entered in one window's field, on its way to the place where it was entered: an address needs the window's first frame alone, and words their engine too. The last one
 * counts, until it loads. On the main thread.
 *
 * @param engine the chosen one; the settings that name it may still be on their way
 * @param drawn returns once the window has its first frame
 * @param here where something is entered now
 * @param gone returns when the tab is closed: one that is opened again has the same name
 * @param forget what was typed in this tab before is not corrected or searched for any more
 */
internal class Entered(
    private val scope: CoroutineScope, private val engine: suspend () -> SearchEngine, private val drawn: suspend () -> Unit, private val here: () -> EnteredPlace, private val gone: suspend (TabID) -> Unit,
    private val forget: (TabID) -> Unit, private val load: (EnteredLoad) -> Unit,
) {
    private var waiting: Job? = null

    /** False: there is nothing in [text] to go to. */
    fun go(text: String): Boolean {
        when (val input = AddressBarInput.of(text) ?: return false) {
            is AddressBarInput.Url -> goes(typed = text) { LinkTracking.cleaned(input.url, LinkTracking.Use.Navigation) }
            is AddressBarInput.Search -> search(input.text)
        }
        return true
    }

    /** The results' address is the engine's own and stays as it is. */
    fun search(words: String) = goes { engine().resultsURL(words) }

    fun pick(address: String, learned: String?) = goes(learned) { address }

    /** What still waits goes nowhere: the person went to something else. */
    fun replaced() { waiting?.cancel() }

    private fun goes(learned: String? = null, typed: String? = null, address: suspend () -> String?) {
        replaced()
        val place = here()
        if (!place.isFreshSearch) place.tab?.let(forget)
        waiting = scope.launch {
            val itself = coroutineContext.job
            val watch = place.tab?.let {
                launch {
                    gone(it)
                    itself.cancel()
                }
            }
            val found = address()
            drawn()
            watch?.cancel()
            if (found != null) load(EnteredLoad(found, place, learned, typed))
        }
    }
}

/**
 * @property learned the text that it was picked for
 * @property typed an address in the person's own words, which may be corrected
 */
internal class EnteredLoad(val address: String, val place: EnteredPlace, val learned: String?, val typed: String?)
