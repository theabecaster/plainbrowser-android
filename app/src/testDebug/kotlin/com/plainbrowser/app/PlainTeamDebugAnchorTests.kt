package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.FixedChoices.MessagesServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The iPhone's `PlainTeamDebugAnchorTests`. */
class PlainTeamDebugAnchorTests {
    private val id = "0E5D5A0B-6F3B-4C55-9C1F-3A2B1C0D9E8F"
    private fun anchor(value: String, server: MessagesServer = MessagesServer.Dev) = debugPlainTeam(server, listOf("-PlainInMemoryStore", "-PlainTeamAnchor", value))

    @Test fun aDevAnchorIsTakenForDevOnly() {
        assertEquals(FixedChoices.PlainTeamAnchor(id.lowercase(), "AbCdEf_-123"), anchor("dev:$id:AbCdEf_-123"))
        assertNull(anchor("dev:$id:AbCdEf_-123", MessagesServer.Prod))
    }

    @Test fun aMalformedAnchorIsIgnored() {
        for (value in listOf("dev:not-a-uuid:key", "dev:$id:", "dev:$id", "prod", "")) assertNull(value, anchor(value))
        assertNull(debugPlainTeam(MessagesServer.Dev, listOf("-PlainTeamAnchor")))
        assertNull(debugPlainTeam(MessagesServer.Dev, emptyList()))
    }

    /** Swift's split passes over empty parts and cuts twice at most. */
    @Test fun theValueIsCutAsSwiftCutsIt() {
        assertEquals("key", anchor("dev::$id:key")?.accountKey)
        assertEquals("a:b", anchor("dev:$id:a:b")?.accountKey)
        assertEquals(":key", anchor("dev:$id::key")?.accountKey)
    }
}
