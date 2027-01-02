package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.Appearance
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.BrowserSettings
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.StoredSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where Settings reads and writes: the app's one store, which every window follows. */
interface SettingsSource {
    /** What holds in the whole app, from the tap on. Null until they are read. */
    val current: StateFlow<StoredSettings?>
    /** Reads them if nobody has yet. */
    suspend fun load()
    /** [current] has the change before this first waits. Throws when it cannot be saved: then it goes back. Changes are saved in the order they were asked for. */
    suspend fun update(change: (BrowserSettings) -> BrowserSettings)
}

enum class SettingsFailure { NotRead, NotSaved }

/**
 * @property customEngine the engine of one's own, on offer also while another one is chosen
 * @property isLoaded false until they are read: nothing can be chosen before, so no default is ever saved over what is stored
 * @property failure what the person has not been told yet
 * @property typedProblem what is wrong with the address of an engine that was typed last
 * @property typed what stands in the field of an engine's address: it waits there while the sheet is open. Null: nobody typed, and the field has the address of [customEngine]
 */
data class SettingsState(
    val settings: BrowserSettings = BrowserSettings(), val customEngine: SearchEngine? = null, val isLoaded: Boolean = false,
    val failure: SettingsFailure? = null, val typedProblem: SearchEngine.TemplateProblem? = null, val typed: String? = null,
) {
    val address get() = typed ?: customEngine?.template.orEmpty()
    val engines get() = SearchEngine.catalog + listOfNotNull(customEngine)
}

/**
 * The settings and their choices (SettingsModel.swift). A choice counts at once, in every window; of one that could not be saved only the window hears where it was made.
 * On the main thread.
 *
 * @param scope outlives the screen: a choice is saved also when the sheet has gone
 * @param picked a choice moved the mark
 * @param refused an address that is none
 */
class SettingsModel(private val source: SettingsSource, private val scope: CoroutineScope, private val picked: () -> Unit = {}, private val refused: () -> Unit = {}) {
    private val shown = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = shown.asStateFlow()

    private val chosen get() = source.current.value?.settings
    private var follows: Job? = null

    fun load() {
        if (follows?.isActive == true) return
        follows = scope.launch {
            launch { source.current.collect { show() } }
            source.load()
            if (chosen == null) shown.update { it.copy(failure = SettingsFailure.NotRead) }
        }
    }

    /** The screen has gone. What is being saved goes on. */
    fun close() { follows?.cancel() }

    fun choose(engine: SearchEngine) {
        if (engine == (chosen ?: return).searchEngine) return
        change { it.copy(searchEngine = engine) }
        picked()
    }

    fun choose(appearance: Appearance) {
        if (appearance == (chosen ?: return).appearance) return
        change { it.copy(appearance = appearance) }
        Signposter.event(Signposts.appearanceChange)
    }

    /** For every site that has no choice of its own. Also where nobody chose one yet: then it is an answer. */
    fun choose(pages: PageAppearance) {
        if (pages == (chosen ?: return).pageAppearance) return
        change { it.copy(pageAppearance = pages) }
    }

    /** @return the address as it was taken; null: it is none, and [SettingsState.typedProblem] says why */
    fun useTyped(address: String): String? {
        if (chosen == null) return null
        val engine = try { SearchEngine.typed(address) } catch (wrong: SearchEngine.TemplateException) {
            shown.update { it.copy(typedProblem = wrong.problem) }
            refused()
            return null
        }
        shown.update { it.copy(typedProblem = null, typed = engine.template) }
        change { it.copy(searchEngine = engine) }
        picked()
        return engine.template
    }

    /** Another letter: what was said of the last address no longer holds. */
    fun typed(address: String) { if (address != shown.value.address) shown.update { it.copy(typed = address, typedProblem = null) } }

    fun told() = shown.update { it.copy(failure = null) }

    /** Only [edit] is saved, over what is stored by then: another window may have changed another setting meanwhile. */
    private fun change(edit: (BrowserSettings) -> BrowserSettings) {
        Signposter.event(Signposts.settingsChange)
        val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { source.update(edit) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { shown.update { it.copy(failure = SettingsFailure.NotSaved) } }
        }
    }

    private fun show() {
        val now = source.current.value ?: return
        shown.update { it.copy(settings = now.settings, customEngine = now.customEngine, isLoaded = true) }
    }
}
