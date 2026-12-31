package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.ContentMode
import com.plainbrowser.core.browsercore.HiddenItemsChoices
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageZoom
import com.plainbrowser.core.browsercore.StoredJson
import com.plainbrowser.core.browsercore.storedText
import com.plainbrowser.core.browsercore.storedValue
import com.plainbrowser.core.signposts.ReadSite
import com.plainbrowser.core.signposts.ReadSites
import com.plainbrowser.core.signposts.WriteSite
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.sqlite.ColumnType
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.Row
import com.plainbrowser.core.sqlite.arguments
import kotlin.time.Instant

/**
 * How one kind of choice is stored (iOS: Storage/SiteSettings.swift). [S] is all choices of the kind, [V] that of one site. A site is a host as the
 * caller names it. A row that cannot be read is left out, and none spoils the others.
 */
internal abstract class ChoiceKind<S : Any, V : Any>(val none: S, val readSite: ReadSite, val writeSite: WriteSite) {
    abstract fun read(db: Database): S

    /** Writes one row. Null forgets the site. */
    abstract fun write(db: Database, site: String, value: V?, date: Instant)
    abstract fun clear(db: Database)

    /** [all] with this choice. */
    abstract fun with(all: S, site: String, value: V?): S
    abstract fun values(all: S): Map<String, V>
}

/** Choices that do not touch each other. */
internal abstract class MapKind<V : Any>(readSite: ReadSite, writeSite: WriteSite) : ChoiceKind<Map<String, V>, V>(emptyMap(), readSite, writeSite) {
    override fun with(all: Map<String, V>, site: String, value: V?) = if (value == null) all - site else all + (site to value)
    override fun values(all: Map<String, V>) = all
}

/** A table with a site and one value. */
internal class ValueKind<V : Any>(
    private val table: String,
    private val column: String,
    readSite: ReadSite,
    writeSite: WriteSite,
    private val encode: (V) -> Any,
    /** Null for what stands for no choice. */
    private val decode: (Row) -> V?,
) : MapKind<V>(readSite, writeSite) {
    override fun read(db: Database): Map<String, V> = buildMap {
        db.fetchAll("SELECT $column, site FROM $table") { row -> decode(row)?.let { put(row.text(1).orEmpty(), it) } }
    }

    override fun write(db: Database, site: String, value: V?, date: Instant) = if (value == null) forget(db, table, site) else {
        db.execute(
            "INSERT INTO $table (site, $column) VALUES (?, ?) ON CONFLICT(site) DO UPDATE SET $column = excluded.$column", arguments(site, encode(value)),
        )
    }

    override fun clear(db: Database) = db.execute("DELETE FROM $table")
}

/** A table of sites: a site is in it or not. */
internal class ListKind(private val table: String, readSite: ReadSite, writeSite: WriteSite) : MapKind<Unit>(readSite, writeSite) {
    override fun read(db: Database) = db.fetchAll("SELECT site FROM $table") { it.text(0).orEmpty() to Unit }.toMap()
    override fun write(db: Database, site: String, value: Unit?, date: Instant) =
        if (value == null) forget(db, table, site) else db.execute("INSERT OR IGNORE INTO $table (site) VALUES (?)", arguments(site))

    override fun clear(db: Database) = db.execute("DELETE FROM $table")
}

/** A list of sites in one value of the table `setting`. */
internal class LinesKind(private val key: SettingKey, readSite: ReadSite, writeSite: WriteSite) : MapKind<Unit>(readSite, writeSite) {
    override fun read(db: Database) = SettingRows.lines(db, key).associateWith { }
    override fun write(db: Database, site: String, value: Unit?, date: Instant) = SettingRows.setLine(db, key, site, isThere = value != null)
    override fun clear(db: Database) = key.delete(db)
}

/** The hidden items have a limit together: one choice may let go of the site changed longest ago. */
internal object HiddenItemsKind : ChoiceKind<HiddenItemsChoices, List<String>>(HiddenItemsChoices(), ReadSites.hiddenItems, WriteSites.hiddenItems) {
    override fun read(db: Database): HiddenItemsChoices {
        val sites = LinkedHashMap<String, List<String>>()
        db.fetchAll("SELECT site, selectors FROM siteHiddenItems ORDER BY changed, site") { row ->
            StoredJson.texts(row.text(1))?.let { sites[row.text(0).orEmpty()] = it }
        }
        return HiddenItemsChoices.of(sites, sites.keys.toList())
    }

    override fun write(db: Database, site: String, value: List<String>?, date: Instant) = if (value == null) forget(db, "siteHiddenItems", site) else {
        db.execute(
            "INSERT INTO siteHiddenItems (site, selectors, changed) VALUES (?, ?, ?) " +
                "ON CONFLICT(site) DO UPDATE SET selectors = excluded.selectors, changed = excluded.changed",
            arguments(site, StoredJson.texts(value), date.toEpochMilliseconds() / 1000.0),
        )
    }

    override fun clear(db: Database) = db.execute("DELETE FROM siteHiddenItems")
    override fun with(all: HiddenItemsChoices, site: String, value: List<String>?) = all.with(value.orEmpty(), site)
    override fun values(all: HiddenItemsChoices) = all.sites
}

private fun forget(db: Database, table: String, site: String) = db.execute("DELETE FROM $table WHERE site = ?", arguments(site))

internal object ChoiceKinds {
    val contentModes = ValueKind<ContentMode>(
        "siteContentMode", "mode", ReadSites.contentModes, WriteSites.contentMode, { it.storedText }, { storedValue<ContentMode>(it.text(0)) },
    )

    /** A stored zoom is the nearest step there is, and actual size is no choice. */
    val pageZooms = ValueKind<Double>(
        "sitePageZoom", "zoom", ReadSites.pageZooms, WriteSites.pageZoom, { it },
        { row ->
            if (row.type(0) != ColumnType.REAL && row.type(0) != ColumnType.INTEGER) null
            else row.double(0).takeIf(Double::isFinite)?.let(PageZoom::nearestStep)?.takeIf { it != PageZoom.ACTUAL_SIZE }
        },
    )
    val pageAppearances = ValueKind<PageAppearance>(
        "sitePageAppearance", "appearance", ReadSites.pageAppearances, WriteSites.pageAppearance, { it.storedText }, { storedValue<PageAppearance>(it.text(0)) },
    )
    val cookieBannersOff = ListKind("cookieBannersOff", ReadSites.cookieBanners, WriteSites.cookieBanners)
    val blockingOff = ListKind("blockingAllowList", ReadSites.allowList, WriteSites.allowList)
    val openedPages = LinesKind(SettingKey.OpenedPages, ReadSites.openedPages, WriteSites.openedPages)
    val popups = LinesKind(SettingKey.PopupSites, ReadSites.popups, WriteSites.popups)
}
