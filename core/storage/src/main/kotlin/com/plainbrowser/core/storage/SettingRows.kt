package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.Appearance
import com.plainbrowser.core.browsercore.ArchiveAfter
import com.plainbrowser.core.browsercore.BrowserSettings
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.StoredJson
import com.plainbrowser.core.browsercore.TabLayout
import com.plainbrowser.core.browsercore.storedText
import com.plainbrowser.core.browsercore.storedValue
import com.plainbrowser.core.sqlite.ColumnType
import com.plainbrowser.core.sqlite.Database
import java.util.EnumMap

/** The settings, and the search engine of one's own, which stays on offer while another one is chosen. */
data class StoredSettings(
    val settings: BrowserSettings = BrowserSettings(),
    val customEngine: SearchEngine? = null,
    /** A value is there that is no text, so its default stands for it. It stays until the person changes that setting. */
    internal val isDamaged: Boolean = false,
)

/** The table `setting`: one text for each name. An unknown or damaged one stands for its default, and none of them spoils another. */
internal object SettingRows {
    /** What Settings shows. */
    private val shown = listOf(
        SettingKey.SearchEngine, SettingKey.CustomEngine, SettingKey.TabLayout, SettingKey.ArchiveAfter, SettingKey.Appearance, SettingKey.PageAppearance,
    ).associateBy { it.text }

    fun read(db: Database): StoredSettings {
        var isDamaged = false
        val texts = EnumMap<SettingKey, String>(SettingKey::class.java)
        db.fetchAll("SELECT key, value FROM setting") { row ->
            val key = shown[row.text(0)] ?: return@fetchAll
            if (row.type(1) == ColumnType.TEXT) texts[key] = row.text(1).orEmpty() else isDamaged = true
        }
        val custom = StoredJson.engine(texts[SettingKey.CustomEngine])
        val defaults = BrowserSettings()
        val settings = BrowserSettings(
            searchEngine = texts[SettingKey.SearchEngine]?.let { if (it == SearchEngine.CUSTOM_ID) custom else SearchEngine.builtIn(it) } ?: defaults.searchEngine,
            // What the iPhone's first versions wrote for Left.
            tabLayout = if (texts[SettingKey.TabLayout] == "sideTabs") TabLayout.Left else storedValue<TabLayout>(texts[SettingKey.TabLayout]) ?: defaults.tabLayout,
            archiveAfter = storedValue<ArchiveAfter>(texts[SettingKey.ArchiveAfter]) ?: defaults.archiveAfter,
            appearance = storedValue<Appearance>(texts[SettingKey.Appearance]) ?: defaults.appearance,
            pageAppearance = storedValue<PageAppearance>(texts[SettingKey.PageAppearance]),
        )
        return StoredSettings(settings, custom, isDamaged)
    }

    /** Writes only what differs. So a setting that nobody touched keeps what is stored for it, whatever that is. */
    fun write(db: Database, before: BrowserSettings, after: BrowserSettings) {
        val known = texts(before)
        for ((key, text) in texts(after)) if (known[key] != text) key.write(db, text)
    }

    private fun texts(settings: BrowserSettings) = buildMap {
        put(SettingKey.SearchEngine, settings.searchEngine.id)
        if (settings.searchEngine.isCustom) put(SettingKey.CustomEngine, StoredJson.engine(settings.searchEngine))
        put(SettingKey.TabLayout, settings.tabLayout.storedText)
        put(SettingKey.ArchiveAfter, settings.archiveAfter.storedText)
        put(SettingKey.Appearance, settings.appearance.storedText)
        // Empty while nothing is chosen, so that a first pick can be taken back.
        put(SettingKey.PageAppearance, settings.pageAppearance?.storedText.orEmpty())
    }

    /** The lines of one value; none when it is no text. */
    fun lines(db: Database, key: SettingKey): Set<String> = key.read(db).orEmpty().split('\n').filterTo(HashSet()) { it.isNotEmpty() }

    /** Writes the whole value, sorted, with or without [line]. What it had is read in the same transaction, so nobody needs to know it. */
    fun setLine(db: Database, key: SettingKey, line: String, isThere: Boolean) {
        val lines = lines(db, key)
        key.write(db, (if (isThere) lines + line else lines - line).sorted().joinToString("\n"))
    }
}
