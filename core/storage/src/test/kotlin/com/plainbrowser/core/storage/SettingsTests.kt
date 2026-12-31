package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.Appearance
import com.plainbrowser.core.browsercore.ArchiveAfter
import com.plainbrowser.core.browsercore.BrowserSettings
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.TabLayout
import com.plainbrowser.core.sqlite.DatabaseException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** iOS's `SettingsStoreTests`, and what `LaunchReadTests` and `SettingsModelTests` say of the stored settings. */
class SettingsTests {
    private val wiki = SearchEngine.custom("Wiki \"é\"", "https://en.wikipedia.org/w/index.php?search=%s")

    private fun CoroutineScope.store(database: AppDatabase, pauses: Pauses = Pauses()) = SettingsStore({ database }, this) { pauses.wait(5.seconds) }

    private suspend fun CoroutineScope.read(database: AppDatabase) = store(database).also { it.load() }.stored.value!!

    private suspend fun AppDatabase.put(vararg values: Pair<String, String>) =
        writer.write { db -> for ((key, value) in values) db.execute("INSERT OR REPLACE INTO setting VALUES ('$key', $value)") }

    private suspend fun AppDatabase.rows() = writer.read { db -> db.fetchAll("SELECT key, value FROM setting") { it.text(0) to it.text(1) }.toMap() }

    @Test fun freshDatabaseHasDefaults() = inMemory { database ->
        val store = store(database)
        assertNull(store.stored.value, "nothing is said before it is read")
        store.load()
        assertEquals(StoredSettings(), store.stored.value)
        assertEquals(ArchiveAfter.OneWeek, BrowserSettings().archiveAfter)
        assertNull(BrowserSettings().pageAppearance)
    }

    @Test fun settingsRoundTrip() = inMemory { database ->
        val settings = BrowserSettings(SearchEngine.kagi, TabLayout.Right, ArchiveAfter.Never, Appearance.Dark, PageAppearance.Light)
        val store = store(database)
        assertEquals(settings, store.update { settings }.settings)
        assertEquals(settings, store.stored.value?.settings)
        assertEquals(settings, read(database).settings)
        assertEquals(
            mapOf("searchEngine" to "kagi", "tabLayout" to "right", "archiveAfter" to "never", "appearance" to "dark", "pageAppearance" to "light"), database.rows(),
        )
    }

    /** Another window's change, or one of a setting that this one does not show, stays. */
    @Test fun aChangeTouchesNoOtherSetting() = inMemory { database ->
        val (one, other) = List(2) { store(database).also { it.load() } }
        one.update { it.copy(archiveAfter = ArchiveAfter.TwelveHours) }
        other.update { it.copy(tabLayout = TabLayout.Left) }
        assertEquals(BrowserSettings(archiveAfter = ArchiveAfter.TwelveHours, tabLayout = TabLayout.Left), read(database).settings)
        assertEquals(mapOf("archiveAfter" to "twelveHours", "tabLayout" to "left"), database.rows())
    }

    @Test fun pageAppearanceStartsUnchosenAndIsRemembered() = inMemory { database ->
        val store = store(database)
        store.update { it.copy(pageAppearance = PageAppearance.Off) }
        assertEquals(PageAppearance.Off, read(database).settings.pageAppearance)
        store.update { it.copy(pageAppearance = null) }
        assertNull(read(database).settings.pageAppearance)
    }

    @Test fun customEngineIsKeptAfterSwitchingAway() = inMemory { database ->
        val store = store(database)
        store.update { it.copy(searchEngine = wiki) }
        assertEquals(StoredSettings(BrowserSettings(wiki), wiki), read(database))
        store.update { it.copy(searchEngine = SearchEngine.bing) }
        assertEquals(StoredSettings(BrowserSettings(SearchEngine.bing), wiki), read(database))
        val another = SearchEngine.custom("Other", "https://other.example/?q=%s")
        store.update { it.copy(searchEngine = another) }
        assertEquals(another, read(database).customEngine)
        // The same kind of engine, and another address.
        store.update { it.copy(searchEngine = wiki) }
        assertEquals(StoredSettings(BrowserSettings(wiki), wiki), read(database))
    }

