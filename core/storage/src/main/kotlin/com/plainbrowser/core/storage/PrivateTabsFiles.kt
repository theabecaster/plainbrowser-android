package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PrivateTabsPicture
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.TabSplit
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.privateFilesAside
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.storage.SealedFiles.Answer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where a private tab is: its [window], and the number of the sealed [file] that holds it. */
internal data class PrivateRow(val window: WindowID, val file: Int)

/** The table `androidPrivateTab`: every private tab that comes back, by its random id. */
internal typealias PrivateRows = Map<TabID, PrivateRow>

/**
 * The private tabs that a start brings back, behind their lock (docs/plan/04, D8; iOS: `PrivateTabsStore`). What they are is in sealed files and nowhere else on
 * the disk. Which of them there are, and in which window, is in rows that are written with the windows, in one transaction ([TabSessionWriter]). So a close, a
 * move and the windows are true together or not at all, and nothing of that needs a key.
 *
 * - **Files are only added.** A save makes a new one, and then the rows name it in place of the one before. What no row names is nothing, also in a file that
 *   opens days later.
 * - **A file that does not open** keeps its rows. Its tabs are not to be seen, follow their window, and join once it opens. The tabs of today go into a file
 *   beside it.
 * - **Two orders matter.** A file is on the disk before a row names it, and a file is deleted only when the rows on the disk name it no more.
 *
 * Only tabs with an address are kept, and never `sessionStorage`. All of it belongs to the main thread, which waits for nothing here.
 */
class PrivateTabsFiles internal constructor(private val disk: PrivateTabsDisk) {
    constructor(sealed: SealedFiles) : this(SealedPrivateTabs(sealed))

    /** A tab's list and place now, if its engine has one. */
    var stateNow: (TabID) -> TabRestorationState? = { null }

    /** The private tabs of the store. */
    internal var shown: () -> PrivateTabsPicture = { PrivateTabsPicture() }

    /** The rows as the disk has them for good. Null: not known now. */
    internal var stored: suspend () -> PrivateRows? = { null }

    /** What came back for tabs that no engine has taken over yet. */
    private val restored = HashMap<TabID, TabRestorationState>()

    /** The file that holds a tab of the store. One that is in none yet is not here, and has no row. */
    private val sealed = HashMap<TabID, Int>()

    /** The rows of tabs that nobody sees yet. */
    private var unseen: PrivateRows = emptyMap()

    /** Files that did not open although the Keystore works. */
    private val refused = HashSet<Int>()

    /** The newest number handed out. */
    private var last = 0

    /** [last] counts the files on the disk too. */
    private var isCounted = false

    /** The rows have been read. */
    private var isIn = false

    /** Close All came before that. */
    private var endsAll = false

    /** Tabs that closed before that, or are regular ones now. */
    private val endedEarly = HashSet<TabID>()

    /** Tabs that closed since the last snapshot. */
    private val closed = HashSet<TabID>()

    /** A file that opened holds a tab that is closed by now. */
    private var holdsClosed = false

    /** The keys of files that are gone went too. */
    private var isTidy = false

    /** A file is made, or others are deleted: one that is new must not be taken for one that nobody names. */
    private val making = Mutex()

    // The rows

    /** What the next write of the session is to say. */
    internal fun rows(): PrivateRows {
        if (sealed.isEmpty()) return unseen
        val rows = HashMap(unseen)
        for ((window, tabs) in shown().windows) for (tab in tabs) sealed[tab.id]?.let { rows[tab.id] = PrivateRow(window, it) }
        return rows
    }

    /** The session has been read, and these with it. */
    internal fun found(rows: PrivateRows) {
        isIn = true
        last = rows.values.maxOfOrNull { it.file } ?: 0
        unseen = if (endsAll) emptyMap() else rows - endedEarly
        for (tab in openTabs()) { val _ = isOpenAgain(tab, isPrivate = true) }
    }

