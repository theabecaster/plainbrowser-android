package com.plainbrowser.app

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.storage.AddressBarCandidates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * The pages that this phone knows for what is typed (iOS: `LiveAddressBarData.suggestions`, the part without a network). One for each window, on the main thread.
 *
 * @param read a profile's pages, off the main thread; null when the profile was deleted
 */
class LocalPages(private val scope: CoroutineScope, private val read: suspend (ProfileID, String) -> AddressBarCandidates?) {
    private var asked: Job? = null

    /** Only the newest text is answered, once: an older read that ends later tells nothing. A database that cannot be read has no pages. */
    fun ask(typed: String, profile: ProfileID, answer: (List<AddressBarSuggestion>) -> Unit) {
        asked?.cancel()
        asked = scope.launch {
            val found = try { read(profile, typed) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { null }
            ensureActive()
            answer(if (found == null) emptyList() else AddressBarSuggestions.merge(typed, found.history, found.favorites, found.saved, searches = emptyList()))
        }
    }

    /** The field closed, or is empty. */
    fun stop() {
        asked?.cancel()
        asked = null
    }
}
