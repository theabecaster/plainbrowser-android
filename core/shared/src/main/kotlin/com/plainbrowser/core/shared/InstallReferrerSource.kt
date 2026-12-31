package com.plainbrowser.core.shared

/**
 * What Google Play knows about the link that led to this install (docs/plan/05, 2.9). `:google:referrer` reads it; when to read, how often to try
 * again and what the text means are not decided here, and the source keeps nothing.
 */
interface InstallReferrerSource {
    /** Asks Play once. Never throws for what Play answers or fails to answer. */
    suspend fun read(): InstallReferrer
}

sealed interface InstallReferrer {
    /**
     * Play answered, with an empty [referrer] too. The text comes from a web address that anybody can write: it is hostile until a strict parser took it.
     * [clickTimestampSeconds] is when the link was tapped, in seconds since 1970, 0 when Play does not know.
     */
    data class Read(val referrer: String, val clickTimestampSeconds: Long) : InstallReferrer {
        /** Without the text, which names a friend. */
        override fun toString() = "Read"
    }

    /** Never on this phone: its Play Store cannot answer, or there is none. */
    data object Unavailable : InstallReferrer

    /** Not now: Play is busy, went away, or did not answer. */
    data object TryLater : InstallReferrer
}
