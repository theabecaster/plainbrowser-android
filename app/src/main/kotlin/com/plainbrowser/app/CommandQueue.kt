package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.commandsPerTurn
import com.plainbrowser.core.browsercore.knownDeliveries
import com.plainbrowser.core.browsercore.windowLaunchWait
import com.plainbrowser.core.browsercore.windowWakeWait
import com.plainbrowser.core.shared.PlainCommand
import java.util.UUID
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * One tap outside, on its way to a window. Two taps on one link are two of them.
 *
 * @param isCopy it comes from the intent of a window, so its command may have run in a process that died since
 */
class Delivery(val command: PlainCommand, val id: UUID = UUID.randomUUID(), val isCopy: Boolean = false)

/** What Android does for a command. */
interface WindowOpener {
    /** False: its task is not there any more. */
    fun bringForward(window: OpenWindow): Boolean

    /** Brings back a task of Plain's whose Activity is gone, the one used last if Android says which. False: there is none. */
    fun wakeNewest(): Boolean

    /** Starts a window in a task of its own. Its intent has a copy of what it is for ([CommandCopy]). */
    fun openNew(delivery: Delivery)
}

/** Who is signed in to Messages: the tag that Plain's rows and cards carry, or null for nobody and for not known. */
fun interface CommandAccount { suspend fun tag(): String? }

/** What the command is under the account signed in now. One made for another account opens the Messages list (docs/plan/01, 2.3). */
suspend fun PlainCommand.seenBy(account: CommandAccount): PlainCommand {
    val tag = when (this) {
        is PlainCommand.OpenChat -> accountTag
        is PlainCommand.OpenChatByRef -> accountTag
        is PlainCommand.OpenRequests -> accountTag
        is PlainCommand.OpenNotices -> accountTag
        is PlainCommand.OpenSite -> accountTag
        is PlainCommand.OpenCommentThread -> accountTag
        PlainCommand.FocusSearch, is PlainCommand.Search, is PlainCommand.Open, PlainCommand.NewTab, PlainCommand.NewPrivateTab, PlainCommand.ShowTabs,
        PlainCommand.OpenMessages -> null
    } ?: return this
    return if (tag.isNotEmpty() && tag == account.tag()) this else PlainCommand.OpenMessages
}

/**
 * The one queue of commands from outside, in the order in which they came (docs/plan/01, 2.3). Each runs once, in one window, and only when the one before
 * it in that window is done: a window that has to wait does not hold up another. It is in memory alone, as the iPhone's: it goes with the process. Only a link that has no window yet gets its tab before ([keep]). There is no limit, as there is none on the iPhone: a flood is many
 * tabs in one window.
 *
 * Main thread, [scope]'s.
 *
 * @param windows those with a live Activity, the one last in front first
 * @param wait lets this time pass
 * @param keep [links] may have to wait long: their tabs are written now, for the process may end before a window comes
 * @param perform the command's effect in a window. It happens at once. The last value: another link follows it there, so nobody will see its page now
 */
