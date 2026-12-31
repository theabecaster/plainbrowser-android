package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PackageCode
import com.plainbrowser.core.browsercore.packageReceivedKeep
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The saved packages of one profile as the screens show them (iOS: FeatureUI/Packages/PackagesModel.swift). Every change is written off the main thread,
 * and then the list is read again.
 *
 * Call it on the main thread only: that is what keeps its parts in step. Nothing here is cut short when the caller goes, so a name typed just before a
 * sheet closes is written.
 */
class PackagesModel internal constructor(private val database: suspend () -> AppDatabase, private val clock: () -> Instant) {
    constructor(database: suspend () -> AppDatabase) : this(database, Clock.System::now)

    private val list = MutableStateFlow(emptyList<SavedPackage>())
    private val keys = MutableStateFlow(emptySet<String>())
    private val loaded = MutableStateFlow(false)
    private val failed = MutableStateFlow(false)
    private val unsaved = MutableStateFlow(emptySet<Long>())

    /** Those on their way first, as [AppDatabase.packages] orders them. */
    val packages: StateFlow<List<SavedPackage>> = list.asStateFlow()

    /** The keys of all saved packages. A new one is here before it is written: the filled glyph is the answer to the tap. */
    val savedKeys: StateFlow<Set<String>> = keys.asStateFlow()

    /** The list was read at least once. */
    val isLoaded: StateFlow<Boolean> = loaded.asStateFlow()

    /** The last read failed, and none has worked yet. After one that worked the list stays as it is. */
    val loadFailed: StateFlow<Boolean> = failed.asStateFlow()

    /** The packages whose newest name could not be written. */
    val unsavedNames: StateFlow<Set<Long>> = unsaved.asStateFlow()

    /** Names that are not written yet. They show in place of the stored ones, and every read tries to write them again. */
    private val pendingNames = HashMap<Long, String>()

    /** One write of names after another, each with the newest: an older name never lands after a newer one. */
    private val nameWrites = Mutex()
    private var newestRead = 0

    /** Reads the list, without the packages that were received longer ago than `packageReceivedKeep`: those are deleted first. */
    suspend fun reload() = withContext(NonCancellable) {
        val mine = ++newestRead
        writeNames()
        val read = attempt {
            val database = database()
            // The list is shown also when this fails. The next read tries again.
            attempt { database.pruneReceivedPackages(clock() - FixedChoices.packageReceivedKeep) }
            database.packages()
        }
        when {
            // A newer read began meanwhile. This one may not know of what was saved since.
            mine != newestRead -> Unit
            read == null -> failed.value = !loaded.value
            else -> {
                failed.value = false
                list.value = read.map { saved -> pendingNames[saved.id]?.let { saved.copy(name = it) } ?: saved }
                keys.value = read.mapTo(HashSet()) { it.key }
                loaded.value = true
            }
        }
    }

    private suspend fun writeNames() {
        if (pendingNames.isEmpty()) return
        nameWrites.withLock {
            for ((id, name) in pendingNames.toMap()) {
                val isWritten = attempt { database().renamePackage(id, name) } != null
                // Else a newer name took its place, or the package is gone.
                if (pendingNames[id] != name) continue
                if (isWritten) giveUpName(id) else unsaved.value += id
            }
        }
    }

    private fun giveUpName(id: Long) {
        pendingNames.remove(id)
        unsaved.value -= id
    }

    /** Saves [code], or renames it when it is saved ([AppDatabase.savePackage]). Null when it could not be written. */
    @IgnorableReturnValue
    suspend fun save(code: PackageCode, name: String, unnamed: String, sourceURL: String? = null, sourceTitle: String? = null): SavedPackage? =
        withContext(NonCancellable) {
            Signposter.interval(Signposts.packageSave) {
                keys.value += code.key
                val saved = attempt { database().savePackage(code, name, unnamed, sourceURL, sourceTitle, clock()) }
                // A name that still waited is older than this one.
                if (saved != null) giveUpName(saved.id) else keys.value = list.value.mapTo(HashSet()) { it.key }
                reload()
                saved
            }
        }

    /** The new name shows at once, and stays until it is written or [dropUnsavedNames] gives it up. */
    suspend fun rename(id: Long, name: String) {
        Signposter.event(Signposts.packageRename)
        pendingNames[id] = name
        list.value = list.value.map { if (it.id == id) it.copy(name = name) else it }
        reload()
    }

    /** The sheet closed: names that could not be written are given up, and the stored ones show again. */
    suspend fun dropUnsavedNames() {
        if (unsaved.value.isEmpty()) return
        unsaved.value.forEach(::giveUpName)
        reload()
    }

    /** Received now, or on its way again. */
    suspend fun setReceived(id: Long, isReceived: Boolean) = withContext(NonCancellable) {
        Signposter.event(Signposts.packageReceived, if (isReceived) PackageMark.received else PackageMark.notReceived)
        attempt { database().setPackageReceived(id, if (isReceived) clock() else null) }
        reload()
    }

    /** It leaves the list at once. If it cannot be deleted the next read brings it back. */
    suspend fun remove(saved: SavedPackage) = withContext(NonCancellable) {
        Signposter.event(Signposts.packageDelete)
        list.value = list.value.filter { it.id != saved.id }
        keys.value -= saved.key
        giveUpName(saved.id)
        attempt { database().removePackage(saved.id) }
        reload()
    }

    /** Null when it failed. What is shown afterwards says so, as on the iPhone. */
    @IgnorableReturnValue
    private suspend fun <T : Any> attempt(work: suspend () -> T): T? = try {
        work()
    } catch (_: Exception) {
        null
    }
}

/** What the iPhone's signpost says beside `package.received`. */
@Suppress("EnumEntryName") private enum class PackageMark { received, notReceived }
