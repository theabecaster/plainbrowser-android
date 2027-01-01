package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.messagescore.Base64URL
import com.plainbrowser.core.messagescore.DeviceKey
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.engine.messages.AccountLife.Who
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/** A Sign Out that has to wait, because something it must not lose cannot be read yet. The cases of the iPhone's `AccountLifecycleTests` have their names here. */
@ExtendWith(NoFolderFlush::class)
class RememberedSignOutTests {
    @TempDir lateinit var temporary: File
    private var count = 0
    private val a = Person("Ann", 1)
    private val b = Person("Ben", 2)
    private val server = LifeServer()
    private val gone = ID16.random()
    private val kept = a.record()

    @AfterEach fun nobodyWatches() {
        watchDisk(null)
        temporary.walk().forEach { val _ = it.setReadable(true) }
    }
    private fun test(work: suspend CoroutineScope.() -> Unit) = runBlocking(block = work)
    private fun LifePhone.start() = LifeProcess(this, server)
    private val LifePhone.wish get() = owed.resolve("leaving.json")
    private val LifePhone.list get() = owed.resolve("signouts.json")
    private suspend fun LifeProcess.session() = custody.token(SecretItem.Session)?.use { it.id }

    /** Ann uses Messages, with three things that the server has not taken, and the server still has to hear of an earlier sign-out. */
    private suspend fun lives(): LifePhone {
        val phone = LifePhone(temporary.resolve("phone-${count++}").also { it.mkdirs() }, isReal = true)
        val process = phone.start()
        val _ = process.signIn(b)
        process.signsOut()
        val lease = process.signIn(a)!!
        process.scan(a, lease)
        process.custody.storeDeviceKey(DeviceKey(), lease)
        process.folder.store("chat", null, a.text("message"))
        process.folder.store("record", kept, a.text("record"))
        process.folder.store("forget", gone, a.text("deleted message"))
        process.outside.show("countdown", a.text("countdown"))
        server.asked.clear()
        assertTrue(phone.list.exists())
        return phone
    }

    private fun unread(file: File) = assertTrue(file.setReadable(false))
    /** Whoever signs out is told of nothing that went wrong. */
    private suspend fun LifeProcess.signsOut() = assertNull(runCatching { life.signOut() }.exceptionOrNull())
    private fun read(file: File) = assertTrue(file.setReadable(true))

    /** She has left as far as anybody sees, everything of hers is here still, and the server has heard nothing. */
    private suspend fun waits(process: LifeProcess, what: String) {
        assertEquals(Who.Leaving, process.life.who(), what)
        assertEquals(emptyList<String>(), process.shown(), what)
        assertTrue(process.phone.messages.resolve(StoreFolder.SESSION).exists() && process.phone.store.exists(), what)
        assertEquals(emptyList<String>(), server.asked, what)
        assertEquals(1, server.live(a), what)
        assertTrue(process.phone.root.resolve("Keys").list()!!.mapNotNull(SecretItem::named).none { it is SecretItem.SignOutToken && !server.known(it.id).isOver && server.known(it.id).person === a }, what)
    }

    /** Everything goes, and the server gets what was left, and hears of it once. */
    private suspend fun leaves(process: LifeProcess, what: String) {
        process.life.finishSignOut()
        assertEquals(Who.Nobody, process.life.who(), what)
        assertFalse(process.phone.wish.exists(), what)
        assertFalse(process.phone.store.exists(), what)
        process.life.payOwed()
        assertEquals(0 to setOf(kept), server.live(a) to server.records[a.id]?.keys?.toSet(), what)
        assertEquals(setOf(gone), server.forgotten[a.id]?.toSet(), what)
        assertEquals(emptySet<ID16>(), server.unread, what)
    }

    @Test fun explicitSignOutWhilePendingSignOutsUnreadableDefersInProgressAndCompletesWithLeftovers() = test {
        val phone = lives()
        unread(phone.list)
        val process = phone.start()
        process.signsOut()
        waits(process, "at once")
        val token = process.custody.token(SecretItem.Session)!!.use { held -> var raw = ByteArray(0); held.store { secret -> raw = secret.read { it.clone() } }; raw }
        val text = phone.wish.readText()
        assertTrue(process.session()!!.uuidString in text)
        // Only the name of the token is written down.
        assertTrue(Base64URL.encode(token) !in text && text.length < 80, text.length.toString())
        val next = phone.start()
        next.life.start()
        waits(next, "after a restart")
        next.life.finishSignOut()
        waits(next, "still unreadable")
        read(phone.list)
        leaves(next, "readable")
    }

