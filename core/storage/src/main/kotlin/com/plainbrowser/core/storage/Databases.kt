package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.loadSQLiteEarly
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
class Databases internal constructor(private val gate: RestoreGate, private val folder: () -> File, private val loadLibrary: () -> Unit) {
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

    /** The main database. The first caller opens it, the others wait for the same one. After a failure the next caller tries again. */
    suspend fun main(): AppDatabase = synchronized(lock) {
        opening ?: run {
            // Beside the opening's first steps, which need everything but SQLite. The first database of a process waits less for it.
            loadLibrary()
            scope.async { openMain() }.also { opening = it }
        }
    }.await()

    private suspend fun openMain(): AppDatabase = try {
        AppDatabase.open(place(::mainFile)).also { synchronized(lock) { main = it } }
    } catch (error: Throwable) {
        synchronized(lock) { opening = null }
        throw error
    }

    /** The history database of [profile], or null when the profile was deleted. Personal's is the main one. Any other opens when it is used. */
    suspend fun database(profile: ProfileID): AppDatabase? {
        if (profile == Profile.defaultID) return main()
        return synchronized(lock) { if (profile in removed) null else profiles.getOrPut(profile) { resting(profile) } }
    }

    private fun resting(profile: ProfileID) = AppDatabase.resting { flags ->
        Signposter.interval(Signposts.profileDataOpen) {
            AppDatabase.openWriter(place { profileFolder(it, profile).resolve(FILE) }, flags)
        }
    }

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