    /**
     * [tab] opened, and not by [standing]. A link that Android delivers again names the tab it opened before, which may be one that nobody sees yet. It is one tab:
     * where it opened now, with the page it shows now, and until that is written its old file stays. True: the rows have changed.
     */
    internal fun isOpenAgain(tab: TabID, isPrivate: Boolean): Boolean {
        if (!isIn) {
            if (!isPrivate) endedEarly += tab
            return false
        }
        val row = unseen[tab] ?: return false
        unseen = unseen - tab
        if (isPrivate) sealed[tab] = row.file
        return true
    }

    /** A private tab of the store closed. What opens later under its id is another tab. True: a file may be for nobody now. */
    internal fun tabClosed(tab: TabID): Boolean {
        if (!isIn) endedEarly += tab
        restored -= tab
        closed += tab
        return (sealed.remove(tab) != null).also { if (it) holdsClosed = true }
    }

    /** The person closed [window], and what nobody saw of it goes too. Said before the store closes it. True: a file may be for nobody now. */
    internal fun closed(window: WindowID): Boolean {
        val left = unseen.filterValues { it.window != window }
        return (left.size < unseen.size).also { if (it) unseen = left }
    }

    /** [from] goes on in [into]. Said before the store does it. */
    internal fun moved(from: WindowID, into: WindowID) {
        if (unseen.values.any { it.window == from }) unseen = unseen.mapValues { (_, row) -> if (row.window == from) row.copy(window = into) else row }
    }

    /** The person closed all private tabs, and means those too that nobody can see now. Those that show are closed in the store. True: as [closed]. */
    internal fun endUnseen(): Boolean {
        if (!isIn) endsAll = true
        return hasUnseen.also { unseen = emptyMap() }
    }

    // Reading

    /** What the files that nobody has seen said, the newest first. */
    internal class Answers(val files: List<Pair<Int, Answer<KeptPrivateTabs>>>)

    /** Some private tabs are there that no window shows. */
    internal val hasUnseen: Boolean get() = unseen.isNotEmpty()

    /** Asks the files that nobody has seen. This may take as long as the Keystore likes. */
    internal suspend fun ask() = Answers(unseen.values.map { it.file }.distinct().sortedDescending().map { it to disk.read(it) })

    /** What of [answers] counts now: the tabs that have a row for that file, each in the window of its row. */
    internal fun standing(answers: Answers): PrivateTabsPicture {
        val windows = LinkedHashMap<WindowID, MutableList<TabEntry>>()
        val splits = ArrayList<TabSplit>()
        for ((number, kept) in present(answers)) {
            for (tab in kept.tabs) if (isIn(number, tab.id)) windows.getOrPut(unseen.getValue(tab.id).window, ::ArrayList) += tab
            splits += kept.splits.filter { split -> split.tabs.all { isIn(number, it) } && split.tabs.distinctBy { unseen.getValue(it).window }.size == 1 }
        }
        return PrivateTabsPicture(windows, splits)
    }

    private fun isIn(file: Int, tab: TabID) = unseen[tab]?.file == file

    private fun present(answers: Answers) = answers.files.mapNotNull { (number, answer) -> (answer as? Answer.Present)?.let { number to it.content } }

    /**
     * [areIn]: what [standing] said of them is in the store. If not, they will be asked again. True: some tabs are lost for good, and the session has to be
     * written without their rows.
     */
    internal fun took(answers: Answers, areIn: Boolean): Boolean {
        val gone = HashSet<Int>()
        for ((number, answer) in answers.files) when (answer) {
            Answer.Refused, Answer.Shut -> if (unseen.values.any { it.file == number }) refused += number
            Answer.Absent, Answer.Lost -> gone += number
            Answer.NotNow, is Answer.Present -> Unit
        }
        if (areIn) for ((number, kept) in present(answers)) {
            for (tab in kept.tabs) {
                if (!isIn(number, tab.id)) holdsClosed = true else {
                    sealed[tab.id] = number
                    kept.states[tab.id]?.let { restored[tab.id] = it }
                }
            }
            gone += number
        }
        refused -= gone
        val before = unseen.size
        unseen = unseen.filterValues { it.file !in gone }
        return unseen.size < before
    }

