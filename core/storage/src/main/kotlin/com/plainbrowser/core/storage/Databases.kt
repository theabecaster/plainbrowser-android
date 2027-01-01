package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.browsercore.idleDatabaseClose
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.loadSQLiteEarly
import java.io.File
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * All databases of the process, and the only way to open one. The app has one of these (docs/plan/01, 2.3).
 *
 * ```
 * <folder>/plain.sqlite                    the main one: every tab, the settings, and Personal's history and favorites
 * <folder>/Profiles/<id>/plain.sqlite      another profile's history and favorites
 * ```
 *
 * [gate] is asked before any file is opened. [folder] is asked off the main thread, after it: a person's folder, or that of an isolated run.
 */
class Databases internal constructor(
    private val gate: RestoreGate, private val folder: () -> File, private val loadLibrary: () -> Unit, private val pause: suspend (Duration) -> Unit = { delay(it) },
    private val idle: suspend () -> Unit = { delay(FixedChoices.idleDatabaseClose) },
) {
    constructor(gate: RestoreGate, folder: () -> File) : this(gate, folder, ::loadSQLiteEarly)

    /** No caller owns an opening, so none can cut it short for the others. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Guards what follows. */
    private val lock = Any()
    private var opening: Deferred<AppDatabase>? = null
    private var main: AppDatabase? = null
    private val profiles = LinkedHashMap<ProfileID, AppDatabase>()

    /** Deleted in this process. None opens again: a late caller would make its folder anew. */
    private val removed = HashSet<ProfileID>()

    /** Those that opened in this process, in their order. One whose turn for the upkeep came while it rested is taken out: its next opening is a first one. */
    private val opened = LinkedHashSet<ProfileID>()
    private var isMaintained = false

    /** The main database. The first caller opens it, the others wait for the same one. After a failure the next caller tries again. */
    suspend fun main(): AppDatabase = synchronized(lock) {
        opening ?: run {
            // Beside the opening's first steps, which need everything but SQLite. The first database of a process waits less for it.
            loadLibrary()
            scope.async { openMain() }.also { opening = it }
        }
    }.await()

    private suspend fun openMain(): AppDatabase = try {
        AppDatabase.open(place(::mainFile)).also {
            synchronized(lock) { main = it }
            hasOpened(Profile.defaultID)
        }
    } catch (error: Throwable) {
        synchronized(lock) { opening = null }
        throw error
    }

    /** The history database of [profile], or null when the profile was deleted. Personal's is the main one. Any other opens when it is used. */
    suspend fun database(profile: ProfileID): AppDatabase? {
        if (profile == Profile.defaultID) return main()
        return synchronized(lock) { if (profile in removed) null else profiles.getOrPut(profile) { resting(profile) } }
    }

    private fun resting(profile: ProfileID) = AppDatabase.resting(idle, onOpened = { hasOpened(profile) }) { flags ->
        Signposter.interval(Signposts.profileDataOpen) {
            AppDatabase.openWriter(place { profileFolder(it, profile).resolve(FILE) }, flags)
        }
    }

    /**
     * Keeps every database small, at most once a day ([runDailyMaintenanceIfDue]): those that are open, and each other one once it opens. Once in a process
     * for each, and only when what opened it has settled. Returns at once, and opens none: one that rests when its turn comes gets it at its next opening.
     */
    fun maintainDaily() {
        val now = synchronized(lock) {
            if (isMaintained) return
            isMaintained = true
            opened.toList()
        }
        now.forEach(::maintainLater)
    }

    /** Told when the file is already found open. Otherwise a turn that comes in between would be lost. */
    internal fun hasOpened(profile: ProfileID) {
        if (synchronized(lock) { opened.add(profile) && isMaintained }) maintainLater(profile)
    }

    private fun maintainLater(profile: ProfileID) {
        val _ = scope.launch {
            pause(FixedChoices.maintenanceLaunchDelay)
            val database = synchronized(lock) {
                // Before the look whether it rests: an opening right after that look plans the next turn.
                opened -= profile
                if (profile == Profile.defaultID) main else profiles[profile]
            }
            database?.maintainInTheBackground(
                // Not beside a deletion, which still waits for somebody who reads.
                begin = { synchronized(lock) { profile !in removed && opened.add(profile) } },
                isWanted = { synchronized(lock) { profile !in removed } },
            )
        }
    }

    /** Returns when nothing opens, waits or is maintained. For tests. */
    internal suspend fun idle() = scope.coroutineContext.job.children.toList().joinAll()

    /**
     * Deletes the database of a deleted profile. What reads or writes it ends first, and what comes later fails as closed. False when files are
     * left: whoever keeps the list of what still has to go tries again. Once begun it is not cut short.
     */
    suspend fun remove(profile: ProfileID): Boolean {
        require(profile != Profile.defaultID) { "Personal's data is the main database" }
        val database = synchronized(lock) {
            removed += profile
            profiles[profile]
        }
        return withContext(NonCancellable) {
            // Nobody gets this database any more, whatever becomes of its files.
            database?.history?.goes()
            database?.close()
            // Only now: one whose close failed is still open, and the next try has to close it.
            synchronized(lock) { profiles -= profile }
            // The profile's folder may be a link: that one goes, and what it leads to stays.
            val gone = place { profileFolder(it, profile).parentFile }.resolve(profile.iosText)
            withContext(Dispatchers.IO) { gone.deleteTree() }
        }
    }

    /** Frees the memory of every database that is open, one after another. It opens none. */
    suspend fun releaseMemory() = Signposter.interval(Signposts.databaseMemoryRelease) {
        for (database in synchronized(lock) { listOfNotNull(main) + profiles.values }) {
            try {
                database.releaseMemory()
            } catch (_: DatabaseException) {
                // Its profile was deleted meanwhile, or SQLite had none to give. Nobody waits for this, and the next one goes on.
            }
        }
    }

    /** The path that [of] makes from the databases' folder, once files may be opened there. */
    private suspend fun place(of: (File) -> File): File = withContext(Dispatchers.IO) {
        TestIsolation.prepare()
        gate.pass()
        // Whoever builds the path must ask for the isolation too. The check holds when he forgot.
        of(folder().absoluteFile.normalize()).also(TestIsolation::requireInside)
    }

    internal companion object {
        /** The names are part of the backup's format (docs/plan/04, D9). */
        const val FILE = "plain.sqlite"

        fun mainFile(folder: File) = folder.resolve(FILE)

        fun profileFolder(folder: File, profile: ProfileID) = folder.resolve("Profiles").resolve(profile.iosText)
    }
}
