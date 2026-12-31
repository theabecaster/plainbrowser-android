package com.plainbrowser.core.shared

import com.plainbrowser.core.browsercore.FaviconRules
import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.core.browsercore.StoredJson
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.characters
import com.plainbrowser.core.browsercore.facts
import com.plainbrowser.core.browsercore.isSwiftLetter
import com.plainbrowser.core.browsercore.isSwiftNumber
import com.plainbrowser.core.browsercore.names
import com.plainbrowser.core.browsercore.replaceBytes
import com.plainbrowser.core.browsercore.replaceText
import com.plainbrowser.core.browsercore.swiftTrimmed
import com.plainbrowser.core.browsercore.withoutStart
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * A favorite as the widget sees it (iOS: PlainShared/SharedFavorites.swift).
 *
 * @property icon the name of the icon's file, null while the site has none: the widget shows the [monogram]. It is made from the picture, so a new
 * picture has a new name.
 */
data class SharedFavorite(val url: String, val title: String, val icon: String? = null) {
    /** The key under which the site's icon is stored. Null for anything but a web page. */
    val iconSite: String? get() = FaviconRules.siteKey(url)

    /** The letter of the disc: the first letter or digit of the name. */
    val monogram: String
        get() = title.characters().firstOrNull { character -> character.codePointAt(0).let { isSwiftLetter(it) || isSwiftNumber(it) } }?.uppercase() ?: "\u2022"

    override fun toString() = "SharedFavorite"

    companion object {
        /** Without a title it has the name of its site, as above the keyboard. */
        fun of(url: String, title: String?): SharedFavorite = SharedFavorite(url, title?.swiftTrimmed()?.ifEmpty { null } ?: siteName(url))

        private fun siteName(url: String) = HostDisplay.host(url)?.withoutStart("www.") ?: url
    }
}

/**
 * The list of the favorites that the widget reads without the database, and their icons in a folder beside it. In the iPhone's form.
 *
 * The app alone writes it (`SystemSync`). Everything here reaches the disk, so never on the main thread.
 */
class SharedFavoritesFile private constructor(val file: File) {
    /** The folder of the icons, one PNG for each. */
    val icons: File get() = file.resolveSibling("icons")

    /** In order. Null when there is no file yet. Throws when it is there and cannot be read or is damaged: then nobody knows the list, which is not an empty one. */
    fun read(): List<SharedFavorite>? {
        val bytes = try { Files.readAllBytes(file.toPath()) } catch (_: NoSuchFileException) { return null }
        val rows = StoredJson.rows(bytes.decodeToString()) ?: throw IOException("a damaged list")
        return rows.map { row ->
            SharedFavorite(row["url"] as? String ?: throw IOException("no address"), row["title"] as? String ?: throw IOException("no title"), row["icon"] as? String)
        }
    }

    /** In one step: whoever reads finds the old list or this one. */
    fun write(favorites: List<SharedFavorite>) =
        file.replaceText(StoredJson.rows(favorites.map { linkedMapOf("url" to it.url, "title" to it.title, "icon" to it.icon) }))

    /** Null when it has none, or when its file is gone. */
    fun icon(favorite: SharedFavorite): ByteArray? {
        val name = favorite.icon?.takeIf(::isIconName) ?: return null
        return try { Files.readAllBytes(icons.resolve(name).toPath()) } catch (_: IOException) { null }
    }

    /** The name of its file. The same picture is one file, written once. */
    fun writeIcon(picture: ByteArray): String {
        val name = MessageDigest.getInstance("SHA-256").digest(picture).take(NAME_BYTES).joinToString("", postfix = END) { "%02x".format(it) }
        val place = icons.resolve(name)
        if (place.facts() == null) place.replaceBytes(picture)
        return name
    }

    /** Deletes all other icons. Only once the list that names [kept] is written, or a widget would read of an icon that is gone. */
    fun removeIcons(kept: Set<String>) {
        // What stays behind is found by the next one.
        val names = try { icons.names() } catch (_: IOException) { return }
        for (name in names) if (name !in kept) icons.resolve(name).delete()
    }

    /** What the widget shows. A read that fails keeps [last], the content that it showed before. */
    fun widget(last: SearchWidgetContent? = null): SearchWidgetContent {
        val favorites = try { read().orEmpty() } catch (_: IOException) { return SearchWidgetContent(last?.favorites.orEmpty(), last?.icons.orEmpty(), readFailed = true) }
        val shown = favorites.take(SearchWidgetContent.SLOTS)
        return SearchWidgetContent(shown, shown.mapNotNull { favorite -> icon(favorite)?.let { favorite.url to it } }.toMap(), readFailed = false)
    }

    companion object {
        /** In the app's folder for files. The one place that says so, for the app that writes and for the widget that reads. */
        const val PATH = "widget/favorites.json"
        private const val END = ".png"
        private const val NAME_BYTES = 12

        /** [files] is the app's folder for files. An isolated run never asks for it and has a list of its own. */
        fun of(files: () -> File) = SharedFavoritesFile((TestIsolation.directory ?: files()).resolve(PATH))

        /** The name comes out of a file: it may lead nowhere else. */
        private fun isIconName(name: String) = name.endsWith(END) && '/' !in name && !name.startsWith(".")
    }
}

/**
 * What the widget shows.
 *
 * @property favorites the first ones, as many as fit in its row.
 * @property icons their pictures (PNG), by address.
 * @property readFailed the file is there and could not be read: these are the ones of before.
 */
class SearchWidgetContent(val favorites: List<SharedFavorite>, val icons: Map<String, ByteArray>, val readFailed: Boolean) {
    /** Null: when the app says so. It does only when the list changes, so after a failed read the widget has to look again by itself. */
    val readAgainIn: Duration? get() = if (readFailed) 15.minutes else null

    companion object {
        /** Four places to tap, with their names. */
        const val SLOTS = 4
    }
}
