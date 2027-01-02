package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.prepareText
import com.plainbrowser.core.browsercore.takesPlaceOf
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.storage.ClearPart.Kind
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.FileTime
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What Clear History and Data takes outside of the databases. This is the whole list, and nothing in it has a default: a Plain that lacks one of these
 * cannot build a [BrowsingDataClearer], and so cannot offer the row in Settings.
 *
 * Each may run twice, and throws when it has not done all of its work. Then it runs again at the next start.
 */
class ClearedElsewhere(
    /** Every profile but Personal. */
    val otherProfiles: suspend () -> List<ProfileID>,
    /** Before the rows go. When this returns, no icon that was being fetched may be stored any more. While it fails, no database is done. */
    val stopIconFetches: suspend () -> Unit,
    /** What each window showed when it was left, with its picture: an address for the first frame of the next start. Behind the writes that are under way. */
    val clearLaunchRecords: suspend () -> Unit,
    /** What is kept in memory of the rows that are gone: the list of downloads without the running ones, short titles, a friend's link. */
    val forgetCopies: suspend (end: Instant?) -> Unit,
    /** Everything the engine keeps for the websites of these profiles, Personal's among them. With an end: unless it began later. Returns those it could not clear. */
    val clearWebsiteData: suspend (Set<ProfileID>, end: Instant?) -> Set<ProfileID>,
    /** After the websites: a page that was open until then may have handed in more. Writes the file of every regular tab anew, without `sessionStorage`, form text and engine bytes: open, archived and recently closed ones. */
    val rewriteTabFiles: suspend () -> Unit,
    /** The hearts that this phone filled in Site Comments. */
    val eraseHearts: suspend () -> Unit,
    /** The comment mentions that Messages keeps on this phone. */
    val clearCommentMentions: suspend () -> Unit,
    /** What was written for appeals that are not sent. */
    val forgetAppealWords: suspend () -> Unit,
    /** The file behind a picture of a page that was copied, of a private one too. With an end: unless it was copied later. */
    val deleteCopiedPicture: suspend (end: Instant?) -> Unit,
    /** The icons may be fetched again, the widgets' too. At the end, whatever happened. */
    val fetchIconsAgain: suspend () -> Unit,
)

/**
 * Clear History and Data (docs/plan/04, D15; iOS: `LiveBrowsingDataClearer`). The app has one. What goes and what stays: [BrowsingDataTables], [SettingKey]
 * and [ClearedElsewhere]. The files of downloads and open tabs stay.
 *
 * Before anything goes, a mark on the disk says what has to. Each part that is done leaves it, and it is deleted with the last one. So a clear that the end of
 * the process cut short, or of which a part failed, is finished by [finishAtStart].
 *
 * While it runs it takes everything, whatever its date: a clock that was set back must leave nothing. So does the start after a process that ended in the
 * middle. Only once somebody was told that it failed does the time count, for what is done from then on has to stay. The mark then has another name, and
 * nothing else: a full disk cannot keep it from that.
 */