    /** The list and place of a tab that came back, once: whoever makes its page calls this. */
    fun takeState(tab: TabID): TabRestorationState? = restored.remove(tab)

    // Writing

    /** The tabs are in more than one file, or one holds more than them. */
    internal val needsSave: Boolean get() = holdsClosed || sealed.values.distinct().size > 1

    /**
     * One at a time. Puts the private tabs of the store into one new file. True: [rows] name it, and the session is to be written with them. False: all is as
     * it was, and what is new is in no file yet.
     */
    internal suspend fun save(): Boolean {
        val kept = snapshot()
        val were = openTabs()
        val held = holdsClosed
        holdsClosed = false
        closed.clear()
        try {
            making.withLock {
                val number = if (kept.tabs.isEmpty()) last else next()
                if (kept.tabs.isNotEmpty()) disk.write(number, kept)
                // Tabs may have come back since the snapshot, and they are still where they were.
                sealed.keys.removeAll(were)
                // One that closed meanwhile is not the one that a link has opened under its id since.
                for (tab in kept.tabs) if (tab.id in closed) holdsClosed = true else sealed[tab.id] = number
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            holdsClosed = held || holdsClosed
            note(error)
            return false
        }
        if (kept.tabs.isNotEmpty()) dropOldest()
        val open = openTabs()
        restored.keys.retainAll(open)
        sealed.keys.retainAll(open)
        return true
    }

    /** A file that no row names may still get its rows back by a loss of power, so its number is taken too. */
    private suspend fun next(): Int {
        if (!isCounted) last = maxOf(last, disk.numbers().maxOrNull() ?: 0)
        isCounted = true
        return ++last
    }

    private fun openTabs() = shown().windows.values.flatten().mapTo(HashSet()) { it.id }

    /** All of it is copied or never changes. */
    private fun snapshot(): KeptPrivateTabs {
        val now = shown()
        val tabs = now.windows.values.flatten().filter { it.url != null }
        val ids = tabs.mapTo(HashSet()) { it.id }
        val states = HashMap<TabID, TabRestorationState>()
        for (tab in ids) (stateNow(tab) ?: restored[tab])?.let { states[tab] = it.withoutSiteData().copied() }
        return KeptPrivateTabs(tabs, now.splits.filter { split -> split.tabs.size == 2 && ids.containsAll(split.tabs) }, states)
    }

    /** Once today's tabs are in their own file. The one that was left longest ago counts no more. */
    private fun dropOldest() {
        // Its last tab may have closed, or opened again by its link.
        refused.retainAll(named(unseen))
        while (refused.size > FixedChoices.privateFilesAside) {
            note(KeyRefusal(KeyRefusal.Reason.NotNow))
            val oldest = refused.min()
            refused -= oldest
            unseen = unseen.filterValues { it.file != oldest }
        }
    }

    /** Deletes the files that no row names, neither on the disk nor in the next write, and once the keys that no file needs. False: that is still to do. */
    internal suspend fun deleteOthers(): Boolean = noting {
        making.withLock {
            val others = disk.numbers() - named(rows())
            if (others.isNotEmpty()) for (number in others - named(stored() ?: return@noting false)) disk.delete(number)
            if (!isTidy) disk.tidy()
            isTidy = true
        }
        true
    }

    private fun named(rows: PrivateRows) = rows.values.mapTo(HashSet()) { it.file }

    /** Gets the key ready while the phone is unlocked. Then a write works as the phone locks. */
    suspend fun prepare() { val _ = noting { disk.prepare(); true } }

    private suspend fun noting(work: suspend () -> Boolean): Boolean = try {
        work()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        note(error)
        false
    }

    private fun note(error: Exception) = WriteFailures.note(WriteSites.privateTabs, error)
}
