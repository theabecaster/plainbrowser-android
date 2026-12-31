package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LaunchOptions
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.http.LoopbackServer
import com.plainbrowser.core.http.PlainServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TestServerTests {
    private fun server(vararg arguments: String) = plainServer(LaunchOptions(arguments.toList()), isIsolated = TestIsolation.mode(arguments.toList()) != TestIsolation.Mode.Off)

    @Test fun aTestNamesItsServer() {
        assertEquals(PlainServer.of("api.dev.plainbrowser.com"), server())
        assertEquals(LoopbackServer.of("http://127.0.0.1:4711"), server("-PlainInMemoryStore", "-PlainTestServer", "http://127.0.0.1:4711"))
        assertEquals(LoopbackServer.of("http://10.0.2.2:4711"), server("-PlainTestServer", "http://10.0.2.2:4711"))
    }

    /** The dev server is shared with real people's test accounts, so a test that forgot its own server gets none. */
    @Test fun anIsolatedRunNeverReachesTheRealServer() {
        for (store in listOf("-PlainInMemoryStore", "-PlainTestStore")) {
            val error = assertThrows(IllegalStateException::class.java) { server(store) }
            assertTrue("$error", "needs -PlainTestServer" in "$error")
        }
    }

    /** One build, one server: its address, its web host, its store and the scheme of its links belong together. */
    @Test fun everythingOfThisBuildIsOfOneServer() {
        val messages = FixedChoices.MessagesServer.of(BuildConfig.SERVER_HOST)
        assertEquals("api.${messages.webHost}", BuildConfig.SERVER_HOST)
        assertEquals("Messages.dev", messages.storeName)
        assertEquals(if (BuildConfig.APPLICATION_ID.endsWith(".dev")) "plainbrowser.dev" else "plainbrowser", BuildConfig.LINK_SCHEME)
    }

    /** A wrong one ends the start: a test must not reach the real server instead. */
    @Test fun aWrongOneIsNoSilentStart() {
        for (address in listOf("https://api.plainbrowser.com", "http://example.test:80", "127.0.0.1:4711", ""))
            assertThrows(address, IllegalArgumentException::class.java) { server("-PlainTestServer", address) }
        assertThrows(IllegalStateException::class.java) { server("-PlainTestServer") }
    }
}
