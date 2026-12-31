package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.WindowTable
import com.plainbrowser.core.shared.LinkOrigin
import com.plainbrowser.core.shared.PlainCommand
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.AppTabs
import com.plainbrowser.ui.shell.ClearableScreen
import com.plainbrowser.ui.shell.WhenClear
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll

internal class Window(private val task: Int) : OpenWindow {
    override fun getTaskId() = task
    override fun isFinishing() = false
}

internal fun link(name: String) = PlainCommand.Open("https://$name.example/", LinkOrigin.OtherApp)
internal fun Delivery.asCopy() = Delivery(command, id, isCopy = true)

/** As `Dispatchers.Main.immediate`: whoever is on the thread runs on at once, and all others come to it. */
private class MainThread(private val turns: CoroutineDispatcher) : CoroutineDispatcher() {
    private val thread = Thread.currentThread()
    override fun isDispatchNeeded(context: CoroutineContext) = Thread.currentThread() !== thread
    override fun dispatch(context: CoroutineContext, block: Runnable) = turns.dispatch(context, block)
}

/** An [AppProcess] whose scope runs at once, as the main thread's does for whoever is on it. */
internal suspend fun CoroutineScope.runProcess(database: suspend () -> AppDatabase, body: suspend AppProcess.() -> Unit) {
    val scope = CoroutineScope(coroutineContext + SupervisorJob() + MainThread(coroutineContext[ContinuationInterceptor] as CoroutineDispatcher))
    try { AppProcess(scope, database).body() } finally { scope.cancel() }
}

/** A screen with a sheet, by the rule that every screen of a window keeps. */
internal class Layer(var isOpen: Boolean) : ClearableScreen {
    private val whenClear = WhenClear()
    var isAsked = false
        private set
    override fun clear(then: () -> Unit) { isAsked = true; if (isOpen) whenClear.add(then) else then() }
    override fun replaced() = whenClear.answer()
    fun goes() { isOpen = false; whenClear.answer() }
}

/** An Activity that says when it is drawn and when its screen is clear, and lists the commands it got. */
internal class Screen(private val task: Int, var isPrivate: Boolean = false) : OpenWindow {
    val got = ArrayList<PlainCommand>()
    var leaving: CompletableDeferred<Unit>? = null
    /** Null: it is drawn. */
    var frame: CompletableDeferred<Unit>? = null
    var layer = Layer(isOpen = false)
    fun replace(isOpen: Boolean) {
        val old = layer
        layer = Layer(isOpen)
        old.replaced()
    }
    override val showsPrivate get() = isPrivate
    var isGoing = false
    override fun isFinishing() = isGoing
    override fun getTaskId() = task
    var forward = 0
        private set
    override fun comeForward() { forward++ }
    override suspend fun drawn() { frame?.await() }
    override suspend fun clearScreen() {
        leaving?.await()
        clearOf { layer }
    }
    override fun perform(command: PlainCommand) { got += command }
}

/** The windows of one process of the app, over the real `AppTabs`. [scope]'s thread is the main one. Without a database none ever answers. */
internal class AppProcess(private val scope: CoroutineScope = ended, private val database: suspend () -> AppDatabase = { awaitCancellation() }) {
    private val began = TimeSource.Monotonic.markNow()
    /** What a test lets pass beside the clock. */
    var time = Duration.ZERO
    private val now = { began.elapsedNow() + time }
    /** Newest first. */
    var tasks = emptyList<Int>()
    var openings = 0
        private set

    val tabs = AppTabs(scope, { openings += 1; database() }, { "start 7" }, { tasks.map { WindowTable.Task(it) } }, now, UUID::randomUUID) { session, writer ->
        TabStore(session, writer)
    }
    val phone = Phone()
    var signedIn: suspend () -> String? = { null }
    /** Those of the queue. They pass when the test says so ([passWaits]). */
    val waits = ArrayList<Pair<Duration, CompletableDeferred<Unit>>>()
    /** The links that an app of this phone owns, and what it was given. */
    val owned = HashSet<String>()
    val given = ArrayList<String>()
    val clock = TestTimeSource()
    val links = AppLinks(clock, { FixedChoices.defaultSearchEngine }) { _, link -> (link in owned).also { if (it) given += link } }
    val registry = WindowRegistry(scope, now, tabs, phone, { signedIn() }, links) { time -> CompletableDeferred<Unit>().also { waits += time to it }.await() }

    fun passWaits() = waits.toList().also { waits.clear() }.forEach { it.second.complete(Unit) }

    /** An Activity in this task is made. */
    fun comes(screen: Screen, copy: Delivery? = null, isFront: Boolean = true, isNewWindow: Boolean = false, saved: SavedWindow? = null): WindowID {
        if (screen.getTaskId() !in tasks) tasks = listOf(screen.getTaskId()) + tasks
        val id = registry.created(screen, saved, isNewWindow).id
        registry.arrived(screen, id, copy)
        if (isFront) {
            registry.used(id)
            // As `BrowserActivity`, once it is drawn.
            if (screen.frame == null) registry.cameToFront()
        }
        return id
    }

    /** All that has begun has ended. */
    suspend fun settled() = underWay().joinAll()

    /** Android's part of a command. */
    inner class Phone : WindowOpener {
        val forward = ArrayList<Int>()
        val opened = ArrayList<Delivery>()
        override fun bringForward(window: OpenWindow) = (window.getTaskId() in tasks).also { if (it) forward += window.getTaskId() }
        override fun wakeNewest() = tasks.firstOrNull()?.let(forward::add) == true
        override fun openNew(delivery: Delivery) { opened += delivery }
    }

    /** What the windows have begun and not ended. */
    fun underWay(): List<Job> = scope.coroutineContext.job.children.toList()

    private companion object {
        /** Nothing starts in it: for what is true at once. */
        val ended = CoroutineScope(Job().apply { cancel() })
    }
}
