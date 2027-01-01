package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.DefaultBrowserAsks
import com.plainbrowser.core.browsercore.StoredJson
import com.plainbrowser.core.browsercore.replaceText
import java.io.File
import java.io.IOException
import kotlin.time.Instant

/**
 * The reminder's dates, in a small file of this phone: a start reads them before its first frame, and no database is open then. They say nothing
 * about what was browsed. Not on the main thread.
 */
class StoredBrowserAsks(private val file: File) {
    /** Null: none are kept, or they are damaged. */
    fun read(): DefaultBrowserAsks? = try { decode(file.readText()) } catch (_: IOException) { null }

    /** What is kept. Without a file the days begin: the first start of a Plain with the reminder is when the person met it. */
    fun load(now: Instant): DefaultBrowserAsks = read() ?: (if (file.exists()) DefaultBrowserAsks.lost(now) else DefaultBrowserAsks(metAt = now)).also(::save)

    /** On the disk when this returns. */
    fun save(asks: DefaultBrowserAsks) = file.replaceText(encode(asks))

    internal companion object {
        internal fun encode(asks: DefaultBrowserAsks) = StoredJson.fields(mapOf(
            "met" to asks.metAt.text, "ended" to asks.ended.toString(), "notBefore" to asks.notBefore?.text, "daysSeen" to asks.daysSeen.toString(), "seenAt" to asks.seenAt?.text,
        ))

        /** Whole or not at all: a wait or a day that cannot be read is not one that never was. */
        internal fun decode(text: String): DefaultBrowserAsks? {
            val fields = StoredJson.fields(text) ?: return null
            fun number(name: String) = (fields[name] as? String)?.toLongOrNull()
            fun count(name: String) = number(name)?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
            fun date(name: String) = number(name)?.let(Instant::fromEpochMilliseconds)
            val asks = DefaultBrowserAsks(date("met") ?: return null, count("ended") ?: return null, date("notBefore"), count("daysSeen") ?: return null, date("seenAt"))
            /** Each count has its date, and there is none without a count. */
            fun isWhole(count: Int, name: String, date: Instant?) = fields.containsKey(name) == (count > 0) && (date != null) == (count > 0)
            return asks.takeIf { isWhole(it.ended, "notBefore", it.notBefore) && isWhole(it.daysSeen, "seenAt", it.seenAt) }
        }

        private val Instant.text get() = toEpochMilliseconds().toString()
    }
}
