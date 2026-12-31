package com.plainbrowser.app

import com.plainbrowser.core.browsercore.LaunchOptions
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.http.LoopbackServer
import com.plainbrowser.core.http.PlainServer

/**
 * A test's own server on this device or beside the emulator (`-PlainTestServer http://127.0.0.1:<port>`), else this build's. An isolated run without
 * one has none, and says so: on this build's server are other people's accounts. The question
 * settles it: a process that got the real server never becomes an isolated one.
 */
internal fun plainServer(options: LaunchOptions = TestLaunch.options, isIsolated: Boolean = TestIsolation.isActive): PlainServer {
    if (!options.has(ARGUMENT)) {
        check(!isIsolated) { "an isolated run needs $ARGUMENT and never reaches ${BuildConfig.SERVER_HOST}" }
        return PlainServer.of(BuildConfig.SERVER_HOST)
    }
    // Never the real one in place of a test's that is written wrong.
    return LoopbackServer.of(checkNotNull(options.value(ARGUMENT)) { "$ARGUMENT needs an address" })
}

private const val ARGUMENT = "-PlainTestServer"
