package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.FixedChoices.MessagesServer
import com.plainbrowser.core.browsercore.FixedChoices.PlainTeamAnchor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Production's Plain Team anchor: set, and well-formed, so a build never ships Plain Team half made (an empty or mistyped
 * value would make no account Plain Team, or the wrong one fail closed).
 */
class PlainTeamAnchorTests {
    @Test fun productionsAnchorIsSetAndWellFormed() {
        val anchor = FixedChoices.plainTeam(MessagesServer.Prod)
        assertNotNull(anchor, "production's account id and public key are set")
        assertTrue(FixedChoices.isWellFormed(anchor!!), "a lowercase UUID and a 43-character base64url Ed25519 key: $anchor")
    }

    /** The check itself: the dev account's public values pass; anything else fails. */
    @Test fun theWellFormedCheck() {
        val id = "04690d1f-e400-47e4-a59d-0fbe29efcd14"
        val key = "yo9W4n0q0z4kdBOlSx0eZwzQRgOltCnEpRzoqhEJPLU"
        fun check(id: String, key: String) = FixedChoices.isWellFormed(PlainTeamAnchor(accountID = id, accountKey = key))
        assertTrue(check(id, key))
        assertFalse(check("04690D1F-E400-47E4-A59D-0FBE29EFCD14", key), "upper case id")
        assertFalse(check("not-a-uuid", key), "not a UUID")
        assertFalse(check(id, ""), "no key")
        assertFalse(check(id, "$key="), "padded")
        assertFalse(check(id, key.dropLast(1)), "short")
        assertFalse(check(id, "yo9W4n0q0z4kdBOlSx0eZwzQRgOltCnEpRzoqhEJPL+"), "not base64url")
        // Android's own: java.util.UUID reads short forms, and a letter outside ASCII is a letter to Kotlin.
        assertFalse(check("4690d1f-e400-47e4-a59d-fbe29efcd14", key), "a short id that java.util.UUID would read")
        assertFalse(check("$id\n", key), "a line end after the id")
        assertFalse(check(id, key.dropLast(1) + "é"), "not ASCII")
    }

    /** Android's own: the anchor decides whom the app trusts, so this module gives no way to hand in another. */
    @Test fun nothingButTheServerDecidesTheAnchor() {
        val file = Class.forName("com.plainbrowser.core.browsercore.FixedChoicesPlainTeamKt")
        val makers = file.declaredMethods.filter { it.returnType == PlainTeamAnchor::class.java }
        assertEquals(setOf("plainTeam", "getProdPlainTeam"), makers.map { it.name }.toSet())
        for (maker in makers) {
            val asks = maker.parameterTypes.toSet() - setOf(FixedChoices::class.java, MessagesServer::class.java)
            assertEquals(emptySet<Class<*>>(), asks, maker.name)
        }
        assertNull(FixedChoices.plainTeam(MessagesServer.Dev))
        assertSame(FixedChoices.plainTeam(MessagesServer.Prod), FixedChoices.plainTeam(MessagesServer.Prod), "built once")
    }
}
