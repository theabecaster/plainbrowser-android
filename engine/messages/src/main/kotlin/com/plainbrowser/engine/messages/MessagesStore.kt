package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.durableCheckpointWait
import com.plainbrowser.core.browsercore.messagesFailuresPerAccount
import com.plainbrowser.core.browsercore.messagesWaitingRowBytes
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseFile
import com.plainbrowser.core.sqlite.DatabaseWriter
import com.plainbrowser.core.sqlite.Migrator
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.readAtRest
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** What a write is, for the disk. In doubt it is [LASTING]. */
enum class Write {
    /** On the disk when it returns, also after a loss of power. The server deletes what was acknowledged, so a lost commit would be a message lost for good. */
    LASTING,

    /**
     * A loss of power may take it back, never a part of it, and never the end of the process. Every later [LASTING] write brings it to the disk too.
     * Only for these, whose loss nobody can see: that a notification row stands as wanted ([RowLedger.confirm]) and the same of a countdown's card
     * ([CountdownLines.confirm]), since the next start asks the system and writes it again; the sweep of lines whose time is over, which the next
     * sweep does again; and how far the queue is acknowledged, which the server hears again ([QueueDrain.acknowledge]).
     */
    LIGHT,

    /**
     * [LASTING], and what it deleted or overwrote is in none of the store's files when it returns: the log, which still holds the old pages, is
     * emptied. A reader with an older view can prevent that for a while ([FixedChoices.durableCheckpointWait]); then the next write does it, or the next start.
     */
    WIPING,
}

/**
 * How often the server has said that this phone's place is not in its queue, which begins anew then ([QueueDrain]), and which of these the disk knows. It is about the queue and not about a
 * session: whoever signs in to the same account next has the same store, and the same place in it.
 */
internal class QueueBeginning {
    private val words = AtomicInteger()

    /** The last one that was heard. What was asked for, or read, before it is of another queue. */
    val heard get() = words.get()

    /** The last one that is on the disk: both places are 0 since. */
    @Volatile var written = 0

    fun hear() { val _ = words.incrementAndGet() }
}

/** The database of Messages, `messages.sqlite` (docs/plan/05, MS-176). Whoever works for an account has it by way of an [AccountStore]. */
class MessagesStore private constructor(private val writer: DatabaseWriter, private val damage: StoreDamage) {
    /** Something that was deleted may still stand in the log. So it is at each opening: a process that died between a wiping write and its wipe left the old pages there. */
    @Volatile private var isWipeOwed = true

    internal val beginning = QueueBeginning()

    suspend fun <T> read(body: (Database) -> T): T = writer.read(body)

    /** One transaction, whole or not at all. */
    suspend fun <T> write(kind: Write = Write.LASTING, body: (Database) -> T): T = when (kind) {
        Write.LASTING -> writer.write(body)
        // A cancel would interrupt the way back to FULL as well.
        Write.LIGHT -> withContext(NonCancellable) {
            writer.writeWithoutTransaction { db ->
                db.execute("PRAGMA synchronous = NORMAL")
                try { db.transaction { body(db) } } finally { db.execute(FULL) }
            }
        }
        Write.WIPING -> writer.write { db -> body(db).also { removed() } }
    }.also { cleanUp(mayWait = kind == Write.WIPING) }

    /** One transaction of which only [body] can say what it is: [Write.WIPING] if [wipes] says so of its result, otherwise [Write.LASTING]. */
    suspend fun <T> write(wipes: (T) -> Boolean, body: (Database) -> T): T {
        var isWiping = false
        return writer.write { db -> body(db).also { isWiping = wipes(it); if (isWiping) removed() } }.also { cleanUp(isWiping) }
    }

    /**
     * In a transaction that removes a text. A damaged store that was put aside may hold the same one, and its loss harms nobody. After the body, which may refuse: then nobody has
     * removed anything.
     */
    private fun removed() { val _ = damage.dropCopy(); isWipeOwed = true }

