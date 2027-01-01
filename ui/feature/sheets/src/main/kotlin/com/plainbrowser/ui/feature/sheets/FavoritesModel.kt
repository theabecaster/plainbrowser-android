package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.Favorite
import com.plainbrowser.ui.designsystem.compose.ReorderRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the Favorites screen reads and changes: that of the window's profile. */
interface FavoritesStore {
    /** In the person's order. */
    suspend fun favorites(): List<Favorite>
    suspend fun rename(id: Long, title: String)
    suspend fun remove(id: Long)
    /** Behind the first of [after] that is there then, or to the top. */
    suspend fun move(id: Long, after: List<Long>)
    /** Once it listens, then after each change of the list, whoever made it: another app shares a page into it while the screen is open. */
    fun changes(): Flow<Unit>
}

/** @property name the title, or the address of a page that has none */
data class FavoriteRow(val id: Long, val url: String, val name: String, val address: String) {
    override fun toString() = "FavoriteRow"
}

/**
 * @property isLoaded false until the first read has ended
 * @property hasFailed the last read did, which is not an empty list
 * @property couldNotChange a change was not saved, and the person has not been told
 */
data class FavoritesState(val rows: List<FavoriteRow> = emptyList(), val isLoaded: Boolean = false, val hasFailed: Boolean = false, val couldNotChange: Boolean = false) {
    val isEmpty get() = isLoaded && !hasFailed && rows.isEmpty()
}

/**
 * The favorites to reorder, rename and delete (FavoritesModel.swift). The list changes at once, and the store follows in the same order; after a change that
 * could not be saved the list is what the store has. On the main thread.
 *
 * @param scope outlives the screen: a change is saved also when the sheet has gone
 */
class FavoritesModel(private val store: FavoritesStore, private val scope: CoroutineScope) {
    private val shown = MutableStateFlow(FavoritesState())
    val state: StateFlow<FavoritesState> = shown.asStateFlow()

    /** Fair: who asks first has it first. So a read waits for the changes made before it. */
    private val turns = Mutex()
    /** What the store has, by the last read and the changes that it took since. Under [turns]. */
    private var stored = emptyList<FavoriteRow>()
    /** A read that began before a change must not undo it on the screen. */
    private var changes = 0

    private var follows: Job? = null

    fun load() {
        read(isAgain = false)
        if (follows?.isActive == true) return
        follows = scope.launch {
            // What the store cannot tell the next read says by itself.
            val _ = tried { store.changes().collect { read(isAgain = true) } }
        }
    }

    /** The screen has gone. What is being changed goes on. */
    fun close() { follows?.cancel() }

    /** [to]: the row's place once it has been taken out, which is where it is afterwards. */
    fun move(row: FavoriteRow, to: Int) = move(row.id, shown.value.rows.map { it.id }.minus(row.id).let { it.take(to.coerceIn(0, it.size)) }.asReversed())

    /** [after]: the rows above its new place, the nearest first, as the person saw them. */
    fun move(id: Long, after: List<Long>) {
        fun moved(rows: List<FavoriteRow>) = ReorderRules.behind(rows, id, after) { it.id }
        if (moved(shown.value.rows) != shown.value.rows) change(::moved) { store.move(id, after) }
    }

    fun delete(row: FavoriteRow) = change({ rows -> rows.filter { it.id != row.id } }) { store.remove(row.id) }

    /** An empty name changes nothing. */
    fun rename(row: FavoriteRow, typed: String) {
        val name = typed.trim()
        val now = shown.value.rows.find { it.id == row.id } ?: return
        if (name.isEmpty() || name == now.name) return
        change({ rows -> rows.map { if (it.id == row.id) it.copy(name = name) else it } }) { store.rename(row.id, name) }
    }

    fun told() = shown.update { it.copy(couldNotChange = false) }

    private fun change(how: (List<FavoriteRow>) -> List<FavoriteRow>, save: suspend () -> Unit) {
        changes++
        Signposter.event(Signposts.favoritesEdit)
        shown.update { it.copy(rows = how(it.rows)) }
        scope.launch {
            val isSaved = turns.withLock { tried { save() }?.also { stored = how(stored) } } != null
            if (isSaved) return@launch
            shown.update { it.copy(couldNotChange = true) }
            read(isAgain = true)
        }
    }

    /** @param isAgain the list is there already, after a failed change or one that another made: a newer change makes it read once more, and after its own failure the list is the last that is sure */
    private fun read(isAgain: Boolean) {
        val before = changes
        scope.launch {
            val found = turns.withLock { tried { store.favorites().mapNotNull(::row) }?.also { stored = it } }
            when {
                // The newer change waits for its turn behind this read, and ends in one of its own if it fails.
                before != changes -> if (isAgain) read(isAgain = true) else shown.update { it.copy(isLoaded = true, hasFailed = found == null) }
                found == null && isAgain -> shown.update { if (it.hasFailed) it else it.copy(rows = stored) }
                else -> shown.update { it.copy(rows = found.orEmpty(), isLoaded = true, hasFailed = found == null) }
            }
        }
    }

    private fun row(favorite: Favorite): FavoriteRow? {
        val address = HostDisplay.page(favorite.url)
        return FavoriteRow(favorite.id ?: return null, favorite.url, favorite.title?.trim()?.ifEmpty { null } ?: address, address)
    }

    private suspend fun <T : Any> tried(what: suspend () -> T): T? = try { what() } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { null }
}
