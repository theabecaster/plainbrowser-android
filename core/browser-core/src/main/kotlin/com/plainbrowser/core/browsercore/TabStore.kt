package com.plainbrowser.core.browsercore

import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The single owner of tabs: which tabs are open, in which window and order, what each pane shows, the recently closed stack and moves to and
 * from the archive. The engine's tabs and web views are keyed by the same ids, and the shell keeps them in step with this store.
 *
 * Every change is made at once and in memory; persistence gets an ordered change through `TabPersistence.enqueue` and writes on its own
 * thread. Private tabs live in their own list per window and are never handed to persistence.
 *
 * The thread that makes a store owns it. There are no locks: any other thread is refused at once, in a release build too. [observe] tells what
 * each call changed. A list or set the store gives out never changes, so another thread may read one it was given; the lists a caller gives are
 * copied. [tabs] alone follows the store, and is for its thread only.
 *
 * Trace sections (`tab.open`, `tab.close`, ...) are written by the shell around these calls: this module knows no Android.
 *
 * @param session the saved session; an empty one gives one empty window
 * @param personalName the first profile's name in the app's language, for a session that has none
 */
class TabStore(
    session: TabSession = TabSession.empty,
    private val persistence: TabPersistence? = null,
    private val now: () -> Instant = Clock.System::now,
    private val background: BackgroundWork = BackgroundWork.InPlace,
    personalName: String = Profile.personalName.english,
) {
    private val thread = Thread.currentThread()
    private val entriesByID = HashMap<TabID, TabEntry>()
    private val windowOfTab = HashMap<TabID, WindowID>()
    private val fallbacks = HashSet<TabID>()
    private val emptyHalves = HashSet<TabID>()
    private val named = HashSet<ProfileID>()
    private val deleted = HashSet<ProfileID>()

    private val made = HashSet<TabID>()

    /** Tabs that were opened in this process, whether they are still there or not. The others are from before, whatever the phone's clock says. */
    val madeTabIDs: Set<TabID> get() { checkOwner(); return made.toSet() }
    /** Entered in a launch's search before the stored tabs were there: the page under that search becomes their opener ([joining]). */
    internal val overStoredPage = HashSet<TabID>()
    fun markOverStoredPage(id: TabID) { checkOwner(); overStoredPage += id }
    internal fun alsoMade(tabs: Set<TabID>) { made += tabs }

    /** Regular tabs that went since the last save. */
    private val ended = HashSet<TabID>()
    private val unannounced = HashMap<ProfileID, Int>()

    /** Windows in order. There is always at least one. */
    var windows: List<TabWindow> = emptyList()
        get() { checkOwner(); return field }
        private set

    /** Every open tab, regular and private, by id. It follows the store and is for the store's thread: copy it to keep it. */
    val tabs: Map<TabID, TabEntry> = OpenTabs()
        get() { checkOwner(); return field }

    /** Oldest first; [reopenLastClosed] takes the last. */
    var recentlyClosed: List<ClosedTabBatch> = emptyList()
        get() { checkOwner(); return field }
        private set(value) {
            field = value
            recorder?.recentlyClosed = true
        }

    /** Profiles in the switcher's order, Personal first. There is always at least Personal. */
    var profiles: List<Profile> = emptyList()
        get() { checkOwner(); return field }
        private set(value) {
            field = value
            recorder?.profiles = true
        }

    /**
     * Fallback tabs: the empty tab Plain made where a list's last tab closed, or at launch with none (docs/state-rules.md, principle 1: a
     * window always shows a tab). Reopen and content arriving from outside fill it instead of adding a tab; an empty tab the user opened is
     * never filled. A tab stops being one once something loads in it. When another tab of its list shows in its place, it goes with no trace
     * (it held nothing, and the user never opened it: left in the list it was a New Tab nobody asked for). Memory only: a relaunch brings it
     * back as an ordinary empty tab.
     */
    val fallbackTabIDs: Set<TabID> get() { checkOwner(); return fallbacks.toSet() }

    /**
     * Empty halves: the empty tab Plain made for a split's empty pane (a split's pane is never null). A tab chosen into that pane takes its
     * place, as a chosen tab filled the empty pane before, and the empty half goes with no trace. It stops being one once something loads in
     * it. Memory only: at launch an empty tab in a split on screen is one again, since it stands where the empty pane stood.
     */
    val emptyHalfTabIDs: Set<TabID> get() { checkOwner(); return emptyHalves.toSet() }

    /**
     * Profiles this store named (made, renamed, or named by sync) and deleted: a store that takes over from it (a session read late) keeps
     * those changes over its own. Memory only.
     */
    val namedProfileIDs: Set<ProfileID> get() { checkOwner(); return named.toSet() }
    val deletedProfileIDs: Set<ProfileID> get() { checkOwner(); return deleted.toSet() }

    /**
     * The engine's answer to "must this tab stay open?": playing media, in picture in picture or fullscreen, capturing camera or microphone,
     * or downloading. Such tabs are never archived.
     */
    var isTabInUse: (TabID) -> Boolean = { false }
        get() { checkOwner(); return field }
        set(value) { checkOwner(); field = value }

    /**
     * Whether a load asked for in the tab still waits to start (the saved cookies, a restore), from the engine. Such a tab is no untouched
     * empty half: another tab chosen does not take its pane. Its fallback and empty-half marks stay, so a Stop before the load went out
     * leaves it as it was.
     */
    var isLoadWaiting: (TabID) -> Boolean = { false }
        get() { checkOwner(); return field }
        set(value) { checkOwner(); field = value }

    /**
     * Whether the engine's tab shows or loads something (a page, a load under way, an error page): its address reaches the store a turn
     * later, so an entry with no address is no proof the tab is empty. Plain never lets such a tab go as an empty one.
     */
    var holdsContent: (TabID) -> Boolean = { false }
        get() { checkOwner(); return field }
        set(value) { checkOwner(); field = value }

    /**
     * True while a window's archive pass runs: the archive's room is counted once per pass, so a second window's pass waits for the next (it
     * covers every window's tabs anyway).
     */
    var isArchivePassRunning = false
        get() { checkOwner(); return field }
        set(value) { checkOwner(); field = value }

    /**
     * Goes up each time this store changes what the archive holds (a pass moved tabs, a tab came back, tabs were deleted): every window
     * compares it, so one emptied in one window is never offered in another.
     */
    var archiveRevision = 0
        get() { checkOwner(); return field }
        private set

    /**
     * Tabs the archive passes moved since the switcher last said so, by profile: it says "3 tabs archived" once, then the count clears
     * ([takeArchiveNotice]). In memory only: a relaunch never repeats it.
     */
    val unannouncedArchived: Map<ProfileID, Int> get() { checkOwner(); return unannounced.toMap() }

    /**
     * Archived tabs that left the archive in this run (restored or deleted) and were not archived again since: a second restore of one
     * (another window's list, read before it left) brings back nothing new. In memory only: a relaunch reads the archive anew.
     */
    private val leftArchive = HashSet<TabID>()

    /** The latest prune's cutoff: rows archived before it are gone ([pruneArchive]). */
    private var prunedBefore: Instant? = null

    /** When the whole archive was last deleted: rows archived until then are gone ([clearArchive]). */
    private var clearedAt: Instant? = null

    /** Tabs, list places, splits and windows visited by changes so far: the cost tests count with it. */
    internal var closeSteps = 0L
        private set

    /** One call of [observe]: the same observer may be there twice. */
    private class Subscription(val observer: TabStoreObserver) {
        var isActive = true
    }

    /** A change and those who were there when it was made. */
    private class Undelivered(val change: TabStoreChange, val to: List<Subscription>)

    private var subscriptions: List<Subscription> = emptyList()
    private var recorder: ChangeRecorder? = null
    private var depth = 0
    private val undelivered = ArrayDeque<Undelivered>()
    private var isDelivering = false

    init {
        val saved = withPersonalFirst(session.profiles, personalName)
        val known = saved.mapTo(HashSet()) { it.id }
        // A tab of a profile that is gone never comes back, not even in another profile: its pages belonged to that profile's logins.
        for (entry in session.tabs) if (!entry.isPrivate && entry.profileID in known) entriesByID[entry.id] = entry
        val read = ArrayList<TabWindow>()
        for (stored in session.windows) {
            if (read.any { it.id == stored.id }) continue
            val ids = ArrayList<TabID>(stored.tabIDs.size)
            for (id in stored.tabIDs) {
                if (id !in entriesByID || id in windowOfTab) continue
                windowOfTab[id] = stored.id
                ids += id
            }
            val panes = stored.panes.take(FixedChoices.maxPanesPerWindow).map { if (it != null && windowOfTab[it] == stored.id) it else null }
                .ifEmpty { TabWindow.startPage }
            read += TabWindow(
                id = stored.id, tabIDs = ids, panes = panes, focusedPane = stored.focusedPane.coerceIn(0, panes.size - 1),
                profileID = if (stored.profileID in known) stored.profileID else Profile.defaultID, splits = stored.splits.map { TabSplit(it.id, it.tabs.toList(), it.focused) },
                task = stored.task, isWithoutTask = stored.isWithoutTask,
            )
        }
        if (read.isEmpty()) read += TabWindow()
        // Sessions saved before splits were list entries: a split's empty pane was null. It is an empty tab now, beside its partner in the
        // list, so the split the user had open comes back whole, as an entry.
        for (index in read.indices) {
            val window = read[index]
            if (window.panes.size != 2 || null !in window.panes) continue
            val partner = entriesByID[window.panes.firstNotNullOfOrNull { it } ?: continue] ?: continue
            val empty = TabEntry(profileID = partner.profileID, createdAt = now())
            entriesByID[empty.id] = empty
            made += empty.id
            windowOfTab[empty.id] = window.id
            read[index] = window.copy(
                tabIDs = window.tabIDs.inserting(window.tabIDs.indexOf(partner.id) + 1, empty.id), panes = window.panes.map { it ?: empty.id },
            )
        }
        // Tabs no window lists (an older database, or a damaged one) join the first window.
        val unplaced = session.tabs.filter { it.id in entriesByID && it.id !in windowOfTab }.map { it.id }
        if (unplaced.isNotEmpty()) {
            unplaced.forEach { windowOfTab[it] = read[0].id }
            read[0] = read[0].copy(tabIDs = read[0].tabIDs + unplaced)
        }
        for (index in read.indices) {
            val window = read[index]
            // A tab shown in two panes would need two web views; keep the first.
            val twice = window.panes.size == 2 && window.panes[0] != null && window.panes[0] == window.panes[1]
            read[index] = window.copy(tabIDs = pinnedFirst(window.tabIDs), panes = if (twice) listOf(window.panes[0], null) else window.panes)
        }
        windows = read
        profiles = saved
        recentlyClosed = batchesKeeping(session.recentlyClosed) { !it.isPrivate && it.profileID in known }.takeLast(FixedChoices.recentlyClosedLimit)
        // Saved splits are checked like everything else read back (rule 1 of `settleSplits`).
        for (index in read.indices) settleSplits(index)
        for (index in read.indices) {
            // The regular tab on screen is always of the window's profile: a window whose page is another profile's (a tab opened by a link
            // before the saved tabs were read, in the profile known then) takes that page's profile, so New Tab never opens in a profile other
            // than the page's.
            setWindow(index, windows[index].let { it.copy(profileID = profileShowing(it.selectedTabID) ?: it.profileID) })
            val window = windows[index]
            if (window.shownSplit != null) window.panes.forEach { if (it != null && entriesByID[it]?.url == null) emptyHalves += it }
        }
    }

    // Observing

    /**
     * [observer] hears each later change, until the returned function is called: from then on nothing more, also of a change that is being told.
     *
     * One that throws stops neither the others nor the changes still to tell, and the call that made the change gives its answer. What it threw
     * then goes to the thread's uncaught exception handler, which in the app ends it.
     */
    fun observe(observer: TabStoreObserver): () -> Unit {
        checkOwner()
        val subscription = Subscription(observer)
        subscriptions = subscriptions + subscription
        return {
            checkOwner()
            subscription.isActive = false
            subscriptions = subscriptions - subscription
        }
    }

    /** Costs one comparison. */
    private fun checkOwner() {
        val current = Thread.currentThread()
        check(current === thread) { "TabStore belongs to ${thread.name}, not to ${current.name}" }
    }

    /** What [tabs] gives: the store's own entries, each read checked. Walking it walks a copy. */
    private inner class OpenTabs : AbstractMap<TabID, TabEntry>() {
        private val open: HashMap<TabID, TabEntry> get() { checkOwner(); return entriesByID }
        override val size: Int get() = open.size
        override val entries: Set<Map.Entry<TabID, TabEntry>> get() = HashMap(open).entries
        override fun containsKey(key: TabID) = open.containsKey(key)
        override fun get(key: TabID) = open[key]
    }

    /** Every public change runs in here: a call inside another is part of the outer one. */
    private inline fun <T> changing(body: () -> T): T {
        checkOwner()
        if (depth++ == 0 && subscriptions.isNotEmpty()) recorder = ChangeRecorder()
        try {
            return body()
        } finally {
            if (--depth == 0) deliver()
        }
    }

    private fun deliver() {
        val change = recorder?.change(this)
        recorder = null
        if (change != null) undelivered += Undelivered(change, subscriptions)
        if (isDelivering || undelivered.isEmpty()) return
        isDelivering = true
        val failures = ArrayList<Throwable>(0)
        while (undelivered.isNotEmpty()) {
            val next = undelivered.removeFirst()
            for (subscription in next.to) {
                if (subscription.isActive) runCatching { subscription.observer.changed(this, next.change) }.onFailure(failures::add)
            }
        }
        isDelivering = false
        for (failure in failures) thread.uncaughtExceptionHandler.uncaughtException(thread, failure)
    }

    // Reading. By id, by window and counting make no list and no copy.

    fun window(window: WindowID): TabWindow? {
        val index = windowIndex(window)
        return if (index < 0) null else windows[index]
    }

    /** The window a tab is in. */
    fun windowID(of: TabID): WindowID? {
        checkOwner()
        return windowOfTab[of]
    }

    /**
     * A window's tabs in order: the regular tabs of one profile (the window's own unless [profile] names another), or its private tabs, which
     * are one list for every profile. Makes a list: count with [tabCount].
     */
    fun tabs(window: WindowID, isPrivate: Boolean = false, profile: ProfileID? = null): List<TabEntry> {
        val list = ArrayList<TabEntry>()
        forEachTab(window, isPrivate, profile) { list += it }
        return list
    }

    fun tabCount(window: WindowID, isPrivate: Boolean = false, profile: ProfileID? = null): Int {
        var count = 0
        forEachTab(window, isPrivate, profile) { count++ }
        return count
    }

    private inline fun forEachTab(window: WindowID, isPrivate: Boolean, profile: ProfileID?, body: (TabEntry) -> Unit) {
        val found = window(window) ?: return
        val list = if (isPrivate) found.privateTabIDs else found.tabIDs
        val wanted = profile ?: found.profileID
        for (at in list.indices) {
            val entry = entriesByID[list[at]] ?: continue
            if (isPrivate || entry.profileID == wanted) body(entry)
        }
    }

    /**
     * A window's list as entries: the tabs of [tabs] in order, a split's two tabs folded into one entry at the place of its left half. Every
     * split's halves are one mode and one profile and sit together in the list (`settleSplits`), so a list shows a split whole or not at all.
     */
    fun entries(window: WindowID, isPrivate: Boolean = false, profile: ProfileID? = null): List<WindowEntry> {
        val listed = tabs(window, isPrivate, profile)
        val splits = window(window)?.splits
        if (splits.isNullOrEmpty()) return listed.map { WindowEntry.Tab(it.id) }
        val shown = listed.mapTo(HashSet()) { it.id }
        val splitOfTab = HashMap<TabID, TabSplit>()
        for (split in splits) if (split.tabs.all { it in shown }) split.tabs.forEach { splitOfTab[it] = split }
        val placed = HashSet<UUID>()
        val result = ArrayList<WindowEntry>(listed.size)
        for (tab in listed) {
            val split = splitOfTab[tab.id]
            if (split == null) result += WindowEntry.Tab(tab.id) else if (placed.add(split.id)) result += WindowEntry.Split(split)
        }
        return result
    }

    /** The entry a tab belongs to: its split, else the tab alone. Null for a tab not open. */
    fun entry(of: TabID): WindowEntry? {
        checkOwner()
        if (of !in entriesByID) return null
        val window = window(windowOfTab[of] ?: return null) ?: return null
        return window.split(of)?.let { WindowEntry.Split(it) } ?: WindowEntry.Tab(of)
    }

    /** The window's profile: new tabs open in it and the gallery opens on its tabs. */
    fun profileID(of: WindowID): ProfileID = window(of)?.profileID ?: Profile.defaultID

    fun profile(id: ProfileID): Profile? = profiles.firstOrNull { it.id == id }

    /** The tab in the window's focused pane. */
    fun selectedTabID(window: WindowID): TabID? = window(window)?.selectedTabID

    /** Tabs on screen in any pane of any window. They are never archived. Makes a set: ask [isOnScreen] about one tab. */
    val visibleTabIDs: Set<TabID> get() = windows.flatMapTo(HashSet()) { it.panes.filterNotNull() }

    fun isOnScreen(id: TabID): Boolean = windowID(id)?.let { window(it) }?.panes?.contains(id) == true

    // Windows

    /** Adds an empty window and returns its id. A window with [id] already in the store is left as it is. */
    fun addWindow(id: WindowID = UUID.randomUUID()): WindowID = changing {
        if (windowIndex(id) >= 0) return id
        insertWindow(windows.size, TabWindow(id))
        saveSession()
        id
    }

    /**
     * Moves every tab of [source] to the end of [into]'s lists and removes [source]: a window that is gone for good joins one that is not, so
     * no tab is left where no window shows it. [into]'s panes stay as they are. The source's fallbacks (the empty tab Plain made, as for a New
     * Window opened empty, untouched) are not the user's and not the other window's: they go with no trace instead of joining as New Tabs
     * nobody opened there. Every other tab comes along, an empty one the user opened too (an idle one leaves with the archive pass,
     * [closeIdleEmptyTabs]).
     */
    fun mergeWindow(source: WindowID, into: WindowID): Unit = changing {
        val from = windowIndex(source)
        if (source == into || from < 0 || windowIndex(into) < 0) return
        for (id in windows[from].tabIDs + windows[from].privateTabIDs) {
            if (id in fallbacks && isUntouchedEmpty(id) && entriesByID[id]?.isPinned != true && windows[from].split(id) == null) {
                removeEmptyTab(id, from)
            }
        }
        val moving = windows[from]
        removeWindow(from)
        val index = windowIndex(into)
        val target = windows[index]
        setWindow(index, target.copy(
            tabIDs = pinnedFirst(target.tabIDs + moving.tabIDs), privateTabIDs = target.privateTabIDs + moving.privateTabIDs,
            splits = target.splits + moving.splits,
        ))
        for (id in moving.tabIDs) windowOfTab[id] = into
        for (id in moving.privateTabIDs) windowOfTab[id] = into
        settleSplits(index)
        saveSession()
    }

    /**
     * Closes a window: its regular tabs become one recently closed batch, its private tabs are gone. The last window is emptied instead, so
     * the store always has one.
     */
    fun closeWindow(id: WindowID): Unit = changing {
        val index = windowIndex(id)
        if (index < 0) return
        val window = windows[index]
        recordClosed(window)
        val gone = HashSet<TabID>()
        gone.addAll(window.tabIDs)
        gone.addAll(window.privateTabIDs)
        gone.forEach(::drop)
        clearOpeners(gone)
        if (windows.size == 1) setWindow(0, TabWindow(id, task = window.task)) else removeWindow(index)
        saveSession()
    }

    /** The window [id] goes on under the id [to], everywhere: a task that has no window claimed under an id of its own, and takes this one. */
    fun renameWindow(id: WindowID, to: WindowID): Unit = changing {
        val index = windowIndex(id)
        if (index < 0 || windowIndex(to) >= 0) return
        val window = windows[index]
        removeWindow(index)
        insertWindow(index, window.copy(id = to))
        for (tab in window.tabIDs + window.privateTabIDs) windowOfTab[tab] = to
        if (recentlyClosed.any { batch -> batch.tabs.any { it.windowID == id } }) recentlyClosed = recentlyClosed.movedToWindow { if (it == id) to else it }
        saveSession()
    }

    /** What `WindowTable` knows of every window's task, to be stored with the windows. */
    fun noteTasks(tasks: Map<WindowID, Int>, withoutTask: Set<WindowID>): Unit = changing {
        var isNew = false
        for ((index, window) in windows.withIndex()) {
            val noted = window.copy(task = tasks[window.id], isWithoutTask = window.id in withoutTask)
            if (noted == window) continue
            setWindow(index, noted)
            isNew = true
        }
        if (isNew) saveSession()
    }

    // Tabs

    /**
     * Opens a tab and returns its id.
     *
     * - A tab with an opener goes right after the opener and the tabs it already opened, and is private when the opener is.
     * - Other tabs go at the end of the window's list.
     * - In the foreground it shows in [pane] (default: the focused pane).
     * - [id] is for a tab the engine already made (a popup); new tabs get a fresh one. The id of an open tab is refused: it is a mistake of the
     *   caller, and would leave a tab in two lists, a private one in the regular list among them.
     * - It belongs to its opener's profile, else [profile], else the window's.
     */
    fun open(
        url: String? = null, title: String? = null, window: WindowID? = null, opener: TabID? = null, inBackground: Boolean = false,
        isPrivate: Boolean = false, pane: Int? = null, profile: ProfileID? = null, id: TabID = UUID.randomUUID(),
    ): TabID = changing {
        require(id !in entriesByID) { "the tab $id is open" }
        val openerEntry = opener?.let { entriesByID[it] }
        val private = isPrivate || openerEntry?.isPrivate == true
        val index = (if (window == null) -1 else windowIndex(window)).let { asked ->
            if (asked >= 0) asked else opener?.let { windowOfTab[it] }?.let(::windowIndex) ?: 0
        }
        val shownProfile = windows[index].profileID
        val profileID = openerEntry?.profileID ?: profile?.let { profile(it)?.id } ?: shownProfile
        // Only a profile named by the caller (New Tab in the switcher's list of that profile) may move the window to it. A child of another
        // profile's tab (a late popup of a page left behind) opens in the background instead.
        val behind = inBackground || (!private && profileID != shownProfile && profile != profileID)
        put(TabEntry(id, url, title, openerEntry?.id, isPrivate = private, profileID = profileID, createdAt = now()))
        made += id
        windowOfTab[id] = windows[index].id
        insertInList(index, private, id, placeForNewTab(index, private, openerEntry?.id))
        if (!behind) show(id, pane, index)
        if (!private || !behind) saveSession()
        id
    }

    private fun placeForNewTab(index: Int, isPrivate: Boolean, opener: TabID?): Int {
        val window = windows[index]
        val list = if (isPrivate) window.privateTabIDs else window.tabIDs
        val openerAt = if (FixedChoices.childTabsOpenNextToOpener && opener != null) list.indexOf(opener) else -1
        var place = list.size
        if (openerAt >= 0) {
            // A split's two halves sit together in the list (one entry, one switcher card): a tab is never put between them. A child of a
            // split's left half goes after the whole split.
            fun isSplitPair(at: Int) = window.splits.any { list[at] in it.tabs && list[at + 1] in it.tabs }
            place = openerAt + 1
            if (place < list.size && isSplitPair(openerAt)) place++
            while (place < list.size && entriesByID[list[place]]?.openerID == opener) place++
            if (place < list.size && isSplitPair(place - 1)) place++
        }
        return if (isPrivate) place else maxOf(place, pinnedCount(list))
    }

    /**
     * Opens a list's fallback tab ([fallbackTabIDs]): an empty tab of that mode (and, for a regular one, that profile) at the end of the list,
     * shown in the focused pane.
     */
    fun openFallback(window: WindowID, isPrivate: Boolean, profile: ProfileID? = null): TabID = changing {
        val id = open(window = window, isPrivate = isPrivate, profile = profile)
        mark(fallbacks, id)
        id
    }

    /**
     * The tab left its first page: closing it picks its neighbour, not its opener (docs/state-rules.md, "Closing a tab": the opener is next
     * only for a child still on its first page).
     */
    fun forgetOpener(of: TabID): Unit = changing {
        overStoredPage -= of
        val entry = entriesByID[of] ?: return
        if (entry.openerID != null) put(entry.copy(openerID = null))
    }

    /** The regular tab [id] stands where it would if [opener], a page of its window and profile, had opened it. */
    internal fun openedLate(id: TabID, opener: TabID): Unit = changing {
        val (entry, page) = (entriesByID[id] ?: return) to (entriesByID[opener] ?: return)
        val window = windowOfTab[id] ?: return
        if (entry.profileID != page.profileID || windowOfTab[opener] != window) return
        put(entry.copy(openerID = opener))
        val index = windowIndex(window)
        setList(index, false, windows[index].tabIDs - id)
        insertInList(index, false, id, placeForNewTab(index, false, opener))
        saveSession()
    }

    /** Marks an empty tab as its list's fallback (a lone empty tab restored at launch stands where "no tab" stood, as the one Plain makes). */
    fun markFallback(id: TabID): Unit = changing {
        val entry = entriesByID[id] ?: return
        if (entry.url == null) mark(fallbacks, id)
    }

    /** The user took the fallback as their own (New Tab on it): an ordinary empty tab from now on. */
    fun endFallback(id: TabID): Unit = changing { unmark(fallbacks, id) }

    /** The tab is its list's fallback: an empty tab Plain made, still untouched. */
    fun isFallback(id: TabID): Boolean {
        checkOwner()
        return id in fallbacks
    }

    /**
     * The list's fallback when it is all the list holds: the list has no tab of the user's (docs/state-rules.md, principle 1, "no tabs").
     * Closing a list's last tab, regular or private, ends here; the switcher, the sidebar and the bar count no tab for it, and a New Tab of
     * that list takes it instead of adding one beside it. Null when the list holds anything else.
     */
    fun loneFallback(window: WindowID, isPrivate: Boolean, profile: ProfileID? = null): TabID? {
        var only: TabID? = null
        forEachTab(window, isPrivate, profile) {
            if (only != null || it.id !in fallbacks) return null
            only = it.id
        }
        return only
    }

    /** The tabs the user has in a list: none while it holds only its fallback ([loneFallback]). */
    fun userTabCount(window: WindowID, isPrivate: Boolean, profile: ProfileID? = null): Int =
        if (loneFallback(window, isPrivate, profile) == null) tabCount(window, isPrivate, profile) else 0

    /**
     * Shows a tab in a pane of its window and focuses that pane. Without [pane], a tab already on screen just gets focus; a tab of a split that
     * is not on screen brings its split; any other tab shows alone when a split is on screen (the split stays a pair, off screen), else in the
     * focused pane. With [pane], a tab already in the other pane trades places with what [pane] showed.
     *
     * [pickingProfile]: the user picked the tab in a list of its profile (the switcher), so the window may move to that profile. Otherwise a
     * regular tab of another profile than the window's is not shown: the window's profile changes only by an explicit pick.
     */
    fun select(id: TabID, pane: Int? = null, pickingProfile: Boolean = false): Unit = changing {
        val index = indexOfWindowWith(id)
        val entry = entriesByID[id]
        if (index < 0 || entry == null) return
        if (!pickingProfile && !entry.isPrivate && entry.profileID != windows[index].profileID) return
        show(id, pane, index)
        saveSession()
    }

    /**
     * Closes a tab. A pane that showed it shows the tab's opener when that is still open and not in the other pane, else the next tab, else the
     * previous one, else the start page. A half of the split on screen takes its pane with it: the other half fills the window.
     */
    fun close(id: TabID) = close(listOf(id))

    /** Closes tabs as one action: one recently closed batch, reopened together. */
    fun close(ids: List<TabID>): Unit = changing {
        if (closeTabs(ids).isNotEmpty()) saveSession()
    }

    /**
     * Removes a tab without a trace: no recently closed batch, nothing to reopen. For an empty tab whose New Tab was cancelled (its field
     * closed untouched) or that Leave Private replaced (docs/state-rules.md, principle 7). A pane that showed it is filled as for [close], or
     * left on the start page without [refillingPane].
     */
    fun discard(id: TabID, refillingPane: Boolean = true): Unit = changing {
        val index = indexOfWindowWith(id)
        val entry = entriesByID[id]
        if (index < 0 || entry == null) return
        val before = windows[index].panes
        remove(id, index)
        if (!refillingPane) clearRefilledPanes(index, before)
        clearOpeners(setOf(id))
        if (!entry.isPrivate) saveSession()
    }

    /**
     * Close All Tabs: every regular tab of one profile (the window's unless [profile] names another) except pinned ones, or every private tab,
     * as one batch that Reopen Closed Tab brings back. Panes that showed them show the start page. With [confirmed], only those of them: what
     * the question counted, never a tab that came since.
     */
    fun closeAllTabs(window: WindowID, isPrivate: Boolean = false, profile: ProfileID? = null, confirmed: List<TabID>? = null): Unit = changing {
        val index = windowIndex(window)
        if (index < 0) return
        var ids = tabsToClose(window, isPrivate, profile)
        if (confirmed != null) ids = HashSet(confirmed).let { named -> ids.filter { it in named } }
        if (ids.isEmpty()) return
        val before = windows[index].panes
        closeTabs(ids)
        clearRefilledPanes(index, before)
        saveSession()
    }

    /** The tabs that [closeAllTabs] would close. */
    fun tabsToClose(byCloseAllIn: WindowID, isPrivate: Boolean = false, profile: ProfileID? = null): List<TabID> {
        val ids = ArrayList<TabID>()
        forEachTab(byCloseAllIn, isPrivate, profile) { if (isPrivate || !keepsAsPinned(it)) ids += it.id }
        return ids
    }

    private fun keepsAsPinned(entry: TabEntry) = FixedChoices.closeAllKeepsPinnedTabs && entry.isPinned

    /**
     * The tabs Close Other Tabs on a tab keeps: the tabs of its entry ([entry]), so a split stays whole, its empty half too (the split is one
     * entry the user sees as one thing).
     */
    fun tabsKept(byCloseOthersOn: TabID): List<TabID> =
        (if (FixedChoices.closeOthersKeepsSplitPartner) entry(byCloseOthersOn)?.tabIDs else null) ?: listOf(byCloseOthersOn)

    /**
     * The tabs Close Other Tabs on a tab would close: the rest of its own list in its window (its mode, and a regular tab's profile), besides
     * the tabs it keeps ([tabsKept]). Pinned tabs stay, as for Close All. Never the other mode, another profile or another window.
     */
    fun otherTabs(closedByCloseOthersOn: TabID): List<TabID> {
        val entry = tabs[closedByCloseOthersOn] ?: return emptyList()
        val kept = tabsKept(closedByCloseOthersOn)
        val others = ArrayList<TabID>()
        forEachTab(windowOfTab[entry.id] ?: return emptyList(), entry.isPrivate, entry.profileID) {
            if (it.id !in kept && !keepsAsPinned(it)) others += it.id
        }
        return others
    }

    /**
     * Close Other Tabs: closes [otherTabs] as one batch that Reopen Closed Tab brings back whole (private tabs never come back). With
     * [confirmed], only those of them: what the menu counted and the question named, never a tab opened since. When the window showed only tabs
     * that closed, the kept tab takes it (with its split); a tab on screen that stays (the other mode's, a pinned one) stays. Returns the
     * closed ids.
     */
    fun closeOtherTabs(keeping: TabID, confirmed: List<TabID>? = null): List<TabID> = changing {
        val index = indexOfWindowWith(keeping)
        if (index < 0) return emptyList()
        var ids = otherTabs(keeping)
        if (confirmed != null) ids = HashSet(confirmed).let { named -> ids.filter { it in named } }
        if (ids.isEmpty()) return ids
        val before = windows[index].panes
        val closed = closeTabs(ids)
        clearRefilledPanes(index, before)
        if (before.any { it in closed } && windows[index].panes.all { it == null }) show(keeping, null, index)
        saveSession()
        ids
    }

    /**
     * Moves a tab within its list (its profile's tabs, or the private ones), so it sits at [to] in that list. Pinned tabs stay before unpinned
     * ones.
     */
    fun move(id: TabID, to: Int): Unit = changing {
        val index = indexOfWindowWith(id)
        val entry = entriesByID[id]
        if (index < 0 || entry == null) return
        val window = windows[index]
        if (entry.isPrivate) {
            setWindow(index, window.copy(privateTabIDs = reordered(window.privateTabIDs, entry, to)))
            return
        }
        // One profile's tabs move among their own places in the window's list; the other profiles' tabs keep theirs.
        val all = window.tabIDs
        val places = all.indices.filter { entriesByID[all[it]]?.profileID == entry.profileID }
        val mine = reordered(places.map { all[it] }, entry, to)
        val merged = ArrayList(all)
        places.forEachIndexed { at, place -> merged[place] = mine[at] }
        setWindow(index, window.copy(tabIDs = merged))
        saveSession()
    }

    /**
     * Moves a tab to index [to] of [among]: its list as a screen shows it, which may leave tabs out (empty tabs are never a card or a row). The
     * tab lands just before the shown tab that holds that place after the move, or just after the last shown one. Pinned tabs stay first.
     */
    fun move(id: TabID, to: Int, among: List<TabID>): Unit = changing {
        val entry = entriesByID[id] ?: return
        val without = tabs(windowOfTab[id] ?: return, entry.isPrivate, entry.profileID).map { it.id }.filter { it != id }
        val places = without.places()
        val others = among.filter { it != id && it in places }
        move(id, to = when {
            to in others.indices -> places.getValue(others[to])
            to >= others.size && others.isNotEmpty() -> places.getValue(others.last()) + 1
            else -> to
        })
    }

    private fun reordered(list: List<TabID>, entry: TabEntry, destination: Int): List<TabID> {
        val from = list.indexOf(entry.id)
        if (from < 0) return list
        val result = ArrayList(list)
        result.removeAt(from)
        var to = destination.coerceIn(0, result.size)
        if (!entry.isPrivate) pinnedCount(result).let { to = if (entry.isPinned) minOf(to, it) else maxOf(to, it) }
        result.add(to, entry.id)
        return result
    }

    // Profiles

    /** Whether [name] (cleaned) is another profile's name already, whatever its capitals and accents. */
    fun isProfileNameTaken(name: String, besides: ProfileID? = null): Boolean {
        checkOwner()
        val clean = Profile.cleanName(name) ?: return false
        return profiles.any { it.id != besides && isOneName(it.name, clean) }
    }

    /** Whether another profile fits (`FixedChoices.maxProfiles`). */
    val canAddProfile: Boolean get() = profiles.size < FixedChoices.maxProfiles

    /**
     * Adds a profile at the end of the list and returns its id; null when the name is empty or taken, or no more fit. It starts with no tabs;
     * nothing switches to it.
     */
    fun addProfile(named: String): ProfileID? = changing {
        val clean = Profile.cleanName(named)
        if (!canAddProfile || clean == null || isProfileNameTaken(clean)) return null
        val profile = Profile(name = clean)
        profiles = profiles + profile
        this.named += profile.id
        saveSession()
        profile.id
    }

    /** Renames a profile. Returns false when the name is empty or another profile's. */
    fun renameProfile(id: ProfileID, to: String): Boolean = changing {
        val index = profiles.indexOfFirst { it.id == id }
        val clean = Profile.cleanName(to)
        if (index < 0 || clean == null || isProfileNameTaken(clean, besides = id)) return false
        named += id
        if (sameText(profiles[index].name, clean)) return true
        profiles = profiles.replacing(index, Profile(id, clean))
        saveSession()
        true
    }

    /**
     * Profiles made or renamed on another device (sync): new ones join the end of the list (the limit is for making one here, not for the
     * user's own profiles from elsewhere), known ones take the name. Two profiles with one name (made on two devices before they synced) stay
     * two: the one with the larger id gets " 2", the same on every device. Returns whether anything changed.
     */
    fun applyRemoteProfiles(remote: List<Profile>): Boolean = changing {
        val merged = ArrayList(profiles)
        var changed = false
        for (incoming in remote) {
            val profile = Profile(incoming.id, Profile.cleanName(incoming.name) ?: continue)
            named += incoming.id
            deleted -= incoming.id
            val index = merged.indexOfFirst { it.id == incoming.id }
            if (index >= 0 && sameText(merged[index].name, profile.name)) continue
            if (index < 0) merged += profile else merged[index] = profile
            changed = true
        }
        changed = separateClashingNames(merged) || changed
        if (!changed) return false
        profiles = merged
        saveSession()
        true
    }

    /**
     * Deletes a profile and every tab of it: open ones (no recently closed batch: their data is gone), recently closed ones and archived ones.
     * Personal can't be deleted. Windows on the profile move to Personal, and a pane that showed one of its tabs shows Personal's most recent
     * tab, else the start page. Private tabs stay. Returns the open tabs removed, so the engine can drop them.
     */
    fun deleteProfile(id: ProfileID): List<TabID> = changing {
        if (id == Profile.defaultID || profile(id) == null) return emptyList()
        val removed = ArrayList<TabID>()
        for (index in windows.indices) {
            // Private tabs stay: they use the private session's store, never the profile's.
            val doomed = windows[index].tabIDs.filter { entriesByID[it]?.profileID == id }
            val wasShown = windows[index].panes.any { it != null && entriesByID[it]?.let { tab -> !tab.isPrivate && tab.profileID == id } == true }
            for (tab in doomed) remove(tab, index)
            removed += doomed
            if (windows[index].profileID == id) setWindow(index, windows[index].copy(profileID = Profile.defaultID))
            // Panes the deletion emptied show Personal's latest tab, else the start page. By what the panes show now, not by the places from
            // before: a pane may have gone with its tab.
            for (pane in windows[index].panes.indices) {
                val panes = windows[index].panes
                if (!wasShown || panes[pane] != null) continue
                val latest = tabs(windows[index].id, profile = Profile.defaultID).filter { it.id !in panes }.maxByOrNull { it.lastActiveAt }
                setWindow(index, windows[index].copy(panes = panes.replacing(pane, latest?.id)))
            }
            settleSplits(index)
        }
        clearOpeners(removed.toHashSet())
        recentlyClosed = batchesKeeping(recentlyClosed) { it.profileID != id && profile(it.profileID) != null }
        profiles = profiles.filter { it.id != id }
        named -= id
        deleted += id
        // Its archive goes too: open archive lists follow.
        archiveChanged()
        saveSession(TabChange.DeleteProfile(id))
        removed
    }

    /**
     * The newest recently closed batch of [profile]: what Reopen Closed Tab brings back there. A closed window's batch may hold several
     * profiles' tabs: it counts for each of them.
     */
    fun lastClosedBatch(profile: ProfileID): ClosedTabBatch? = recentlyClosed.lastOrNull { it.holds(profile) }

    private fun ClosedTabBatch.holds(profile: ProfileID) = tabs.any { it.entry.profileID == profile }

    /** Pins or unpins a regular tab. Pinning moves it to the end of the pinned tabs; unpinning to the start of the others. */
    fun setPinned(pinned: Boolean, id: TabID): Unit = changing {
        val entry = entriesByID[id] ?: return
        val index = indexOfWindowWith(id)
        if (entry.isPrivate || entry.isPinned == pinned || index < 0) return
        val others = windows[index].tabIDs.without(id)
        val boundary = pinnedCount(others)
        put(entry.copy(isPinned = pinned))
        setWindow(index, windows[index].copy(tabIDs = others.inserting(boundary, id)))
        saveSession()
    }

    /** The page's address and title, from the engine's tab, so they survive a relaunch and the archive can find them. */
    fun updatePage(id: TabID, url: String?, title: String?): Unit = changing {
        val entry = entriesByID[id] ?: return
        if (entry.url == url && sameText(entry.title, title)) return
        // Something loads in it: a tab of the user's now, never filled by Plain.
        if (url != null) {
            unmark(fallbacks, id)
            unmark(emptyHalves, id)
        }
        put(entry.copy(url = url, title = title))
        if (!entry.isPrivate) saveSession()
    }

    /** The tab's latest thumbnail file, from the engine. */
    fun setThumbnail(thumbnail: TabThumbnail?, id: TabID): Unit = changing {
        val entry = entriesByID[id] ?: return
        if (entry.thumbnail == thumbnail) return
        put(entry.copy(thumbnail = thumbnail))
        if (!entry.isPrivate) saveSession()
    }

    // Panes

    /**
     * Splits the window into two panes with [showing] in the new one, focused. A tab that was in the first pane moves, and the first pane shows
     * its neighbour. Does nothing when already split.
     */
    fun split(window: WindowID, showing: TabID?): Unit = changing {
        val index = windowIndex(window)
        if (index < 0 || windows[index].panes.size >= FixedChoices.maxPanesPerWindow) return
        if (showing != null) {
            if (windowOfTab[showing] != window) return
            // A split pairs one profile's tabs: a regular tab of another profile than the window's never opens a split, so it never moves the
            // window to its profile.
            val entry = entriesByID[showing]
            if (entry != null && !entry.isPrivate && entry.profileID != windows[index].profileID) return
        }
        val partner = windows[index].panes[0]
        setWindow(index, windows[index].let { it.copy(panes = it.panes + null) })
        if (showing != null) {
            show(showing, 1, index, refillVacated = true)
        } else if (partner != null) {
            // A split's empty pane is an empty tab of its partner's mode and profile.
            val empty = openEmptyHalf(partner, index)
            setWindow(index, windows[index].copy(panes = listOf(partner, empty), focusedPane = 1))
            settleSplits(index)
        } else {
            setWindow(index, windows[index].copy(focusedPane = 1))
        }
        saveSession()
    }

    /**
     * Closes a pane; its tab stays open. The remaining pane is focused. [touching]: the closed pane's tab counts as seen now (Close Pane); not
     * when the window leaves its mode, so the tab seen last in that mode stays the one the user was on.
     */
    fun closePane(pane: Int, window: WindowID, touching: Boolean = true): Unit = changing {
        val index = windowIndex(window)
        if (index < 0 || windows[index].panes.size < 2 || pane !in windows[index].panes.indices) return
        val before = windows[index]
        if (touching) before.panes[pane]?.let(::touch)
        // The pair on screen ends with its pane: both are tabs of their own again.
        val shown = before.shownSplit
        val left = before.panes[1 - pane]
        setWindow(index, before.copy(
            splits = if (shown == null) before.splits else before.splits.filter { it.id != shown.id }, panes = listOf(left), focusedPane = 0,
            // The remaining pane's tab decides the window's profile.
            profileID = profileShowing(left) ?: before.profileID,
        ))
        settleSplits(index)
        saveSession()
    }

    /** The pane touched last; shared bar buttons act on it, and its tab's profile is the window's. */
    fun focusPane(pane: Int, window: WindowID): Unit = changing {
        val index = windowIndex(window)
        if (index < 0 || pane !in windows[index].panes.indices || windows[index].focusedPane == pane) return
        val before = windows[index]
        setWindow(index, before.copy(focusedPane = pane, profileID = profileShowing(before.panes[pane]) ?: before.profileID))
        settleSplits(index)
        saveSession()
    }

    /** Swaps what the two panes show; focus follows its tab. */
    fun swapPanes(window: WindowID): Unit = changing {
        val index = windowIndex(window)
        if (index < 0 || windows[index].panes.size != 2) return
        setWindow(index, windows[index].let { it.copy(panes = it.panes.reversed(), focusedPane = 1 - it.focusedPane) })
        settleSplits(index)
        saveSession()
    }

    // Splits

    /**
     * Separate Tabs: the two tabs of a split are tabs of their own again. When the split is on screen the window shows its focused tab alone.
     */
    fun separate(split: UUID, window: WindowID): Unit = changing {
        val index = windowIndex(window)
        if (index < 0 || windows[index].splits.none { it.id == split }) return
        var changed = windows[index].let { it.copy(splits = it.splits.filter { other -> other.id != split }) }
        if (windows[index].shownSplit?.id == split) {
            changed.panes[1 - changed.focusedPane]?.let(::touch)
            changed = changed.copy(panes = listOf(changed.selectedTabID), focusedPane = 0)
        }
        setWindow(index, changed)
        settleSplits(index)
        saveSession()
    }

    /**
     * Makes [left] and [right] one split, [right] placed right after [left] in their list, so the pair stands where [left] was (a tab dragged
     * onto another's row in the sidebar joins it; also the undo of Separate Tabs). [show]: the split takes the screen now with the [focused]
     * half (0 left, 1 right) focused; otherwise it is an entry off screen (rule 3 of `settleSplits` still brings it when one of them is on
     * screen). Refused (false) when the two can't be a split (one tab, another window, another mode or profile), one of them is in a split
     * already, or they are another profile's than the window's.
     *
     * [id]: the split's identity, kept when a split moves to another store ([adoptPrivateTabs]), so a menu opened on it still acts on it.
     */
    fun pair(
        left: TabID, right: TabID, focused: Int, window: WindowID, show: Boolean, id: UUID = UUID.randomUUID(),
    ): Boolean = changing {
        val index = windowIndex(window)
        if (index < 0 || !canPair(left, right, window)) return false
        val entry = entriesByID.getValue(left)
        if (windows[index].split(left) != null || windows[index].split(right) != null) return false
        if (!entry.isPrivate && entry.profileID != windows[index].profileID) return false
        if (entry.isPinned == entriesByID.getValue(right).isPinned) {
            val others = listIn(index, entry.isPrivate).without(right)
            val at = others.indexOf(left)
            if (at >= 0) setList(index, entry.isPrivate, others.inserting(at + 1, right))
        }
        // A tab Plain made to fill the window is the user's once it shares the screen with another.
        unmark(fallbacks, left)
        unmark(fallbacks, right)
        val half = if (focused == 1) 1 else 0
        setWindow(index, windows[index].let { it.copy(splits = it.splits + TabSplit(id, listOf(left, right), half)) })
        if (show) {
            val focusedTab = if (half == 1) right else left
            endFallbacks(focusedTab, index)
            for (old in windows[index].panes) if (old != null && old != left && old != right) touch(old)
            setWindow(index, windows[index].copy(panes = listOf(left, right), focusedPane = half))
            touch(if (half == 1) left else right)
            touch(focusedTab)
        }
        settleSplits(index)
        saveSession()
        true
    }

    /**
     * Private tabs a window had before the saved session was read, put back in [into]: the store read from disk never holds them ([from] is the
     * store of that first moment, [of] its window). They come back whole (opener, dates) in their order with their splits whole, and the
     * private tab that was on screen shows again (its split with it, that half focused). Pairing waits until every tab is in, as a split needs
     * both of its halves. [homes]: a tab named there goes to that window instead, when it is in this store and the tab was neither on screen
     * nor in a split.
     */
    fun adoptPrivateTabs(of: WindowID, from: TabStore, into: WindowID, homes: Map<TabID, WindowID> = emptyMap()): Unit = changing {
        val early = from.window(of) ?: return
        if (windowIndex(into) < 0) return
        val held = early.panes.filterNotNull() + early.splits.flatMap { it.tabs }
        for (entry in from.tabs(of, isPrivate = true)) {
            val home = homes[entry.id]?.takeIf { entry.id !in held && windowIndex(it) >= 0 }
            restorePrivateTabs(listOf(entry), home ?: into)
        }
        for (split in early.splits) {
            if (split.tabs.size != 2 || split.tabs.any { from.tabs[it]?.isPrivate != true }) continue
            pair(split.tabs[0], split.tabs[1], split.focused, into, show = false, id = split.id)
        }
        val shown = early.selectedTabID ?: return
        if (from.tabs[shown]?.isPrivate == true && shown in entriesByID) select(shown)
    }

    /**
     * Takes an earlier store's empty halves for its tabs this store holds (a store that took over from it): a new store counts every empty tab
     * of a split on screen as one, which an empty tab the user paired is not, and none off screen, which a split's empty half off screen still
     * is.
     */
    fun keepEmptyHalves(of: TabStore): Unit = changing {
        val theirs = of.emptyHalfTabIDs
        for (id in of.tabs.keys) {
            val entry = entriesByID[id] ?: continue
            if (id in theirs && entry.url == null) mark(emptyHalves, id) else unmark(emptyHalves, id)
        }
    }

    /**
     * Private tabs a relaunch brings back, at the end of [window]'s private list (the first window when it is gone), in their order, off
     * screen: a launch is never private. A tab already in the store stays as it is.
     */
    fun restorePrivateTabs(entries: List<TabEntry>, window: WindowID): Unit = changing {
        val index = maxOf(windowIndex(window), 0)
        val added = ArrayList<TabID>()
        for (entry in entries) {
            if (!entry.isPrivate || entry.id in entriesByID) continue
            put(entry)
            windowOfTab[entry.id] = windows[index].id
            added += entry.id
        }
        if (added.isNotEmpty()) setList(index, true, windows[index].privateTabIDs + added)
    }

    /** Swap Sides for a split, on screen (as [swapPanes]) or not. */
    fun swapSplit(split: UUID, window: WindowID): Unit = changing {
        val index = windowIndex(window)
        val position = if (index < 0) -1 else windows[index].splits.indexOfFirst { it.id == split }
        if (position < 0) return
        val before = windows[index]
        if (before.shownSplit?.id == split) return swapPanes(window)
        val swapped = before.splits[position].let { it.with(it.tabs.reversed(), 1 - it.focused) }
        setWindow(index, seated(swapped, before.copy(splits = before.splits.replacing(position, swapped))))
        saveSession()
    }

    /**
     * Moves a split's two tabs together so they sit at index [to] of [among] (their list as a screen shows it, as in [move]), left then right.
     * A pinned half and an unpinned one each stay in their own part of the list.
     */
    fun moveSplit(split: UUID, window: WindowID, to: Int, among: List<TabID>): Unit = changing {
        val pair = window(window)?.splits?.firstOrNull { it.id == split }?.tabs ?: return
        if (pair.size != 2) return
        val others = among.filter { it !in pair }
        move(pair[0], to, others)
        // Right after its partner, wherever the pinned bound let that land.
        val place = to.coerceIn(0, others.size)
        move(pair[1], place + 1, others.inserting(place, pair[0]))
    }

    /**
     * Keeps `splits` and `panes` in step after any change of either (one place for the rules). Running it again changes nothing.
     * 1. A split is two different tabs of this window, of one mode (both private or both regular) and, when regular, one profile, each in one
     *    split only; any other is gone.
     * 2. Two tabs on screen are a split, in pane order, and sit together in the list; a split either was in before is gone. Tabs that can't be a
     *    split (rule 1) never share the screen: the focused one stays.
     * 3. A tab on screen whose split is not on screen brings it: the panes become that split (the tab a closed tab hands its pane to, a reopened
     *    tab).
     */
    private fun settleSplits(index: Int) {
        var window = windows[index]
        closeSteps += window.splits.size
        if (window.splits.isNotEmpty()) {
            val used = HashSet<TabID>()
            val ids = HashSet<UUID>()
            val valid = window.splits.filter { split ->
                val holds = split.tabs.size == 2 && canPair(split.tabs[0], split.tabs[1], window.id) && split.tabs.none { it in used } &&
                    ids.add(split.id)
                if (holds) used += split.tabs
                holds
            }
            if (valid.size != window.splits.size) window = window.copy(splits = valid)
        }
        if (window.panes.size == 2) {
            val left = window.panes[0]
            val right = window.panes[1]
            if (left != null && right != null) {
                val position = window.splits.indexOfFirst { left in it.tabs && right in it.tabs }
                window = if (!canPair(left, right, window.id)) {
                    window.copy(panes = listOf(window.selectedTabID), focusedPane = 0)
                } else if (position >= 0) {
                    withSplit(window, position, window.splits[position].with(window.panes.requireNoNulls(), window.focusedPane))
                } else {
                    val split = TabSplit(tabs = listOf(left, right), focused = window.focusedPane)
                    seated(split, window.copy(splits = window.splits.filter { left !in it.tabs && right !in it.tabs } + split))
                }
            } else if (left == null && right == null) {
                // Two start pages side by side are one start page.
                window = window.copy(panes = TabWindow.startPage, focusedPane = 0)
            }
        }
        if (window.splits.isNotEmpty() && window.shownSplit == null) {
            val id = window.selectedTabID?.takeIf { window.split(it) != null } ?: window.panes.firstOrNull { it != null && window.split(it) != null }
            if (id != null) {
                val position = window.splits.indexOfFirst { id in it.tabs }
                val split = window.splits[position].let { it.with(focused = it.tabs.indexOf(id)) }
                window = withSplit(window.copy(panes = split.tabs, focusedPane = split.focused), position, split)
            }
        }
        setWindow(index, window)
    }

    private fun withSplit(window: TabWindow, position: Int, split: TabSplit): TabWindow =
        seated(split, if (window.splits[position] === split) window else window.copy(splits = window.splits.replacing(position, split)))

    /**
     * Whether two tabs may be a split: different tabs of the window, both private or both regular, and two regular ones of one profile (one
     * window is signed in as one person).
     */
    private fun canPair(left: TabID, right: TabID, window: WindowID): Boolean {
        if (left == right || windowOfTab[left] != window || windowOfTab[right] != window) return false
        val a = entriesByID[left] ?: return false
        val b = entriesByID[right] ?: return false
        return a.isPrivate == b.isPrivate && (a.isPrivate || a.profileID == b.profileID)
    }

    /**
     * Whether [tab] may share the screen with the tab on screen in the window's focused pane as one split: Open in Other Pane offers only these
     * (one mode, one profile).
     */
    fun canPairWithShown(tab: TabID, window: WindowID): Boolean {
        val shown = selectedTabID(window) ?: return tab in entriesByID
        return shown == tab || canPair(shown, tab, window)
    }

    /**
     * A new empty tab for a split's empty half: [partner]'s mode and profile, right after it in the list (with [before], right before it), not
     * shown yet. The caller puts it in its pane.
     */
    private fun openEmptyHalf(partner: TabID, index: Int, before: Boolean = false): TabID {
        val beside = entriesByID[partner]
        val isPrivate = beside?.isPrivate == true
        val entry = TabEntry(isPrivate = isPrivate, profileID = beside?.profileID ?: windows[index].profileID, createdAt = now())
        put(entry)
        made += entry.id
        windowOfTab[entry.id] = windows[index].id
        mark(emptyHalves, entry.id)
        val list = listIn(index, isPrivate)
        val at = list.indexOf(partner)
        val place = if (at < 0) list.size else if (before) at else at + 1
        insertInList(index, isPrivate, entry.id, if (isPrivate) place else maxOf(place, pinnedCount(list)))
        return entry.id
    }

    /**
     * The window with a split's tabs next to each other in their list, left then right, at the place of the first of them: Separate Tabs then
     * parts the entry in place, and the switcher shows them as neighbours. Not a pinned tab with an unpinned one: each stays in its own part of
     * the list.
     */
    private fun seated(split: TabSplit, window: TabWindow): TabWindow {
        if (split.tabs.size != 2) return window
        val left = entriesByID[split.tabs[0]] ?: return window
        val right = entriesByID[split.tabs[1]] ?: return window
        if (left.isPinned != right.isPinned || (!left.isPrivate && left.profileID != right.profileID)) return window
        val list = if (left.isPrivate) window.privateTabIDs else window.tabIDs
        val first = list.indexOf(left.id)
        val second = list.indexOf(right.id)
        closeSteps += list.size
        if (first < 0 || second < 0 || second == first + 1) return window
        val result = list.filterTo(ArrayList(list.size)) { it != left.id && it != right.id }
        result.addAll(minOf(first, second, result.size), split.tabs)
        return if (left.isPrivate) window.copy(privateTabIDs = result) else window.copy(tabIDs = result)
    }

    /**
     * After tabs closed with "panes that showed them show the start page": a pane now showing a tab that was not on screen before (the tab a
     * closed one handed its pane to) is emptied. A tab that was on screen and stays open keeps its pane.
     */
    private fun clearRefilledPanes(index: Int, before: List<TabID?>) {
        val panes = windows[index].panes.map { if (it in before) it else null }
        // A refill may have brought a whole split: one start-page pane is enough.
        setWindow(index, if (panes.all { it == null }) windows[index].copy(panes = TabWindow.startPage, focusedPane = 0) else windows[index].copy(panes = panes))
        settleSplits(index)
    }

    // Recently closed

    /**
     * Reopens the last closed batch (of [profile], when given) where it was: after the tab that preceded it when that is still open, else at its
     * old index. Tabs that were on screen show again, else the first. Returns the reopened ids in order. With [window], that profile's last
     * batch closed in the window comes first; tabs whose window is gone come back in [window].
     */
    fun reopenLastClosed(profile: ProfileID? = null, window: WindowID? = null): List<TabID> = changing {
        // A closed window's batch may hold several profiles' tabs: it is a batch of each of them.
        fun isCandidate(batch: ClosedTabBatch) = profile == null || batch.holds(profile)
        val mine = if (window == null) null else recentlyClosed.lastOrNull { isCandidate(it) && it.tabs.any { tab -> tab.windowID == window } }
        val batch = mine ?: recentlyClosed.lastOrNull(::isCandidate) ?: return emptyList()
        reopenClosed(batch.id, fallbackWindow = window, profile = profile)
    }

    /** Whether a closed batch holds a tab of a profile (a closed window's batch may hold several profiles' tabs; any other holds one's). */
    fun closedBatch(batchID: UUID, holds: ProfileID): Boolean = recentlyClosed.lastOrNull { it.id == batchID }?.holds(holds) == true

    /**
     * Reopens one closed batch, as [reopenLastClosed] does, wherever it is in the stack: a Reopen offer brings back exactly the close it was
     * made for. Nothing when that batch is gone. [fallbackWindow] takes tabs whose window is gone (default: the first window).
     *
     * [profile]: only a batch of that profile comes back; another profile's stays on the stack, so an undo never moves the window to a profile
     * the user did not pick. Its tabs show only in a window of their profile; anywhere else, or with [inBackground] (the switcher's Reopen in
     * another profile's list), they come back to their list without showing: opening the card there is the pick.
     */
    fun reopenClosed(
        batchID: UUID, fallbackWindow: WindowID? = null, profile: ProfileID? = null, inBackground: Boolean = false,
    ): List<TabID> = changing {
        val batch = recentlyClosed.lastOrNull { it.id == batchID } ?: return emptyList()
        if (profile != null && !batch.holds(profile)) return emptyList()
        recentlyClosed = recentlyClosed.filter { it !== batch }
        val date = now()
        val fallback = maxOf(if (fallbackWindow == null) 0 else windowIndex(fallbackWindow), 0)
        val reopened = LinkedHashSet<TabID>()
        var toShow: List<ClosedTab> = emptyList()
        for (closed in batch.tabs) {
            val entry = closed.entry
            if (entry.id in entriesByID) continue
            val index = windowIndex(closed.windowID).let { if (it < 0) fallback else it }
            val list = windows[index].tabIDs
            val previous = if (closed.previousTabID == null) -1 else list.indexOf(closed.previousTabID)
            val place = if (previous >= 0) previous + 1 else minOf(closed.index, list.size)
            val pinned = pinnedCount(list)
            put(entry.copy(lastActiveAt = date))
            windowOfTab[entry.id] = windows[index].id
            insertInList(index, false, entry.id, if (entry.isPinned) minOf(place, pinned) else maxOf(place, pinned))
            reopened += entry.id
            if (closed.pane != null) toShow = toShow + closed
        }
        val focusedHalf = reopenSplits(batch, reopened)
        // Openers are checked once the whole batch is back: a child may come before its opener.
        for (id in reopened) {
            val entry = entriesByID[id] ?: continue
            if (entry.openerID != null && entry.openerID !in entriesByID) put(entry.copy(openerID = null))
        }
        // A tab shows only in a window of its profile: a reopen never moves a window to another profile.
        fun showable(closed: ClosedTab): Boolean {
            val index = indexOfWindowWith(closed.entry.id)
            return !inBackground && index >= 0 && (closed.entry.isPrivate || windows[index].profileID == closed.entry.profileID)
        }
        fun back(closed: ClosedTab) = closed.entry.id in reopened && showable(closed)
        toShow = toShow.filter(::showable)
        // The profile asked for comes first: a closed window's batch reopened from a list of one of its profiles shows a tab of that profile.
        if (profile != null && toShow.none { it.entry.profileID == profile }) {
            batch.tabs.firstOrNull { it.entry.profileID == profile && back(it) }?.let { toShow = listOf(it) }
        }
        if (toShow.isEmpty()) toShow = listOfNotNull(batch.tabs.firstOrNull(::back))
        // The focused one last. A half of a split closed whole brings its split (`show`); any other tab shows as a tab chosen by hand, never into
        // a pane beside a page it was not paired with.
        for (closed in toShow.sortedBy { it.wasFocused }) {
            // A half shows its split with the split's own focused half focused.
            val id = focusedHalf[closed.entry.id] ?: closed.entry.id
            val index = indexOfWindowWith(id)
            if (index >= 0) show(id, null, index, alone = true)
        }
        saveSession()
        reopened.toList()
    }

    /**
     * Splits closed whole are splits again, before anything shows (a tab shown brings its split). Each comes back with the half that was its own
     * focus, parked or on screen; a batch saved before that was recorded falls back to the window's focus, then the left half. Returns the
     * focused half for each half.
     */
    private fun reopenSplits(batch: ClosedTabBatch, reopened: Set<TabID>): Map<TabID, TabID> {
        val focusedHalf = HashMap<TabID, TabID>()
        for ((splitID, halves) in batch.tabs.filter { it.splitID != null }.groupBy { it.splitID!! }) {
            val sides = halves.sortedBy { it.splitSide ?: 0 }.map { it.entry.id }
            val index = indexOfWindowWith(sides[0])
            if (sides.size != 2 || index < 0 || !sides.all { it in reopened }) continue
            val marked = halves.firstOrNull { it.splitFocused } ?: halves.firstOrNull { it.wasFocused }
            val focused = if (marked == null) 0 else sides.indexOf(marked.entry.id)
            setWindow(index, windows[index].let { it.copy(splits = it.splits + TabSplit(splitID, sides, focused)) })
            for (side in sides) focusedHalf[side] = sides[focused]
            settleSplits(index)
        }
        return focusedHalf
    }

    fun clearRecentlyClosed(): Unit = changing {
        if (recentlyClosed.isEmpty()) return
        recentlyClosed = emptyList()
        saveSession()
    }

    // Archive

    /**
     * Moves tabs not opened for [after]'s interval to the archive: never pinned tabs, tabs on screen, private tabs or tabs the engine reports in
     * use ([isTabInUse]). Returns the archived ids; the shell drops their engine tabs but keeps their state files, so a restored tab comes back
     * where it was. Run it at launch and on each return to the front. The due check runs away from the store's thread; the store changes on it.
     *
     * [room]: how many tabs the archive can still take (`archivedTabLimit` minus what it holds). Past it the archive would drop its oldest tabs,
     * so only the longest idle [room] tabs move now and the rest wait for a pass with room.
     */
    suspend fun archiveIdle(after: ArchiveAfter, room: Int = Int.MAX_VALUE): List<TabID> {
        checkOwner()
        if (after.interval == null) return emptyList()
        val date = now()
        val candidates = ArrayList<TabEntry>()
        for (window in windows) for (id in window.tabIDs) {
            // An empty tab stays open: archived, it would bring nothing back.
            val entry = entriesByID[id] ?: continue
            if (entry.url != null && !entry.isPinned && !entry.isPrivate && id !in window.panes) candidates += entry
        }
        if (candidates.isEmpty()) return emptyList()
        // Oldest first, so a pass that has room for only some archives the longest idle.
        val due = background.run { candidates.filter { after.isDue(it.lastActiveAt, date) }.sortedBy { it.lastActiveAt }.map { it.id } }
        return if (due.isEmpty() || room <= 0) emptyList() else archive(due, after, date, room)
    }

    private fun archive(due: List<TabID>, after: ArchiveAfter, date: Instant, room: Int): List<TabID> = changing {
        // The store may have changed meanwhile: check every rule again.
        val visible = visibleTabIDs
        val archived = ArrayList<TabEntry>()
        for (id in due) {
            // The room counts tabs that moved, not tabs tried: a busy one does not use a slot.
            if (archived.size >= room) break
            val entry = entriesByID[id] ?: continue
            if (entry.isPrivate || entry.isPinned || id in visible || !after.isDue(entry.lastActiveAt, date) || isTabInUse(id)) continue
            val index = indexOfWindowWith(id)
            if (index < 0) continue
            remove(id, index)
            archived += entry
        }
        if (archived.isEmpty()) return emptyList()
        for (entry in archived) {
            unannounced.merge(entry.profileID, 1, Int::plus)
            leftArchive -= entry.id
        }
        clearOpeners(archived.mapTo(HashSet()) { it.id })
        archiveChanged()
        saveSession(TabChange.Archive(archived, date))
        archived.map { it.id }
    }

    /**
     * Closes empty tabs not opened for [after]'s interval, with no trace (no batch, no archive row: archived, an empty tab would bring nothing
     * back). Runs with each archive pass, so an empty tab left behind (by a gone window, a New Tab never used) leaves the list as the pages
     * around it leave for the archive, instead of staying for good. The same rules as the archive: never pinned or private tabs, tabs on screen,
     * tabs the engine reports in use, or one with a load waiting; nor a split's empty half, which stays with its split (state rules,
     * principle 7). Returns the closed ids, for the shell to drop their engine tabs.
     */
    fun closeIdleEmptyTabs(after: ArchiveAfter): List<TabID> = changing {
        if (after.interval == null) return emptyList()
        val date = now()
        val closed = ArrayList<TabID>()
        for (index in windows.indices) {
            val window = windows[index]
            val idle = window.tabIDs.filter { id ->
                val entry = entriesByID[id]
                entry != null && entry.url == null && !entry.isPinned && !entry.isPrivate && id !in window.panes && isUntouchedEmpty(id) &&
                    window.split(id) == null && after.isDue(entry.lastActiveAt, date) && !isTabInUse(id)
            }
            if (idle.isEmpty()) continue
            // In one pass, not one list scan per tab: a list may have piled up hundreds of them.
            val gone = idle.toHashSet()
            setWindow(index, window.copy(tabIDs = window.tabIDs.filter { it !in gone }))
            idle.forEach(::drop)
            closed += idle
        }
        if (closed.isEmpty()) return closed
        clearOpeners(closed.toHashSet())
        saveSession()
        closed
    }

    /**
     * How many of [profile]'s tabs the archive passes moved since the switcher last said so, and clears it: the switcher's notice shows once per
     * pass, however often it opens after.
     */
    fun takeArchiveNotice(profile: ProfileID): Int {
        checkOwner()
        return unannounced.remove(profile) ?: 0
    }

    /**
     * Brings an archived tab back as an open tab at the end of the window's list, shown unless [inBackground].
     *
     * A tab leaves the archive once. Restored again (two windows' lists read before it left), it stays where it is: shown here when it is in
     * [window] (any window when null), else untouched, for its own window to show ([windowID]). One deleted, or restored and closed since, comes
     * back as nothing: returns null. So does one whose row a prune or a clear took (by [archivedAt], the row's), or whose profile was deleted.
     */
    fun restoreArchived(
        archived: TabEntry, archivedAt: Instant? = null, window: WindowID? = null, inBackground: Boolean = false,
    ): TabID? = changing {
        val id = archived.id
        if (id in entriesByID) {
            if (!inBackground && (window == null || windowOfTab[id] == window)) select(id)
            return id
        }
        if (id in leftArchive) return null
        if (archivedAt != null) {
            if (prunedBefore.let { it != null && archivedAt < it } || clearedAt.let { it != null && archivedAt <= it }) return null
        }
        // Its own profile's tab again; a deleted profile's archive went with it.
        if (profile(archived.profileID) == null) return null
        val index = maxOf(if (window == null) 0 else windowIndex(window), 0)
        put(archived.copy(openerID = null, isPinned = false, isPrivate = false, lastActiveAt = now()))
        windowOfTab[id] = windows[index].id
        insertInList(index, false, id, windows[index].tabIDs.size)
        if (!inBackground) show(id, null, index)
        leftArchive += id
        archiveChanged()
        saveSession(TabChange.Unarchive(listOf(id)))
        id
    }

    /** Deletes archived tabs for good. */
    fun deleteArchived(ids: List<TabID>): Unit = changing {
        // The writer reads the list later, on its own thread.
        val gone = ids.toList()
        if (gone.isEmpty()) return
        leftArchive += gone
        persistence?.enqueue(TabChange.DeleteArchived(gone))
        archiveChanged()
    }

    /**
     * Archived tabs clear themselves `FixedChoices.archivedTabLifetime` after they moved there, in every profile; their pages stay in History.
     * The shell runs it with each archive pass (launch, each return) and when the app leaves the front; the delete is written on the writer's
     * thread, after every change before it.
     */
    fun pruneArchive(): Unit = changing {
        val cutoff = now() - FixedChoices.archivedTabLifetime
        prunedBefore = maxOf(prunedBefore ?: cutoff, cutoff)
        persistence?.enqueue(TabChange.PruneArchive(cutoff))
        archiveChanged()
    }

    /** Deletes the whole archive (Clear History and Data). */
    fun clearArchive(): Unit = changing {
        clearedAt = now()
        persistence?.enqueue(TabChange.DeleteArchived(null))
        archiveChanged()
    }

    private fun archiveChanged() {
        archiveRevision++
        recorder?.archive = true
    }

    // Persistence

    /**
     * Writes the session as it is now, with no change behind it: after a load that took in tabs opened before it, so they never wait for a later
     * change to be written.
     */
    fun save() {
        checkOwner()
        saveSession()
    }

    /** Writes every change so far. Call it when the app leaves the front. */
    suspend fun flush() {
        checkOwner()
        persistence?.flush()
    }

    /** What persistence stores: windows, regular tabs and the recently closed stack. Nothing private ([savedSession]). */
    val session: TabSession get() = savedSession(windows, entriesByID, recentlyClosed, profiles)

    /** [archive]: what the archive gets or loses by the same act. A tab is never in both, or in neither. */
    private fun saveSession(archive: TabChange? = null) {
        persistence?.enqueue(listOfNotNull(archive, TabChange.Session(session)), ended.toSet())
        ended.clear()
    }

    // State: every write goes through these, so nothing changes unseen.

    private fun put(entry: TabEntry) {
        val before = entriesByID.put(entry.id, entry)
        recorder?.tab(entry.id, before)
    }

    /** Forgets a tab: its entry, its window and its marks. Its lists and panes are the caller's. */
    private fun drop(id: TabID) {
        unmark(fallbacks, id)
        unmark(emptyHalves, id)
        val before = entriesByID.remove(id) ?: return
        if (!before.isPrivate) ended += id
        windowOfTab.remove(id)
        recorder?.tab(id, before)
    }

    private fun mark(marks: HashSet<TabID>, id: TabID) {
        if (marks.add(id)) recorder?.emptyMarks = true
    }

    private fun unmark(marks: HashSet<TabID>, id: TabID) {
        if (marks.remove(id)) recorder?.emptyMarks = true
    }

    private fun setWindow(index: Int, window: TabWindow) {
        val before = windows[index]
        if (before === window) return
        recorder?.window(window.id, before)
        windows = windows.replacing(index, window)
    }

    private fun insertWindow(index: Int, window: TabWindow) {
        recorder?.window(window.id, null)
        windows = windows.inserting(index, window)
    }

    private fun removeWindow(index: Int) {
        recorder?.window(windows[index].id, windows[index])
        windows = windows.filterIndexed { at, _ -> at != index }
    }

    private fun listIn(index: Int, isPrivate: Boolean): List<TabID> = windows[index].let { if (isPrivate) it.privateTabIDs else it.tabIDs }

    private fun setList(index: Int, isPrivate: Boolean, list: List<TabID>) =
        setWindow(index, windows[index].let { if (isPrivate) it.copy(privateTabIDs = list) else it.copy(tabIDs = list) })

    private fun insertInList(index: Int, isPrivate: Boolean, id: TabID, place: Int) =
        setList(index, isPrivate, listIn(index, isPrivate).inserting(place, id))

    private fun windowIndex(id: WindowID): Int {
        val all = windows
        for (index in all.indices) {
            closeSteps++
            if (all[index].id == id) return index
        }
        return -1
    }

    /** The place of the window a tab is in; -1 for a tab not open. */
    private fun indexOfWindowWith(id: TabID): Int = windowIndex(windowOfTab[id] ?: return -1)

    private fun pinnedCount(list: List<TabID>): Int {
        var count = 0
        while (count < list.size && entriesByID[list[count]]?.isPinned == true) count++
        return count
    }

    private fun pinnedFirst(list: List<TabID>): List<TabID> {
        val (pinned, others) = list.partition { entriesByID[it]?.isPinned == true }
        return if (pinned.isEmpty()) list else pinned + others
    }

    /** The profile a window takes for showing this tab; null for a private tab or none, which change nothing. */
    private fun profileShowing(id: TabID?): ProfileID? = id?.let { entriesByID[it] }?.let { if (it.isPrivate) null else it.profileID }

    /** Stamps a tab as seen now (it is leaving the screen or arriving on it). */
    private fun touch(id: TabID) {
        put((entriesByID[id] ?: return).copy(lastActiveAt = now()))
    }

    // Showing

    /**
     * Puts a tab in a pane of its window and focuses it. When the tab is already in the other pane, the two panes trade tabs, unless
     * [refillVacated], which fills the vacated pane with a neighbour instead (a split moving the tab over). [alone]: a tab without a split takes
     * the whole window even beside a start-page pane (a reopened tab never pairs with a page it was not closed with).
     */
    private fun show(id: TabID, pane: Int?, index: Int, refillVacated: Boolean = false, alone: Boolean = false) {
        val ended = endFallbacks(id, index)
        place(id, pane, index, refillVacated, alone)
        dropFallbacksLeftBehind(ended, index)
        settleSplits(index)
    }

    private fun place(id: TabID, pane: Int?, index: Int, refillVacated: Boolean, alone: Boolean) {
        val window = windows[index]
        val profile = profileShowing(id) ?: window.profileID
        val current = window.panes.indexOf(id)
        if (pane == null && current < 0) {
            val split = window.split(id)
            val half = window.selectedTabID
            val other = if (window.panes.size == 2) window.panes[1 - window.focusedPane] else null
            // A tab of no split chosen while the focused pane shows the split's empty half (the empty tab Plain made, untouched): it takes that
            // half's place, and the empty half goes with no trace, as a chosen tab filled the empty pane before. Not a tab that can't share the
            // screen with the other half (another mode or profile): that one shows alone and the split stays an entry, its other half untouched.
            if (!alone && split == null && half != null && other != null && half in emptyHalves && entriesByID[half]?.url == null &&
                !isLoadWaiting(half) && canPair(other, id, window.id)
            ) {
                removeEmptyTab(half, index)
                setWindow(index, windows[index].copy(panes = window.panes.replacing(window.focusedPane, id), profileID = profile))
                touch(id)
                return
            }
            // An ordinary choice of a tab that is not on screen: a tab with a split brings its split; any other tab shows alone while a split is
            // on screen (the split stays a pair).
            if (split != null || (window.panes.size == 2 && (alone || null !in window.panes))) {
                for (old in window.panes) if (old != null && split?.tabs?.contains(old) != true) touch(old)
                val panes = split?.tabs ?: listOf(id)
                setWindow(index, window.copy(panes = panes, focusedPane = panes.indexOf(id), profileID = profile))
                touch(id)
                return
            }
        }
        // Without a pane, a tab already on screen keeps its pane, which gets focus.
        val target = if (pane != null && pane in window.panes.indices) pane else if (current >= 0) current else window.focusedPane
        if (current >= 0 && current != target && refillVacated) {
            val moved = window.copy(panes = window.panes.replacing(target, id).replacing(current, null))
            setWindow(index, moved)
            val entry = entriesByID.getValue(id)
            // Never a tab of another split: taking it would undo that split unasked. With no other tab to take it, the vacated pane is an empty
            // tab: a split's empty pane is a tab, never null.
            val refill = replacement(listIn(index, entry.isPrivate).indexOf(id), moved, null, entry.isPrivate, entry.profileID, skippingSplits = true)
                ?: openEmptyHalf(id, index, before = true)
            setWindow(index, windows[index].copy(panes = moved.panes.replacing(current, refill), focusedPane = target, profileID = profile))
        } else if (current >= 0) {
            val panes = if (current == target) window.panes else window.panes.reversed()
            setWindow(index, window.copy(panes = panes, focusedPane = target, profileID = profile))
        } else {
            window.panes[target]?.let(::touch)
            setWindow(index, window.copy(panes = window.panes.replacing(target, id), focusedPane = target, profileID = profile))
        }
        touch(id)
    }

    /**
     * Takes an empty half (or any untouched empty tab Plain lets go: a fallback another tab replaced, a gone window's empty tab) out of its list
     * and its split without a trace (no batch: nothing to reopen). Its pane is left for the caller to fill.
     */
    private fun removeEmptyTab(id: TabID, index: Int) {
        val entry = entriesByID[id] ?: return
        setList(index, entry.isPrivate, listIn(index, entry.isPrivate).without(id))
        if (windows[index].split(id) != null) setWindow(index, windows[index].let { it.copy(splits = it.splits.filter { split -> id !in split.tabs }) })
        drop(id)
        clearOpeners(setOf(id))
    }

    /**
     * Another tab of a fallback's list shows: the fallback stops being one ([fallbackTabIDs]). Returns those that stopped, for
     * [dropFallbacksLeftBehind].
     */
    private fun endFallbacks(besides: TabID, index: Int): List<TabID> {
        val entry = entriesByID[besides]
        if (fallbacks.isEmpty() || entry == null) return emptyList()
        val ended = listIn(index, entry.isPrivate).filter {
            it != besides && it in fallbacks && (entry.isPrivate || entriesByID[it]?.profileID == entry.profileID)
        }
        ended.forEach { unmark(fallbacks, it) }
        return ended
    }

    /**
     * The fallbacks [endFallbacks] ended that are off screen now, still empty: another tab took their place, so they go with no trace (no batch:
     * nothing to reopen), as New Tab and arriving content take a fallback instead of adding beside it. Left in the list, each was a New Tab the
     * user never opened, written down and kept for good (the archive leaves empty tabs open). One still on screen (the other pane) or with a
     * load waiting stays, as an ordinary empty tab.
     */
    private fun dropFallbacksLeftBehind(ended: List<TabID>, index: Int) {
        for (id in ended) if (isUntouchedEmpty(id) && id !in windows[index].panes) removeEmptyTab(id, index)
    }

    /**
     * A tab with nothing in it and nothing on its way: no address, no load waiting, and nothing in its engine tab the store has not heard of yet
     * ([holdsContent]).
     */
    fun isUntouchedEmpty(id: TabID): Boolean {
        checkOwner()
        val entry = entriesByID[id] ?: return false
        return entry.url == null && !isLoadWaiting(id) && !holdsContent(id)
    }

    // Closing

    /** Removes a tab from its window and from every pane, filling those panes as [close] says. */
    private fun remove(id: TabID, index: Int) {
        val entry = entriesByID[id] ?: return
        val before = windows[index]
        val list = if (entry.isPrivate) before.privateTabIDs else before.tabIDs
        val position = list.indexOf(id)
        closeSteps += list.size
        var window = if (entry.isPrivate) before.copy(privateTabIDs = list.without(id)) else before.copy(tabIDs = list.without(id))
        val pane = window.panes.indexOf(id)
        if (pane >= 0) {
            val other = if (window.panes.size == 2) window.panes[1 - pane] else null
            window = if (other != null) {
                // A tab beside another: its pane goes with it and the other fills the window. A close never leaves an empty pane.
                window.copy(panes = listOf(other), focusedPane = 0, profileID = profileShowing(other) ?: window.profileID)
            } else {
                val emptied = window.copy(panes = window.panes.replacing(pane, null))
                window.copy(panes = window.panes.replacing(pane, replacement(position, emptied, entry.openerID, entry.isPrivate, entry.profileID)))
            }
        }
        setWindow(index, window)
        drop(id)
        settleSplits(index)
    }

    /**
     * The tab a pane shows after its tab goes away: the closing tab's opener, else the tab now at its index, else earlier ones; never one already
     * in another pane, and for a regular tab only one of the same profile (another profile's page would sign in as someone else).
     */
    private fun replacement(
        position: Int, window: TabWindow, opener: TabID?, isPrivate: Boolean, profile: ProfileID, skippingSplits: Boolean = false,
    ): TabID? {
        val list = if (isPrivate) window.privateTabIDs else window.tabIDs
        fun fits(id: TabID): Boolean {
            closeSteps++
            return id !in window.panes && (isPrivate || entriesByID[id]?.profileID == profile) && !(skippingSplits && window.split(id) != null)
        }
        if (FixedChoices.closingChildSelectsOpener && opener != null && opener in list && fits(opener)) return opener
        if (position < 0) return null
        val start = minOf(position, list.size)
        for (at in start until list.size) if (fits(list[at])) return list[at]
        for (at in start - 1 downTo 0) if (fits(list[at])) return list[at]
        return null
    }

    /** Tabs opened by a closed tab no longer have an opener to return to. */
    private fun clearOpeners(closed: Set<TabID>) {
        closeSteps += entriesByID.size
        // Writing another value for a key that is there does not disturb the walk.
        for (entry in entriesByID.values) if (entry.openerID != null && entry.openerID in closed) put(entry.copy(openerID = null))
    }

    /**
     * Removes tabs and records the regular ones as one batch, each with its place in the window as it was before any of them closed, so reopening
     * rebuilds the same order. Returns the tabs that closed.
     */
    private fun closeTabs(ids: List<TabID>): Set<TabID> {
        // One tab needs no maps: an ordinary close stays a walk through one list.
        val plan = if (ids.size == 1) null else ClosePlan()
        fun indexOf(id: TabID) = if (plan == null) indexOfWindowWith(id) else plan.indexOfWindowWith(id)
        val targets = LinkedHashSet<TabID>(ids.size * 2)
        for (id in ids) if (id in entriesByID && indexOf(id) >= 0) targets += id
        if (targets.isEmpty()) return targets
        val batch = ArrayList<ClosedTab>()
        for (id in targets) {
            val entry = entriesByID.getValue(id)
            // An empty tab closes like any tab, but has nothing to reopen: it joins no batch, so a close of empty tabs alone offers no Reopen
            // (docs/state-rules.md, principle 7).
            if (entry.isPrivate || entry.url == null) continue
            val index = indexOf(id)
            val window = windows[index]
            val place = if (plan == null) window.tabIDs.indexOf(id) else plan.places(index)[id] ?: -1
            if (place < 0) continue
            val split = if (plan == null) splitsOf(window)[id] else plan.splits(index)[id]
            // A split closed whole comes back a split. A half closed without its partner comes back a tab of its own: back in its pane it would
            // pair with whatever shows then. An empty half has nothing to reopen, so its page comes back alone.
            batch += closedTab(entry, window, split, place, keepsPaneAlone = false) { it in targets && entriesByID[it]?.url != null }
        }
        if (plan == null || targets.size == 1) targets.first().let { remove(it, indexOfWindowWith(it)) } else removeBatch(targets, plan)
        clearOpeners(targets)
        // Window order, so each tab's predecessor is back before it.
        if (plan != null && batch.size > 1) batch.sortWith(compareBy<ClosedTab> { plan.indexOf(it.windowID) }.thenBy { it.index })
        pushClosed(batch)
        return targets
    }

    /**
     * What closing many tabs looks up for each of them, found once: where the windows stand and, as they were before the first tab closed, each
     * window's places and splits.
     */
    private inner class ClosePlan {
        private val indexes = HashMap<WindowID, Int>()
        private val places = HashMap<Int, Map<TabID, Int>>()
        private val splits = HashMap<Int, Map<TabID, TabSplit>>()

        init {
            closeSteps += windows.size
            windows.forEachIndexed { index, window -> indexes[window.id] = index }
        }

        fun indexOf(window: WindowID): Int = indexes[window] ?: -1
        fun indexOfWindowWith(id: TabID): Int = indexOf(windowOfTab[id] ?: return -1)
        fun places(index: Int): Map<TabID, Int> = places.getOrPut(index) { placesOf(windows[index].tabIDs) }
        fun splits(index: Int): Map<TabID, TabSplit> = splits.getOrPut(index) { splitsOf(windows[index]) }
    }

    private fun placesOf(list: List<TabID>): Map<TabID, Int> {
        closeSteps += list.size
        return list.places()
    }

    /** The split of each tab that is in one. */
    private fun splitsOf(window: TabWindow): Map<TabID, TabSplit> {
        closeSteps += window.splits.size
        if (window.splits.isEmpty()) return emptyMap()
        val splits = HashMap<TabID, TabSplit>(window.splits.size * 4)
        for (split in window.splits) for (id in split.tabs) splits.putIfAbsent(id, split)
        return splits
    }

    /** A tab as it closes. Its split is kept only when every half passes [comesBack]. */
    private inline fun closedTab(
        entry: TabEntry, window: TabWindow, split: TabSplit?, place: Int, keepsPaneAlone: Boolean, comesBack: (TabID) -> Boolean,
    ): ClosedTab {
        val whole = split?.takeIf { it.tabs.all(comesBack) }
        val side = whole?.tabs?.indexOf(entry.id)
        val pane = if (split != null && whole == null && !keepsPaneAlone) -1 else window.panes.indexOf(entry.id)
        return ClosedTab(
            entry, window.id, place, previousTabID = if (place > 0) window.tabIDs[place - 1] else null, pane = if (pane < 0) null else pane,
            wasFocused = window.selectedTabID == entry.id, splitID = whole?.id, splitSide = side, splitFocused = side != null && side == whole.focused,
        )
    }

    /**
     * Removes many tabs in their order with work that grows with the lists' length, not with that times the number of tabs, and leaves each window
     * as [remove] for one after the other would: the same pane refilled, the same opener, the same split brought on screen. A window whose list
     * is damaged, or whose split needs new places in the list while it closes, goes on tab by tab; the other windows do not.
     */
    private fun removeBatch(targets: Set<TabID>, plan: ClosePlan) {
        val states = LinkedHashMap<Int, BatchWindow?>()
        for (id in targets) plan.indexOfWindowWith(id).let { if (it !in states) states[it] = batchWindow(it, plan) }
        for (id in targets) {
            val index = plan.indexOfWindowWith(id)
            val state = states[index]
            if (state == null || state.goesTabByTab) {
                remove(id, index)
                continue
            }
            val closing = entriesByID.getValue(id)
            val pane = state.window.panes.indexOf(id)
            if (pane >= 0 && state.unseated.isNotEmpty() && (state.window.panes.size < 2 || state.window.panes[1 - pane] == null)) {
                // Closing this tab would bring a split on screen whose halves need new places in the list: write what closed so far, and go on
                // tab by tab in this window.
                state.lookAt(id)
                if (state.replacement(closing, entriesByID) in state.unseated) {
                    state.goesTabByTab = true
                    write(state, index)
                    remove(id, index)
                    continue
                }
            }
            state.closed += id
            state.takeOut(id)
            drop(id)
            state.splitOfTab[id]?.let {
                state.forget(it)
                state.unseated -= it.tabs.toSet()
            }
            if (pane >= 0) refill(state, pane, closing)
        }
        for ((index, state) in states) if (state != null && !state.goesTabByTab) write(state, index)
    }

    /** Null when the window must close its tabs one by one. */
    private fun batchWindow(index: Int, plan: ClosePlan): BatchWindow? {
        val window = windows[index]
        closeSteps += window.tabIDs.size + window.privateTabIDs.size + window.splits.size
        val state = BatchWindow.of(window, entriesByID, windowOfTab) ?: return null
        var privatePlaces: Map<TabID, Int>? = null
        val ids = HashSet<UUID>()
        for (split in window.splits) {
            if (split.tabs.size != 2 || !canPair(split.tabs[0], split.tabs[1], window.id)) continue
            if (split.tabs.any { it in state.splitOfTab } || !ids.add(split.id)) continue
            state.remember(split)
            val left = entriesByID.getValue(split.tabs[0])
            if (left.isPinned != entriesByID.getValue(split.tabs[1]).isPinned) continue
            val found = if (left.isPrivate) privatePlaces ?: placesOf(window.privateTabIDs).also { privatePlaces = it }
                else plan.places(index)
            if (found[split.tabs[1]] != found.getValue(split.tabs[0]) + 1) state.unseated += split.tabs
        }
        // Such a split on screen already would take its places with the first tab closed.
        return state.takeIf { window.panes.none { it in state.unseated } }
    }

    /** What the panes show once [closing] left [pane]: [remove]'s and [settleSplits]'s rules for panes, without a walk through the lists. */
    private fun refill(state: BatchWindow, pane: Int, closing: TabEntry) {
        val window = state.window
        val other = if (window.panes.size == 2) window.panes[1 - pane] else null
        if (other != null) {
            state.window = window.copy(panes = listOf(other), focusedPane = 0, profileID = profileShowing(other) ?: window.profileID)
        } else {
            // One pane, or a start page beside it.
            state.window = window.copy(panes = window.panes.replacing(pane, null))
            state.window = state.window.copy(panes = window.panes.replacing(pane, state.replacement(closing, entriesByID)))
            if (state.window.panes.all { it == null }) state.window = state.window.copy(panes = TabWindow.startPage, focusedPane = 0)
        }
        // A tab on screen whose split is not brings it.
        val shown = state.window.selectedTabID?.takeIf { it in state.splitOfTab } ?: state.window.panes.firstOrNull { it in state.splitOfTab }
        val split = (state.splitOfTab[shown ?: return] ?: return).let { it.with(focused = it.tabs.indexOf(shown)) }
        state.remember(split)
        state.window = state.window.copy(panes = split.tabs, focusedPane = split.focused)
    }

    /** Writes a batch's window back: its lists without the closed tabs, in one pass. */
    private fun write(state: BatchWindow, index: Int) {
        if (state.closed.isEmpty()) return
        val window = state.window
        closeSteps += window.tabIDs.size + window.privateTabIDs.size
        fun kept(list: List<TabID>) = if (list.isEmpty()) list else list.filterTo(ArrayList(list.size)) { it !in state.closed }
        setWindow(index, window.copy(tabIDs = kept(window.tabIDs), privateTabIDs = kept(window.privateTabIDs)))
        settleSplits(index)
    }

    private fun recordClosed(window: TabWindow) {
        val batch = ArrayList<ClosedTab>()
        val splits = splitsOf(window)
        window.tabIDs.forEachIndexed { place, id ->
            // Empty tabs have nothing to reopen. A split with an empty half reopens its page alone.
            val entry = entriesByID[id]
            if (entry?.url != null) batch += closedTab(entry, window, splits[id], place, keepsPaneAlone = true) { entriesByID[it]?.url != null }
        }
        pushClosed(batch)
    }

    private fun pushClosed(tabs: List<ClosedTab>) {
        if (tabs.isEmpty()) return
        recentlyClosed = (recentlyClosed + ClosedTabBatch(closedAt = now(), tabs = tabs)).takeLast(FixedChoices.recentlyClosedLimit)
    }

    companion object {
        /** Personal first, then the others once each, in their saved order. */
        private fun withPersonalFirst(saved: List<Profile>, personalName: String): List<Profile> {
            val seen = hashSetOf(Profile.defaultID)
            return listOf(saved.firstOrNull { it.isDefault } ?: Profile(Profile.defaultID, personalName)) + saved.filter { seen.add(it.id) }
        }

        /** The batches with only the tabs that stay, in lists of their own; a batch left empty goes. */
        private inline fun batchesKeeping(batches: List<ClosedTabBatch>, stays: (TabEntry) -> Boolean): List<ClosedTabBatch> =
            batches.mapNotNull { batch ->
                val tabs = batch.tabs.filter { stays(it.entry) }
                if (tabs.isEmpty()) null else batch.copy(tabs = tabs)
            }

        /** Gives every profile but the first of a name (by id; Personal always keeps its own) a numbered name: "Work", "Work 2". */
        private fun separateClashingNames(profiles: MutableList<Profile>): Boolean {
            var changed = false
            val order = profiles.indices.sortedWith { a, b ->
                if (profiles[a].isDefault != profiles[b].isDefault) if (profiles[a].isDefault) -1 else 1
                else byIDText.compare(profiles[a].id, profiles[b].id)
            }
            val taken = HashSet<String>()
            for (index in order) {
                val base = profiles[index].name
                var name = base
                var number = 2
                while (!taken.add(nameKey(name))) {
                    val suffix = " ${number++}"
                    name = base.firstCharacters(FixedChoices.profileNameLimit - suffix.length) + suffix
                }
                if (sameText(name, base)) continue
                profiles[index] = profiles[index].copy(name = name)
                changed = true
            }
            return changed
        }
    }
}
