package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.tabPictureMemoryBytes
import com.plainbrowser.core.browsercore.tabPictureReaders
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What [TabPictures] does with a picture [P] of any kind. Apart, so that its rules run without Android. On any thread but the main one, besides [bytes]. */
interface PictureForm<P : Any> {
    /** What it takes in memory. */
    fun bytes(picture: P): Long

    /**
     * One colour and nothing else: the bare ground of a page that had not been drawn yet.
     *
     * @param isNearly also with little else, as of a map or a game that lacks what the graphics chip draws
     */
    fun isBlank(picture: P, isNearly: Boolean): Boolean

    /** The same picture, ready to be drawn. */
    fun ready(picture: P): P

    /** @throws IOException */
    fun write(picture: P, to: OutputStream)

    /** Ready to be drawn. Null: it is none, or damaged. */
    fun read(file: File): P?
}

/**
 * The picture of each tab, taken as it leaves the screen (iOS: WebEngine/ThumbnailService.swift). The newest are in memory, those of regular tabs in files too. Main thread.
 *
 * Until the newest one is in its file, that file holds the one of before, and nobody reads it.
 *
 * A private tab's picture is in memory alone: no way leads from it to a file, and it goes with its session.
 *
 * @param mostBytes for those in memory and those that wait for their files. Without room the oldest go: first from memory, then the waiting ones, whose tabs have none then
 * @param folder in the cache: a picture is never in a backup, and Android may take it away
 * @param disk for one file work after the other, in their order
 * @param changed another picture of this tab can be had from here on, or none any more
 */
