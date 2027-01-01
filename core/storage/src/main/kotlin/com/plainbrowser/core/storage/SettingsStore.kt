package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.BrowserSettings
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.ReadFailures
import com.plainbrowser.core.signposts.ReadSites
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The one owner of Plain's settings (iOS: Storage/SettingsStore.swift, and the copies in `AddressBarData` and `SettingsModel`). The app has one.
 * A choice counts for all of it at the tap, before it is written. [current] is null until they are read: whoever needs one to do harm, as the archive pass does, waits for it.
 */
class SettingsStore internal constructor(private val database: suspend () -> AppDatabase, scope: CoroutineScope, pause: suspend () -> Unit) {
    constructor(database: suspend () -> AppDatabase, scope: CoroutineScope) :
        this(database, scope, { delay(FixedChoices.storeReadRetryDelay) })

    private val reads = LaunchRead(ReadSites.settings, scope, pause)
    private val state = MutableStateFlow<StoredSettings?>(null)

    /** What is stored, with the changes that are still on their way there. One that could not be saved leaves it again, and with it an engine of one's own. */
    val current: StateFlow<StoredSettings?> = state.asStateFlow()

    /** One read or write after another, in the order they were asked for. */
    private val turn = Mutex()

    private class Change(val of: (BrowserSettings) -> BrowserSettings)

    /** Guards what follows, and that [state] tells of both. */
    private val lock = Any()
    private var stored: StoredSettings? = null
    private val onTheirWay = ArrayList<Change>()

    private fun tell(change: () -> Unit) = synchronized(lock) {
        change()
        state.value = stored?.let { onTheirWay.fold(it) { all, next -> all.with(next.of(all.settings)) } }
    }

    private fun StoredSettings.with(next: BrowserSettings) = copy(settings = next, customEngine = next.searchEngine.takeIf { it.isCustom } ?: customEngine)

    /** Call it when the database can be opened. A read that failed goes again by itself. */
    suspend fun load() {
        reads.run {
            turn.withLock {
                val read = database().writer.read(SettingRows::read)
                if (read.isDamaged && current.value == null) {
                    ReadFailures.note(ReadSites.settings, DatabaseException(ResultCode.MISMATCH, "a setting is no text"))
                }
                tell { stored = read }
            }
        }
    }

    /**
     * [current] has [change] before this first waits. Then it changes what is stored, in one transaction, and writes only the settings that [change] changed.
     * Throws when it cannot be saved: then nothing changed, and the later ones count as they were asked for.
     */
    @IgnorableReturnValue
    suspend fun update(change: (BrowserSettings) -> BrowserSettings): StoredSettings {
        val mine = Change(change)
        tell { onTheirWay += mine }
        return try {
            turn.withLock {
                database().writer.write { db ->
                    val before = SettingRows.read(db).settings
                    SettingRows.write(db, before, change(before))
                    SettingRows.read(db)
                }.also {
                    tell {
                        stored = it
                        onTheirWay -= mine
                    }
                }
            }
        } finally { tell { onTheirWay -= mine } }
    }
}
