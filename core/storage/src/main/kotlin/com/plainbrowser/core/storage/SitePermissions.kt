package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.storedText
import com.plainbrowser.core.browsercore.storedValue
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments

// The answers to the permission prompts of websites (iOS: Storage/SiteSettings.swift). A site is an origin here: `https://example.com`.

/** The remembered answer, or null when nobody was ever asked. */
suspend fun AppDatabase.sitePermission(permission: SitePermission, site: String): Boolean? = sitePermissions(site)[permission]

suspend fun AppDatabase.sitePermissions(site: String): Map<SitePermission, Boolean> = writer.read { db ->
    buildMap {
        db.fetchAll("SELECT permission, allowed FROM sitePermission WHERE site = ?", arguments(site)) { row ->
            storedValue<SitePermission>(row.text(0))?.let { put(it, row.long(1) != 0L) }
        }
    }
}

/**
 * How often the answers were cleared since the database opened. Read it as a prompt goes up and hand it to [setSitePermissions]: then an answer
 * from before a clear is never remembered past it.
 */
val AppDatabase.sitePermissionClears: Int get() = permissionClears.get()

/** One answer for [permissions], all or none. Nothing is written if the answers were cleared since [clears] was read. */
suspend fun AppDatabase.setSitePermissions(allowed: Boolean, permissions: Collection<SitePermission>, site: String, clears: Int? = null) = writer.write { db ->
    if (clears != null && permissionClears.get() != clears) return@write
    for (permission in permissions) {
        db.execute(
            "INSERT INTO sitePermission (site, permission, allowed) VALUES (?, ?, ?) ON CONFLICT(site, permission) DO UPDATE SET allowed = excluded.allowed",
            arguments(site, permission.storedText, allowed),
        )
    }
}

/** In the caller's transaction. It counts once that is written, before any later write. */
internal fun AppDatabase.clearSitePermissions(db: Database) {
    db.execute("DELETE FROM sitePermission")
    db.afterNextTransaction({ val _ = permissionClears.incrementAndGet() })
}
