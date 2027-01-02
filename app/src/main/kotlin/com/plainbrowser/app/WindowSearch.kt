package com.plainbrowser.app

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.OpenTabSearch
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.AddressBarCandidates
import com.plainbrowser.core.storage.EmptyFieldContent
import com.plainbrowser.ui.shell.FoundRows
import com.plainbrowser.ui.shell.SearchRow
import com.plainbrowser.ui.shell.SearchSource
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What a row does to the window. */
internal interface SearchPlaces {
    /** Goes to [address]. @param learned the text that it was picked for; null teaches the field nothing */
    fun load(address: String, learned: String?)
    /** Goes to the results of the chosen engine. */
    fun search(words: String)
    /** Nothing is in the tab, and nothing is on its way to it. */
    fun isEmpty(tab: TabID): Boolean
    /** Brings that window to the front. False: it has no Activity. */
    fun comeForward(window: WindowID): Boolean
    fun nothingThere()
    /** The other window is not there. */
    fun windowIsGone()
    /** The address that [tab] shows. */
    fun address(tab: TabID): String?
    /** Brings back a close, if it is still there. */
    fun reopen(batch: UUID)
    /** Other rows stand under the untouched field now. */
    fun untypedChanged()
    /** Opens the favorites over the field. */
    fun editFavorites()
    /** The stored tabs are there, and with them the window's profile. */
    val areTabsRead: Boolean
}

/**
 * What one window's field finds on this phone, and where its rows lead (iOS: `queryChanged` and `BrowserViewController+TabFind`). On the main thread.
 *
 * What stands under the field before anything is typed is taken as it opens, and stays: nothing in it moves under a finger.
 *
 * @param readAhead makes a profile's pages quick to find; nobody waits for it
 */
