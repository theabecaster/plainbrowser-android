package com.plainbrowser.app

import com.plainbrowser.engine.web.UnseenWork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Something that the end of the process could take from the person. Main thread. */
internal interface Owed {
    /** Brings it to the disk. False: not all of it, not in time, or nobody can tell. */
    suspend fun write(): Boolean = true

    /** As of now nothing of it is left to do. */
    val isDone: Boolean
}

/**
 * Plain ends its process by itself, unseen: once a private session got no profile only another process opens private tabs again ([com.plainbrowser.engine.web.EnginePool.needsNewStart]), and Plain said that
 * closing it helps. Android ends the process of a task that is swiped away as a rule, but promises it nowhere.
 *
 * **It ends only when each of [owed] has said that it is done**, after the last write and in the same turn of the main thread as the end. A no, a failure or no answer ends nothing: that costs only that the sentence
 * stays true until the next window closes. Whatever can go on without a window belongs into [owed]. Main thread.
 *
 * @param idle returns once the main thread is through with what it was at
 * @param owed in the order in which they are written: the last one is what no question can find out later
 */
internal class QuietEnd(private val scope: CoroutineScope, private val idle: suspend () -> Unit, private val owed: List<Owed>, private val end: () -> Unit) {
    private var ending: Job? = null

    /** The person closed a window, perhaps the last one. */
    fun windowClosed() {
        ending?.cancel()
        ending = scope.launch {
            idle()
            val isDone = try { owed.all { it.write() } && owed.all { it.isDone } } catch (_: Exception) {
                ensureActive()
                false
            }
            if (isDone) end()
        }
    }
}

/** Every task of Plain counts, also that of a door and of the card in another app's share sheet. Android may still list those that the person closed. Main thread. @param open the tasks that Android lists */
internal class ClosedTasks(private val open: () -> List<Int>) : Owed {
    private val closed = HashSet<Int>()
    fun closed(task: Int) { closed += task }

    /** Its window is made anew, as from Recents. */
    fun isBack(task: Int) { closed -= task }
    override val isDone get() = open().all { it in closed }
}

/** What goes on without a window, as a download, an upload or a picture that is kept does. Each says when it begins and when it ends, however it ends. Main thread. */
internal class WorkUnseen : Owed, UnseenWork {
    private val running = HashSet<Any>()
    override fun begins(work: Any) { running += work }
    override fun ends(work: Any) { running -= work }
    override val isDone get() = running.isEmpty()
}
