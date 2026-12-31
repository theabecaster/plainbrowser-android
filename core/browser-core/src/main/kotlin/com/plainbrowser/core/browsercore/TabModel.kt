package com.plainbrowser.core.browsercore

import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

// Everything here is a value that never changes once made: the store replaces it, so a list handed to a screen or to the writer's
// thread stays as it was. An address is the text the web engine gives; on iOS it is a URL.

/** A tab's identity. The same id names the tab everywhere: `TabStore`, the web engine's tab, its state file and its thumbnail. */
typealias TabID = UUID

/** A browser window. Each window has its own tabs and pane selection. */
typealias WindowID = UUID

/** Where a tab's thumbnail lives. The web engine takes and stores the image; this is only what survives a relaunch. */
data class TabThumbnail(
    /** File name inside the engine's thumbnail folder. */
    val fileName: String,
    /** Bumped by each new capture, so a gallery cell can tell a stale image from a new one. */
    val revision: Int,
) {
    override fun toString() = "TabThumbnail"
}

/**
 * What `TabStore` knows about one tab. Page state (loading, back and forward, security) belongs to the engine's tab; the shell copies the
 * address and title here so they survive a relaunch and the archive can be searched.
 */
data class TabEntry(
    val id: TabID = UUID.randomUUID(),
    val url: String? = null,
    val title: String? = null,
    /** The tab whose page (or link) opened this one. Kept while the opener is open. */
    val openerID: TabID? = null,
    /** Pinned tabs sit first in their window and are never archived or closed by Close All Tabs. */
    val isPinned: Boolean = false,
    /** Private tabs live in their own list and are never written to the database (a sealed file of their own keeps them for a relaunch). */
    val isPrivate: Boolean = false,
    /**
     * The profile whose cookies, history and favorites the tab uses. A private tab records the profile it was opened from but uses the
     * private session's store, never the profile's.
     */
    val profileID: ProfileID = Profile.defaultID,
    val createdAt: Instant,
    /** The last time the tab was on screen. Auto-archive counts from here. */
    val lastActiveAt: Instant = createdAt,
    val thumbnail: TabThumbnail? = null,
) {
    override fun toString() = "TabEntry"
}

/**
 * Two tabs the user put side by side. They stay a pair while another tab is on screen (the lists show them as one entry) until one closes
 * or the user separates them.
 */
class TabSplit(
    /** Stable through Swap Sides: the entry's identity in the strip and the sidebar. */
    val id: UUID = UUID.randomUUID(),
    /** Exactly two: the left pane's tab, then the right one's. Read back from disk it may be anything; the store drops what is not two. */
    val tabs: List<TabID>,
    focused: Int = 0,
) {
    /** The half focused last (0 or 1): the split comes back with it. */
    val focused: Int = focused.coerceIn(0, 1)

    internal fun with(tabs: List<TabID> = this.tabs, focused: Int = this.focused) =
        if (focused == this.focused && tabs == this.tabs) this else TabSplit(id, tabs, focused)

    override fun equals(other: Any?) = other is TabSplit && id == other.id && focused == other.focused && tabs == other.tabs
    override fun hashCode() = id.hashCode()
    override fun toString() = listOf(id, tabs, focused).toString()
}

/**
 * One entry of a window's list: a tab, or a split's two tabs as one. The list's order is its tabs' order, with a split's halves always next
 * to each other; this is that list read as entries, the one reading every surface shares (the strip, the sidebar, the wide switcher, Close
 * and Reopen).
 */
sealed interface WindowEntry {
    /** The tab's id, or the split's own (stable through Swap Sides and a change of focus). */
    val id: UUID
    /** The tabs it stands for, left then right. */
    val tabIDs: List<TabID>
    /** The tab a touch on the entry means when it names no half: the tab, or the split's focused half. */
    val focusedTabID: TabID
    val isSplit: Boolean get() = this is Split

    operator fun contains(tab: TabID): Boolean = tab in tabIDs

    data class Tab(override val id: TabID) : WindowEntry {
        override val tabIDs get() = listOf(id)
        override val focusedTabID get() = id
    }

    data class Split(val split: TabSplit) : WindowEntry {
        override val id get() = split.id
        override val tabIDs get() = split.tabs
        override val focusedTabID get() = split.tabs[split.focused.coerceAtMost(split.tabs.size - 1)]
    }
}

/**
 * One window's tabs and what its panes show.
 *
 * A window has one pane, or two in a split. Each pane shows one tab or nothing (the start page). The focused pane is the one touched last;
 * the shared bar buttons and a plain `select` act on it. Only the store makes one.
 */
@ConsistentCopyVisibility
data class TabWindow internal constructor(
    val id: WindowID = UUID.randomUUID(),
    /**
     * Regular tabs of every profile in order, pinned ones first. Each profile's tabs keep their own order inside it; `TabStore.tabs` reads
     * one profile's.
     */
    val tabIDs: List<TabID> = emptyList(),
    /** Private tabs in order. Never in the database. */
    val privateTabIDs: List<TabID> = emptyList(),
    /** The tab each pane shows; null shows the start page. One or two panes. */
    val panes: List<TabID?> = startPage,
    val focusedPane: Int = 0,
    /**
     * The window's profile: the regular tab in its focused pane is always of it, and it changes only by an explicit pick in the switcher
     * (F14 of the tab model). New tabs open in it and the gallery opens on its tabs.
     */
    val profileID: ProfileID = Profile.defaultID,
    /**
     * The window's splits, on screen or not: the list's split entries (`TabStore.entries`), each with its id and its own focus. `panes` says
     * what is on screen; this says which tabs are one entry. A split is two tabs of one mode and, when regular, one profile (D9); a half may
     * be an empty tab (a split's empty pane is a tab, never null).
     */
    val splits: List<TabSplit> = emptyList(),
    /** The task of Android's it last claimed from, and whether that is missing: [WindowTable] says both, and they are here to be stored with it. */
    val task: Int? = null,
    val isWithoutTask: Boolean = false,
) {
    /** Its lists say how many private tabs there are. */
    override fun toString() = "TabWindow"

    /** The tab in the focused pane. */
    val selectedTabID: TabID? get() = panes[focusedPane]

    /** The split a tab belongs to, on screen or not. */
    fun split(of: TabID): TabSplit? = splits.firstOrNull { of in it.tabs }

    /** The split on screen: both panes hold a tab. */
    val shownSplit: TabSplit?
        get() = if (panes.size != 2 || panes[0] == null || panes[1] == null) null else splits.firstOrNull { it.tabs == panes }

    internal companion object {
        /** One pane that shows no tab. */
        val startPage: List<TabID?> = listOf(null)
    }
}

