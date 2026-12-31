package com.plainbrowser.core.http

/** Scheme, host and port. What was made for one origin never goes to another. */
internal data class Origin(val scheme: String, val host: String, val port: Int) {
    val isSecure get() = scheme == "https"

    /** As the front of an address. */
    fun text() = "$scheme://$host:$port"
}

/** Plain's own server: the one place that a session, `Plain-Client` and an idempotency key go to. Making one is a check of a text and nothing else. */
class PlainServer internal constructor(internal val origin: Origin) {
    override fun equals(other: Any?) = other is PlainServer && other.origin == origin
    override fun hashCode() = origin.hashCode()

    /** Its host is in every build and no secret. */
    override fun toString() = "PlainServer(${origin.host})"

    companion object {
        private val NAME = Regex("""[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*\.[a-z]{2,}""")

        /** The server of this build by its name (`BuildConfig.SERVER_HOST`): always HTTPS, on its usual port. */
        fun of(host: String): PlainServer {
            require(NAME.matches(host)) { "a server is a plain host name" }
            return PlainServer(Origin("https", host, 443))
        }
    }
}

/**
 * How Plain tells its server what it is (05, MS-039): `Plain-Client: android/<versionCode>/<protocol>`. The server takes the number only as it
 * would write it itself, so it is the version's code and never its name.
 */
data class ClientName(val versionCode: Int, val protocol: Int) {
    init { require(versionCode >= 0 && protocol >= 0) { "a version is no negative number" } }

    override fun toString() = "android/$versionCode/$protocol"
}
