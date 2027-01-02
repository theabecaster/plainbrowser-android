package com.plainbrowser.app

import com.plainbrowser.core.browsercore.DarkPagesSuggestionRecord
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.SitePageAppearances
import com.plainbrowser.core.storage.SuggestionNotes
import com.plainbrowser.ui.feature.sheets.SettingsSource
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Changes the look of the pages that are seen under a picture, or, without one, at once. It makes each change exactly once. */
internal fun interface LookChange {
    fun run(change: (drawn: (Boolean) -> Unit) -> Unit)
}

/**
 * How sites are shown, by the person's choice: one for all windows and the engine. What changes here, by whomever, the pages follow ([tell]) without a reload. Main thread;
 * [choices] may be asked from any.
 *
 * @param own each site's own choice
 * @param notSaved a default could not be written, and is as it was
 */
internal class PageLooks(
    private val own: StateFlow<Map<String, PageAppearance>>, store: (site: String, pick: PageAppearance?) -> Unit, private val settings: SettingsSource,
    private val notes: SuggestionNotes, private val scope: CoroutineScope, private val notSaved: () -> Unit,
) {
    private val sites = SitePageAppearances(own::value, { default }, store, ::keepDefault)

    /** Null: nobody chose one. */
    private val default get() = settings.current.value?.settings?.pageAppearance

    /** Goes with each change, also of a private tab's. */
    val changes: Flow<Any> = combine(own, settings.current.map { it?.settings?.pageAppearance }.distinctUntilChanged(), sites.private, ::Triple)

    fun choices(isPrivate: Boolean) = sites.choices(isPrivate)
    fun of(host: String?, isPrivate: Boolean) = sites.of(host, isPrivate)
    fun forgetPrivate() = sites.forgetPrivate()

    // --- What the suggestion remembers ---

    /** Whether the person has answered is known. */
    val areLoaded get() = settings.current.value != null && notes.record.value != null
    var record: DarkPagesSuggestionRecord
        get() = notes.record.value ?: DarkPagesSuggestionRecord()
        set(value) = notes.update { value }

    /** Plain begins, or comes back to the front: a suggestion that was ignored counts from here. */
    fun beginSession() = notes.update(DarkPagesSuggestionRecord::beginSession)

    private fun answered() = notes.update { it.answer(accepted = true) }

    // --- Changes ---

    /** Has the pages take their choices, and says when those that are seen show them. */
    private var tell: (drawn: (Boolean) -> Unit) -> Unit = { it(true) }

    /** Those that wait for their picture: the pages are told by them. */
    private var waiting = 0

    /** From the engine's start on: a launch of Plain counts as a session from here. */
    fun follow(tell: (drawn: (Boolean) -> Unit) -> Unit) {
        this.tell = tell
        beginSession()
        val _ = scope.launch { changes.collect { if (waiting == 0) tell { } } }
        // A default that is chosen anywhere answers the suggestion.
        val _ = scope.launch { settings.current.map { it?.settings?.pageAppearance }.distinctUntilChanged().filter { it != null }.collect { answered() } }
    }

    private fun change(how: LookChange, make: () -> Unit) {
        waiting += 1
        make()
        how.run { drawn ->
            waiting -= 1
            tell(drawn)
        }
    }

    /** For the site of [host] alone. In a private tab it is gone with the private session. */
    fun choose(pick: PageAppearance, host: String?, isPrivate: Boolean, how: LookChange) {
        if (!isPrivate) answered()
        change(how) { sites.choose(pick, host, isPrivate) }
    }

    /** What the site of [host] shows is the default from now on. Null: it is no site. */
    fun useForAllSites(host: String?, how: LookChange): PageAppearance? {
        var pick: PageAppearance? = null
        change(how) { pick = sites.useForAllSites(host) }
        return pick
    }

    /** The suggestion was taken. */
    fun makeDefault(pick: PageAppearance, how: LookChange) = change(how) { keepDefault(pick) }

    private fun keepDefault(pick: PageAppearance) {
        // It holds before this returns, and is written behind it.
        val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { settings.update { it.copy(pageAppearance = pick) } } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { notSaved() }
        }
    }
}