class TabPictures<P : Any>(
    private val form: PictureForm<P>, private val scope: CoroutineScope, private val folder: () -> File, private val changed: (TabID) -> Unit,
    private val mostBytes: Long = FixedChoices.tabPictureMemoryBytes,
    private val work: CoroutineDispatcher = Dispatchers.Default, private val disk: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val readers: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(FixedChoices.tabPictureReaders),
) {
    /** One picture on its way. [isOver]: a newer one is there, or the tab has gone on from its page. */
    class Capture internal constructor(internal val id: TabID, internal val isPrivate: Boolean, internal val keepsOld: Boolean, internal val address: String) {
        @Volatile internal var isOver = false
        override fun toString() = "Capture"
    }

    /** The one that was used last is at the end. */
    private val memory = LinkedHashMap<TabID, P>(16, 0.75f, true)
    private var bytes = 0L

    /** A picture on its way to its file. */
    private class Waiting<P>(val bytes: Long, var picture: P?)

    /** The newest of each tab, the oldest first. */
    private val waiting = LinkedHashMap<TabID, Waiting<P>>()

    /** The one that goes into its file now. Nothing takes its memory back before that is done. */
    private var written: Pair<TabID, Waiting<P>>? = null

    /** Each until its picture can be had, the oldest first. */
    private val captures = HashMap<TabID, MutableList<Capture>>()
    private val privates = HashSet<TabID>()

    /** The pages whose newest picture is a copy of the window, by their addresses. What is known of a file from before the start is nothing. */
    private val copies = HashMap<TabID, String>()
    /** Whoever takes one out answers it. */
    private val reads = HashMap<TabID, CompletableDeferred<P?>>()

    /** What lies in their files is not theirs any more, and is about to be deleted. */
    private val removed = HashSet<TabID>()
    private var lastFileWork: Job? = null

    /** The picture of the tab, if it is in memory now. */
    fun cached(id: TabID): P? = memory[id]

    /** The picture of the tab, from memory or from its file. Null: there is none. All who ask for the same one share the reading, and whoever leaves does not end it for the others. */
    suspend fun picture(id: TabID): P? = memory[id] ?: if (id in removed || id in privates) null else (reads[id] ?: read(id)).await()

    private fun read(id: TabID): CompletableDeferred<P?> {
        val reading = CompletableDeferred<P?>()
        // First: on the main thread the work below begins at once, and looks for it.
        reads[id] = reading
        val _ = scope.launch {
            while (id in waiting || written?.first == id) lastFileWork?.join()
            val found = if (reads[id] === reading) withContext(readers) { onDisk { fileOf(id).takeIf { it.isFile }?.let(form::read) } } else null
            // Whatever came or went meanwhile has taken this reading out, and answered it.
            if (reads[id] !== reading) return@launch
            reads -= id
            if (found != null) keep(id, found) else copies -= id
            reading.complete(found)
        }.invokeOnCompletion {
            // It was ended, or failed.
            if (reads[id] === reading) reads -= id
            reading.complete(null)
        }
        return reading
    }

    /**
     * The tab is about to leave the screen, and its picture comes with [take]. An older one on its way counts until this one is there: this one may come to nothing.
     *
     * @param address of the page in it
     * @param keepsOld one flat colour leaves the picture of before too
     */
    fun begin(id: TabID, isPrivate: Boolean, address: String, keepsOld: Boolean = false): Capture {
        if (isPrivate) privates += id
        return Capture(id, isPrivate, keepsOld, address).also { captures.getOrPut(id, ::mutableListOf) += it }
    }

    /**
     * @param picture null: none could be taken, and the one before stays
     * @param isCopy of the window, with all that the page shows. One that the page has drawn itself may lack parts, so it never takes the place of a copy of the same page.
     */
    fun take(capture: Capture, picture: P?, isCopy: Boolean) {
        if (capture.isOver) return
        if (picture == null) return done(capture)
        val _ = scope.launch {
            val ready = withContext(work) { if (form.isBlank(picture, isNearly = !isCopy)) null else form.ready(picture) }
            if (capture.isOver) return@launch
            if (!isCopy && hasCopy(capture.id, capture.isPrivate, capture.address)) return@launch done(capture)
            // The page had not been drawn. The card shows the tab's site then, and not a slab of one colour.
            // A newer one on its way decides.
            if (ready == null) return@launch if (!capture.keepsOld && captures[capture.id]?.last() === capture) remove(capture.id) else done(capture)
            removed -= capture.id
            // An older copy of this page that is still on its way comes over it.
            captures[capture.id]?.takeWhile { it !== capture }?.filter { isCopy || it.address != capture.address }?.forEach(::ends)
            done(capture)
            if (isCopy) copies[capture.id] = capture.address else copies -= capture.id
            if (!capture.isPrivate) waits(capture, picture)
            keep(capture.id, ready)
            changed(capture.id)
            reads.remove(capture.id)?.complete(ready)
        }
    }

    /** The picture of the tab is a copy of the window, of its page at [address]. A private one may have had to go from memory, and is nowhere else. That a file is gone shows once somebody asks for it. */
    fun hasCopy(id: TabID, isPrivate: Boolean, address: String) = copies[id] == address && (!isPrivate || id in memory)

    /** The tab is closed for good, or its page is none to be seen: it has no picture any more. */
    fun remove(id: TabID) {
        forget(id)
        loseFile(id)
        changed(id)
    }

    private fun loseFile(id: TabID) {
        waiting.remove(id)?.let(::letGo)
        copies -= id
        removed += id
        files({ deletes(fileOf(id)) }) { if (it && id !in captures) removed -= id }
        reads.remove(id)?.complete(null)
    }

    /** A closed tab that can come back keeps its file and nothing else. A picture that waits for that file still gets there. */
    fun forget(id: TabID) {
        captures.remove(id)?.forEach { it.isOver = true }
        privates -= id
        copies -= id
        memory.remove(id)?.let { bytes -= form.bytes(it) }
        reads.remove(id)?.complete(null)
    }

    /** Whatever is still on its way for a private tab comes to nothing. */
    fun endPrivateSession() = privates.toList().forEach(::forget)

    /** Memory is short. What still waits for its file goes too, and its tab has no picture any more. */
    fun giveBackMemory() {
        memory.values.forEach { bytes -= form.bytes(it) }
        memory.clear()
        waiting.keys.toList().forEach {
            loseFile(it)
            changed(it)
        }
    }

    /** Deletes the files of all tabs but [keep] that were written before [before], and what a killed process left half written. Once after the start. */
    fun prune(keep: Set<TabID>, before: Instant) {
        val names = keep.map(::nameOf).toSet()
        files({ folder().listFiles().orEmpty().filter { it.name !in names && it.lastModified() < before.toEpochMilliseconds() }.forEach { val _ = deletes(it) } })
    }

    /** For tests: whatever was handed to the disk so far has ended. */
    internal suspend fun settled() { lastFileWork?.join() }

    /** For tests: the tabs of which anything is known beside their pictures. */
    internal val known get() = captures.keys + privates + reads.keys + removed + waiting.keys + setOfNotNull(written?.first)

    private fun done(capture: Capture) {
        val all = captures[capture.id] ?: return
        all -= capture
        if (all.isEmpty()) captures -= capture.id
    }

    private fun ends(capture: Capture) {
        capture.isOver = true
        done(capture)
    }

    private fun keep(id: TabID, picture: P) {
        memory.put(id, picture)?.let { bytes -= form.bytes(it) }
        bytes += form.bytes(picture)
        val oldest = memory.entries.iterator()
        while (bytes > mostBytes && memory.size > 1) {
            bytes -= form.bytes(oldest.next().value)
            oldest.remove()
        }
        while (bytes > mostBytes && waiting.isNotEmpty()) {
            val first = waiting.keys.first()
            loseFile(first)
            if (first !in memory) changed(first)
        }
    }

    // --- On the way to a file ---

    private fun waits(capture: Capture, picture: P) {
        check(!capture.isPrivate) { PRIVATE }
        val id = capture.id
        val one = Waiting(form.bytes(picture), picture)
        waiting.remove(id)?.let(::letGo)
        waiting[id] = one
        bytes += one.bytes
        val before = lastFileWork
        lastFileWork = scope.launch {
            before?.join()
            // Another one has taken its place, or it had to go.
            val mine = one.picture ?: return@launch
            waiting -= id
            written = id to one
            withContext(disk) { onDisk { write(capture, mine) } }
            written = null
            letGo(one)
        }
    }

    private fun letGo(one: Waiting<P>) {
        one.picture = null
        bytes -= one.bytes
    }

    // --- Files ---

    private fun nameOf(id: TabID) = "${id.iosText}.jpg"
    private fun fileOf(id: TabID) = folder().resolve(nameOf(id))

    /** [does] after all file work before it, and then [after] here. */
    private fun <T> files(does: () -> T, after: (T) -> Unit = {}) {
        val before = lastFileWork
        lastFileWork = scope.launch {
            before?.join()
            after(withContext(disk) { onDisk(does) })
        }
    }

    private fun <T> onDisk(does: () -> T): T {
        MainThreadGuard.check()
        return does()
    }

    /** The one place that writes a picture. Without room, or without the folder, the tab has none after the next start. */
    private fun write(capture: Capture, picture: P) {
        check(!capture.isPrivate) { PRIVATE }
        val file = fileOf(capture.id)
        val half = file.resolveSibling("${file.name}.new")
        try {
            val _ = folder().mkdirs()
            half.outputStream().use { form.write(picture, it) }
            // The older one is another page's.
            if (!half.renameTo(file)) throw IOException("no picture")
        } catch (_: IOException) {
            val _ = half.delete()
            val _ = file.delete()
        }
    }

    /** False: it is still there. */
    private fun deletes(file: File) = file.delete() || !file.exists()

    private companion object { const val PRIVATE = "a private picture is never a file" }
}