internal class WindowSearch(
    private val window: WindowID, private val isPrivate: () -> Boolean, private val store: () -> TabStore, private val scope: CoroutineScope,
    read: suspend (ProfileID, String) -> AddressBarCandidates?, private val readAhead: suspend (ProfileID) -> Unit, private val places: SearchPlaces,
    private val folding: CoroutineDispatcher = Dispatchers.Default, private val reminder: ReminderRow? = null, private val kept: EmptyFieldPages? = null,
    private val answer: (FoundRows) -> Unit,
) : SearchSource {
    private val local = LocalPages(scope, read)
    private var tabs: OpenTabRows? = null
    private var leave: (() -> Unit)? = null
    private var ahead: Job? = null

    private var typed: String? = null
    private var matches = emptyList<OpenTabSearch.Match>()
    /** Null: the answer for [typed] is on its way. */
    private var pages: List<AddressBarSuggestion>? = null

    /** Whom the window belongs to now. */
    private data class Owner(val profile: ProfileID, val isPrivate: Boolean)
    private val owner get() = Owner(store().profileID(window), isPrivate())
    private var followed: Owner? = null

    /**
     * Of the open field.
     *
     * @property before what stood there when visits were deleted; empty where it was taken before all was read. Null: nothing more is to come
     */
    private class Offered(val owner: Owner, val favorites: List<AddressBarSuggestion.Page>, val rows: List<SearchRow>, val before: List<SearchRow>? = null)
    private var offered: Offered? = null
    private var pagesOfOwner: EmptyFieldPages.OfProfile? = null
    private var leavePages: (() -> Unit)? = null

    /** Nothing of another profile or mode, whoever asks and whenever. */
    private val fitting get() = offered?.takeIf { it.owner == owner }

    override val favorites get() = fitting?.favorites.orEmpty()

    /** Until the pages are read the reminder waits too: they stand over it. */
    override val untyped: List<SearchRow>
        get() {
            val ofBuild = untypedOfBuild()
            if (kept == null || ofBuild.isNotEmpty()) return listOfNotNull(reminder?.row) + ofBuild
            return fitting?.let { listOfNotNull(reminder?.row) + it.rows }.orEmpty()
        }

    /** Takes what there is now, if it has been read. */
    private fun offer() {
        val pages = pagesOfOwner
        val content = pages?.content
        offered = if (content == null || untypedOfBuild().isNotEmpty()) null else Signposter.interval(Signposts.focusContent) {
            // While more may be there nothing says that there is none.
            if (pages.isPart) Offered(owner, content.tiles, rows(content).filter { it !is SearchRow.Hint }, before = emptyList())
            else Offered(owner, content.tiles, rows(content))
        }
    }

    private val EmptyFieldContent.tiles get() = favorites.map { AddressBarSuggestion.Page(it.url, it.title, isFavorite = true) }

    private fun rows(content: EmptyFieldContent): List<SearchRow> {
        val store = store()
        val page = store.selectedTabID(window)?.takeIf { !places.isEmpty(it) }?.let(places::address)
        return emptyFieldRows(content, page, isPrivate(), if (isPrivate()) emptyList() else store.closedRows(store.profileID(window)))
    }

    /** What was deleted goes at once, and what the person edits is theirs to see; any other change waits until nothing is typed again, or for the next opening. */
    private fun pagesChanged() {
        val pages = pagesOfOwner ?: return
        val content = pages.content ?: return
        if (typed != null) return
        val now = fitting
        when {
            now == null -> offer()
            pages.isPart -> offered = Offered(now.owner, now.favorites, now.rows.filter { it.visited == null && isStillThere(it) }, now.before ?: now.rows)
            now.before != null -> afterDelete(now, now.before, content)
            hasEdited && now.favorites != content.tiles -> offered = Offered(now.owner, content.tiles, if (now.rows.all { it is SearchRow.Hint }) rows(content) else now.rows)
            else -> return
        }
        places.untypedChanged()
    }

    /** The pages that are left stand in their order again. Others come only where none is left. */
    private fun afterDelete(now: Offered, before: List<SearchRow>, content: EmptyFieldContent) {
        val kept = content.recent.mapTo(HashSet()) { AddressBarSuggestions.addressKey(it.url) }
        val left = before.filter { row -> row.visited?.let { AddressBarSuggestions.addressKey(it) in kept } ?: isStillThere(row) }
        if (before.isEmpty() || before.any { it.visited != null } && left.none { it.visited != null }) offer() else offered = Offered(now.owner, now.favorites, left)
    }

    /** The address of a page that stands there because it was visited. */
    private val SearchRow.visited get() = ((this as? SearchRow.Suggested)?.suggestion as? AddressBarSuggestion.Page)?.takeIf { !it.isSaved }?.url
    private fun isStillThere(row: SearchRow) = row !is SearchRow.Closed || store().recentlyClosed.any { it.id == row.batch }

    private fun followPages() {
        leavePages?.invoke()
        leavePages = null
        offered = null
        // Until the stored tabs are read nobody knows whose window it is.
        pagesOfOwner = if (places.areTabsRead) kept?.of(owner.profile) else null
        leavePages = pagesOfOwner?.observe(::pagesChanged)
        offer()
    }

    /** From then on the favorites are followed until the field closes: an edit may be written after its sheet has gone. */
    private var hasEdited = false

    override fun editFavorites() {
        hasEdited = true
        places.editFavorites()
    }

    override fun opened(comesBack: Boolean) {
        hasLeft = false
        follow()
        followPages()
        reminder?.opened(comesBack)
        val profile = store().profileID(window)
        ahead?.cancel()
        ahead = scope.launch {
            // A database that cannot be read has no pages: the search says so.
            try { readAhead(profile) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { }
        }
    }

    /** The stored tabs were read, and another store has them; or the window has another profile. */
    fun storeChanged() {
        if (tabs == null) return
        follow()
        followPages()
        if (typed == null) places.untypedChanged()
        typed?.let(::find)
    }

    private fun follow() {
        leave?.invoke()
        tabs?.close()
        val store = store()
        val rows = OpenTabRows(store, window, scope, folding, ::tabsTurned)
        tabs = rows
        rows.open(isPrivate())
        followed = owner
        leave = store.observe { _, _ -> if (owner == followed) rows.tabsChanged() else storeChanged() }
    }

    override fun find(typed: String) {
        reminder?.over()
        this.typed = typed
        pages = null
        matches = Signposter.interval(Signposts.tabSearchMatch) { tabs?.matches(typed).orEmpty() }
        local.ask(typed, store().profileID(window)) {
            pages = it
            tell()
        }
    }

    private fun tabsTurned() {
        matches = tabs?.matches(typed ?: return).orEmpty()
        tell()
    }

    private fun tell() { answer(FoundRows(typed ?: return, matches, pages ?: return)) }

    override fun listens() {
        if (reminder?.row == null) return
        reminder.over()
        places.untypedChanged()
    }

    override fun stop() {
        val wasTyped = typed != null
        forget()
        // Other rows stood there meanwhile: these are the newest.
        if (wasTyped) offer()
    }

    private fun forget() {
        typed = null
        pages = null
        matches = emptyList()
        local.stop()
        // It listens for the last text else.
        val _ = tabs?.matches("")
    }

    override fun closed() {
        // The view tells of its field only once the next one may have it.
        if (!hasLeft) reminder?.fieldClosed()
        stopAll()
    }

    private var hasLeft = false

    /** The window's view goes, with its Activity or for another one in it, and its field may come back in another one. */
    fun end() {
        hasLeft = true
        stopAll()
    }

    private fun stopAll() {
        forget()
        ahead?.cancel()
        ahead = null
        tabs?.close()
        tabs = null
        leave?.invoke()
        leave = null
        leavePages?.invoke()
        leavePages = null
        pagesOfOwner = null
        offered = null
        hasEdited = false
    }

    override fun pick(row: SearchRow, typed: String?): Boolean {
        when (row) {
            // The field waits for the way back.
            is SearchRow.DefaultBrowser -> {
                reminder?.picked()
                return false
            }
            is SearchRow.OpenTab -> return switchTo(row.tab)
            is SearchRow.Closed -> {
                Signposter.event(Signposts.focusAction, Used.Closed)
                places.reopen(row.batch)
            }
            is SearchRow.Hint -> return false
            is SearchRow.Suggested -> when (val it = row.suggestion) {
                // A private tab teaches the field nothing.
                is AddressBarSuggestion.Page -> places.load(it.url, typed.takeIf { !isPrivate() })
                is AddressBarSuggestion.Search -> places.search(it.text)
            }
        }
        return true
    }

    override fun dismiss(row: SearchRow) { if (row is SearchRow.DefaultBrowser) reminder?.dismissed() }

    private enum class Used { Closed }

    private enum class Switched { Gone, Here, Window }

    /** Looked for once more: it may have closed, or gone to another list, since its row was shown. */
    private fun switchTo(tab: OpenTabSearch.Candidate): Boolean {
        val store = store()
        val now = tabs?.stillOffered(tab)
        val home = now?.let { store.windowID(it.id) }
        if (now == null || home == null) {
            Signposter.event(Signposts.tabSearchSwitch, Switched.Gone)
            places.nothingThere()
            return false
        }
        if (now.isInOtherWindow) {
            Signposter.event(Signposts.tabSearchSwitch, Switched.Window)
            store.select(now.id)
            if (!places.comeForward(home)) places.windowIsGone()
            return true
        }
        Signposter.event(Signposts.tabSearchSwitch, Switched.Here)
        // A new tab that nothing came into goes. The empty half of a split stays with its split.
        val left = store.selectedTabID(window)?.takeIf { places.isEmpty(it) && store.window(window)?.split(it) == null && it !in store.emptyHalfTabIDs }
        store.select(now.id)
        if (left != null && store.selectedTabID(window) == now.id && !store.isOnScreen(left)) store.discard(left)
        return true
    }
}
