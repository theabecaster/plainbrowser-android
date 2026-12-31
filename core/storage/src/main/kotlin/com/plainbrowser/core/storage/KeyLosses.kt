package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.replaceText
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.util.UUID

/**
 * What looked lost for good, and in which start of the process it was seen first: `key-loss` in the folder that no backup holds (docs/plan/04, D3). One wrong
 * answer of a Keystore must not cost anybody a file, so only a second start that sees the same may count it as lost. The app has one of these.
 *
 * It holds the names of files and fixed words. [start] is this start of the process.
 */
class KeyLosses(private val start: String = UUID.randomUUID().toString(), private val folder: () -> File) {
    private data class Loss(val reason: String, val start: String)

    /** They were good in this start, and the disk did not take that down. What an earlier start saw of them does not count. */
    private val good = HashSet<String>()

    /** Whether an earlier start saw that [item] is lost, for the same [reason], and none has found it good since. If not, this one is noted. When that cannot be written, it was not seen. */
    @Synchronized fun wasSeenBefore(item: String, reason: String): Boolean {
        val losses = try { read() } catch (_: IOException) { return false }.filterKeys { it !in good }
        val known = losses[item]
        if (known?.reason == reason) return known.start != start
        try {
            write(losses + (item to Loss(reason, start)))
            good.clear()
        } catch (_: IOException) {
            // Not noted.
        }
        return false
    }

    /** [item] is there again, or gone for good. */
    @Synchronized fun forget(item: String) { if (!forget { it == item }) good += item }

    /**
     * The same for all of them. False: an earlier note is still on the disk. A full disk has no room for a shorter note, but the note can go: then what was seen of others is
     * seen once more before it counts.
     */
    @Synchronized internal fun forget(isOver: (String) -> Boolean): Boolean {
        try {
            val losses = read()
            val left = losses.filterKeys { !isOver(it) && it !in good }
            if (left.size == losses.size) return true
            try { write(left) } catch (_: IOException) { folder().resolve(FILE).deleteForGood() }
        } catch (_: IOException) {
            return false
        }
        good.clear()
        return true
    }

    private fun read(): Map<String, Loss> {
        val text = try {
            Files.readAllBytes(folder().resolve(FILE).toPath()).decodeToString()
        } catch (_: NoSuchFileException) {
            return emptyMap()
        }
        val lines = text.split('\n')
        // Damaged: nothing was seen before.
        if (lines.size < 2 || lines.first() != FORM || lines.last() != END) return emptyMap()
        return lines.subList(1, lines.size - 1).associate { line ->
            val parts = line.split('\t')
            if (parts.size != 3) return emptyMap()
            parts[0] to Loss(parts[1], parts[2])
        }
    }

    private fun write(losses: Map<String, Loss>) {
        val file = folder().resolve(FILE)
        if (losses.isEmpty()) return file.deleteForGood()
        file.replaceText((listOf(FORM) + losses.map { (item, loss) -> "$item\t${loss.reason}\t${loss.start}" } + END).joinToString("\n"))
    }

    internal companion object {
        const val FILE = "key-loss"
        private const val FORM = "1"
        private const val END = "end"
    }
}
