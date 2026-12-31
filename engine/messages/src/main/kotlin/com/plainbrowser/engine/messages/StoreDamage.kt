package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.damagedLedgerRecoveryAttempts
import com.plainbrowser.core.browsercore.damagedStoreLife
import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.browsercore.facts
import com.plainbrowser.core.browsercore.isThere
import com.plainbrowser.core.browsercore.names
import com.plainbrowser.core.browsercore.replaceText
import com.plainbrowser.core.browsercore.syncNames
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseErrorKind
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/**
 * A database that SQLite calls damaged (docs/plan/05, MS-621). What cannot be read is never taken for empty: the store does not open, and nothing is said of
 * it. When three starts in a row have met it, the file is put aside, a new store takes its place, and the session stays, so that everything comes again from the
 * server. A disk that is full, busy or fails for a moment is no damage and counts for nothing.
 *
 * The copy holds a person's messages. It lies in the folder of Messages, so no backup has it, and there is one at most. It goes as soon as one of these comes:
 * Sign Out or the account's deletion ([StoreFolder.signOut]), the new store has everything ([StoreFolder.isWhole]), the first write that removes a text
 * ([Write.WIPING]), or the first start [FixedChoices.damagedStoreLife] after it was made.
 */
internal class StoreDamage(private val folder: File) {
    private val count = folder.resolve(COUNT)
    private val aside = folder.resolve(ASIDE)
    private val move = folder.resolve(MOVE)
    private val keep = folder.resolve(KEEP)
    /** This start of the process has counted. */
    private var hasCounted = false

    /** The copy was to go and did not. It is tried again at each write, and at each start for want of [KEEP]. */
    @Volatile var isCopyOwed = false
        private set

    /** What an earlier start owed. */
    @Synchronized fun recall() { isCopyOwed = !keep.isThere() && aside.isThere() }

    /** An earlier start met damage, and none since found the store whole. */
    val isSuspected get() = count.isThere()

    /** Notes that this start met damage. True: it is the third in a row, and [putAside] is due. */
    @Synchronized fun met(): Boolean {
        // A count that cannot be read begins anew: that costs a start, and never a store.
        val before = try { count.readText().toInt() } catch (_: IOException) { 0 } catch (_: NumberFormatException) { 0 }
        if (hasCounted) return before >= FixedChoices.damagedLedgerRecoveryAttempts
        count.replaceText("${before + 1}")
        hasCounted = true
        return before + 1 >= FixedChoices.damagedLedgerRecoveryAttempts
    }

    /** The store is whole. */
    @Synchronized fun ended() {
        count.deleteForGood()
        hasCounted = false
    }

    /**
     * Moves the database aside and deletes what belonged to it. That it is under way is on the disk first, so that whatever cuts it short, no store opens before [finish] has
     * ended it. [unenroll] says in the session that this phone has no device any more.
     */
    fun putAside(unenroll: () -> Unit) {
        // Its files must not mix with those of this one.
        if (!dropCopy()) throw IOException("the earlier copy is still there")
        clear()
        move.replaceText("")
        finish(unenroll)
    }

    /** Ends a putting-aside that is under way, if one is. The database goes first, since without its log it would open as if its last commits had never been. */
    fun finish(unenroll: () -> Unit) {
        if (!move.isThere()) return
        clear()
        unenroll()
        for (name in PARTS) {
            val file = folder.resolve(name)
            if (!file.isThere()) continue
            val _ = Files.createDirectories(aside.toPath())
            val _ = Files.move(file.toPath(), aside.resolve(file.name).toPath(), ATOMIC_MOVE)
            aside.syncNames()
            folder.syncNames()
        }
        // If the disk is full now, the copy goes at the next start.
        val _ = runCatching { keep.replaceText("") }
        // The store that comes next has met no damage.
        ended()
        move.deleteForGood()
    }

    /** What belonged to the store and is not put aside goes before anything is written: the disk may be full, and this makes room. */
    private fun clear() {
        for (name in folder.names()) if (name !in STAYS && !folder.resolve(name).deleteTree()) throw IOException("a file of the damaged store is still there")
        folder.syncNames()
    }

    /**
     * True: no copy is there any more. If not, it is owed, also for the next start: the word that lets it stay goes first. To take that away needs no room, where to write down a
     * debt would, and the disk may be full just now.
     */
    @Synchronized fun dropCopy(): Boolean {
        val _ = runCatching { keep.deleteForGood() }
        val isGone = aside.deleteTree()
        isCopyOwed = !isGone
        return isGone
    }

    /** At a start: one that nothing lets stay, or whose time is over. Also when the clock was set back: then nobody knows how old it is. */
    fun dropOldCopy(nowMs: Long) {
        // One that is being made has its files still to come.
        if (move.isThere()) return
        val copy = aside.facts() ?: return
        if (!keep.isThere() || nowMs - copy.lastModifiedTime().toMillis() !in 0..<FixedChoices.damagedStoreLife.inWholeMilliseconds) { val _ = dropCopy() }
    }

    companion object {
        const val ASIDE = "damaged"
        private const val COUNT = "damaged-starts"
        /** A putting-aside is under way. */
        private const val MOVE = "damaged-move"
        /** The copy may stay. Without this it goes at the next start. */
        private const val KEEP = "damaged-keep"
        /** In the order in which they are moved. */
        private val PARTS = listOf("", "-wal", "-shm").map { MessagesStore.FILE + it }
        private val STAYS = PARTS + listOf(StoreFolder.SESSION, COUNT, ASIDE, MOVE, KEEP)

        fun isDamage(error: Throwable) = error is DatabaseException && error.kind == DatabaseErrorKind.CORRUPT

        /** Reads all of it, so only when an earlier start met damage. */
        fun check(db: Database) {
            if (db.fetchAll("PRAGMA quick_check(1)") { it.text(0) } != listOf("ok")) throw DatabaseException(ResultCode.CORRUPT, "the store is damaged")
        }
    }
}
