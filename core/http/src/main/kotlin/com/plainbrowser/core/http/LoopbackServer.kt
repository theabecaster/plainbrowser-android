package com.plainbrowser.core.http

/**
 * The one exception to HTTPS, for tests (docs/plan/01, AP-026): the server that runs on the machine beside the emulator, or on the device itself.
 *
 * Only the source set `testServer` of `:app` may name this object, and only `debug` and `traffic` builds have that set. `sourceRules` refuses the
 * name everywhere else, and `verifyTestCode` looks for it in every finished release.
 */
object LoopbackServer {
    /** This device, and the emulator's name for the machine it runs on. No name: a name can lead anywhere. */
    private val ADDRESS = Regex("""http://(127\.0\.0\.1|10\.0\.2\.2):([1-9][0-9]{0,4})/?""")

    fun of(address: String): PlainServer {
        val (host, port) = requireNotNull(ADDRESS.matchEntire(address)) { "a test's server is http://127.0.0.1:<port> or http://10.0.2.2:<port>" }.destructured
        require(port.toInt() <= 65535) { "no such port: $port" }
        return PlainServer(Origin("http", host, port.toInt()))
    }
}
