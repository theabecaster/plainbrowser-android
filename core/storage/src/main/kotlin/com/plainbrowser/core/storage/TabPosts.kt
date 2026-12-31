package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.tabPostLimit
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseType
import com.plainbrowser.core.sqlite.StatementArguments
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.decode
import com.plainbrowser.core.sqlite.questionMarks

/** A tab's post: [post] is JSON that the web side writes and reads, and [showsPost] says whether it or the full site is the tab's page. */
data class TabPost(val post: String, val showsPost: Boolean) {
    override fun toString() = "TabPost"
}

/** The chat message that a tab's post was opened from: where Back leads. */
data class TabPostOpener(val conversationID: String, val messageID: String) {
    override fun toString() = "TabPostOpener"
}

/**
 * A tab's post and the chat it came from, kept for the next start (docs/plan/04, D8; iOS: `PostFrames`, `messages.postOpeners`). The rows are
 * written by the tabs' own writer: they go in the transaction in which their tab closes or goes to the archive. Of a private tab nothing is kept.
 *
 * The reads throw when they fail: run them through [LaunchRead]. Nothing is written over then, and what this run noted counts before what is read.
 * Any thread may call.
 */
class TabPosts internal constructor(private val writer: TabSessionWriter) {
    /** What this run noted. The last noted stands last; null: there is none any more. */
    private val posts = LinkedHashMap<TabID, TabPost?>()
    private val openers = LinkedHashMap<TabID, TabPostOpener?>()

    /** How often [forgetOpeners] was called, and whether the rows of before may still be there. They count for nobody then. */
    private var forgotten = 0
    private var mayBeStored = true

    /** The tab's post became its page or stopped being it. Null: it has none any more. */
    fun note(tab: TabID, isPrivate: Boolean, post: TabPost?) = noteIn(posts, tab, isPrivate, post) { db ->
        if (post == null) return@noteIn db.execute("DELETE FROM androidPostFrame WHERE tabID = ?", arguments(tab.iosText))
        db.execute("INSERT OR REPLACE INTO androidPostFrame (tabID, post, showsPost) VALUES (?, ?, ?)", arguments(tab.iosText, post.post, post.showsPost))
        db.execute(
            "DELETE FROM androidPostFrame WHERE number <= (SELECT number FROM androidPostFrame ORDER BY number DESC LIMIT 1 OFFSET ?)",
            arguments(FixedChoices.tabPostLimit),
        )
    }

    /**
     * A chat opened the post in a tab of its own. Null: Back has used it. [isMeant] says whether the sign-in is on still that the chat belongs to. It is asked in the same step in
     * which the note is taken, so none of it comes after [forgetOpeners].
     */
    fun note(tab: TabID, isPrivate: Boolean, opener: TabPostOpener?, isMeant: () -> Boolean) = noteIn(openers, tab, isPrivate, opener, isMeant, TabSessionWriter.Change::Opener) { db ->
        if (opener == null) return@noteIn db.execute("DELETE FROM androidPostOpener WHERE tabID = ?", arguments(tab.iosText))
        db.execute("INSERT OR REPLACE INTO androidPostOpener VALUES (?, ?, ?)", arguments(tab.iosText, opener.conversationID, opener.messageID))
    }

    private fun <T> noteIn(
        noted: LinkedHashMap<TabID, T?>, tab: TabID, isPrivate: Boolean, value: T?, isMeant: () -> Boolean = { true },
        change: ((Database) -> Unit) -> TabSessionWriter.Change = TabSessionWriter.Change::Rows, write: (Database) -> Unit,
    ) {
        if (isPrivate) return
        // One step, so two notes of a tab are written in the order in which they are kept here.
        synchronized(this) {
            if (!isMeant()) return
            noted.remove(tab)
            noted[tab] = value
            writer.queue.add(change(write))
        }
    }

