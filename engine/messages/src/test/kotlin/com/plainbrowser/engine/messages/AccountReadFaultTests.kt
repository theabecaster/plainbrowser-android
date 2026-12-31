package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.engine.messages.AccountLife.Who
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/**
 * What the iPhone's tables of read faults say, for every file that this phone has and every use of the Keystore, not for a list of places: one thing cannot be read while something happens to the
 * account. When it can be read again, all is as if it had never failed, and nothing was lost.
 */
@ExtendWith(NoFolderFlush::class)
class AccountReadFaultTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val ann = Person("Ann", 1)
    private val ben = Person("Ben", 2)
    private val kept = mapOf(ann to ann.record(), ben to ben.record())
    private val gone = mapOf(ann to ID16.random(), ben to ID16.random())

    /** [again]: whether the person has to ask once more, for it was refused. */
    private class Event(val name: String, val here: Person?, val again: suspend (LifeProcess) -> Boolean, val work: suspend (LifeProcess) -> Unit)

    private suspend fun LifeProcess.account() = (life.who() as? Who.Here)?.account
    private suspend fun LifeProcess.annsToken() = custody.token(SecretItem.Session)!!.use { it.id }

    private val events = listOf(
        Event("sign out", null, { it.account() == ann.id }) { it.life.signOut() },
        Event("Ann signs in anew", ann, { it.session()?.isEnrolled == true }) { val _ = it.signIn(ann) },
        Event("Ben signs in", ben, { it.account() != ben.id }) { val _ = it.signIn(ben, mayLeave = true) },
        Event("delete the account", null, { it.account() == ann.id }) { it.life.wantDeletion(); val _ = it.sendDeletion() },
        Event("removed", ann, { it.session()?.isInvalid == false }) { it.life.ended(it.annsToken(), ProofWord.CannotSay, EndReason.Removed) },
        Event("deleted elsewhere", null, { it.account() == ann.id }) { it.server.delete(ann); it.life.ended(it.annsToken(), ProofWord.No, EndReason.AccountDeleted) },
        Event("start", ann, { false }) { it.life.start() },
    )

    private suspend fun LifeProcess.session() = real.folder.run { signedIn()?.let { stored(it) } }

    private suspend fun LifeProcess.fill(person: Person) {
        scan(person, (life.who() as Who.Here).lease)
        folder.store("name", null, person.text("name"))
        folder.store("record", kept.getValue(person), person.text("record"))
        folder.store("forget", gone.getValue(person), person.text("deleted message"))
    }

    /** Ben has left, and the server does not know it yet. Ann is here. */
    private fun phone(server: LifeServer) = LifePhone(temporary.resolve("phone").also { it.mkdirs() }, isReal = true).also { phone ->
        runBlocking {
            val process = LifeProcess(phone, server)
            process.signIn(ben)
            process.fill(ben)
            server.isSilent = true
            process.life.signOut()
            process.signIn(ann)
            process.fill(ann)
            server.isSilent = false
        }
    }

    /** Whatever a person or the server could tell apart afterwards. */
    private suspend fun outcome(process: LifeProcess, server: LifeServer): String {
        val session = process.session()
        val secrets = process.phone.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named)
            // A sign-in that was cut short leaves its token in the vault too, for as long as its session is on.
            .filter { it !is SecretItem.ResetProof || it.id.uuidString != session?.tokenID }
        server.look(process.phone)
        return listOf(
            "here ${session?.account?.let(Person::of)}, over ${session?.isInvalid}, name ${session?.profileName?.substringBefore(' ')}",
            "live ${listOf(ann, ben).map(server::live)}",
            "deleted ${server.deleted}",
            "records " + kept.map { (person, id) -> "$person ${server.records[person.id]?.keys?.contains(id) == true}" },
            "forgotten " + gone.map { (person, id) -> "$person ${server.forgotten[person.id]?.contains(id) == true}" },
            "waiting ${process.real.waiting()?.let { (person, ids) -> "$person ${ids.size}" }}",
            "owed ${process.notes.signOuts().size} ${process.notes.deletions().debts.size} ${process.notes.deletions().wishes.size}",
            "secrets " + secrets.map { it.javaClass.simpleName }.groupingBy { it }.eachCount().toSortedMap(),
            "unread ${server.unread.size} mixed ${server.isMixed}",
        ).joinToString("\n")
    }

    /** Plain starts, comes to the front, and the person asks again for what was refused. */
    private suspend fun settle(event: Event, process: LifeProcess) {
        process.life.start()
        process.life.finishSignOut()
        if (event.again(process)) event.work(process)
        process.life.start()
    }

    private fun lives(event: Event, phone: LifePhone, server: LifeServer, at: String, fails: suspend (LifeProcess, suspend () -> Unit) -> Unit, isSameProcess: Boolean): String = runBlocking {
        val process = LifeProcess(phone, server)
        val token = server.held().filterValues { it.person === ann }.keys.single()
        fails(process) {
            try { event.work(process) } catch (error: IOException) { val _ = error }
            try { process.life.payOwed() } catch (error: IOException) { val _ = error }
        }
        if (event.here !== ben) assertTrue(process.account() != ben.id, "$at: somebody else is here")
        // Nobody forgets a token that the server still takes.
        if (!server.known(token).isOver) assertTrue(phone.root.resolve("Keys").list().orEmpty().any { token.hex in it || it == SecretItem.Session.name }, "$at: the token has gone")
        val next = if (isSameProcess) process else LifeProcess(phone, server)
        settle(event, next)
        // The record of a removal goes in a later process than the one that made it.
        outcome(LifeProcess(phone, server).also { last -> repeat(2) { last.life.start() } }, server)
    }

    @Test fun whateverCannotBeReadLosesNothing() {
        val server = LifeServer()
        val first = phone(server)
        var tried = 0
        val wrong = ArrayList<String>()
        for (event in events) {
            fun copy() = first.copy(temporary.resolve("copy-${count++}")) to server.copy()
            val right = copy().let { (phone, server) -> lives(event, phone, server, event.name, { _, work -> work() }, isSameProcess = false) }
            assertTrue(event.here != null || "here null" in right, "${event.name}\n$right")
            fun compare(at: String, isSameProcess: Boolean, fails: suspend (LifeProcess, suspend () -> Unit) -> Unit) {
                val (phone, server) = copy()
                tried++
                val found = lives(event, phone, server, at, fails, isSameProcess)
                if (found != right) wrong += "$at\n$found\ninstead of\n$right"
                assertTrue(phone.root.deleteRecursively())
            }
            for (isSame in listOf(false, true)) {
                val how = if (isSame) "the same process" else "a new process"
                for (name in first.files().keys) compare("${event.name}, $name cannot be read, $how", isSame) { process, work ->
                    val file = process.phone.root.resolve(name)
                    assertTrue(file.setReadable(false))
                    work()
                    if (file.exists()) assertTrue(file.setReadable(true))
                }
                // The Keystore, at each single use and from each one on.
                var uses = 0
                while (true) {
                    var seen = 0
                    val at = uses++
                    val isOnce = at % 2 == 0
                    compare("${event.name}, the Keystore refuses use $at, once $isOnce, $how", isSame) { process, work ->
                        val phone = process.phone
                        phone.keys.before = { if (if (isOnce) seen++ == at else seen++ >= at) throw KeyRefusal(KeyRefusal.Reason.NotNow) }
                        work()
                        phone.keys.before = {}
                    }
                    if (seen <= at) break
                }
                // One look at who is signed in, after which all is well again.
                var looks = 0
                while (true) {
                    var seen = 0
                    val at = looks++
                    compare("${event.name}, look $at fails, $how", isSame) { process, work ->
                        val count = process.real.missesLook(at)
                        work()
                        process.real.looks = { it }
                        seen = count()
                    }
                    if (seen <= at) break
                }
                assertTrue(looks > 3, "${event.name}: $looks looks")
                assertTrue(uses > 3 || event.name in listOf("removed", "deleted elsewhere"), "${event.name}: $uses uses")
            }
        }
        println("TRIED $tried")
        assertEquals("", wrong.take(6).joinToString("\n\n"), "${wrong.size} of $tried")
    }
}
