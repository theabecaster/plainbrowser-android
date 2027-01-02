package com.plainbrowser.app

import com.plainbrowser.core.browsercore.LinkSource
import com.plainbrowser.core.browsercore.LinkTracking
import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.TabWindow
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowMemory
import com.plainbrowser.core.browsercore.WindowValues
import com.plainbrowser.core.browsercore.showsPrivate
import com.plainbrowser.core.shared.LinkOrigin
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.AppTabs
import com.plainbrowser.ui.shell.ClearableScreen
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** A window's Activity, as the registry sees it. */
interface OpenWindow {
    fun getTaskId(): Int
    /** It is on its way out: a command would go with it. */
    fun isFinishing(): Boolean
    fun comeForward() = Unit
    /** On the screen, also beside another one or under something that lets it through. */
    val isSeen: Boolean get() = false
    /** Puts a [CoverActivity] over it. */
    fun cover() = Unit
    /** Takes it away, if there is one. */
    fun uncover() = Unit
    /** Returns once its first frame is drawn. */
    suspend fun drawn() = Unit
    /** The mode of its screen. */
    val showsPrivate: Boolean get() = false
    /** The lock of the private tabs closed or opened, or a question for the phone's owner ended. */
    fun lockChanged() = Unit
    /** Returns once nothing lies over the window: a sheet closes for what comes from outside. */
    suspend fun clearScreen() = Unit
    /** Shows what a command from outside asks for. A link has its tab by then. */
    fun perform(command: PlainCommand) = Unit
}

/** Returns once nothing lies over the window's screen, also if that is another one by then. */
suspend fun clearOf(screen: () -> ClearableScreen) {
    do {
        val asked = screen()
        suspendCancellableCoroutine { wait -> asked.clear { if (wait.isActive) wait.resume(Unit) } }
    } while (screen() !== asked)
}

/** Whose is what Android kept: this window's own, or that of one that is on the screen in another task or closed. Then nothing of it counts here. */
enum class Kept { Nothing, Own, Anothers }

/** The window that an Activity is, and the mode it begins in. */
data class ClaimedWindow(val id: WindowID, val isPrivate: Boolean, val kept: Kept)

/**
 * Which window has a live Activity, and the one owner of that answer (docs/plan/01, 2.3; 03, 2.3 item 7). It tells [tabs] what happens to Activities.
 * First form: opening a named window that has no task comes with 03 P3-29. Main thread, [scope]'s.
 *
 * @param now the time since the phone started, as [tabs] has it
 * @param wait lets this time pass
 */
