package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ServerClock
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

/** The session as the disk has it, and what follows from it (MS-182). */
class SessionFileTests {
    @TempDir lateinit var folder: File
    private val place get() = folder.resolve("Messages/session.json")
    private val least = StoredSession(ID16(1u, 2u), 7u, 1_700_000_000_000u, "email")
    private val most = least.copy(
        handle = "ana", device = ID16(3u, 4u), enrollmentKey = "key", enrollmentPrekeys = listOf(SavedPrekey(ByteArray(32) { 1 }, ByteArray(64) { -1 }), SavedPrekey(ByteArray(0), ByteArray(1))),
        isEnrolled = true, isBanned = true, bannedRule = 3u, isInvalid = true, ended = SessionEnd.REMOVED, profileName = "Ana \"é\"\n\\ 👋", profileRevision = 0u,
        profilePending = ProfilePending.KEPT, asksForProfile = true, profileAnnounceOwed = ProfileAnnounceOwed(removed = true, isMarked = false), wasAskedForKey = true,
        joinCheckpoint = JoinCheckpoint((1uL shl 53) - 1u, "aa", "bb"), joinRevoked = "cc", tokenID = "dd", isBlocksSyncOwed = true,
    )

    @Test fun itComesBackAsItWas() {
        val file = SessionFile(place)
        assertNull(file.read())
        for (session in listOf(least, most, least)) {
            file.write(session)
            assertEquals(session, SessionFile(place).read())
        }
        assertFalse("ana" in most.toString().lowercase())
    }

    /** Every prefix, every member gone and a member of the wrong kind: none is taken for a session, and none for nobody. */
    @Test fun whatIsDamagedIsNeitherASessionNorNobody() {
        val file = SessionFile(place)
        file.write(most)
        val whole = place.readText()
        val required = listOf("v", "account_id", "member_number", "created_at", "method", "enrollment_prekeys", "enrolled", "banned", "invalid", "profile_name", "profile_ask", "key_asked", "blocks_sync_owed")
        val names = Regex("\"([a-z_]+)\":").findAll(whole).map { it.groupValues[1] }.toList()
        assertTrue(names.containsAll(required))
        val broken = (0 until whole.length).map { whole.take(it) } + required.map { whole.replaceFirst("\"$it\":", "\"other_$it\":") } +
            names.map { whole.replaceFirst("\"$it\":", "\"$it\":-1,\"other_$it\":") } + whole.replaceFirst("\"v\":1", "\"v\":2") + whole.replaceFirst("\"kept\"", "\"else\"")
        for (text in broken) {
            place.writeText(text)
            val _ = assertThrows<SessionUnreadable>(text) { file.read() }
        }
        assertTrue(place.delete() && place.mkdir())
        val _ = assertThrows<SessionUnreadable> { file.read() }
    }

    /** A later server may give another reason. The session has ended all the same. */
    @Test fun aReasonThatNobodyKnowsIsNone() {
        SessionFile(place).write(most)
        place.writeText(place.readText().replace("device_removed", "something_new"))
        assertEquals(most.copy(ended = null), SessionFile(place).read())
    }

    /** `accountState` of the pinned iPhone, line by line: each one counts only if none before it does. */
    @Test fun theStandingFollowsTheIPhonesOrder() {
        val ready = least.copy(handle = "ana", isEnrolled = true)
        val all = Known(isBooted = false, needsUpdate = true, isUnreadable = true, session = ready.copy(isBanned = true, isInvalid = true), isLeaving = true, token = TokenState.MISSING)
        val steps = listOf<Pair<(Known) -> Known, (Known) -> AccountStanding>>(
            { it: Known -> it } to { AccountStanding.Loading },
            { it: Known -> it.copy(isBooted = true) } to { AccountStanding.UpdateRequired },
            { it: Known -> it.copy(needsUpdate = false) } to { AccountStanding.Loading },
            { it: Known -> it.copy(isUnreadable = false) } to { AccountStanding.SignedOut },
            { it: Known -> it.copy(isLeaving = false) } to { AccountStanding.Banned },
            { it: Known -> it.copy(session = ready.copy(isInvalid = true)) } to { AccountStanding.SignInAgain },
            { it: Known -> it.copy(session = ready.copy(handle = null)) } to { AccountStanding.SignInAgain },
            { it: Known -> it.copy(token = TokenState.UNREADABLE) } to { AccountStanding.SettingUp(it.session!!) },
            { it: Known -> it.copy(token = TokenState.PRESENT) } to { AccountStanding.NeedsHandle(it.session!!) },
            { it: Known -> it.copy(session = ready) } to { AccountStanding.SettingUp(ready) },
            { it: Known -> it.copy(hasStore = true, session = ready.copy(isEnrolled = false)) } to { AccountStanding.SettingUp(it.session!!) },
            { it: Known -> it.copy(session = ready) } to { AccountStanding.Ready(ready) },
            { it: Known -> it.copy(session = null) } to { AccountStanding.SignedOut },
        )
        var known = all
        for ((index, step) in steps.withIndex()) {
            known = step.first(known)
            assertEquals(step.second(known), known.standing, "step $index")
        }
    }

    @Test fun theServersClockComesBackInTheSameBootAlone() {
        val file = ClockFile(folder.resolve("Phone/clock"))
        assertNull(file.read(4u).sample)
        val sample = ServerClock.Sample(ULong.MAX_VALUE, 5u, 4u)
        file.write(sample)
        assertEquals(sample, file.read(4u).sample)
        assertNull(file.read(5u).sample)
        for (text in listOf("", "1 2", "1 2 3 4", "1 2 x", "1 -2 4", "1  4")) {
            folder.resolve("Phone/clock").writeText(text)
            assertNull(file.read(4u).sample, text)
        }
    }
}