    private suspend fun cleanUp(mayWait: Boolean) {
        if (isWipeOwed) wipe(mayWait)
        // A copy that did not go: again, as with the log.
        if (damage.isCopyOwed) withContext(NonCancellable + Dispatchers.IO) { val _ = damage.dropCopy() }
    }

    /** The write before it has ended well, whatever becomes of this. A write that owes nothing itself does not wait for a reader. */
    private suspend fun wipe(mayWait: Boolean) = withContext(NonCancellable) {
        val _ = runCatching {
            writer.writeWithoutTransaction {
                it.emptyLog(if (mayWait) FixedChoices.durableCheckpointWait else Duration.ZERO)
                isWipeOwed = false
            }
        }
    }

    /** [body] in the writer's turn: every write that began before has ended, and the next one has not begun. For looking, not for writing. */
    internal suspend fun <T> inTurn(body: (Database) -> T): T = withContext(NonCancellable) { writer.writeWithoutTransaction(body) }

    suspend fun close() = writer.close()

    companion object {
        const val FILE = "messages.sqlite"
        private const val FULL = "PRAGMA synchronous = FULL"

        /** Opens or makes the store in [folder], and brings it up to date. */
        internal suspend fun open(folder: File, damage: StoreDamage = StoreDamage(folder)): MessagesStore {
            val writer = DatabaseFile(folder.resolve(FILE), Migrator().also(::registerStoreMigrations), iosStoreMigrations).open(::prepare)
            try {
                // After the opening, which asks for NORMAL. The readers write nothing.
                writer.writeWithoutTransaction { it.execute(FULL) }
            } catch (error: Throwable) {
                withContext(NonCancellable) { runCatching { writer.close() }.onFailure(error::addSuppressed) }
                throw error
            }
            return MessagesStore(writer, damage).apply { wipe(mayWait = false) }
        }

        /** Lets [body] read a store that nobody has open, as it lies there: it is not brought up to date, and one of a newer Plain is read too. */
        internal suspend fun <T> look(folder: File, body: (Database) -> T): T = readAtRest(folder.resolve(FILE), body)

        /** On every connection: what is unsent or deleted is overwritten, and not only marked as free. */
        private fun prepare(db: Database) = db.execute("PRAGMA secure_delete = ON")
    }
}

/**
 * Every migration in its order. They are only added at the end: never change, rename or move one that has shipped. One of the iPhone after
 * `m28.reaction-evidence` is copied under its own name; one of Android's own begins with `android.`.
 */
internal fun registerStoreMigrations(migrator: Migrator) = migrator.run {
    register("android.baseline.m28", ::createStoreBaseline)
    register("android.1.notifications", ::createNotificationTables)
    // A row that does not open is looked for by its sender and its name (StoreLedger.isKnown).
    register("android.2.failures") { it.execute("CREATE INDEX android_receive_failure_on_sender ON receive_failure(sender_account, sender_device, client_id)") }
    register("android.3.queue", ::createQueueTables)
    register("android.4.waiting", ::createWaitingTables)
}

/**
 * How often the queue of this store has begun anew ([QueuePlaces.beginAnew]), and in which of them each row stood that waits. What was here before has no line, which is 0. So the first
 * count is 1, and every row from now on comes after every removal that is known.
 */
private fun createQueueTables(db: Database) {
    db.execute("CREATE TABLE android_queue (id INTEGER PRIMARY KEY CHECK (id = 1), beginning INTEGER NOT NULL)")
    db.execute("INSERT INTO android_queue VALUES (1, 1)")
    for (table in listOf("held_commit", "held_envelope")) {
        db.execute("CREATE TABLE android_$table (held_id INTEGER PRIMARY KEY REFERENCES $table(id) ON DELETE CASCADE, beginning INTEGER NOT NULL)")
    }
}

/**
 * What waits for a key or a commit, and its limits ([StoreWaiting]). Who holds how much, and for whose keys a row waits, follow the rows themselves: whatever takes a row out, these go with it.
 */
