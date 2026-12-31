package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.LaunchHint
import com.plainbrowser.core.browsercore.WindowID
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
 * The small record that is read before the first frame (docs/plan/01, 2.3; iOS: ShellUI/LaunchMemory.swift): a file for each window, one for the window that was
 * left last, and the pictures beside them. Not on the main thread. Step P3-14 writes as a window is left; until then only tests do.
 *
 * @param folder of this phone alone: it holds addresses and pictures of pages, so it is never in a backup
 */
class LaunchMemory(private val folder: File) {
    /** @param window null: Android made the window anew and nobody knows which it was. Then the one that was left last is the best guess; the stored tabs settle it */
    fun read(window: WindowID?): LaunchRecord {
        val text = try { file(window).readText() } catch (_: IOException) { return LaunchRecord.Search }
        val record = decode(text)
        return if (record is LaunchRecord.LastTab && window != null && record.hint.windowID != window) LaunchRecord.Search else record
    }

    /** On the disk when this returns. */
    fun write(window: WindowID, record: LaunchRecord) {
        val text = encode(record)
        file(window).replaceText(text)
        file(null).replaceText(text)
    }

    /** The file of the picture that [hint] names. Null: it has none, or names something else. */
    fun picture(hint: LaunchHint): File? = hint.picture.takeIf(::isPicture)?.let(folder::resolve)

    private fun file(window: WindowID?) = folder.resolve(window?.toString() ?: LAST)

    private fun isPicture(name: String) = PICTURE.matches(name)

    private fun encode(record: LaunchRecord): String {
        val lines = when (record) {
            LaunchRecord.Search -> listOf(SEARCH)
            LaunchRecord.Private -> listOf(PRIVATE)
            is LaunchRecord.LastTab -> record.hint.run {
                listOf(TAB, "$tabID", "$windowID", picture, url, "${leftAt.toEpochMilliseconds()}", "$canGoBack", "$canGoForward", "$others", "$notSecure")
            }
        }
        return (listOf(FORM) + lines + END).joinToString("\n")
    }

    /** Anything that is not as [encode] writes it is [LaunchRecord.Search], an address of two lines too: it has a line too many. */
    private fun decode(text: String): LaunchRecord {
        val lines = text.split('\n')
        if (lines.size < 3 || lines.first() != FORM || lines.last() != END) return LaunchRecord.Search
        val said = lines.subList(1, lines.size - 1)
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
        const val LAST = "last"
        val PICTURE = Regex("""[0-9A-Za-z-]+\.webp""")
    }
}