    /** After a clean start, at any of the places that a sign-out reads. */
    @Test fun signOutAfterABootThatReadTheListRereadsItAndWaitsWhenItTurnsUnreadable() = test {
        for (place in listOf("Owed/signouts.json", "Keys", "Messages/${MessagesStore.FILE}")) {
            val phone = lives()
            val process = phone.start()
            process.life.start()
            assertTrue(process.life.who() is Who.Here)
            val _ = process.folder.shown()
            server.asked.clear()
            // The start has told the server of everything, so there is no list any more.
            if (!phone.root.resolve(place).exists()) process.notes.write(listOf(OwedSignOut(process.session()!!.let { ID16.random() }, isBanned = false)))
            unread(phone.root.resolve(place))
            process.signsOut()
            read(phone.root.resolve(place))
            waits(process, place)
            leaves(process, place)
            server.records.clear()
        }
    }

    /** The store or the account's key cannot be read at the first try. */
    @Test fun pendingSignOutRetriesTransientStoreAndDeviceKeyFailuresOnNextActivation() = test {
        for (kind in listOf("store", "key")) {
            val phone = lives()
            unread(phone.list)
            phone.start().signsOut()
            read(phone.list)
            val process = phone.start()
            process.life.start()
            if (kind == "store") unread(phone.store) else {
                var isAsked = false
                process.beforeTake = { isAsked = true }
                phone.keys.before = { if (isAsked) throw KeyRefusal(KeyRefusal.Reason.NotNow) }
            }
            process.life.finishSignOut()
            if (kind == "store") read(phone.store) else phone.keys.before = {}
            waits(process, kind)
            process.beforeTake = {}
            leaves(process, kind)
            server.records.clear()
        }
    }

    /** Only a return to the front goes on with it. */
    @Test fun backgroundRefreshDoesNotFinishRememberedSignOutOrAdvanceSealAttempts() = test {
        val phone = lives()
        unread(phone.list)
        phone.start().signsOut()
        read(phone.list)
        val before = phone.files().mapValues { it.value.toList() }
        val process = phone.start()
        process.life.start()
        repeat(2) { process.life.payOwed() }
        process.signsOut()
        waits(process, "behind")
        assertEquals(before, phone.files().mapValues { it.value.toList() })
        leaves(process, "in front")
    }

    /** The Keystore says nothing at the launch: whoever is signed in still is, and can leave. */
    @Test fun anUnreadableSessionAtLaunchIsNotEnded() = test {
        val phone = lives()
        phone.keys.isDown = true
        val process = phone.start()
        process.life.start()
        assertFalse((process.life.who() as Who.Here).isOver)
        server.asked.clear()
        process.signsOut()
        assertEquals(Who.Leaving, process.life.who())
        assertTrue(runCatching { process.life.wantDeletion() }.isFailure)
        assertTrue(runCatching { process.life.startFreshTokens() }.isFailure)
        val next = phone.start()
        next.life.start()
        assertEquals(Who.Leaving, next.life.who())
        phone.keys.isDown = false
        waits(next, "the Keystore is back")
        leaves(next, "the Keystore is back")
    }

    @Test fun signOutWithUnreadableOwnerFailsVisiblyAndTouchesNothing() = test {
        val phone = lives()
        val session = phone.messages.resolve(StoreFolder.SESSION)
        val before = phone.files().mapValues { it.value.toList() }
        unread(session)
        val process = phone.start()
        assertTrue(runCatching { process.life.signOut() }.exceptionOrNull() is IOException)
        assertEquals(Who.NotNow, process.life.who())
        read(session)
        assertEquals(before, phone.files().mapValues { it.value.toList() })
        assertEquals(emptyList<String>(), server.asked)
        assertTrue(process.life.who() is Who.Here)
    }

    /** What cannot be written is said at once, and nothing is remembered. */
    @Test fun signOutFailsVisiblyWhenSignOutTokenWriteFails() = test {
        val phone = lives()
        val process = phone.start()
        watchDisk { step, file -> if (step == "Write" && SecretItem.named(file.name.removeSuffix(".new")) is SecretItem.SignOutToken) throw IOException("the disk") }
        assertTrue(runCatching { process.life.signOut() }.exceptionOrNull() is IOException)
        watchDisk(null)
        assertFalse(phone.wish.exists())
        assertTrue(process.life.who() is Who.Here)
        assertEquals(a.texts.toSet(), process.shown().toSet())
        assertEquals(1, server.live(a))
        process.signsOut()
        assertEquals(Who.Nobody, process.life.who())
    }

