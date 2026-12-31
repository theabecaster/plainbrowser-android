package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.pagePictureMaxBytes
import com.plainbrowser.core.browsercore.pagePictureWait
import com.plainbrowser.core.http.ClientGroup
import com.plainbrowser.core.http.HttpFailure
import com.plainbrowser.core.http.WebContent
import com.plainbrowser.core.http.WebSource
import com.plainbrowser.core.signposts.MainThreadGuard
import java.net.URLDecoder
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A picture as its site has it, never opened: one that moves still does. */
class PagePicture(val bytes: ByteArray, val type: String)

/** Fetches a picture of a page once more, with what the page's own request had: the engine does not give out what it has loaded. */
class PagePictures(private val content: WebContent, private val limit: Int = FixedChoices.pagePictureMaxBytes) {
    /** From any thread: all of it, the decoding too, is done beside. @return null for one that is not there, is no picture or is too large */
    suspend fun fetch(address: String, group: ClientGroup, source: WebSource): PagePicture? = withContext(Dispatchers.IO) {
        if (address.startsWith("data:", ignoreCase = true)) written(address) else try {
            content.fetch(group, address, source, FixedChoices.pagePictureWait) { answer ->
                if (answer.status in 200..299) picture(answer.header("Content-Type"), answer.bytes(limit)) else null
            }
        } catch (_: HttpFailure) { null }
    }

    /** One that stands in the page itself. */
    private fun written(address: String): PagePicture? {
        MainThreadGuard.check()
        val head = address.substringBefore(',', "").drop("data:".length)
        val body = address.substringAfter(',', "")
        val isBase64 = head.endsWith(";base64", ignoreCase = true)
        // Before it is decoded, which takes the memory several times over.
        val length = body.length - 2L * body.count { it == '%' }
        if ((if (isBase64) length / 4 * 3 - 2 else length) > limit) return null
        return try {
            // Each char is a byte from here on: what stands there unwritten in percent is UTF-8. A plus is itself, not the space of a form.
            val text = URLDecoder.decode(String(body.toByteArray(), Charsets.ISO_8859_1).replace("+", "%2B"), Charsets.ISO_8859_1.name())
            picture(head, if (isBase64) Base64.getMimeDecoder().decode(text) else text.toByteArray(Charsets.ISO_8859_1))
        } catch (_: IllegalArgumentException) { null }
    }

    /** How the usual kinds begin. That counts, and not what the site says. */
    private fun begun(bytes: ByteArray): String? {
        val head = String(bytes, 0, minOf(bytes.size, 12), Charsets.ISO_8859_1)
        return when {
            head.startsWith("GIF8") -> "image/gif"
            head.startsWith("\u0089PNG\r\n") -> "image/png"
            head.startsWith("\u00ff\u00d8\u00ff") -> "image/jpeg"
            head.startsWith("RIFF") && head.endsWith("WEBP") -> "image/webp"
            else -> null
        }
    }

    private fun picture(said: String?, bytes: ByteArray): PagePicture? {
        val type = begun(bytes) ?: said?.substringBefore(';')?.trim()?.lowercase()
        return if (type != null && type.startsWith("image/") && bytes.size in 1..limit) PagePicture(bytes, type) else null
    }
}
