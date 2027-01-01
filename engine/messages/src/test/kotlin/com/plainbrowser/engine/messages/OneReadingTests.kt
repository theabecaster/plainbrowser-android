package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.messagescore.DeletionScope
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.PendingDelete
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.engine.messages.AccountLife.Who
import java.io.File
import java.io.IOException
import java.lang.reflect.Modifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/** Whatever of the phone can be read and whatever cannot: what is known to be owed ends the session, what is not known ends nothing, and a start that could not read all is not done. */
@ExtendWith(NoFolderFlush::class)
class OneReadingTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val ann = Person("Ann", 1)
    private val ben = Person("Ben", 2)

    @AfterEach fun allIsReadable() { temporary.walk().onEnter { val _ = it.setReadable(true); true }.forEach { val _ = it.setReadable(true) } }

    private fun phone() = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() }, isReal = true)
    private fun test(work: suspend CoroutineScope.(AccountTestServer) -> Unit) = AccountTestServer().use { server ->
        runBlocking { work(server) }
        assertEquals(emptyList<Throwable>(), server.loopback.faults)
    }

    /** What may not be readable. The first ones are files, or the list of a folder, and the last three are what the folder of Messages says of itself. */
    private enum class Part(val file: String? = null) {
        Secrets("Keys"), Token("Keys/${SecretItem.Session.name}"), Check("Keys/${SecretItem.EndedSession.name}"), SignOuts("Owed/signouts.json"), Deletions("Owed/deletions.json"), Leaving("Owed/leaving.json"),
        Session, Mark, Others,
    }

    private fun LifePhone.hides(parts: Set<Part>, isHidden: Boolean) {
        for (part in parts) part.file?.let { assertTrue(root.resolve(it).setReadable(!isHidden), "$part") }
    }

    private fun Set<Part>.seen(facts: FolderFacts) =
        FolderFacts(if (Part.Session in this) FolderFacts.Session.NotNow else facts.session, facts.isEraseOwed.takeIf { Part.Mark !in this }, facts.hasOthers.takeIf { Part.Others !in this })

    /**
     * What a death has left. [clear]: what is said of it while all can be read. [alsoSaid]: what may be said while something cannot be, beside that it is not known.
     * [evidence]: that somebody's end is owed stands there, and with the session it is enough.
     */
    private class World(val name: String, val clear: String, val alsoSaid: Set<String> = emptySet(), val evidence: Set<Part>? = null, val leaves: suspend (LifeProcess, ID16) -> Unit)

    private suspend fun LifeProcess.owes(id: ID16) = custody.token(SecretItem.Session)!!.use { held -> held.store { custody.writeOwed(SecretItem.SignOutToken(id), it) } }

    private val worlds = listOf(
        World("she is here", "Here") { _, _ -> },
        World("she has left, and her token is owed", "Nobody", evidence = setOf(Part.Secrets)) { it, id -> it.owes(id) },
        World("she has left, and it is listed too", "Nobody", evidence = setOf(Part.Secrets)) { it, id -> it.owes(id); it.notes.write(listOf(OwedSignOut(id, isBanned = false))) },
        World("she has left, and only the list says so", "Nobody", evidence = setOf(Part.Secrets, Part.SignOuts)) { it, id -> it.notes.write(listOf(OwedSignOut(id, isBanned = false))) },
        World("an erase is owed", "Nobody", setOf("Waits"), setOf(Part.Mark)) { it, _ -> assertTrue(it.phone.messages.resolve(StandInFolder.MARK).createNewFile()) },
        World("her account is deleted", "Nobody", setOf("Waits"), setOf(Part.Secrets, Part.Deletions)) { it, _ -> it.notes.write(Deletions(mapOf(ann.id to PendingDelete(DeletionScope.WholeVault)), emptyList())) },
        World("she wanted to leave", "Waits", evidence = setOf(Part.Secrets, Part.Leaving)) { it, id -> it.notes.writeLeaving(id) },
        World("the server has ended it", "Over REMOVED") { it, id -> it.life.ended(id, ProofWord.CannotSay, EndReason.Removed) },
        World("her token is in the vault alone", "NotNow") { it, id ->
            it.custody.token(SecretItem.Session)!!.use { held -> held.store { secret -> it.custody.writeOwed(SecretItem.ResetProof(isProof = false, ann.id, 1uL, id), secret) } }
            it.custody.delete(SecretItem.Session)
        },
        World("nobody is here", "Nobody") { it, _ -> it.life.signOut(); it.life.payOwed() },
    )

    private suspend fun left(world: World, server: LifeServer) = phone().also { phone ->
        val process = LifeProcess(phone, server)
        val _ = process.signIn(ann)
        val id = process.custody.token(SecretItem.Session)!!.use { it.id }
        process.folder.store("name", null, ann.text("name"))
        // Somebody else's, so that there is a list.
        if (world.evidence == null) process.notes.write(Deletions(mapOf(ben.id to PendingDelete(DeletionScope.AccountOnly)), emptyList()))
        world.leaves(process, id)
    }

    private suspend fun LifeProcess.says() = when (val loaded = LifeVault(life, real.folder).load()) {
        is Loaded.Over -> "Over ${loaded.why}"
        else -> "$loaded"
    }

    private fun LifePhone.parts() = Part.entries.filter { it.file == null || root.resolve(it.file).exists() }
    private fun <T> List<T>.subsets() = (0 until (1 shl size)).map { bits -> filterIndexedTo(LinkedHashSet()) { at, _ -> bits shr at and 1 == 1 } }

    /** A Sign Out keeps the token before it lists it: where the secrets can be read and hold none, a list that cannot be read says nothing of her. */
    private fun World.isListUnseen(hidden: Set<Part>) = evidence == setOf(Part.Secrets, Part.SignOuts) && Part.SignOuts in hidden && Part.Secrets !in hidden

    private fun World.check(said: String, hidden: Set<Part>, at: String) {
        if (said == clear || said in alsoSaid) return
        if (said == "Here" && isListUnseen(hidden)) return
        assertEquals("NotNow", said, at)
        if (evidence != null) assertTrue((evidence + Part.Session).any { it in hidden }, "$at: it is known to be owed")
    }

    @Test fun whatCannotBeReadIsNeverTakenForAnAnswer() = runBlocking {
        var tried = 0
        for (world in worlds) {
            val phone = left(world, LifeServer())
            for (hidden in phone.parts().subsets()) {
                // A new one each time: what an earlier look has shown stays known in a process.
                val process = LifeProcess(phone, LifeServer())
                phone.hides(hidden, isHidden = true)
                process.real.looks = { hidden.seen(it) }
                val said = process.says()
                phone.hides(hidden, isHidden = false)
                if (hidden.isEmpty()) assertEquals(world.clear, said, world.name) else world.check(said, hidden, "${world.name}, hidden $hidden")
                tried++
            }
        }
        println("# $tried readings")
    }

    /** A deletion is written down in the name of a session that is on, and never of one that is over or that somebody may be leaving. */
    @Test fun nothingIsWrittenInTheNameOfASessionThatMayBeLeft() = runBlocking {
        var tried = 0
        for (world in worlds) {
            val phone = left(world, LifeServer())
            val mayBe = world.clear == "Here" || world.clear == "NotNow"
            suspend fun wants(at: String, isAllowed: Boolean, fails: (LifeProcess) -> Unit, heals: (LifeProcess) -> Unit): Boolean {
                val process = LifeProcess(phone, LifeServer())
                fails(process)
                val account = try { process.life.wantDeletion() } catch (_: IOException) { null }
                heals(process)
                val there = process.notes.deletions()
                if (!isAllowed) assertEquals(null to emptyList<DeletionWish>(), account to there.wishes, at)
                if (account != null) { assertEquals(ann.id, account, at); process.notes.write(Deletions(there.debts, emptyList())) }
                tried++
                return account != null
            }
            for (hidden in phone.parts().subsets()) {
                // Without the secrets nobody can tell whether she is leaving.
                val isTold = wants("${world.name}, hidden $hidden", (mayBe || world.isListUnseen(hidden)) && Part.Secrets !in hidden, {
                    phone.hides(hidden, isHidden = true)
                    it.real.looks = { facts -> hidden.seen(facts) }
                }) { phone.hides(hidden, isHidden = false); it.real.looks = { facts -> facts } }
                if (hidden.isEmpty()) assertEquals(mayBe, isTold, world.name)
            }
            var at = 0
            while (true) {
                var steps = 0
                val _ = wants("${world.name}, step $at", mayBe || world.evidence == setOf(Part.Secrets, Part.SignOuts), { phone.onDisk = { if (steps++ == at) throw IOException("the disk") } }) { phone.onDisk = {} }
                if (steps <= at) break
                at++
            }
            assertTrue(at > 3, "${world.name}: $at steps")
        }
        println("# $tried wishes")
    }

    /** One step to the disk fails and all others work, whichever it is. */
    @Test fun oneFailureChangesNoAnswer() = runBlocking {
        for (world in worlds) {
            val phone = left(world, LifeServer())
            val process = LifeProcess(phone, LifeServer())
            var at = 0
            while (true) {
                var steps = 0
                phone.onDisk = { if (steps++ == at) throw IOException("the disk") }
                val said = process.says()
                phone.onDisk = {}
                if (steps <= at) break
                assertTrue(said in world.alsoSaid + world.clear + "NotNow", "${world.name}, step $at: $said")
                at++
            }
            assertTrue(at > 3, "${world.name}: $at steps")
        }
    }

    /** A start with something hidden, and then all can be read: what it has not done the next one does, and it is never taken for done. */
    @Test fun aStartThatCouldNotReadAllIsNeverDone() = runBlocking {
        var tried = 0
        for (world in worlds) {
            val first = left(world, LifeServer())
            suspend fun LifeProcess.outcome() = says() to phone.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).map { it.javaClass.simpleName }.groupingBy { it }.eachCount().toSortedMap()
            suspend fun started(at: String, fails: (LifeProcess) -> Unit, heals: (LifeProcess) -> Unit): Pair<String, Map<String, Int>> {
                val process = LifeProcess(first.copy(temporary.resolve("copy-${count++}")), LifeServer().also { it.isSilent = true })
                fails(process)
                process.life.start()
                val said = process.says()
                heals(process)
                if (world.clear == "Here" || world.clear == "NotNow") assertTrue(said == "Here" || said == "NotNow", "$at: $said")
                if (!process.life.hasStarted) process.life.start()
                // A wish to leave waits for the person, and holds the start back.
                if (world.clear != "Waits") assertTrue(process.life.hasStarted, "$at: all can be read")
                return process.outcome().also { assertTrue(process.phone.root.deleteRecursively()) }
            }
            val right = started(world.name, {}) {}
            for (hidden in first.parts().subsets().drop(1)) {
                val at = "${world.name}, hidden $hidden"
                assertEquals(right, started(at, { it.phone.hides(hidden, isHidden = true); it.real.looks = { hidden.seen(it) } }) { process ->
                    process.real.looks = { it }
                    for (part in hidden) part.file?.let { val _ = process.phone.root.resolve(it).setReadable(true) }
                }, at)
                tried++
            }
        }
        println("# $tried starts")
    }

    /** The first look finds her token owed, and the next step to the secrets fails: one of them must not undo what the other has shown. */
    @Test fun aSignOutThatWasDecidedOpensNoSessionAgain() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.custody.token(SecretItem.Session)!!.use { held -> held.store { plain.custody.writeOwed(SecretItem.SignOutToken(held.id), it) } }
        }
        AccountPhone(phone, server).use { plain ->
            for (at in 0..20) {
                var steps = 0
                phone.onDisk = { if (steps++ == at) throw IOException("the disk") }
                plain.live.refresh()
                phone.onDisk = {}
                assertTrue(plain.ask().exceptionOrNull() is ServerError.NoToken, "step $at")
            }
        }
    }

    /** What the server has said stays, whatever cannot be read when somebody looks again, and a session that is on stays on. */
    @Test fun aReasonAndASessionStayWhileNothingNewIsKnown() = test { server ->
        for (isOver in listOf(true, false)) {
            val phone = phone()
            AccountPhone(phone, server).use { plain ->
                plain.lives(ann)
                plain.account.payOwed()
                plain.notes.write(Deletions(mapOf(ben.id to PendingDelete(DeletionScope.AccountOnly)), emptyList()))
                if (isOver) {
                    server.end(ann, ""","reason":"device_removed"""")
                    assertTrue(plain.ask().isFailure)
                    plain.until(AccountState.SIGN_IN_AGAIN)
                    plain.live.refresh()
                }
                val right = (if (isOver) AccountState.SIGN_IN_AGAIN else AccountState.READY) to if (isOver) SessionEnd.REMOVED else null
                for (hidden in phone.parts().subsets()) {
                    phone.hides(hidden, isHidden = true)
                    plain.folder.looks = { hidden.seen(it) }
                    plain.live.refresh()
                    val shown = plain.shown()
                    phone.hides(hidden, isHidden = false)
                    plain.folder.looks = { it }
                    assertEquals(right, shown, "hidden $hidden")
                    // And once more with all of it, as after any other failure.
                    plain.live.refresh()
                    assertEquals(right, plain.shown(), "after $hidden")
                }
                assertEquals(!isOver, plain.ask().isSuccess)
            }
        }
    }

    /** The token is in the vault alone, and for a moment the folder cannot be listed. The start is not done, and the next question finds her signed in. */
    @Test fun aFolderThatCannotBeListedLeavesTheStartUndone() = test { server ->
        val phone = phone()
        AccountPhone(phone, server).use { plain ->
            plain.lives(ann)
            plain.custody.token(SecretItem.Session)!!.use { held -> held.store { plain.custody.writeOwed(SecretItem.ResetProof(isProof = false, ann.id, 1uL, held.id), it) } }
            plain.custody.delete(SecretItem.Session)
        }
        AccountPhone(phone, server).use { plain ->
            plain.folder.looks = { setOf(Part.Others).seen(it) }
            plain.account.start()
            assertFalse(plain.life.hasStarted)
            plain.folder.looks = { it }
            // Whoever has paid looks again too, before anybody asks.
            plain.live.refresh()
            assertTrue(plain.ask().isSuccess)
            assertEquals(ann.id, (plain.life.who() as? Who.Here)?.account)
            plain.until(AccountState.READY)
        }
    }

    /** Ben signs in, and is asked whether Ann may be signed out. Nobody has come or gone by that, and what the server has said of her still shows. */
    @Test fun aQuestionWhetherSomebodyMayGoTakesNoReasonAway() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            plain.account.payOwed()
            plain.notes.write(Deletions(mapOf(ID16(9uL, 9uL) to PendingDelete(DeletionScope.AccountOnly)), emptyList()))
            server.end(ann, ""","reason":"device_removed"""")
            assertTrue(plain.ask().isFailure)
            plain.until(AccountState.SIGN_IN_AGAIN)
            plain.live.refresh()
            val right = AccountState.SIGN_IN_AGAIN to SessionEnd.REMOVED
            plain.phone.hides(setOf(Part.Deletions), isHidden = true)
            val switch = (plain.signIn(ben) as SignInResult.AsksToSwitch).switch
            assertEquals(right, plain.shown())
            assertTrue(runCatching { plain.account.confirm(switch) }.isFailure)
            assertEquals(right, plain.shown(), "it has not happened")
            plain.phone.hides(setOf(Part.Deletions), isHidden = false)
            plain.account.confirm(switch)
            assertEquals(null, plain.shown().second)
            assertEquals(ben.id, (plain.life.who() as Who.Here).account)
        }
    }

    /** Ben is here now, and nothing can be read for a moment: what was said of Ann is over all the same. */
    @Test fun aChangeThatHasHappenedTakesTheReasonAway() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            server.end(ann, ""","reason":"device_removed"""")
            assertTrue(plain.ask().isFailure)
            plain.until(AccountState.SIGN_IN_AGAIN)
            plain.live.change {
                assertNotNull(plain.life.leaseOf(plain.life.begins(), ben, server.open(ben), mayLeave = true))
                plain.folder.looks = { setOf(Part.Session).seen(it) }
            }
            assertEquals(AccountState.LOADING to null, plain.shown())
            plain.folder.looks = { it }
        }
    }

    /** The server ends the session that was closed for a change of nobody, and then nothing can be read. */
    @Test fun aReasonThatComesDuringAChangeStays() = test { server ->
        AccountPhone(phone(), server).use { plain ->
            plain.lives(ann)
            val hears = plain.live.hears(ann.id, plain.custody.token(SecretItem.Session)!!.use { it.sent() })
            plain.live.change {
                hears(ServerError.Refused(401, ServerError.SESSION_INVALID, null, SessionEnd.REMOVED, "{}".toByteArray()))
                plain.folder.looks = { setOf(Part.Session).seen(it) }
            }
            assertEquals(AccountState.SIGN_IN_AGAIN to SessionEnd.REMOVED, plain.shown())
            plain.folder.looks = { it }
        }
    }

    /** All that is said of her comes from one look, for the next one may fail. */
    @Test fun aSessionThatIsOverIsToldFromOneLook() = runBlocking {
        for ((name, right) in listOf("the server has ended it" to "Over REMOVED", "she is here" to "Here")) {
            val process = LifeProcess(left(worlds.single { it.name == name }, LifeServer()), LifeServer())
            process.real.hidesLease = true
            assertEquals(right, process.says(), name)
            assertEquals(ann.id, (process.life.who() as Who.Here).account, name)
        }
        val erased = LifeProcess(left(worlds.single { it.name == "an erase is owed" }, LifeServer()), LifeServer())
        assertEquals(null, erased.folder.facts().here()!!.lease, "nobody gets one while an erase is owed")
    }

    /** Where it stands is known from a list, and the token itself was not read: it is asked again, and nothing falls over. */
    @Test fun aTokenThatIsKnownAndNotReadOpensNothing() = runBlocking {
        val process = LifeProcess(left(worlds.first(), LifeServer()), LifeServer())
        val who = process.life.who() as Who.Here
        val loaded = runCatching { LifeVault(process.life, process.real.folder).load(who.session.whole!!, who.token, sent = null) }
        assertEquals(true, (loaded.getOrNull() as? Loaded.NotNow)?.isKnown, "$loaded")
    }

    /** Whoever asks who is here gets no token to ask the server with. */
    @Test fun whoIsHereIsToldWithoutTheToken() = runBlocking {
        val process = LifeProcess(left(worlds.first(), LifeServer()), LifeServer())
        val seen = ArrayList<Any>()
        fun look(at: Any?) {
            if (at == null || at is Enum<*> || at is SessionLease || !at.javaClass.name.startsWith("com.plainbrowser") || seen.any { it === at }) return
            seen += at
            for (field in at.javaClass.declaredFields) if (!Modifier.isStatic(field.modifiers)) { field.isAccessible = true; look(field.get(at)) }
        }
        look(process.life.who())
        assertTrue(seen.any { it is FolderFacts.Session.Here })
        assertEquals(emptyList<Any>(), seen.filterIsInstance<SessionToken>())
    }

    /** What whoever begins to listen now is told. */
    private suspend fun AccountPhone.shown(): Pair<AccountState, SessionEnd?> {
        val told = live.events().take(4).toList()
        return told.filterIsInstance<MessagesEvent.Account>().single().state to told.filterIsInstance<MessagesEvent.Ended>().single().why
    }
}
