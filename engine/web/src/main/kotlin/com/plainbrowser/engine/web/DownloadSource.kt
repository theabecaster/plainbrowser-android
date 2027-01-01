package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HttpsFirst
import com.plainbrowser.core.browsercore.downloadIdle
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.core.http.HttpFailure
import com.plainbrowser.core.http.PlainHttp
import com.plainbrowser.core.http.WebAnswer
import com.plainbrowser.core.http.WebContent
import com.plainbrowser.core.http.WebHold
import com.plainbrowser.core.http.WebSource
import com.plainbrowser.core.signposts.MainThreadGuard
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Base64
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** What is asked for, with all that the asking needs: the tab may be gone by then. */
class DownloadWish(
    val address: String, val group: ClientGroup, val source: WebSource,
    /** What the server or the page calls the file. */
    val name: String? = null,
    /** The type of what the engine was given for the same address. Null when it was not asked, or its server named none. */
    val seenType: String? = null,
    /** The engine was given a file there. */
    val wasSeen: Boolean = seenType != null,
    /** The page did not say this address over `http:`, the person did, by a link: https is tried first. */
    val isDirect: Boolean = false,
    /** For a file that a page made. */
    val inPage: PagePieces? = null,
    /** The page is being asked what its link calls the file, where nothing better is known. It always ends, and soon: null when the page says nothing or goes. */
    val linkName: Deferred<String?>? = null,
    /**
     * Where nobody saw how the engine came there: whether the page has a link of this very address with `download`, of which the engine tells nobody. Then no other site had a part. It ends as
     * [linkName] does, false where no answer came in time. Null: the page's tab has closed, and nothing is asked any more.
     */
    val isOfALink: Deferred<Boolean?>? = null,
) {
    override fun toString() = "DownloadWish"
}

/** A file that a page made, read from that page piece by piece. On any thread. */
interface PagePieces {
    class Made(val size: Long, val type: String?)

    /** Holds on to the file, so that the page may let go of its address. The same answer each time. Null: it is gone. */
    suspend fun open(): Made?

    /** What follows [from], at most as much as goes through the main thread unnoticed. Null: the page is gone, or said nothing for too long. */
    suspend fun read(from: Long): ByteArray?

    /** The page need not hold it any more. */
    fun close()
}

/**
 * What is known of a file once its server has answered.
 *
 * @param naming gives its name, from what its page's link calls it
 */
class DownloadHead(val type: String?, val size: Long?, private val naming: (String?) -> String) {
    /** It may read the phone's list of types from the disk. */
    fun name(linkName: String?) = naming(linkName)
    override fun toString() = "DownloadHead"
}

/** Brings the bytes of files. */
fun interface DownloadSource {
    /** Takes [wish] on, with all that its session has to keep for it, until that is closed. The session may be over when the bytes are asked for. On any thread. */
    fun accept(wish: DownloadWish): Bringing

    interface Bringing : AutoCloseable {
        /**
         * Writes the file to [into]. On a thread for waiting; it ends soon after a cancel.
         *
         * @param moved how many bytes are there so far
         * @throws IOException it did not come whole
         */
        suspend fun bring(into: File, begun: (DownloadHead) -> Unit, moved: (Long) -> Unit)
    }
}

/** Asks the server once more, by GET and with what the page's own request had. */
class WebDownloads(private val content: WebContent, private val extension: (type: String) -> String?) : DownloadSource {
    constructor(extension: (type: String) -> String?) : this(PlainHttp.webContent(), extension)

    /** The connections of a session that is over. What runs goes on to its end. */
    fun close(group: ClientGroup) = content.close(group)

    override fun accept(wish: DownloadWish): DownloadSource.Bringing {
        val isAsked = wish.inPage == null && !wish.address.startsWith(DATA, ignoreCase = true)
        // A session that is over already is a failure like others.
        val hold = if (isAsked) try { content.hold(wish.group) } catch (_: HttpFailure) { null } else null
        fun held(source: WebSource) = if (hold == null) source else source.held(listOfNotNull(secured(wish), wish.address))
        val source = held(wish.source)
        // Read now too: the session may be over before the page has answered.
        val own = if (wish.isOfALink == null) source else held(wish.source.ofItsSite())
        return object : DownloadSource.Bringing {
            override suspend fun bring(into: File, begun: (DownloadHead) -> Unit, moved: (Long) -> Unit) {
                MainThreadGuard.check()
                when {
                    wish.inPage != null -> made(wish.inPage, wish, into, begun, moved)
                    !isAsked -> written(wish, into, begun, moved)
                    else -> asked(hold ?: throw HttpFailure(HttpFailure.Kind.CLOSED), if (isOfALink(wish)) own else source, wish, into, begun, moved)
                }
            }
            override fun close() { hold?.close() }
        }
    }

    private suspend fun isOfALink(wish: DownloadWish) = wish.isOfALink != null && wish.isOfALink.await() ?: throw IOException("the page is gone")

    /** The address over https that is tried before the wish's own. */
    private fun secured(wish: DownloadWish) = if (wish.isDirect) HttpsFirst.of(wish.address)?.takeUnless { HttpsFirst.isKnownWithout(wish.source.page, wish.address) } else null