    /** DA-026: it was not saved, so it is not on offer. */
    @Test fun aCustomEngineWhoseSaveFailedLeavesTheChoices() = inMemory { database ->
        val store = store(database)
        store.load()
        database.writer.write { it.execute("CREATE TEMP TRIGGER broken BEFORE INSERT ON main.setting BEGIN SELECT RAISE(ABORT, 'no room'); END") }
        val _ = assertThrowsSuspending<DatabaseException> { store.update { it.copy(searchEngine = wiki) } }
        assertEquals(StoredSettings(), store.stored.value)
        assertEquals(emptyMap<Any, Any>(), database.rows())
        database.writer.write { it.execute("DROP TRIGGER temp.broken") }
        store.update { it.copy(searchEngine = wiki) }
        assertEquals(wiki, store.stored.value?.customEngine)
    }

    @Test fun unknownStoredValuesFallBackToDefaults() = inMemory { database ->
        database.put("searchEngine" to "'altavista'", "tabLayout" to "'ribbon'", "archiveAfter" to "'fortnight'", "appearance" to "'sepia'", "pageAppearance" to "'grey'")
        assertEquals(StoredSettings(), read(database))
        for (damaged in listOf("""{"name":"Bad","template":"ftp://x/%s"}""", """{"name":"Bad"}""", "[]", "{", "")) {
            database.put("searchEngine" to "'custom'", "customSearchEngine" to "'$damaged'")
            assertEquals(StoredSettings(), read(database), damaged)
        }
    }

    @Test fun olderTabLayoutValuesMapToTheNewOnes() = inMemory { database ->
        for ((text, layout) in listOf("sideTabs" to TabLayout.Left, "regular" to FixedChoices.defaultTabLayout, "right" to TabLayout.Right)) {
            database.put("tabLayout" to "'$text'")
            assertEquals(layout, read(database).settings.tabLayout)
        }
    }

    /** Only that one has its default. It is said once, and the value stays until the person changes the setting. */
    @Test fun aValueOfTheWrongTypeFallsToItsDefaultAlone() = inMemory { database ->
        database.put("appearance" to "x'FF'", "tabLayout" to "'left'", "somethingElse" to "x'FF'")
        val store = store(database)
        val lines = logged {
            store.load()
            store.load()
        }
        assertEquals(1, lines.count { "settings.read" in it }, "$lines")
        assertEquals(BrowserSettings(tabLayout = TabLayout.Left), store.stored.value?.settings)
        store.update { it.copy(tabLayout = TabLayout.Right) }
        assertEquals(1, database.writer.read { it.long("SELECT count(*) FROM setting WHERE key = 'appearance' AND typeof(value) = 'blob'") })
        store.update { it.copy(appearance = Appearance.Dark) }
        assertEquals(Appearance.Dark, read(database).settings.appearance)
    }

    /** As the iPhone writes it: the same sites are the same text. */
    @Test fun aListOfSitesIsWrittenInOrder() = inMemory { database ->
        val sites = listOf("tide.example", "news.example", "shop.example", "maps.example")
        val text = database.writer.write { db ->
            for (site in sites) SettingRows.setLine(db, SettingKey.OpenedPages, site, isThere = true)
            SettingKey.OpenedPages.read(db)
        }
        assertEquals(sites.sorted().joinToString("\n"), text)
    }

    @Test fun aSettingsReadThatFailsGoesAgain() = inMemory { database ->
        database.put("archiveAfter" to "'oneDay'")
        database.writer.write { it.execute("ALTER TABLE setting RENAME TO away") }
        val pauses = Pauses()
        val store = store(database, pauses)
        val lines = logged { store.load() }
        assertEquals(1, lines.size)
        assertNull(store.stored.value, "a default would archive after a week")
        database.writer.write { it.execute("ALTER TABLE away RENAME TO setting") }
        pauses.end(5.seconds)
        assertEquals(ArchiveAfter.OneDay, store.stored.first { it != null }?.settings?.archiveAfter)
    }
}
