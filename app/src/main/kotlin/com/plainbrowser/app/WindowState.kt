package com.plainbrowser.app

import android.os.BaseBundle
import com.plainbrowser.core.browsercore.FieldText
import com.plainbrowser.core.browsercore.OpenSheet
import com.plainbrowser.core.browsercore.SavedWindow
import com.plainbrowser.core.storage.ImportedFavorites
import com.plainbrowser.core.storage.SharePlace
import java.util.UUID
import kotlin.time.Instant

/** What one share came to so far. What was shared is not in it: Android keeps the Intent itself. */
internal class SavedShare(val id: String, val at: Instant, val stored: Set<SharePlace>, val counted: ImportedFavorites?, val saved: SharePlace?)

/**
 * The one place that writes what a window hands to Android (docs/plan/01, 2.3; iOS: ShellUI/SceneState.swift). What it may say of a window is decided by
 * [SavedWindow] alone. `sourceRules` refuses a write anywhere else.
 */
internal object WindowState {
    private const val ID = "plain.window"
    private const val PRIVATE = "plain.private"
    private const val ADDRESS = "plain.address"
    private const val FROM = "plain.address.from"
    private const val TO = "plain.address.to"
    private const val SHEET = "plain.sheet"
    private const val STOP = "plain.sheet.stop"

    /** Into the bundle that ends with the task. */
    fun write(window: SavedWindow, to: BaseBundle) {
        writeIdentity(window, to)
        window.address?.let {
            to.putString(ADDRESS, it.text)
            to.putInt(FROM, it.from)
            to.putInt(TO, it.to)
        }
        window.sheet?.let {
            to.putString(SHEET, it.id)
            if (it.stop.isNotEmpty()) to.putString(STOP, it.stop)
        }
    }

    /** Which window it is, and no more. Alone in the bundle that Android keeps on the disk through a restart of the phone. */
    fun writeIdentity(window: SavedWindow, to: BaseBundle) {
        to.putString(ID, window.id.toString())
        if (window.isPrivate) to.putString(PRIVATE, "private")
    }

    private const val SHARE = "plain.share"
    private const val AT = "plain.share.at"
    private const val STORED = "plain.share.stored"
    private const val COUNTED = "plain.share.counted"
    private const val SAVED = "plain.share.saved"

    /** Of the card over another app. */
    fun write(share: SavedShare, to: BaseBundle) {
        to.putString(SHARE, share.id)
        to.putLong(AT, share.at.toEpochMilliseconds())
        to.putStringArray(STORED, share.stored.map { it.name }.toTypedArray())
        share.counted?.let { to.putIntArray(COUNTED, intArrayOf(it.added, it.overLimit)) }
        share.saved?.let { to.putString(SAVED, it.name) }
    }

    /** Null: Android made the card anew before its share was read. */
    fun readShare(from: BaseBundle?): SavedShare? {
        val id = from?.getString(SHARE) ?: return null
        return SavedShare(
            id, Instant.fromEpochMilliseconds(from.getLong(AT)), from.getStringArray(STORED).orEmpty().map(SharePlace::valueOf).toSet(),
            from.getIntArray(COUNTED)?.let { (added, over) -> ImportedFavorites(added, over) }, from.getString(SAVED)?.let(SharePlace::valueOf),
        )
    }

    /** Null: it says no window, so it is a new one. */
    fun read(from: BaseBundle?): SavedWindow? {
        val id = from?.getString(ID)?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return null
        if (from.getString(PRIVATE) != null) return SavedWindow(id, isPrivate = true)
        val address = from.getString(ADDRESS)?.let { FieldText(it, from.getInt(FROM).coerceIn(0, it.length), from.getInt(TO).coerceIn(0, it.length)) }
        val sheet = from.getString(SHEET)?.let { OpenSheet(it, from.getString(STOP).orEmpty()) }
        return SavedWindow(id, isPrivate = false, address, sheet)
    }
}