private fun createWaitingTables(db: Database) {
    // For whose keys a row waits, beside whoever sent or signed it ([StoreWaiting.waitsFor]).
    for (table in listOf("held_commit", "held_envelope")) {
        db.execute("CREATE TABLE android_${table}_for (held_id INTEGER NOT NULL REFERENCES $table(id) ON DELETE CASCADE, account TEXT NOT NULL, PRIMARY KEY (held_id, account)) WITHOUT ROWID")
        db.execute("CREATE INDEX android_${table}_for_on_account ON android_${table}_for(account)")
    }
    db.execute("CREATE TABLE android_held_by (account TEXT PRIMARY KEY, bytes INTEGER NOT NULL) WITHOUT ROWID")
    // One line for each chat, and one without a name for all that show nowhere: how many did not open, the message that says so, and the last place of them. Whoever deletes that has seen it.
    db.execute("CREATE TABLE android_unopened (chat TEXT PRIMARY KEY, count INTEGER NOT NULL, message_id INTEGER REFERENCES message(id) ON DELETE CASCADE, last INTEGER NOT NULL, at INTEGER NOT NULL) WITHOUT ROWID")
    db.execute("CREATE INDEX android_unopened_on_message ON android_unopened(message_id)")
    // The version that it names, which says what a chat may lack ([StoreChains.isNamedAbove]).
    db.execute("CREATE TABLE android_held_envelope_version (held_id INTEGER PRIMARY KEY REFERENCES held_envelope(id) ON DELETE CASCADE, chat TEXT NOT NULL, version INTEGER NOT NULL)")
    db.execute("CREATE INDEX android_held_envelope_version_in_chat ON android_held_envelope_version(chat, version)")
    for (id in db.fetchAll("SELECT id FROM held_envelope") { it.long(0) }) {
        StoreChains.version(db.fetchOne("SELECT plaintext FROM held_envelope WHERE id = ?", arguments(id)) { it.blob(0) }!!)?.let { StoreChains.noteVersion(db, id, it) }
    }
    db.execute("CREATE INDEX android_held_envelope_on_chat ON held_envelope(conversation_server_id)")
    // Each envelope is looked for by its name when it comes and when it goes, and the reasons that nobody sees are counted for each one that is added.
    db.execute("CREATE INDEX android_held_envelope_on_name ON held_envelope(conversation_server_id, sender_account, sender_device, client_id)")
    db.execute("CREATE INDEX android_receive_failure_on_unseen ON receive_failure(sender_account) WHERE message_id IS NULL")
    // For whom these wait was never noted, so nobody's answer has given them a new age. Theirs begins with the first look at the queue ([StoreWaiting.forgetLaterTimes]).
    for (table in listOf("held_commit", "held_envelope")) db.execute("UPDATE $table SET received_at = ${Long.MAX_VALUE}")
    val row = FixedChoices.messagesWaitingRowBytes
    StoreWaiting.countAnew(db)
    db.execute(
        """
        CREATE TRIGGER android_held_envelope_in AFTER INSERT ON held_envelope BEGIN
          INSERT INTO android_held_by VALUES (new.sender_account, length(new.plaintext) + $row) ON CONFLICT (account) DO UPDATE SET bytes = bytes + excluded.bytes;
        END
        """.trimIndent(),
    )
    db.execute(
        """
        CREATE TRIGGER android_held_envelope_out AFTER DELETE ON held_envelope BEGIN
          UPDATE android_held_by SET bytes = bytes - (length(old.plaintext) + $row) WHERE account = old.sender_account;
          DELETE FROM android_held_by WHERE account = old.sender_account AND bytes <= 0;
        END
        """.trimIndent(),
    )
    val most = FixedChoices.messagesFailuresPerAccount
    // Of what is here already only the newest stay, and the others are counted, as from now on.
    val name = "conversation_server_id, sender_account, sender_device, client_id"
    val tooMany = "SELECT $name, at FROM (SELECT $name, at, row_number() OVER (PARTITION BY sender_account ORDER BY at DESC, $name) AS n FROM receive_failure WHERE message_id IS NULL) WHERE n > $most"
    val (count, last) = db.fetchOne("SELECT count(*), coalesce(max(at), 0) FROM ($tooMany)") { it.long(0) to it.long(1) }!!
    StoreWaiting.countUnseen(db, last, count)
    db.execute("DELETE FROM receive_failure WHERE ($name) IN (SELECT $name FROM ($tooMany))")
    // The reason of a message that is deleted belongs to nothing any more, and of those only so many are kept ([StoreLedger.noteFailure]).
    db.execute(
        """
        CREATE TRIGGER android_receive_failure_unseen AFTER UPDATE OF message_id ON receive_failure WHEN new.message_id IS NULL AND old.message_id IS NOT NULL
          AND (SELECT count(*) FROM (SELECT 1 FROM receive_failure WHERE sender_account = new.sender_account AND message_id IS NULL LIMIT $most + 1)) > $most BEGIN
          DELETE FROM receive_failure WHERE conversation_server_id = new.conversation_server_id AND sender_account = new.sender_account AND sender_device = new.sender_device AND client_id = new.client_id;
        END
        """.trimIndent(),
    )
}

