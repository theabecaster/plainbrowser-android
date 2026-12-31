package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.beginsWith
import com.plainbrowser.core.browsercore.characterCount
import com.plainbrowser.core.browsercore.sameText
import com.plainbrowser.core.browsercore.withoutStart
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.ImportedFavorite
import com.plainbrowser.core.storage.ImportedPage
import com.plainbrowser.core.storage.ImportedReadingItem
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A file that the person picked. */
class ImportFile(
    /** As the other app calls it; null when it gives none. Never used as a path. */
    val name: String?,
    val open: () -> InputStream,
)

/**
 * Reads the files that the person picked (Safari's export, a bookmark file of any browser, Google Takeout's history, Firefox's own files) into
 * [ImportContents] (iOS: BrowserImport/ImportReader.swift). Files are known by what is in them, for their names are translated. Files with
 * passwords are not opened; payment cards are passed over.
 *
 * All of it is somebody else's data and may be made to harm. Each file is copied first, so that nobody changes it while it is read, and the copies
 * are read a block at a time. No name in a file becomes a path. The copies are gone when [read] returns, whichever way.
 */
object ImportReader {
    /** Begins the name of each folder that this process makes, so that [clear] knows them. */
    private val process = UUID.randomUUID().toString()

    /**
     * [workFolder] belongs to the import alone. History older than a year from [now] is left out. A cancel is heard between any two blocks.
     * Throws [ImportException], or an `IOException` when there is no room for the copies.
     */
    suspend fun read(files: List<ImportFile>, workFolder: File, now: Instant): ImportContents = read(files, workFolder, now, Limits())

    /** [onWork] hears again and again how much was done. */
    internal suspend fun read(files: List<ImportFile>, workFolder: File, now: Instant, limits: Limits, onWork: (Long) -> Unit = {}): ImportContents = withContext(Dispatchers.IO) {
        Signposter.interval(Signposts.importRead) {
            val context = currentCoroutineContext()
            val folder = File(workFolder, "$process.${UUID.randomUUID()}")
            if (!folder.mkdirs()) throw IOException("no folder for the copies")
            try {
                Reading(folder, now, limits, checkpoint = { context.ensureActive(); onWork(it) }).read(files)
            } finally {
                folder.deleteRecursively()
            }
        }
    }

    /** Deletes what a process that was ended while it read has left. An import of this process may read meanwhile. */
    fun clear(workFolder: File) {
        workFolder.listFiles { file -> !file.name.startsWith(process) }?.forEach { it.deleteRecursively() }
    }

    /**
     * Safari names the history file of each further profile after it ("History - Work"). The shortest name is the default profile's, which gets none;
     * the others keep what follows it.
     */
    internal fun nameHistorySources(sources: List<HistorySource>): List<HistorySource> {
        val names = sources.mapNotNull { it.name }
        if (names.size <= 1) return sources.map { it.copy(name = null) }
        val base = names.minBy { it.characterCount() }
        return sources.map { source ->
            val name = source.name
            when {
                name == null -> source
                sameText(name, base) -> source.copy(name = null)
                else -> source.copy(name = name.withoutStart(base).trim { it in " -_–—()\t" || Character.getType(it) == Character.SPACE_SEPARATOR.toInt() }.ifEmpty { name })
            }
        }
    }

    /**
     * The toolbar's links first, then the rest in the file's order, for Plain's favorites have no folders. Safari's Reading List goes to the reading
     * list, where pages without a date keep the file's order.
     */
    internal fun contents(links: List<NetscapeBookmarks.Link>, now: Instant): ImportContents {
        val (saved, bookmarks) = links.partition { it.inReadingList }
        val (toolbar, others) = bookmarks.partition { it.inToolbar }
        return ImportContents(
            (toolbar + others).map { ImportedFavorite(it.url, it.title) },
            saved.mapIndexed { index, link -> ImportedReadingItem(link.url, link.title, link.added ?: (now - index.milliseconds)) },
        )
    }
}

/** One call of [ImportReader.read]. */
private class Reading(private val folder: File, private val now: Instant, private val limits: Limits, checkpoint: (Long) -> Unit) {
    /** Bytes that may still be copied, unpacked or written anew. */
    private var budget = limits.total
    private val kept = Kept(limits.kept)
    private val work = Work(limits.work, checkpoint)
    private var copies = 0

    // What all files hold together, each behind those before it.
    private val favorites = ArrayList<ImportedFavorite>()
    private val readingList = ArrayList<ImportedReadingItem>()
    private val sources = ArrayList<HistorySource>()

    suspend fun read(files: List<ImportFile>): ImportContents {
        var isKnown = false
        for (file in files) {
            if (isSecret(file.name.orEmpty())) continue
            withWorkFile { copy ->
                copy(file, copy)
                if (read(copy, stem(file.name.orEmpty()))) isKnown = true
            }
        }
        if (!isKnown) refuse()
        val contents = ImportContents(favorites, readingList, ImportReader.nameHistorySources(sources))
        if (contents.isEmpty) throw ImportException(ImportFailure.NothingToImport)
        return contents
    }

    private fun take(contents: ImportContents) {
        favorites += contents.favorites
        readingList += contents.readingList
    }

    private fun take(name: String?, pages: List<ImportedPage>) {
        // A zip gives names of up to 64 KB.
        kept.add(name)
        sources += HistorySource(sources.size, name, pages)
    }