class BrowsingDataClearer(
    private val databases: Databases,
    private val siteChoices: SiteChoices,
    private val suggestion: SuggestionNotes,
    private val generation: ClearGeneration,
    private val elsewhere: ClearedElsewhere,
    private val clock: () -> Instant = Clock.System::now,
    /** The one that no backup holds. */
    private val folder: () -> File,
) {
    /** No caller owns a clear, so none can cut it short. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turn = Mutex()
    private val running get() = folder().resolve(ClearMark.RUNNING)
    private val failed get() = folder().resolve(ClearMark.FAILED)

    /** Clears it all. False when something is left: then say that it failed, and never that it is done. */
    suspend fun clear(): Boolean = alone {
        // Before anything that can fail. Its part of the mark does it again, and then the disk has it.
        val _ = tried { suggestion.forgetSite() }
        val mark = try {
            val mark = ClearMark(clock(), parts(elsewhere.otherProfiles()))
            // All that needs room comes first. Until the last step nothing is removed, and an earlier clear still owes what it owed.
            val next = running.prepareText(mark.text)
            generation.raise()
            next.takesPlaceOf(running)
            mark
        } catch (error: Exception) {
            WriteFailures.note(WriteSites.clearData, error)
            // It may have its name already, and only the drive has not said so.
            report()
            return@alone false
        }
        work(mark, end = null)
    }

    /**
     * For Clear in History, with any range: the site that the suggestion of a page appearance keeps has no time. False when it is left. Then it is owed, and
     * goes at the next start.
     */
    suspend fun forgetSuggestion(): Boolean = scope.async {
        if (tried { clear(ClearPart(Kind.Suggestion), end = null) }) return@async true
        turn.withLock { val _ = tried { owe(ClearPart(Kind.Suggestion)) } }
        false
    }.await()

    private fun owe(part: ClearPart) {
        val file = if (running.exists()) running else failed
        val owed = readMark(file)
        // A damaged one means all parts already.
        if (owed != null && owed.mark == null) return
        val mark = owed?.mark ?: ClearMark(clock(), emptyList())
        if (part !in mark.parts) file.holds(mark.copy(parts = mark.parts + part))
    }

    /**
     * Finishes a clear that was not. At every start, before the first page loads. With nothing to finish it is a look at the disk and one date there. False when
     * something is left for the next start; the browser opens all the same.
     */
    @IgnorableReturnValue
    suspend fun finishAtStart(): Boolean = alone {
        // One that runs owes all that an earlier one did.
        val isRunning = running.exists()
        val file = if (isRunning) running else failed
        val owed = readMark(file)
        val lastStart = lastStart()
        // With a damaged mark of a failed one the last start still says something, should this one be cut short.
        if (isRunning || owed == null || owed.mark != null) startsNow()
        if (owed == null) return@alone true
        var others: List<ProfileID>? = null
        val _ = tried { others = elsewhere.otherProfiles() }
        val known = others
        // A file that was written before the clear and comes back late counts no more. After one that failed it does: somebody has browsed since.
        if (isRunning && !tried { generation.raise() }) return@alone false.also { report() }
        if (owed.mark == null) {
            // Nobody knows what a damaged one meant. Without the names of the other profiles it has to stay.
            val end = if (isRunning) null else failedBy(file, lastStart)
            val mark = ClearMark(end ?: clock(), parts(known.orEmpty()))
            // From here on the mark says it again, and this start has its time.
            if (!isRunning && known != null && tried { failed.holds(mark) }) startsNow()
            val isDone = work(mark, end, isWhole = known != null)
            if (readMark(failed).let { it == null || it.mark != null }) startsNow()
            return@alone isDone
        }
        // A profile that is deleted by now has nothing left to clear.
        val parts = owed.mark.parts.filter { known == null || it.profile == null || it.profile == Profile.defaultID || it.profile in known }
        work(owed.mark.copy(parts = parts), end = if (isRunning) null else owed.mark.begun)
    }

    /** When the start before this one was, if it is known. */
    private fun lastStart(): Instant? = folder().resolve(LAST_START).lastModified().takeIf { it > 0 }?.let(Instant::fromEpochMilliseconds)

    private fun startsNow() {
        val file = folder().resolve(LAST_START)
        val now = clock().toEpochMilliseconds()
        val _ = runCatching {
            if (!file.setLastModified(now)) {
                file.parentFile!!.mkdirs()
                file.writeBytes(ByteArray(0))
                val _ = file.setLastModified(now)
            }
        }
    }

    /**
     * For a failed clear whose mark no longer says when it began: by the mark's own date. A clock that was wrong must not take more, so of dates that do not
     * fit the earliest counts.
     */
    private fun failedBy(file: File, lastStart: Instant?): Instant {
        val date = Instant.fromEpochMilliseconds(file.lastModified())
        val now = clock()
        return if (lastStart != null && date in lastStart..now) date else minOf(date, now, lastStart ?: now)
    }

    /** The new file has the date of its clear before it has the name, as that is all a damaged one has left to say. If it cannot get it, the old file stays. */
    private fun File.holds(mark: ClearMark) {
        val next = prepareText(mark.text)
        val _ = Files.setLastModifiedTime(next.toPath(), FileTime.fromMillis(mark.begun.toEpochMilliseconds()))
        next.takesPlaceOf(this)
    }

    private suspend fun alone(work: suspend () -> Boolean): Boolean = scope.async { turn.withLock { work() } }.await()

    private fun parts(others: List<ProfileID>): List<ClearPart> = Kind.entries.flatMap { kind ->
        when (kind) {
            Kind.ProfileDatabase -> others.map { ClearPart(kind, it) }
            Kind.WebsiteData -> (listOf(Profile.defaultID) + others).map { ClearPart(kind, it) }
            else -> listOf(ClearPart(kind))
        }
    }

    /** Does what [mark] names. A part that fails does not keep the others from their turn. If it is not [isWhole], what is on the disk stays there. */
    private suspend fun work(mark: ClearMark, end: Instant?, isWhole: Boolean = true): Boolean {
        val file = if (running.exists()) running else failed
        var left = mark.parts
        fun leaves(done: Set<ClearPart>) {
            left = left - done
            // If it cannot be written, the part is only done once more.
            if (isWhole && done.isNotEmpty() && left.isNotEmpty()) { val _ = runCatching { file.holds(mark.copy(parts = left)) } }
        }

        val iconsStopped = tried { elsewhere.stopIconFetches() }
        tried { settle(mark.parts) }
        for (kind in Kind.entries) {
            val parts = mark.parts.filter { it.kind == kind }
            if (kind == Kind.WebsiteData) leaves(clearWebsiteData(parts, end)) else for (part in parts) {
                val isDone = tried { clear(part, end) }
                // A page that could not leave the old profile saves what that one holds once more.
                val isForGood = if (kind.isDatabase) iconsStopped else kind != Kind.TabFiles || left.none { it.kind == Kind.WebsiteData }
                if (isDone && isForGood) leaves(setOf(part))
            }
        }
        tried { elsewhere.fetchIconsAgain() }
        // The one that runs last: without it an earlier one would count again.
        val isDone = left.isEmpty() && isWhole && tried {
            failed.deleteForGood()
            running.deleteForGood()
        }
        if (!isDone) report()
        return isDone
    }

    /** From here on somebody browses again. */
    private fun report() {
        if (running.exists()) { val _ = runCatching { running.takesPlaceOf(failed) }.onFailure { WriteFailures.note(WriteSites.clearData, it) } }
    }

    private suspend fun clear(part: ClearPart, end: Instant?): Unit = when (part.kind) {
        Kind.Suggestion -> {
            suggestion.forgetSite()
            databases.main().makeDurable()
        }
        Kind.LaunchRecords -> elsewhere.clearLaunchRecords()
        Kind.MainDatabase -> {
            val main = databases.main()
            main.clearBrowsingData(end)
            // Behind what they still had to write, so that no choice outlives its row. Then the disk: a loss of power must not bring back what no mark names.
            eachInTurn(listOf(siteChoices::clear, { elsewhere.forgetCopies(end) }, main::makeDurable))
        }
        Kind.ProfileDatabase -> clearProfile(part.profile!!, end)
        Kind.WebsiteData -> error("all profiles at once")
        Kind.TabFiles -> elsewhere.rewriteTabFiles()
        Kind.Hearts -> elsewhere.eraseHearts()
        Kind.CommentMentions -> elsewhere.clearCommentMentions()
        Kind.AppealWords -> elsewhere.forgetAppealWords()
        Kind.CopiedPicture -> elsewhere.deleteCopiedPicture(end)
    }

    /** Nothing is left to do when the profile was deleted, meanwhile too: its files went with it. */
    private suspend fun clearProfile(profile: ProfileID, end: Instant?) {
        val database = databases.database(profile) ?: return
        try {
            database.clearBrowsingData(end)
            database.makeDurable()
        } catch (error: DatabaseException) {
            if (databases.database(profile) != null) throw error
        }
    }

    /** Returns the parts that are done. */
    private suspend fun clearWebsiteData(parts: List<ClearPart>, end: Instant?): Set<ClearPart> {
        if (parts.isEmpty()) return emptySet()
        var failed = parts.mapNotNull { it.profile }.toSet()
        val _ = tried { failed = elsewhere.clearWebsiteData(failed, end) }
        return parts.filterTo(HashSet()) { it.profile !in failed }
    }

    /** Waits for what is still being written. What cannot be written waits on, and goes with its part. */
    private suspend fun settle(parts: List<ClearPart>) = eachInTurn(
        listOf<suspend () -> Unit>(siteChoices::flush) + parts.mapNotNull { part ->
            when (part.kind) {
                Kind.MainDatabase -> suspend { databases.main().history.flush() }
                Kind.ProfileDatabase -> suspend { databases.database(part.profile!!)?.history?.flush() ?: Unit }
                else -> null
            }
        },
    )

    private suspend fun tried(work: suspend () -> Unit): Boolean = try {
        work()
        true
    } catch (error: Exception) {
        WriteFailures.note(WriteSites.clearData, error)
        false
    }

    /** [mark] is null for one that cannot be read. */
    private class Owed(val mark: ClearMark?)

    private fun readMark(file: File): Owed? = try {
        Owed(ClearMark.of(Files.readAllBytes(file.toPath()).decodeToString()))
    } catch (_: NoSuchFileException) {
        null
    } catch (_: IOException) {
        Owed(null)
    }

    private companion object {
        /** Empty. Its date is all it has to say. */
        const val LAST_START = "last-start"
    }
}