class CommandQueue(
    private val scope: CoroutineScope, private val now: () -> Duration, private val opener: WindowOpener, private val account: CommandAccount,
    private val windows: () -> List<Pair<WindowID, OpenWindow>>, private val loadTabs: suspend () -> Unit,
    private val wait: suspend (Duration) -> Unit, private val keep: () -> Unit,
    private val perform: (Delivery, PlainCommand, WindowID, OpenWindow, Boolean) -> Unit,
) {
    /**
     * @property mayCome a window may come forward for it: the person was at Plain when it was handed over, or has come back to a door since. It keeps this
     *   wherever it is placed again
     * @property window null: the next one that comes
     */
    private class Waiting(val delivery: Delivery, var mayCome: Boolean, var window: WindowID? = null)
    private class Run(val host: OpenWindow, val job: Job)

    private val waiting = ArrayDeque<Waiting>()
    /** The last ones. */
    private val taken = LinkedHashSet<UUID>()
    /** Their copies are in the intents of new windows that have not come yet. Such a window may come at any time, so these do not count among the last ones. */
    private val copiesOut = HashSet<UUID>()
    private val runs = HashMap<WindowID, Run>()
    /** Windows whose next Activity Android is making. What waits for them is nobody else's. */
    private val changing = HashMap<WindowID, Job>()
    /** Since when a window is on its way. */
    private var launched: Duration? = null
    /** It is a task that was woken. Android may refuse that without a word. */
    private var isWoken = false
    private val isOnItsWay get() = launched?.let { now() - it < if (isWoken) FixedChoices.windowWakeWait else FixedChoices.windowLaunchWait } == true

    /** Goes to [keep] what no window has come for. */
    private var keeping: Job? = null

    /** The links that wait, and the window that each waits for, if one is known. */
    val links: List<Pair<Delivery, WindowID?>> get() = waiting.filter { it.delivery.command is PlainCommand.Open }.map { it.delivery to it.window }

    val isEmpty get() = waiting.isEmpty()

    fun add(delivery: Delivery) = add(listOf(delivery))

    /**
     * All of them go to one window, which is asked for once.
     *
     * @param mayCome the person is at Plain: a window may come forward, also for what came while they were not and has none. False: they are in another app
     * @return false: something has no window, and none is on its way
     */
    fun add(deliveries: List<Delivery>, mayCome: Boolean = true): Boolean {
        val new = deliveries.filter(::isNew).map { Waiting(it, mayCome) }
        waiting += new
        place(if (mayCome) waiting.filter { it.window == null }.onEach { it.mayCome = true } else new)
        val isPlaced = waiting.none { it.window == null }
        if (!isPlaced) {
            keeping?.cancel()
            keeping = scope.launch {
                // A window that comes now needs the phone for itself, and is there long before that.
                if (mayCome) wait(FixedChoices.windowWakeWait)
                keep()
            }
        }
        return isOnItsWay || isPlaced
    }

    /** Whether a window that comes now has something to do at once. [copy]: what its intent brings. */
    fun awaits(copy: Delivery?) = waiting.any { it.window == null } || copy != null && copy.id !in taken

    private fun isNew(delivery: Delivery): Boolean {
        if (copiesOut.remove(delivery.id)) return false
        if (!taken.add(delivery.id)) return false
        if (taken.size > FixedChoices.knownDeliveries) taken -= taken.first()
        return true
    }

    /** To a window that comes forward for them, or to a new one, if one of them may bring it. They stay together, in their order. */
    private fun place(commands: List<Waiting>) {
        if (commands.none { it.mayCome }) return give(commands)
        val (going, staying) = windows().partition { (_, host) -> host.isFinishing() }
        val window = staying.firstOrNull { (_, host) -> opener.bringForward(host) }
        // Android still lists the task of one that goes, and would bring nothing back. It gives them back once it has gone ([left]).
        for (command in commands) command.window = (window ?: going.firstOrNull())?.first
        if (window != null) {
            // One that has no screen yet takes it when it has arrived, after what waits longer.
            if (runs[window.first]?.host === window.second) go(window.first, window.second)
            return
        }
        if (going.isNotEmpty() || isOnItsWay) return
        // One that was woken and never came is not asked again.
        val mayWake = launched == null || !isWoken
        launched = now()
        isWoken = mayWake && opener.wakeNewest()
        if (isWoken) return
        val first = commands.first().delivery
        if (CommandCopy.address(first.command) != null) copiesOut += first.id
        opener.openNew(first)
    }

    /** To the living window that was in front last, where it is: the person may be in another app. Without one they wait for the next that comes. */
    private fun give(commands: List<Waiting>) {
        val window = windows().firstOrNull { (id, host) -> !host.isFinishing() && runs[id]?.host === host }
        for (command in commands) command.window = window?.first
        if (window != null) go(window.first, window.second)
    }

    /** The window has an Activity, and runs its commands once that is drawn. It takes what waits for it, and what waits for no living one. [copy] is older than all this process knows. */
    fun arrived(window: WindowID, host: OpenWindow, copy: Delivery?) {
        launched = null
        keeping?.cancel()
        changing.remove(window)?.cancel()
        if (copy != null && isNew(copy)) waiting.addFirst(Waiting(copy, mayCome = true))
        val live = windows().map { it.first }
        for (command in waiting) if (command.window !in live && command.window !in changing) command.window = window
        go(window, host)
    }

    /**
     * An Activity has gone. If Android makes the window's next one ([isChanging]) that goes on, and nobody else takes what waits for it. Else the window gives it
     * back, also when it never arrived: to a window that comes for it if the person has closed this one, and if Android has, to one that is there.
     */
    fun left(window: WindowID, host: OpenWindow, isFinishing: Boolean, isChanging: Boolean) {
        if (runs[window]?.host === host) runs.remove(window)?.job?.cancel()
        // Its next Activity is there already.
        if (windows().any { it.first == window }) return
        // The wait belongs to one making of the window.
        changing.remove(window)?.cancel()
        if (isChanging && !isFinishing) {
            if (waiting.any { it.window == window }) changing[window] = scope.launch {
                wait(FixedChoices.windowLaunchWait)
                changing -= window
                give(waiting.filter { it.window == window })
            }
            return
        }
        val back = waiting.filter { it.window == window }
        if (isFinishing) place(back) else give(back)
    }

    private fun go(window: WindowID, host: OpenWindow) {
        val run = runs[window]
        if (run?.host === host && run.job.isActive) return
        run?.job?.cancel()
        // It is known before it runs: a command may bring the next one.
        val job = scope.launch(start = CoroutineStart.LAZY) { runAll(window, host) }
        runs[window] = Run(host, job)
        job.start()
    }

    private suspend fun runAll(window: WindowID, host: OpenWindow) {
        host.drawn()
        var ran = 0
        while (true) {
            // Others have the main thread in between, a frame first of all.
            if (ran == FixedChoices.commandsPerTurn) yield().also { ran = 0 }
            val next = waiting.firstOrNull { it.window == window } ?: return
            // Its tab may be among the stored ones.
            if (next.delivery.isCopy) loadTabs()
            host.clearScreen()
            // Asked last, after every wait: another account may have signed in.
            val command = next.delivery.command.seenBy(account)
            // It gives back what is left once it has gone ([left]).
            if (host.isFinishing()) return
            // It leaves the queue in the step in which it runs. An Activity that goes before leaves it to the next.
            waiting -= next
            perform(next.delivery, command, window, host, waiting.firstOrNull { it.window == window }?.delivery?.command is PlainCommand.Open)
            ran += 1
        }
    }
}
