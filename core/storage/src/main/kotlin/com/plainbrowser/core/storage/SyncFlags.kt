package com.plainbrowser.core.storage

import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseFunction

/**
 * What the sync triggers of one database ask before they mark a change: `plain_sync_tracking()`. Every connection needs the function, or no
 * favorite could be saved. Nothing turns this on yet, and the sync tables stay empty.
 */
internal class SyncFlags {
    @Volatile var isTracking = false

    fun register(db: Database) = db.add(DatabaseFunction("plain_sync_tracking", 0) { isTracking })
}