    @Test fun aSignOutMarkerFromAnEarlierAccountNeverSignsOutTheNextOne() = test {
        val phone = lives()
        unread(phone.list)
        val process = phone.start()
        process.signsOut()
        read(phone.list)
        // The disk says so when the step is done, so this one is undone.
        val kept = phone.wish.readText()
        watchDisk { step, file -> if (step == "Delete" && file == phone.wish) { file.writeText(kept); throw IOException("the disk") } }
        process.life.finishSignOut()
        assertEquals(Who.Nobody, process.life.who())
        val _ = process.signIn(b)
        val token = process.session()!!
        assertTrue(process.life.who() is Who.Here)
        assertTrue(phone.wish.exists())
        // Also before a start has looked at it.
        val early = phone.start()
        early.life.finishSignOut()
        assertEquals(b.id, (early.life.who() as Who.Here).account)
        val died = phone.start()
        died.life.start()
        died.life.finishSignOut()
        assertTrue(died.life.who() is Who.Here, "it cannot go still")
        watchDisk(null)
        val next = phone.start()
        next.life.start()
        next.life.finishSignOut()
        assertFalse(phone.wish.exists())
        assertEquals(b.id to token, (next.life.who() as Who.Here).account to next.session())
        assertFalse(server.known(token).isOver)
        assertEquals(0, server.live(a))
    }

    /** The first try fails while somebody else waits to sign in, and gets in before the wish is written down. */
    @Test fun aDeferredSignOutNeverReArmsAgainstTheAccountThatReplacedIt() = test {
        val phone = lives()
        val process = phone.start()
        val isIn = CompletableDeferred<Unit>()
        val mayFail = CompletableDeferred<Unit>()
        process.beforeTake = { val _ = isIn.complete(Unit); process.beforeTake = {}; mayFail.await(); throw IOException("the store") }
        val leaves = async { runCatching { process.life.signOut() } }
        isIn.await()
        val comes = launch(start = CoroutineStart.UNDISPATCHED) { assertNotNull(process.signIn(b, mayLeave = true)) }
        val _ = mayFail.complete(Unit)
        leaves.await().exceptionOrNull()?.let { assertTrue(it is IOException, "$it") }
        comes.join()
        assertFalse(phone.wish.exists() && phone.wish.readText().let { process.session()!!.uuidString in it })
        for (one in listOf(process, phone.start())) {
            one.life.start()
            one.life.finishSignOut()
            assertEquals(b.id, (one.life.who() as Who.Here).account)
            assertEquals(1, server.live(b))
        }
        assertEquals(0, server.live(a))
    }

    // What a wish that cannot be read does

    /** It signs nobody out, and nobody takes it for none: nothing shows, and nobody else signs in. */
    @Test fun aWishThatCannotBeReadIsNeitherYesNorNo() = test {
        for (kind in listOf("unreadable", "damaged")) for (isHers in listOf(true, false)) {
            val phone = lives()
            val token = phone.start().session()!!
            val wish = """{"token":"${if (isHers) token else ID16.random()}"}"""
            phone.wish.writeText(if (kind == "damaged") wish.dropLast(9) else wish)
            if (kind == "unreadable") unread(phone.wish)
            val process = phone.start()
            process.life.start()
            process.life.finishSignOut()
            assertEquals(Who.NotNow, process.life.who(), kind)
            assertTrue(runCatching { process.signIn(b, mayLeave = true) }.isFailure, kind)
            assertEquals(1 to token, server.live(a) to process.session(), kind)
            assertTrue(phone.wish.exists())
            if (kind == "unreadable") read(phone.wish) else phone.wish.writeText(wish)
            process.life.start()
            assertEquals(if (isHers) "Leaving" else "Here", "${process.life.who()}", "$kind, hers $isHers")
            assertEquals(1, server.live(a), kind)
            assertEquals(isHers, phone.wish.exists(), kind)
            // Leaving is possible in any case.
            process.life.finishSignOut()
            process.signsOut()
            assertEquals(Who.Nobody, process.life.who())
            assertFalse(phone.wish.exists())
            process.life.payOwed()
            server.asked.clear()
        }
    }

