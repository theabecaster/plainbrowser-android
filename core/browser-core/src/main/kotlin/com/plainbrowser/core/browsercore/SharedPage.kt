package com.plainbrowser.core.browsercore

import java.util.UUID
import kotlin.time.Instant

/** A web page that another app shared with Plain, to be kept (iOS: PlainShared/ShareSaves.swift). */
class SharedPage private constructor(
    /** The one share it came with. Its screen keeps this and gives it back when it is made anew. */
    val share: String,
    val url: String,
    /** As the other app gave it; null when it gave none. */
    val title: String?,
    /** When it was shared, in whole milliseconds. Every try to save it has this time, so that a second one changes nothing. */
    val at: Instant,
) {
    override fun toString() = "SharedPage"

    companion object {
        /** Far beyond the address of any real page. */
        const val MAX_ADDRESS_BYTES = 64 * 1024

        /** Null for what is no web page, and for one that is too long. */
        fun of(address: String, title: String?, at: Instant, share: String = UUID.randomUUID().toString()): SharedPage? {
            val web = WebAddress.of(address)?.takeIf { it.isWeb && !it.host.isNullOrEmpty() && it.text.encodeToByteArray().size <= MAX_ADDRESS_BYTES } ?: return null
            return SharedPage(share, web.text, title?.swiftTrimmed()?.ifEmpty { null }, Instant.fromEpochMilliseconds(at.toEpochMilliseconds()))
        }
    }
}
