package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.launchWindows
import com.plainbrowser.core.browsercore.replaceText
import com.plainbrowser.core.browsercore.uuidOrNull
import java.io.File
import java.io.IOException
import kotlin.time.Instant

/** What a window showed when it was last left, for the first frame of the next launch. */
sealed interface LaunchRecord {
    /** Search, and also whatever nobody knows. */
    data object Search : LaunchRecord

    /** Private tabs. Nothing else of them is ever written. */
    data object Private : LaunchRecord

    data class LastTab(val hint: LaunchHint) : LaunchRecord
}

/**
 * The small record that is read before the first frame (docs/plan/01, 2.3; iOS: ShellUI/LaunchMemory.swift): a file for each window, one that names
 * the window that was left last, and the pictures beside them. Not on the main thread, and one call after another.
 *
 * @param folder of this phone alone: it holds addresses and pictures of pages, so it is never in a backup
 */
class LaunchMemory(private val folder: File) {
    /** @param window null: Android made the window anew and nobody knows which it was. Then the one that was left last is the best guess; the stored tabs settle it */
    fun read(window: WindowID?): LaunchRecord {
        val asked = window ?: leftLast() ?: return LaunchRecord.Search
        val record = try { decode(file(asked).readText()) } catch (_: IOException) { return LaunchRecord.Search }
        return if (record is LaunchRecord.LastTab && record.hint.windowID != asked) LaunchRecord.Search else record
    }

    /**
     * The window is left. On the disk when this returns. What cannot be written leaves nothing: an older record would show another page. While another window is
     * the last one, no window is: Plain may end between two steps, and then whoever cannot be named gets the search.
     */
    fun write(window: WindowID, record: LaunchRecord) {
        val isLast = leftLast() == window
        if (!isLast) try { last.deleteForGood() } catch (_: IOException) { }
        put(file(window), encode(record))
        if (!isLast) put(last, framed("$window"))
        val others = windows().filter { it != file(window) }.sortedByDescending(File::lastModified)
        // The clock may have been set back.
        others.firstOrNull()?.lastModified()?.let { if (file(window).lastModified() <= it) file(window).setLastModified(it + 1) }
        others.drop(FixedChoices.launchWindows - 1).forEach { it.delete() }
    }

    /** The window shows private tabs now, and Plain may end before it is left: the page of before must not come back over them. */
    fun turnedPrivate(window: WindowID) = write(window, LaunchRecord.Private)

    /** No record names a tab any more that [isClosed]. */
    fun forget(isClosed: (TabID) -> Boolean) {
        for (file in windows()) {
            val record = try { decode(file.readText()) } catch (_: IOException) { continue }
            if (record is LaunchRecord.LastTab && isClosed(record.hint.tabID)) put(file, encode(LaunchRecord.Search))
        }
    }

    /** For Clear History and Data: no address and no picture stays. Throws when something does. */
    fun clear() {
        if (folder.exists()) for (file in folder.listFiles() ?: throw IOException("the folder cannot be read")) file.deleteForGood()
    }

    private fun windows() = folder.listFiles().orEmpty().filter { uuidOrNull(it.name) != null }

    private fun put(file: File, text: String) {
        try { file.replaceText(text) } catch (_: IOException) { file.delete() }
    }

    private val last = folder.resolve("last")
    private fun leftLast(): WindowID? = try { said(last.readText())?.singleOrNull()?.let(::uuidOrNull) } catch (_: IOException) { null }

    /** The file of the picture that [hint] names. Null: it has none, or names something else. */
    fun picture(hint: LaunchHint): File? = hint.picture.takeIf(::isPicture)?.let(folder::resolve)

    private fun file(window: WindowID) = folder.resolve("$window")

    private fun isPicture(name: String) = PICTURE.matches(name)

    private fun framed(vararg lines: String) = listOf(FORM, *lines, END).joinToString("\n")

    /** The lines between the form and the end. Null: it is not whole. */
    private fun said(text: String): List<String>? {
        val lines = text.split('\n')
        return if (lines.size < 3 || lines.first() != FORM || lines.last() != END) null else lines.subList(1, lines.size - 1)
    }

    private fun encode(record: LaunchRecord): String = when (record) {
        LaunchRecord.Search -> framed(SEARCH)
        LaunchRecord.Private -> framed(PRIVATE)
        is LaunchRecord.LastTab -> record.hint.run {
            framed(TAB, "$tabID", "$windowID", picture, url, "${leftAt.toEpochMilliseconds()}", "$canGoBack", "$canGoForward", "$others", "$notSecure")
        }
    }

    /** Anything that is not as [encode] writes it is [LaunchRecord.Search], an address of two lines too: it has a line too many. */
    private fun decode(text: String): LaunchRecord {
        val said = said(text) ?: return LaunchRecord.Search
        return when (said) {
            listOf(PRIVATE) -> LaunchRecord.Private
            else -> hint(said)?.let(LaunchRecord::LastTab) ?: LaunchRecord.Search
        }
    }

    private fun hint(said: List<String>): LaunchHint? {
        if (said.size != 10 || said[0] != TAB) return null
        return LaunchHint(
            tabID = uuidOrNull(said[1]) ?: return null,
            windowID = uuidOrNull(said[2]) ?: return null,
            picture = said[3].takeIf { it.isEmpty() || isPicture(it) } ?: return null,
            url = said[4],
            leftAt = Instant.fromEpochMilliseconds(said[5].toLongOrNull() ?: return null),
            canGoBack = said[6].toBooleanStrictOrNull() ?: return null,
            canGoForward = said[7].toBooleanStrictOrNull() ?: return null,
            others = said[8].toIntOrNull() ?: return null,
            notSecure = said[9].toBooleanStrictOrNull() ?: return null,
        )
    }

    private companion object {
        const val FORM = "1"
        const val END = "end"
        const val SEARCH = "search"
        const val PRIVATE = "private"
        const val TAB = "tab"
        val PICTURE = Regex("""[0-9A-Za-z-]+\.webp""")
    }
}