    /** One that stays damaged keeps nobody in: a new Sign Out counts, whether it can be done at once or not. */
    @Test fun aDamagedWishDoesNotHoldBackTheNextSignOut() = test {
        for (canLeave in listOf(true, false)) {
            val phone = lives()
            phone.wish.writeText("{")
            val process = phone.start()
            process.life.start()
            server.asked.clear()
            if (!canLeave) unread(phone.store)
            process.signsOut()
            if (!canLeave) {
                read(phone.store)
                waits(process, "remembered anew")
            }
            leaves(process, "$canLeave")
            server.records.clear()
        }
    }

    /** Nobody has left only because a start finds the phone locked: what stands outside stays. With a wish that cannot be read it goes. */
    @Test fun aStartOnALockedPhoneTakesNothingAway() = test {
        for (isThere in listOf(false, true)) {
            val phone = lives()
            phone.start().outside.show("countdown", a.text("countdown"))
            if (isThere) { phone.wish.writeText("""{"token":"${ID16.random()}"}"""); unread(phone.wish) }
            phone.keys.wasPhoneUnlocked = false
            val process = phone.start()
            process.life.start()
            assertEquals(if (isThere) 0 else 1, process.outside.shown().size, "a wish: $isThere")
            phone.keys.wasPhoneUnlocked = true
            if (isThere) read(phone.wish)
            process.life.start()
            assertTrue(process.life.who() is Who.Here)
        }
    }

    /** Before the first unlock the folder looks as if nobody had ever signed in. */
    @Test fun aFolderThatLooksEmptyWhileThePhoneIsLockedEndsNoWish() = test {
        val phone = lives()
        unread(phone.list)
        phone.start().signsOut()
        phone.keys.wasPhoneUnlocked = false
        val process = phone.start()
        process.real.looks = { FolderFacts(FolderFacts.Session.Nobody, isEraseOwed = false, hasOthers = false) }
        process.life.start()
        phone.keys.wasPhoneUnlocked = true
        process.real.looks = { it }
        waits(process, "unlocked")
        read(phone.list)
        process.life.start()
        leaves(process, "readable")
    }

    /** One of a session that is gone, which no start has taken away yet. */
    @Test fun aWishOfAnotherSessionHoldsNobodyHere() = test {
        val phone = lives()
        phone.wish.writeText("""{"token":"${ID16.random()}"}""")
        val process = phone.start()
        assertTrue(process.life.who() is Who.Here)
        process.signsOut()
        assertEquals(Who.Nobody, process.life.who())
        process.life.payOwed()
        assertEquals(0, server.live(a))
        assertFalse(phone.wish.exists())
    }

    @Test fun aDamagedWishOfNobodyGoes() = test {
        val phone = LifePhone(temporary.resolve("nobody").also { it.mkdirs() }, isReal = true)
        phone.owed.mkdirs()
        phone.wish.writeText("{")
        val process = phone.start()
        process.life.start()
        assertFalse(phone.wish.exists())
        assertNotNull(process.signIn(b))
        assertTrue(process.life.who() is Who.Here)
    }

    /** The disk refuses the wish: in this process it holds all the same. */
    @Test fun aWishThatTheDiskRefusesHoldsInThisProcess() = test {
        val phone = lives()
        unread(phone.list)
        val process = phone.start()
        watchDisk { step, file -> if (step == "Write" && file.name.startsWith("leaving")) throw IOException("the disk") }
        process.signsOut()
        watchDisk(null)
        assertFalse(phone.wish.exists())
        waits(process, "in memory")
        read(phone.list)
        leaves(process, "in memory")
    }

    /** Whenever the process dies while the wish is written or carried out, she stays out, and the next return ends it. */
    @Test fun aDeathAtAnyStepNeverBringsHerBack() = test {
        val phone = lives()
        unread(phone.list)
        phone.start().signsOut()
        read(phone.list)
        val moments = ArrayList<LifePhone>()
        watchDisk { _, file -> if (file.startsWith(phone.root)) moments += phone.copy(temporary.resolve("moment-${count++}")) }
        phone.start().life.finishSignOut()
        watchDisk(null)
        assertTrue(moments.size > 10)
        for ((at, moment) in moments.withIndex()) {
            val next = moment.start()
            assertTrue(next.life.who().let { it == Who.Leaving || it == Who.Nobody }, "moment $at: ${next.life.who()}")
            next.life.start()
            next.life.finishSignOut()
            assertEquals(Who.Nobody, next.life.who(), "moment $at")
            next.life.start()
            assertFalse(moment.wish.exists(), "moment $at")
            assertNull(next.session())
        }
    }
}