    private inline fun <T> withWorkFile(use: (File) -> T): T {
        val file = File(folder, "${copies++}")
        try {
            return use(file)
        } finally {
            val _ = file.delete()
        }
    }

    private fun copy(file: ImportFile, target: File) {
        target.outputStream().use { out ->
            // Whatever the other app does wrong is a file that cannot be read. What goes wrong on this side is no fault of the file.
            val source = theirs { file.open() }
            source.use {
                val block = ByteArray(64 * 1024)
                while (true) {
                    val count = theirs { source.read(block) }
                    if (count < 0) break
                    // An app may also give nothing for ever.
                    work.add(maxOf(count, 1))
                    budget -= count
                    if (budget < 0) throw ImportException(ImportFailure.TooLarge)
                    out.write(block, 0, count)
                }
            }
        }
    }

    private inline fun <T> theirs(call: () -> T): T = try {
        call()
    } catch (_: IOException) {
        refuse()
    } catch (_: SecurityException) {
        refuse()
    }

    /** Takes what is in one file. False when it is no kind that Plain reads. [depth]: how many zips it lies in. */
    private suspend fun read(file: File, name: String, depth: Int = 0): Boolean {
        Bytes(file, work).use { bytes ->
            when {
                ZipFile.isZip(bytes) -> return (depth < DEEPEST_ZIP).also { if (it) unzip(ZipFile(bytes), depth) }
                bytes.startsWith(Lz4.magic) -> backup(bytes)
                NetscapeBookmarks.matches(bytes) -> take(ImportReader.contents(NetscapeBookmarks(bytes, now, kept).links(), now))
                !bytes.startsWith(FirefoxPlaces.magic) -> return json(file, name)
                else -> return places(file)
            }
        }
        return true
    }

    private suspend fun places(file: File): Boolean {
        val found = FirefoxPlaces(now, kept, limits.time).read(file) ?: return false
        favorites += found.favorites
        take(null, found.pages)
        return true
    }

    private suspend fun unzip(zip: ZipFile, depth: Int) {
        for (entry in zip.entries(isWanted = ::isWanted)) {
            if (entry.size > budget) throw ImportException(ImportFailure.TooLarge)
            withWorkFile { file ->
                zip.unpack(entry, file, minOf(budget, limits.entry))
                budget -= entry.size
                val _ = read(file, stem(last(entry.name)), depth + 1)
            }
        }
    }

    /** No folders, no hidden files, not what macOS puts beside a file, and nothing with passwords. */
    private fun isWanted(path: String): Boolean {
        val name = last(path)
        return !path.endsWith("/") && !path.startsWith("__MACOSX/") && !name.startsWith(".") && extensions.any { name.lowercase().endsWith(it) } && !isSecret(name)
    }

    private fun backup(bytes: Bytes) = withWorkFile { file ->
        file.outputStream().use { Lz4.unpack(bytes, it, minOf(budget, limits.entry)) }
        budget -= file.length()
        Bytes(file, work).use { unpacked -> take(ImportContents(FirefoxBackup(JsonFile(unpacked), kept).favorites() ?: refuse())) }
    }

    private fun json(file: File, name: String): Boolean {
        val charset = Bytes(file, work).use { JsonFile.otherCharset(it) } ?: return jsonInUtf8(file, name)
        return withWorkFile { copy ->
            val isText = orNull { JsonFile.rewrite(file, charset, copy, minOf(budget, limits.entry), work) } != null
            budget -= copy.length()
            isText && jsonInUtf8(copy, name)
        }
    }

    /** Null for what is no JSON, so none of the kinds that Plain knows. */
    private inline fun <T> orNull(read: () -> T): T? = try {
        read()
    } catch (error: ImportException) {
        if (error.failure == ImportFailure.Unreadable) null else throw error
    }

    private fun jsonInUtf8(file: File, name: String): Boolean = Bytes(file, work).use { bytes ->
        val json = orNull { JsonFile(bytes) } ?: return false
        if (!json.isObject(json.root)) return false
        val history = HistoryFiles(json, now, kept)
        history.safari()?.let { take(name, it) } ?: history.takeout()?.let { take(null, it) } ?: FirefoxBackup(json, kept).favorites()?.let { take(ImportContents(it)) }
            // Another file of Safari's, such as payment cards: seen, and nothing taken.
            ?: return json.member(json.root, "metadata") != null
        true
    }

    private companion object {
        /** A zip can hold itself. */
        const val DEEPEST_ZIP = 2
        val extensions = listOf(".html", ".htm", ".json")

        /** Files with passwords or keys, by the names that browsers give them. */
        val secrets = listOf("logins.json", "logins-backup.json", "logins.db", "key3.db", "key4.db", "signons.sqlite")

        fun isSecret(name: String): Boolean = name.lowercase().let { it.endsWith(".csv") || it in secrets }

        fun last(path: String): String = path.split('/').lastOrNull { it.isNotEmpty() } ?: path

        /** The name without what stands behind its last dot. */
        fun stem(name: String): String {
            val dot = name.lastIndexOf('.')
            return if (dot > 0 && dot < name.length - 1 && ' ' !in name.substring(dot)) name.substring(0, dot) else name
        }
    }
}