/** What Android must know of its notification rows, countdown cards and alarms, because the system does not tell (docs/plan/05, 2.6 and 2.19). */
private fun createNotificationTables(db: Database) {
    // One line for each notification row (RowLedger). What is on screen and what must never come back have two lifetimes.
    db.execute(
        """
        CREATE TABLE android_row (
          generation INTEGER NOT NULL,
          tag TEXT NOT NULL,
          wanted_seq INTEGER,
          wanted_stage INTEGER,
          shown_seq INTEGER,
          shown_stage INTEGER,
          source BLOB,
          alerted INTEGER NOT NULL DEFAULT 0,
          read INTEGER NOT NULL DEFAULT 0,
          swiped INTEGER NOT NULL DEFAULT 0,
          changed_at INTEGER NOT NULL,
          PRIMARY KEY (generation, tag)
        ) WITHOUT ROWID
        """.trimIndent(),
    )
    // Exact messages, not a position: the one before an unsent message may still be shown.
    db.execute(
        """
        CREATE TABLE android_row_gone (
          generation INTEGER NOT NULL,
          tag TEXT NOT NULL,
          seq INTEGER NOT NULL,
          PRIMARY KEY (generation, tag, seq),
          FOREIGN KEY (generation, tag) REFERENCES android_row(generation, tag) ON DELETE CASCADE
        ) WITHOUT ROWID
        """.trimIndent(),
    )
    // One line for each countdown (CountdownLines). The ends are the server's, in ms.
    db.execute(
        """
        CREATE TABLE android_countdown (
          generation INTEGER NOT NULL,
          key TEXT NOT NULL,
          rev INTEGER NOT NULL,
          state INTEGER NOT NULL,
          ends_at INTEGER NOT NULL,
          card INTEGER NOT NULL,
          applied_rev INTEGER,
          applied_ends_at INTEGER,
          applied_card INTEGER,
          swiped INTEGER NOT NULL DEFAULT 0,
          written_at INTEGER NOT NULL,
          PRIMARY KEY (generation, key)
        ) WITHOUT ROWID
        """.trimIndent(),
    )
    // The reminders. `rings_at` is the same end on the phone's own clock, which is all there is after a restart without a network.
    db.execute(
        """
        CREATE TABLE android_deadline (
          generation INTEGER NOT NULL,
          key TEXT NOT NULL,
          rev INTEGER NOT NULL,
          ends_at INTEGER NOT NULL,
          rings_at INTEGER NOT NULL,
          rung_for INTEGER,
          PRIMARY KEY (generation, key)
        ) WITHOUT ROWID
        """.trimIndent(),
    )
}
