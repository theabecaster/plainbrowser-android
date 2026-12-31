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
 * [stored] is null until they are read: whoever needs one to do harm, as the archive pass does, waits for it.
 */
class SettingsStore internal constructor(private val database: suspend () -> AppDatabase, scope: CoroutineScope, pause: suspend () -> Unit) {
    constructor(database: suspend () -> AppDatabase, scope: CoroutineScope) :
        this(database, scope, { delay(FixedChoices.storeReadRetryDelay) })

    private val reads = LaunchRead(ReadSites.settings, scope, pause)
    private val state = MutableStateFlow<StoredSettings?>(null)

    /** What is stored. A change that could not be saved never shows here, and so an engine of one's own that was not saved is not on offer. */
    val stored: StateFlow<StoredSettings?> = state.asStateFlow()

    /** One read or write after another, so that [stored] is always the last one's. */
    private val turn = Mutex()

    /** Call it when the database can be opened. A read that failed goes again by itself. */
    suspend fun load() {
        reads.run {
            turn.withLock {
                val read = database().writer.read(SettingRows::read)
                if (read.isDamaged && state.value == null) {
                    ReadFailures.note(ReadSites.settings, DatabaseException(ResultCode.MISMATCH, "a setting is no text"))
                }
                state.value = read
            }
        }
    }

    /**
     * Changes what is stored now, in one transaction, and writes only the settings that [change] changed. Throws when it cannot be saved: then
     * nothing changed.
     */
    @IgnorableReturnValue
    suspend fun update(change: (BrowserSettings) -> BrowserSettings): StoredSettings = turn.withLock {
        database().writer.write { db ->
            val before = SettingRows.read(db).settings
            SettingRows.write(db, before, change(before))
            SettingRows.read(db)
        }.also { state.value = it }
    }
}