    private suspend fun asked(hold: WebHold, source: WebSource, wish: DownloadWish, into: File, begun: (DownloadHead) -> Unit, moved: (Long) -> Unit) {
        val secure = secured(wish)
        if (secure != null) {
            var hasAnswered = false
            try {
                return fetch(hold, source, wish, secure, into, begun, moved) { hasAnswered = true }
            } catch (error: HttpFailure) {
                // A server that speaks there is the right one, and its cut or its sign-in page is no reason to ask again in the clear.
                if (hasAnswered || error.isLater || error.kind !in NO_HTTPS) throw error
            }
        }
        fetch(hold, source, wish, wish.address, into, begun, moved)
    }

    private suspend fun fetch(hold: WebHold, source: WebSource, wish: DownloadWish, address: String, into: File, begun: (DownloadHead) -> Unit, moved: (Long) -> Unit, answered: () -> Unit = {}) =
        hold.fetch(address, source, FixedChoices.downloadIdle) { answer ->
            answered()
            // No part was asked for, so any other good status has less than the file, or none.
            if (answer.status != 200 || isAnotherPage(wish, answer)) throw IOException("not the file")
            val type = answer.header("Content-Type")
            val (disposition, last) = answer.header("Content-Disposition") to answer.address
            begun(DownloadHead(type, answer.length) { DownloadNames.of(disposition, wish.name ?: it, last, type, extension) })
            // A cancel ends the connection, and with it the read.
            copy(answer.stream(), into, moved) {}
        }

    /** The engine was given a file, and this answer is a page: that of a sign-in, or of a link that works once. */
    private fun isAnotherPage(wish: DownloadWish, answer: WebAnswer) =
        wish.wasSeen && !isPage(wish.seenType) && isPage(answer.header("Content-Type")) && !DownloadNames.isAttachment(answer.header("Content-Disposition"))

    private fun isPage(type: String?) = type?.substringBefore(';')?.trim()?.lowercase() in setOf("text/html", "application/xhtml+xml")

    /** A file that stands in its address. It may be long, so it is never in memory a second time. */
    private suspend fun written(wish: DownloadWish, into: File, begun: (DownloadHead) -> Unit, moved: (Long) -> Unit) {
        val comma = wish.address.indexOf(',')
        if (comma < 0) throw IOException("no file in the address")
        val head = wish.address.substring(DATA.length, comma)
        val type = head.substringBefore(';').ifBlank { "text/plain" }
        begun(DownloadHead(type, null) { DownloadNames.of(null, wish.name ?: it, wish.address, type, extension) })
        val bytes = WrittenBytes(wish.address, comma + 1)
        val run = currentCoroutineContext()
        copy(if (head.trimEnd().endsWith(";base64", ignoreCase = true)) Base64.getMimeDecoder().wrap(bytes) else bytes, into, moved, { run.ensureActive() })
    }

    private suspend fun made(pieces: PagePieces, wish: DownloadWish, into: File, begun: (DownloadHead) -> Unit, moved: (Long) -> Unit) {
        val file = pieces.open() ?: throw IOException("the page is gone")
        if (file.size < 0) throw IOException("no size")
        val type = file.type?.ifEmpty { null } ?: wish.seenType
        begun(DownloadHead(type, file.size) { DownloadNames.of(null, wish.name ?: it, wish.address, type, extension) })
        into.outputStream().use { to ->
            var all = 0L
            while (all < file.size) {
                val piece = pieces.read(all)?.takeIf { it.isNotEmpty() && it.size <= file.size - all } ?: throw IOException("the page is gone")
                to.write(piece)
                all += piece.size
                moved(all)
            }
        }
    }

    /** @param goesOn asked before each piece; throws when nobody waits any more */
    private fun copy(from: InputStream, into: File, moved: (Long) -> Unit, goesOn: () -> Unit) = into.outputStream().use { file ->
        val part = ByteArray(PART)
        var all = 0L
        while (true) {
            goesOn()
            val count = from.read(part, 0, part.size)
            if (count < 0) break
            file.write(part, 0, count)
            all += count
            moved(all)
        }
    }

    private companion object {
        const val PART = 1 shl 16
        const val DATA = "data:"
        val NO_HTTPS = setOf(HttpFailure.Kind.NOT_CONNECTED, HttpFailure.Kind.NOT_SECURE, HttpFailure.Kind.CONNECTION_LOST, HttpFailure.Kind.TIMED_OUT, HttpFailure.Kind.BAD_ANSWER)
    }
}

/** What stands behind the comma of a `data:` address. A percent without its two digits is a percent, as the engine takes it. */
private class WrittenBytes(private val text: String, private var at: Int) : InputStream() {
    /** Those of one letter outside ASCII that are still to come. */
    private var letter = ByteArray(0)
    private var next = 0

    override fun read(): Int {
        if (next < letter.size) return letter[next++].toInt() and 0xFF
        if (at >= text.length) return -1
        val char = text[at]
        if (char == '%' && at + 2 < text.length) {
            val high = Character.digit(text[at + 1], 16)
            val low = Character.digit(text[at + 2], 16)
            if (high >= 0 && low >= 0) return (high * 16 + low).also { at += 3 }
        }
        if (char < '\u0080') return char.code.also { at++ }
        val point = text.codePointAt(at)
        at += Character.charCount(point)
        letter = String(Character.toChars(point)).toByteArray()
        next = 0
        return read()
    }
}