/** A tab as it was when closed, with enough to put it back where it was. */
data class ClosedTab(
    val entry: TabEntry,
    val windowID: WindowID,
    /** Its index in the window's list when it closed. */
    val index: Int,
    /** The tab right before it then; reopening goes after it when it is still open. */
    val previousTabID: TabID?,
    /** The pane it was shown in, if any; reopening shows it there again. */
    val pane: Int? = null,
    /** Its pane was the focused one; reopening focuses it again. */
    val wasFocused: Boolean = false,
    /**
     * The split it was in, when its partner closed in the same batch, and its side there (0 left, 1 right): reopening the batch makes them a
     * split again.
     */
    val splitID: UUID? = null,
    val splitSide: Int? = null,
    /**
     * It was its split's focused half (`TabSplit.focused`), on screen or parked: the split comes back with that half focused, not with the
     * window's focus (a parked split has none of it).
     */
    val splitFocused: Boolean = false,
) {
    override fun toString() = "ClosedTab"
}

/** Tabs closed by one action: a single close, Close All Tabs or a closed window. Reopen brings back the whole batch. */
data class ClosedTabBatch(
    val id: UUID = UUID.randomUUID(),
    val closedAt: Instant,
    /** In window order. */
    val tabs: List<ClosedTab>,
)

/** A window as persisted: only regular tabs, and pane tabs only when they are regular. */
data class WindowSession(
    val id: WindowID,
    val tabIDs: List<TabID>,
    val panes: List<TabID?>,
    val focusedPane: Int,
    val profileID: ProfileID = Profile.defaultID,
    /** Splits of regular tabs, on screen or not. */
    val splits: List<TabSplit> = emptyList(),
    /** As in [TabWindow]. The iPhone has neither: one is a value of its own in the database, the other a table (docs/plan/04, D8). */
    val task: Int? = null,
    val isWithoutTask: Boolean = false,
)

/**
 * Everything about open tabs that survives a relaunch: windows in order, their regular tabs and selection, and the recently closed stack.
 * The archive is not part of it; it is read on demand.
 */
data class TabSession(
    val windows: List<WindowSession> = emptyList(),
    /** Every open regular tab, in no particular order; windows hold the order. */
    val tabs: List<TabEntry> = emptyList(),
    /** Oldest first; the last batch reopens first. */
    val recentlyClosed: List<ClosedTabBatch> = emptyList(),
    /**
     * Profiles in the order the switcher lists them, Personal first. Empty in a session saved before profiles: the store then has Personal
     * alone.
     */
    val profiles: List<Profile> = emptyList(),
) {
    companion object {
        val empty = TabSession()
    }
}

/** A change `TabStore` hands to persistence. Changes arrive in the order they happened. */
sealed interface TabChange {
    /** The whole open session after a change. A later one supersedes an earlier one. */
    data class Session(val session: TabSession) : TabChange
    /** These tabs moved to the archive at [at]. */
    data class Archive(val tabs: List<TabEntry>, val at: Instant) : TabChange
    /** These archived tabs were restored: they leave the archive, whatever happens to them next. */
    data class Unarchive(val ids: List<TabID>) : TabChange
    /** Delete these archived tabs; null deletes the whole archive. */
    data class DeleteArchived(val ids: List<TabID>?) : TabChange
    /** Delete archived tabs (of every profile) that moved to the archive before this date. */
    data class PruneArchive(val archivedBefore: Instant) : TabChange
    /** A profile was deleted: its archived tabs go with it (its open and recently closed tabs already left the session). */
    data class DeleteProfile(val id: ProfileID) : TabChange
}

/**
 * Where `TabStore` sends its changes; Storage's session writer implements it.
 *
 * [enqueue] is called on the store's thread after every change, so it must return at once and keep the order; the writing happens elsewhere.
 */
interface TabPersistence {
    fun enqueue(change: TabChange) = enqueue(listOf(change))

    /**
     * Changes that are one step: they are written in one transaction or not at all. [ended]: regular tabs that closed or went to the archive since
     * the last call. What was kept for them ends there, also for one that is open again by now.
     */
    fun enqueue(changes: List<TabChange>, ended: Set<TabID> = emptySet())
    /** Writes everything enqueued so far. Call it when the app leaves the front. */
    suspend fun flush()
}

/** How long a tab may go unopened before it is archived. Null means never. */
val ArchiveAfter.interval: Duration?
    get() = when (this) {
        ArchiveAfter.TwelveHours -> 12.hours
        ArchiveAfter.OneDay -> 1.days
        ArchiveAfter.OneWeek -> 7.days
        ArchiveAfter.Never -> null
    }

/** Whether a tab last opened at [lastActive] is due for the archive at [now]. */
fun ArchiveAfter.isDue(lastActive: Instant, now: Instant): Boolean = interval.let { it != null && now - lastActive >= it }