    /**
     * Sign Out: no tab knows any more which chat its post came from. The tabs and their posts stay. From the call on nobody gets one, and when it returns they are gone from the
     * disk for good. The sign-in they belong to has ended before.
     *
     * @throws com.plainbrowser.core.sqlite.DatabaseException the rows are still there, and this is to be called again
     */
    suspend fun forgetOpeners() {
        val deleted = synchronized(this) {
            openers.clear()
            forgotten += 1
            mayBeStored = true
            // One that is being written lands before this, or never.
            writer.queue.startAfter({ it is TabSessionWriter.Change.Opener }) {
                writer.database.writeDurably { db -> db.execute("DELETE FROM $OPENERS") }
                synchronized(this) { mayBeStored = false }
            }
        }
        deleted.await()
    }

    /** What the tabs had ends with them. One that is open again under its id has nothing until something is noted. */
    internal fun end(tabs: Set<TabID>, add: () -> Unit) = synchronized(this) {
        for (tab in tabs) {
            posts[tab] = null
            openers[tab] = null
        }
        add()
    }

    /** For the web side, before a stored tab gets its web view. The post noted longest ago comes first. */
    suspend fun posts(): Map<TabID, TabPost> {
        val stored = writer.queue.after {
            writer.database.read { db ->
                db.fetchAll("SELECT tabID, post, showsPost FROM androidPostFrame ORDER BY number") {
                    it.decode(DatabaseType.uuid, 0) to TabPost(it.decode(DatabaseType.text, 1), it.decode(DatabaseType.boolean, 2))
                }
            }
        }
        return withNoted(stored, posts).takeLast(FixedChoices.tabPostLimit).toMap()
    }

    /** For every window's Back, which asks each time and keeps no copy. More than [tabPostLimit] stored: it begins anew with none, as on iOS. */
    suspend fun openers(): Map<TabID, TabPostOpener> {
        val before = synchronized(this) { forgotten }
        val read = writer.queue.after {
            writer.database.read { db ->
                db.fetchAll("SELECT tabID, conversationID, messageID FROM androidPostOpener") {
                    it.decode(DatabaseType.uuid, 0) to TabPostOpener(it.decode(DatabaseType.text, 1), it.decode(DatabaseType.text, 2))
                }
            }
        }
        // One step with the answer: no Sign Out comes in between, nor a note that would then be deleted as an old one.
        return synchronized(this) {
            // What was read before a Sign Out, or stayed behind after one, is nobody's.
            var stored = if (forgotten == before && (forgotten == 0 || !mayBeStored)) read else emptyList()
            if (stored.size > FixedChoices.tabPostLimit) {
                val tooMany = stored.map { it.first }.filter { it !in openers }
                writer.queue.add(TabSessionWriter.Change.Rows { delete(it, tooMany, listOf(OPENERS)) })
                stored = emptyList()
            }
            withNoted(stored, openers).toMap()
        }
    }

    private fun <T : Any> withNoted(stored: List<Pair<TabID, T>>, noted: Map<TabID, T?>): List<Pair<TabID, T>> = synchronized(this) {
        stored.filter { it.first !in noted } + noted.mapNotNull { (tab, value) -> value?.let { tab to it } }
    }

    internal companion object {
        private const val OPENERS = "androidPostOpener"
        private val TABLES = listOf("androidPostFrame", OPENERS)

        fun delete(db: Database, tabs: Collection<TabID>, tables: List<String> = TABLES) {
            for (some in tabs.map { it.iosText }.chunked(500)) for (table in tables) {
                db.execute("DELETE FROM $table WHERE tabID IN (${questionMarks(some.size)})", StatementArguments.of(some))
            }
        }

        /** The rows of tabs that are not open: closed, archived, or never stored because they are private. */
        fun deleteOrphans(db: Database) {
            for (table in TABLES) {
                db.execute("DELETE FROM $table WHERE tabID NOT IN (SELECT id FROM tab WHERE NOT isArchived)")
            }
        }
    }
}