class WindowRegistry(
    private val scope: CoroutineScope, private val now: () -> Duration, private val tabs: AppTabs, opener: WindowOpener, account: CommandAccount,
    private val links: AppLinks, wait: suspend (Duration) -> Unit = { delay(it) },
) {
    /** The one that the person used last is the last. */
    private val live = LinkedHashMap<WindowID, OpenWindow>()
    private var inUse: WindowID? = null

    /** The last one that was, also while its Activity is made anew. */
    var lastUsed: WindowID? = null
        private set
    private var nextLook: Job? = null
    /** A window has been drawn. */
    private var hasDrawn = false
    /** The stored tabs are read, or cannot be. */
    private var isSettled = false
    /** Those that this process has made an Activity for. */
    private val made = mutableSetOf<WindowID>()
    /** They showed private tabs when the process before this one ended, and nobody has gone to a private tab since. A start is never private. */
    private val cameBack = mutableSetOf<WindowID>()
    /** Links whose tab opened before a window took them, and the window it opened in. */
    private val kept = HashMap<UUID, WindowID>()
    private val followers = mutableListOf<(TabStore) -> Unit>()

    /** Another one once the stored tabs are read. */
    val store: TabStore get() = tabs.store
    val isLoaded: Boolean get() = tabs.isLoaded
    val memory = WindowMemory().apply { follow(store) }
    val flows = TabFlows(store)
    /** What other apps, rows and shortcuts ask for. */
    val commands = CommandQueue(scope, now, opener, account, { live.entries.reversed().map { it.key to it.value } }, tabs::load, wait, ::keep, ::perform)

    init {
        tabs.onLoaded = {
            isSettled = true
            memory.follow(it)
            // First those who are asked, then those who ask: a window that hears of its stored tab looks for its page at once.
            followers.forEach { follower -> follower(it) }
            flows.follow(it)
        }
    }

    fun live(window: WindowID): OpenWindow? = live[window]
    val allLive: List<OpenWindow> get() = live.values.toList()

    /** One of its tabs was picked in another window: what lies over that window goes, and it comes to the front. False: it has no Activity. */
    fun bringForward(window: WindowID): Boolean {
        val activity = live[window] ?: return false
        clear(activity)
        activity.comeForward()
        return true
    }

    /** Closed tabs came back. Each went to its own window: one that shows such a tab clears its screen for it, and stays where it is. */
    fun reopened(ids: List<TabID>, here: WindowID) {
        for (other in ids.mapNotNullTo(LinkedHashSet(), store::windowID)) if (other != here && store.selectedTabID(other) in ids) live[other]?.let(::clear)
    }

    private fun clear(activity: OpenWindow) { scope.launch { activity.clearScreen() } }

    /** Gets the store that is there, and each that takes its place, as long as the process lives. */
    fun follow(follower: (TabStore) -> Unit) {
        followers += follower
        follower(store)
    }

    /**
     * An Activity is created, and claims its window at once.
     *
     * @param saved what it brought along. Without it, as after a restart of the phone (docs/plan/03, 2.3 item 6), it is an ordinary window: nothing then
     *   says that private tabs were here, and it does not either
     */
    fun created(activity: OpenWindow, saved: SavedWindow?, isNewWindow: Boolean = false): ClaimedWindow {
        val id = tabs.claim(saved?.id, isNewWindow, activity.getTaskId())
        planLook()
        if (id in live) live[id] = activity else {
            // Android says when it is the one in use ([used]). It may have been made beside that one.
            val others = LinkedHashMap(live)
            live.clear()
            live[id] = activity
            live += others
        }
        // Its id may be on the screen in another task: then this is a window of its own.
        val own = saved?.takeIf { it.id == id }
        own?.let(memory::restore)
        val wasPrivate = own?.isPrivate == true
        if (made.add(id) && wasPrivate) cameBack += id
        return ClaimedWindow(id, isPrivate = store.window(id)?.let { mode(it, wasPrivate) } ?: wasPrivate, kept = if (saved == null) Kept.Nothing else if (own == null) Kept.Anothers else Kept.Own)
    }

    /** Android brought nothing along, and [LaunchMemory] says that private tabs were in front. */
    fun beganCoal(window: WindowID) { cameBack += window }

    /** The mode of a window whose screen [isPrivate]. One that came back is bare Coal until the stored tabs are read, and then ordinary. */
    private fun mode(now: TabWindow, isPrivate: Boolean): Boolean {
        val next = now.showsPrivate ?: (isPrivate && !(isSettled && now.id in cameBack))
        if (now.showsPrivate != null || !next) cameBack -= now.id
        return next
    }

    /**
     * @param byApp Plain ended it itself, or Back did
     * @param isChanging Android makes the window's next Activity at once, for a change of the phone's settings
     */
    fun destroyed(activity: OpenWindow, window: WindowID, isFinishing: Boolean, byApp: Boolean, isChanging: Boolean = false) {
        // The next Activity of the same window may be there already.
        if (live[window] === activity) {
            live -= window
            if (inUse == window) inUse = null
        }
        tabs.destroyed(window, isFinishing, byApp)
        commands.left(window, activity, isFinishing, isChanging)
        planLook()
    }

    /** Of the windows that can be seen, side by side perhaps, it is the one that the person uses. The next link goes there. */
    fun used(window: WindowID) {
        live.remove(window)?.let { live[window] = it }
        inUse = window
        lastUsed = window
    }

    /** The person uses another one, a door is in front, or another app. */
    fun unused(window: WindowID) { if (inUse == window) inUse = null }

    fun isInUse() = inUse != null

    /** At each return of a window to the front, once its first frame is drawn: this opens the database. What could not be read before is read now. */
    fun cameToFront() {
        hasDrawn = true
        look()
        scope.launch { load() }
    }

    /** Waits for the stored tabs. If they cannot be read, the windows go on without. */
    suspend fun load() {
        tabs.load()
        isSettled = true
        planLook()
    }

    /**
     * A window leaves the screen, and Plain may end at any moment. Before the first frame there is nothing to write as a rule, and no database is opened for it:
     * no command has run. A tab that is there all the same is written. So is a link that still waits: a window that Android brings back has no copy of it.
     */
    fun left() {
        keep()
        if (!hasDrawn && !isLoaded && store.tabs.isEmpty()) return
        scope.launch {
            tabs.flush()
            planLook()
        }
    }

    /** Plain begins anew. @param idle returns once the main thread is through with what it was at: Android has the state of a window that was left then. False: something is not written */
    internal fun freshStart(idle: suspend () -> Boolean, end: () -> Unit) = FreshStart(
        scope, { live.values.any { it.isSeen } }, { live.values.filter { it.isSeen }.forEach(OpenWindow::cover) }, { live.values.forEach(OpenWindow::uncover) },
        write = {
            // The tabs last: nothing may change between their answer and the end.
            idle() && tabs.writeAll()
        }, end,
    )

    /** No window has an Activity, and nothing waits for one. */
    internal val isDeserted get() = live.isEmpty() && commands.isEmpty

    internal val ofTabs = object : Owed {
        override suspend fun write() = tabs.writeAll()
        override val isDone get() = tabs.isAllWritten
    }

    /** The window takes the commands that wait, and runs them once it is drawn. @param copy the one in its intent, if it counts */
    fun arrived(activity: OpenWindow, window: WindowID, copy: Delivery?) = commands.arrived(window, activity, copy)

    /**
     * The links that wait get their tabs now, and those are written: Plain may end before a window takes them, and has them at its next start. The window that
     * comes while it lives takes them as ever.
     */
    private fun keep() {
        if (commands.links.isEmpty()) return
        scope.launch {
            load()
            val links = commands.links.filter { (link) -> link.id !in store.tabs }
            for ((link, window) in links) {
                val home = window?.takeIf { store.window(it) != null } ?: tabs.lastWindow
                if (wasClosed(link, home)) continue
                kept[link.id] = home
                openTab(link, home, live[home], inBackground = link !== links.last().first)
            }
            tabs.flush()
        }
    }

    /** The person closed the link's tab in this window before its turn came. A tab that went with another window was not seen, and does not count. */
    private fun wasClosed(link: Delivery, window: WindowID) = kept[link.id] == window && link.id !in store.tabs

    /** The private tabs are locked. */
    internal var isPrivateLocked: () -> Boolean = { false }

    /**
     * A link gets a tab in the mode of its window, as on the iPhone (`arrivalTabContent`): in a private one a private tab, of which nothing stays. One that is Coal from the process before is no private one,
     * and behind the lock nobody would see it: there it gets an ordinary tab.
     */
    private fun openTab(link: Delivery, window: WindowID, activity: OpenWindow?, inBackground: Boolean) {
        store.open(
            LinkTracking.cleaned((link.command as PlainCommand.Open).url, LinkTracking.Use.Navigation), window = window,
            isPrivate = opensPrivate(window, activity), inBackground = inBackground,
            // Also when the stored tabs could not be read and may hold it: they meet as one (`TabStore.joining`).
            id = link.id,
        )
    }

    private fun opensPrivate(window: WindowID, activity: OpenWindow?) = (store.window(window)?.showsPrivate ?: (activity?.showsPrivate == true && window !in cameBack)) && !isPrivateLocked()

    private fun perform(delivery: Delivery, command: PlainCommand, window: WindowID, activity: OpenWindow, isCovered: Boolean) {
        Signposter.event(Signposts.systemCommand)
        if (command is PlainCommand.Open) {
            // Its page is there already, and stays: whoever went home and opens Plain later wants Plain, not the link's app.
            val isClosed = wasClosed(delivery, window)
            val wasKept = kept.remove(delivery.id) != null
            if (isClosed) return
            // It was kept in the window that seemed likely, and another one has come. Nobody has seen it there.
            if (wasKept && store.windowID(delivery.id) != window) store.discard(delivery.id)
            if (delivery.id in store.tabs) { if (!isCovered) store.select(delivery.id) }
            else {
                if (!wasKept) when (links.arrives(command.url, if (command.from == LinkOrigin.OtherApp) LinkSource.OtherApp else LinkSource.System, opensPrivate(window, activity), activity)) {
                    // The window stays as it was.
                    AppLinks.Arrival.App -> return
                    AppLinks.Arrival.PageWithRedirects -> links.madeFor(delivery.id, before = store.window(window)?.selectedTabID)
                    AppLinks.Arrival.Page -> Unit
                }
                // No page is loaded that the next one covers at once.
                openTab(delivery, window, activity, inBackground = isCovered)
            }
        }
        activity.perform(command)
    }

    private fun look() {
        tabs.look()
        planLook()
    }

    /** Android says nothing when a task goes: a window that the person closed is looked for once more after a while. */
    private fun planLook() {
        nextLook?.cancel()
        val due = tabs.nextLook ?: return
        nextLook = scope.launch {
            delay(due - now())
            look()
        }
    }

    /**
     * The mode in which the window's screen has to be made anew, or null while the one it shows is right. A private screen goes with the last private tab
     * too, and with it what was typed there: another private tab begins empty, even when it opens at once.
     *
     * @param values those that the screen was made with
     */
    fun nextScreen(now: TabWindow?, isPrivate: Boolean, values: WindowValues): Boolean? {
        val next = mode(now ?: return null, isPrivate)
        return next.takeIf { it != isPrivate || values !== memory.values(now.id, isPrivate) }
    }

    /** What Android may keep of the window. @param isPrivate the mode it shows; a window the store does not know is saved as private */
    fun saved(window: WindowID, isPrivate: Boolean): SavedWindow =
        SavedWindow.of(window, store.window(window)?.let { it.showsPrivate ?: isPrivate }, memory)
}
