package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.CardBrand
import com.plainbrowser.core.browsercore.PaymentCard
import com.plainbrowser.core.browsercore.StoredJson
import com.plainbrowser.core.browsercore.autoFillCardLimit
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.storage.AutoFillFailure.Reason
import com.plainbrowser.core.storage.CardPrompt.Answer
import java.io.File
import java.io.IOException
import java.security.AlgorithmParameters
import java.security.Key
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Provider
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Security
import java.security.spec.AlgorithmParameterSpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherSpi
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** While it works, it stands before Java's own ciphers and keeps every array that was sealed from or opened into. It looks at no list, which has files of its own. */
private object WatchedCiphers {
    private val seen = ArrayList<ByteArray>()

    suspend fun during(work: suspend () -> Unit): List<ByteArray> {
        seen.clear()
        val provider = object : Provider("Watched", "1", "") {
            init {
                putService(service("AES/GCM/NoPadding") { Watched("AES/GCM/NoPadding") })
                putService(service("RSA/ECB/OAEPPadding") { Watched("RSA/ECB/OAEPPadding") })
            }

            private fun service(name: String, make: () -> CipherSpi) = object : Service(this, "Cipher", name, Watched::class.java.name, null, null) {
                override fun newInstance(parameter: Any?): Any = make()
                override fun supportsParameter(parameter: Any?) = true
            }
        }
        check(Security.insertProviderAt(provider, 1) == 1)
        try { work() } finally { Security.removeProvider(provider.name) }
        return seen.toList()
    }

    private class Watched(name: String) : CipherSpi() {
        private val real = Cipher.getInstance(name, "SunJCE")
        private var seals = false
        private var bound = ByteArray(0)

        override fun engineInit(mode: Int, key: Key, parameters: AlgorithmParameterSpec?, random: SecureRandom?) {
            seals = mode == Cipher.ENCRYPT_MODE
            real.init(mode, key, parameters)
        }
        override fun engineDoFinal(input: ByteArray, from: Int, count: Int): ByteArray {
            val output = real.doFinal(input, from, count)
            // The card's key has nothing bound to it, and the card its form first. The list and its keys have words of their own there.
            if (bound.isEmpty() || bound.first() == 1.toByte()) seen += if (seals) input else output
            return output
        }
        override fun engineUpdateAAD(source: ByteArray, from: Int, count: Int) {
            bound += source.copyOfRange(from, from + count)
            real.updateAAD(source, from, count)
        }
        override fun engineGetIV(): ByteArray? = real.iv
        override fun engineGetOutputSize(count: Int) = real.getOutputSize(count)
        override fun engineGetBlockSize() = real.blockSize
        override fun engineGetParameters(): AlgorithmParameters? = real.parameters
        override fun engineSetMode(mode: String) = Unit
        override fun engineSetPadding(padding: String) = Unit
        override fun engineInit(mode: Int, key: Key, random: SecureRandom?) = throw UnsupportedOperationException()
        override fun engineInit(mode: Int, key: Key, parameters: AlgorithmParameters?, random: SecureRandom?) = throw UnsupportedOperationException()
        override fun engineUpdate(input: ByteArray, from: Int, count: Int): ByteArray = throw UnsupportedOperationException()
        override fun engineUpdate(input: ByteArray, from: Int, count: Int, output: ByteArray, to: Int): Int = throw UnsupportedOperationException()
        override fun engineDoFinal(input: ByteArray, from: Int, count: Int, output: ByteArray, to: Int): Int = throw UnsupportedOperationException()
    }
}

/** Every row of the tables of docs/plan/04, D13, each with its failure and its death. No assertion shows what a card holds. */
class CardStoreTests {
    @TempDir lateinit var temporary: File

    /** The Keystore's pair, and a screen lock. It outlives the processes of a test. */
    private class StandInVault(var pair: KeyPair? = null) : CardVault {
        override var isDeviceSecure = true
            get() = lockFailure?.let { throw it } ?: field

        /** The service that knows of the lock fails. */
        var lockFailure: RuntimeException? = null

        /** What the pair answers from now on. */
        var refusal: KeyRefusal.Reason? = null

        /** As Android does it: the pair goes first. */
        fun removeLock() {
            if (pair != null) refusal = KeyRefusal.Reason.Broken
            isDeviceSecure = false
        }

        var failsToDelete = false

        /** Runs at each question to the pair. */
        var before: () -> Unit = {}

        /** How often the Keystore was asked for the pair. */
        var calls = 0

        private fun alive(): KeyPair {
            calls += 1
            before()
            refusal?.let { throw KeyRefusal(it) }
            return pair ?: throw KeyRefusal(KeyRefusal.Reason.Gone)
        }

        override fun publicKey(): PublicKey = alive().public
        override fun make(): PublicKey {
            refusal = null
            return pairs[made++ % pairs.size].also { pair = it }.public
        }
        override fun cipher(): Cipher = Cipher.getInstance(CardStore.PADDING_NAME).apply { init(Cipher.DECRYPT_MODE, alive().private, CardStore.PADDING) }
        override fun delete() {
            calls += 1
            if (failsToDelete) throw KeyRefusal(KeyRefusal.Reason.NotNow)
            pair = null
            refusal = null
        }

        var made = 0

        private companion object {
            val pairs = List(2) { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
        }
    }

    private inner class CardPhone(val folder: File, val keys: StandInKeys = StandInKeys(), val vault: StandInVault = StandInVault()) {
        val files get() = folder.resolve("cards")
        fun names() = files.list().orEmpty().toSet() - "list"
        fun listNames() = files.resolve("list").list().orEmpty().toSet()

        /** A new process. */
        fun start() = CardStore(vault, keys, KeyLosses { folder }) { files }

        fun copy(): CardPhone {
            val to = temporary.resolve("moment-${count++}")
            folder.copyRecursively(to)
            val vault = StandInVault(vault.pair).also { it.isDeviceSecure = vault.isDeviceSecure; it.refusal = vault.refusal }
            return CardPhone(to, StandInKeys().also { it.there += keys.there }, vault)
        }

        /** The phone as a death after each step on the disk leaves it, and as [work] leaves it. */
        fun moments(work: suspend (CardStore) -> Unit): List<CardPhone> {
            val moments = ArrayList<CardPhone>()
            diskWatch = { _, _ -> moments += copy() }
            try { runBlocking { work(start()) } } finally { diskWatch = null }
            return moments + copy()
        }
    }

    private class Person(var answer: Answer = Answer.Confirmed) : CardPrompt {
        var asks = 0
        override suspend fun ask(cipher: Cipher): Answer = answer.also { asks += 1 }
    }

    private var count = 0
    private val phone by lazy { CardPhone(temporary.resolve("phone").also { it.mkdirs() }) }
    private val person = Person()

    // The card networks' published test numbers.
    private val visa = PaymentCard("4242424242424242", 3, 2099, "Ada \"Example\" é")
    private val mastercard = PaymentCard("5555555555554444", 11, 2098, "Ada Example")
    private val amex = PaymentCard("378282246310005", 12, 2097)

    @AfterEach fun nobodyWatches() { diskWatch = null }

    /** JUnit runs only what returns nothing. */
    private fun test(work: suspend CoroutineScope.() -> Unit) = runBlocking { work() }

    private suspend fun CardStore.some() = (cards() as? SavedCards.Some)?.cards ?: throw AssertionError("no cards, but ${cards()}")
    private suspend fun CardStore.ids() = some().map { it.summary.id }
    private suspend fun CardStore.fills(card: PaymentCard) = card(some().single { it.summary.id == card.id }, person) == card
    /** A refusal where there should be none is a wrong answer, and no crash of the test. */
    private suspend fun <T> works(what: String, work: suspend () -> T): T = try { work() } catch (failure: AutoFillFailure) { throw AssertionError("$what: ${failure.reason}") }
    private suspend fun fails(reason: Reason, work: suspend () -> Unit) {
        val failure = assertThrowsSuspending<AutoFillFailure> { work() }
        assertEquals(reason, failure.reason)
        assertTrue(failure.message == null && failure.cause == null, "its text could go to a log")
    }

    /** Whatever is listed fills, with the card that its summary shows, and no other file is left. */
    private suspend fun CardPhone.isWhole(): List<PaymentCard> {
        val store = start()
        val cards = when (val answer = store.cards()) {
            is SavedCards.Some -> answer.cards.map { seen -> works("a card that is listed") { store.card(seen, person) }.also { assertTrue(it.summary == seen.summary, "a card under another's summary") } }
            SavedCards.None -> emptyList()
            else -> throw AssertionError("$answer")
        }
        assertEquals(cards.size, names().size, "files that no card needs")
        assertTrue(listNames() == if (cards.isEmpty()) emptySet<String>() else setOf("list"), "what an unfinished write of the list left")
        return cards
    }

    @Test fun aCardIsListedUnaskedAndFillsAfterEachAsk() = test {
        assertEquals(SavedCards.None, phone.start().cards())
        phone.start().save(visa)
        phone.start().save(amex)
        val store = phone.start()
        assertEquals(listOf(visa.summary, amex.summary), store.some().map { it.summary })
        assertEquals(0, person.asks, "neither a save nor a list asks")
        assertTrue(store.fills(visa))
        assertTrue(store.fills(visa))
        assertTrue(store.fills(amex))
        assertEquals(3, person.asks)
    }

    /** What every start of Plain on such a phone would pay for. */
    @Test fun whereNoCardEverWasTheKeystoreIsNotAsked() = test {
        assertEquals(SavedCards.None, phone.start().cards())
        phone.vault.isDeviceSecure = false
        assertEquals(SavedCards.None, phone.start().cards())
        assertEquals(listOf(0, 0), listOf(phone.vault.calls, phone.keys.calls.get()))
    }

    /** The first save makes the pair, and the last card takes it away. */
    @Test fun thePairIsThereAsLongAsACard() = test {
        assertNull(phone.vault.pair)
        phone.start().save(visa)
        phone.start().save(amex)
        phone.start().delete(visa.id)
        assertTrue(phone.vault.pair != null)
        phone.start().delete(amex.id)
        assertNull(phone.vault.pair)
        assertEquals(emptyList<String>(), phone.files.list().orEmpty().toList())
    }

    @Test fun noFileShowsWhatACardHolds() = test {
        phone.start().save(visa)
        val files = phone.folder.walk().filter { it.isFile }.toList()
        assertEquals(1, phone.names().size)
        for (file in files) {
            val text = file.readBytes().toString(Charsets.ISO_8859_1)
            for ((place, word) in listOf(visa.number, visa.lastFour, "Ada", "2099", "visa", "number").withIndex()) assertFalse(word in text, "word $place in a file")
        }
    }

    @Test fun savingAgainReplacesInItsPlaceAndTheListHasALimit() = test {
        val store = phone.start()
        val all = List(FixedChoices.autoFillCardLimit) { PaymentCard("4242424242424242", 1 + it, 2090) }
        for (one in all) store.save(one)
        val before = store.some().first()
        val changed = PaymentCard("5555555555554444", 9, 2091, "Ada", all.first().id)
        works("a change of a full list") { store.save(changed) }
        assertEquals(all.size, phone.names().size, "the old file goes with the save")
        assertEquals(listOf(changed.summary) + all.drop(1).map { it.summary }, store.some().map { it.summary })
        fails(Reason.NotFound) { val _ = store.card(before, person) }
        assertEquals(0, person.asks, "the writing that was seen is gone, and nobody is asked for it")
        fails(Reason.Full) { store.save(visa) }
        assertEquals(FixedChoices.autoFillCardLimit, phone.names().size)
        store.delete(all[3].id)
        store.save(visa)
        assertEquals(all.map { it.id } - all[3].id + visa.id, phone.start().ids())
        assertEquals(10, phone.isWhole().size)
    }

    // Three answers that are not the same

    @Test fun aListThatCannotBeReadNowIsNotEmptyAndNothingIsWritten() = test {
        phone.start().save(visa)
        val names = phone.names()
        val list = phone.files.resolve("list/list").readBytes()
        phone.keys.isPhoneUnlocked = false
        val locked = phone.start()
        assertEquals(SavedCards.Unreadable, locked.cards())
        for (work in listOf<suspend () -> Unit>({ locked.save(amex) }, { locked.save(visa) }, { locked.delete(visa.id) })) fails(Reason.Store, work)
        assertEquals(names, phone.names())
        assertTrue(list.contentEquals(phone.files.resolve("list/list").readBytes()))
        phone.keys.isPhoneUnlocked = true
        assertTrue(locked.fills(visa))
    }

    @Test fun aListThatIsLostIsGoneAtTheSecondStartAndThenThereIsNone() = test {
        phone.start().save(visa)
        val list = phone.files.resolve("list/list")
        list.writeBytes(list.readBytes().also { it[it.size - 1] = (it.last() + 1).toByte() })
        assertEquals(SavedCards.Unreadable, phone.start().cards())
        assertEquals(1, phone.names().size, "nothing is deleted at the first look")
        val second = phone.start()
        assertEquals(SavedCards.Gone, second.cards())
        assertEquals(emptySet<String>(), phone.names())
        assertEquals(SavedCards.None, second.cards())
    }

    /** A list that is lost for good, and that another call than [CardStore.cards] finds. */
    private fun CardPhone.loseTheList() {
        val list = files.resolve("list/list")
        list.writeBytes(list.readBytes().also { it[it.size - 1] = (it.last() + 1).toByte() })
        assertEquals(SavedCards.Unreadable, runBlocking { start().cards() })
    }

    @Test fun aLossThatAnotherCallFindsIsStillTold() = test {
        withTwo()
        val seen = phone.start().some().first()
        phone.loseTheList()
        val finds = mapOf<String, suspend (CardStore) -> Unit>(
            "a fill" to { fails(Reason.NotFound) { val _ = it.card(seen, person) } }, "a delete" to { it.delete(visa.id) },
            "a save that fails" to { store ->
                diskWatch = { _, file -> if (file.name.endsWith(".new")) throw IOException("full") }
                fails(Reason.Store) { store.save(mastercard) }
                diskWatch = null
            },
        )
        for ((what, find) in finds) {
            val one = phone.copy()
            val store = one.start()
            find(store)
            assertEquals(emptyList<String>(), one.files.list().orEmpty().toList(), what)
            assertNull(one.vault.pair, what)
            assertEquals(listOf(SavedCards.Gone, SavedCards.None), List(2) { store.cards() }, what)
        }
        assertEquals(0, person.asks)
        // A new card is there to show, and "gone" would hide it.
        val store = phone.start()
        store.save(mastercard)
        assertEquals(listOf(mastercard.id), store.ids())
        store.delete(mastercard.id)
        assertEquals(SavedCards.None, store.cards())
    }

    /** Whoever asked is gone at any step: what was begun goes to its end, and the next one is told. */
    @Test fun aCallerThatGoesWhileAllCardsGoLeavesNoneOfThem() = test {
        withTwo()
        for (isFill in listOf(false, true)) {
            var place = 0
            do {
                val one = phone.copy()
                val store = one.start()
                val seen = store.some().first()
                if (isFill) one.vault.refusal = KeyRefusal.Reason.Broken else one.vault.removeLock()
                var step = 0
                val caller = launch(Dispatchers.Default, CoroutineStart.LAZY) { val _ = runCatching { if (isFill) store.card(seen, person) else store.cards() } }
                diskWatch = { _, _ -> if (step++ == place) caller.cancel() }
                caller.join()
                diskWatch = null
                assertEquals(emptyList<String>(), one.files.list().orEmpty().toList(), "a fill: $isFill, step $place")
                assertNull(one.vault.pair, "a fill: $isFill, step $place")
                if (!isFill && step > place) assertEquals(SavedCards.Gone, store.cards(), "step $place")
                place += 1
            } while (step >= place)
            assertTrue(place > 5)
        }
    }

    @Test fun withoutAScreenLockAllCardsGo() = test {
        phone.vault.removeLock()
        assertEquals(SavedCards.None, phone.start().cards(), "there were none")
        assertFalse(phone.start().canKeepCards())
        fails(Reason.NoLock) { phone.start().save(visa) }
        phone.vault.isDeviceSecure = true
        assertTrue(phone.start().canKeepCards())
        phone.start().save(visa)
        val seen = phone.start().some().single()
        phone.files.resolve("list/list.new").writeText("what a write that was cut short left")
        phone.vault.removeLock()
        fails(Reason.NoLock) { val _ = phone.start().card(seen, person) }
        assertEquals(0, person.asks)
        assertEquals(SavedCards.Gone, phone.start().cards())
        assertEquals(emptySet<String>(), phone.names())
        assertEquals(emptySet<String>(), phone.listNames())
        assertNull(phone.vault.pair)
        assertEquals(SavedCards.None, phone.start().cards())
        phone.vault.isDeviceSecure = true
        assertEquals(SavedCards.None, phone.start().cards())
    }

    /** "No lock" while the pair lives, or while nobody can say: that is no reason to delete a card. */
    @Test fun aWrongNoFromTheSystemCostsNothing() = test {
        phone.start().save(visa)
        val seen = phone.start().some().single()
        val names = phone.names()
        phone.vault.isDeviceSecure = false
        for (reason in listOf(null, KeyRefusal.Reason.NotNow)) {
            phone.vault.refusal = reason
            assertEquals(SavedCards.Unreadable, phone.start().cards())
            fails(Reason.NoLock) { phone.start().save(amex) }
            fails(Reason.NoLock) { val _ = phone.start().card(seen, person) }
            assertEquals(names, phone.names())
        }
        phone.vault.refusal = null
        phone.vault.isDeviceSecure = true
        assertTrue(phone.isWhole() == listOf(visa))
    }

    @Test fun aSystemThatDoesNotSayWhetherThereIsALockCostsNothing() = test {
        withTwo()
        phone.vault.lockFailure = IllegalStateException("4242")
        assertFalse(works("the question") { try { phone.start().canKeepCards() } catch (error: IllegalStateException) { throw AssertionError(error.javaClass.name) } })
        assertEquals(SavedCards.Unreadable, phone.start().cards())
        phone.vault.lockFailure = CancellationException("a cancel")
        assertTrue(runCatching { phone.start().canKeepCards() }.exceptionOrNull() is CancellationException, "a cancel is no answer")
        phone.vault.lockFailure = null
        assertTrue(phone.isWhole() == listOf(visa, amex))
    }

    /** A person who deleted the last card has none, and lost none. */
    @Test fun afterTheLastCardIsDeletedNoneIsGone() = test {
        phone.start().save(visa)
        phone.start().delete(visa.id)
        assertEquals(SavedCards.None, phone.start().cards())
        phone.vault.removeLock()
        assertEquals(SavedCards.None, phone.start().cards())
    }

    /** A folder with something in it stands where the file was: nothing deletes it. */
    private fun undeletable(file: File) {
        assertTrue(file.delete() && file.mkdir() && file.resolve("x").createNewFile())
    }

    /** One card's file cannot be deleted. The others go, the list and the pair too, and nobody sees a card. */
    @Test fun whatCannotBeDeletedHoldsNothingUp() = test {
        val store = phone.start()
        for (card in listOf(visa, amex, mastercard)) store.save(card)
        val names = phone.names().sorted()
        for ((place, stuck) in names.withIndex()) for (isLockGone in listOf(true, false)) {
            val one = phone.copy()
            undeletable(one.files.resolve(stuck))
            if (isLockGone) {
                one.vault.removeLock()
                assertEquals(SavedCards.Gone, one.start().cards(), "$place")
                assertEquals(SavedCards.None, one.start().cards(), "said once")
                one.vault.isDeviceSecure = true
            } else {
                one.vault.refusal = KeyRefusal.Reason.Broken
                one.start().save(mastercard)
                one.start().delete(mastercard.id)
            }
            assertEquals(setOf(stuck), one.names(), "$place")
            assertFalse(one.files.resolve("list/list").exists(), "$place")
            assertEquals(SavedCards.None, one.start().cards(), "$place")
            // It can be deleted again: the next read does it, and a new card stands alone.
            one.start().save(mastercard)
            assertTrue(one.files.resolve(stuck).resolve("x").delete())
            assertTrue(one.isWhole() == listOf(mastercard))
        }
    }

    /** While the list cannot be deleted, nothing is over: the pair stays, no new one is made under cards that it cannot open, and "gone" is said once, at the end. */
    @Test fun aListThatCannotBeDeletedIsUnreadableUntilItIsAway() = test {
        phone.start().save(visa)
        val pair = phone.vault.pair
        undeletable(phone.files.resolve("list/list"))
        phone.vault.removeLock()
        for (read in 1..2) assertEquals(SavedCards.Unreadable, phone.start().cards(), "read $read")
        assertTrue(phone.vault.pair === pair)
        val locked = phone.copy()
        locked.vault.isDeviceSecure = true
        fails(Reason.Store) { locked.start().save(amex) }
        assertTrue(locked.vault.pair === pair)
        assertTrue(locked.files.resolve("list/list/x").delete())
        locked.start().save(amex)
        assertTrue(locked.isWhole() == listOf(amex))

        assertTrue(phone.files.resolve("list/list/x").delete())
        assertEquals(listOf(SavedCards.Gone, SavedCards.None), List(2) { phone.start().cards() })
        assertNull(phone.vault.pair)
        assertEquals(emptyList<String>(), phone.files.list().orEmpty().toList())
    }

    /** The Keystore does not delete the pair now: the cards are gone all the same, and the next read ends it. */
    @Test fun aPairThatCannotBeDeletedNowGoesLater() = test {
        phone.start().save(visa)
        phone.vault.removeLock()
        phone.vault.failsToDelete = true
        assertEquals(listOf(SavedCards.Gone, SavedCards.None), List(2) { phone.start().cards() })
        assertTrue(phone.vault.pair != null)
        phone.vault.failsToDelete = false
        assertEquals(SavedCards.None, phone.start().cards())
        assertNull(phone.vault.pair)
    }

    // The key

    /** The lock was taken away and set again: the list cannot know it, and the tap finds out. */
    @Test fun aFillWithADeadKeyTakesAllCardsAway() = test {
        for (reason in listOf(KeyRefusal.Reason.Gone, KeyRefusal.Reason.Broken)) {
            val store = phone.start()
            store.save(visa)
            store.save(amex)
            phone.vault.refusal = reason
            assertEquals(2, store.some().size)
            fails(Reason.NotFound) { val _ = store.card(store.some().first(), person) }
            assertEquals(SavedCards.None, store.cards())
            assertEquals(emptySet<String>(), phone.names())
            assertNull(phone.vault.pair)
        }
        assertEquals(0, person.asks)
    }

    @Test fun aSaveWithADeadKeyBeginsAnew() = test {
        val store = phone.start()
        for (month in 1..FixedChoices.autoFillCardLimit) store.save(PaymentCard("4242424242424242", month, 2090))
        phone.vault.refusal = KeyRefusal.Reason.Broken
        store.save(amex)
        assertEquals(listOf(true), phone.isWhole().map { it == amex })
    }

    @Test fun aKeystoreThatFailsForNowCostsNothing() = test {
        val store = phone.start()
        store.save(visa)
        phone.vault.refusal = KeyRefusal.Reason.NotNow
        fails(Reason.Store) { store.save(amex) }
        fails(Reason.Store) { val _ = store.fills(visa) }
        phone.vault.refusal = null
        assertEquals(listOf(true), phone.isWhole().map { it == visa })
    }

    // The fill

    @Test fun aNoIsNoFill() = test {
        val store = phone.start()
        store.save(visa)
        for ((answer, reason) in listOf(Answer.Cancelled to Reason.Cancelled, Answer.NotConfirmed to Reason.NotConfirmed, Answer.NoLock to Reason.NoLock, Answer.Failed to Reason.Store)) {
            person.answer = answer
            fails(reason) { val _ = store.fills(visa) }
        }
        person.answer = Answer.Confirmed
        assertTrue(store.fills(visa))
    }

    @Test fun aWindowThatGoesWhileItAsksHoldsNobodyUp() = test {
        val store = phone.start()
        store.save(visa)
        val asked = Signal()
        val seen = store.some().single()
        val window = launch(Dispatchers.Default) {
            val _ = store.card(seen) {
                asked.fire()
                awaitCancellation()
            }
        }
        asked.await()
        window.cancelAndJoin()
        assertTrue(store.fills(visa))
    }

    @Test fun aCardWhoseFileIsGoneLeavesTheList() = test {
        val store = phone.start()
        store.save(visa)
        store.save(amex)
        val file = phone.names().single { it.startsWith(visa.id.toString().uppercase()) }
        assertTrue(phone.files.resolve(file).delete())
        fails(Reason.NotFound) { val _ = store.fills(visa) }
        assertEquals(listOf(true), phone.isWhole().map { it == amex })
    }

    /** It may be a fault of ours, so nothing is deleted for it. */
    @Test fun aFileThatDoesNotOpenIsKept() = test {
        val store = phone.start()
        store.save(PaymentCard("4242424242424242", 1, 2090, id = visa.id))
        val old = phone.files.resolve(phone.names().single()).readBytes()
        store.save(visa)
        store.save(amex)
        val (first, second) = listOf(visa, amex).map { card -> phone.files.resolve(phone.names().single { it.startsWith(card.id.toString().uppercase()) }) }
        val good = first.readBytes()
        val bad = mapOf(
            "another card's" to second.readBytes(), "the writing before" to old, "another form" to byteArrayOf(2) + good.drop(1), "cut short" to good.copyOf(100), "empty" to ByteArray(0),
            "no tag" to good.copyOf(269), "a part of the tag" to good.copyOf(284), "a tag and no card" to good.copyOf(285),
            "a changed key" to good.copyOf().also { it[9] = (it[9] + 1).toByte() }, "changed content" to good.copyOf().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() },
        )
        for ((what, bytes) in bad) {
            first.writeBytes(bytes)
            val before = person.asks
            fails(Reason.Store) { val _ = store.fills(visa) }
            assertEquals(what !in setOf("another form", "cut short", "empty", "no tag", "a part of the tag"), person.asks > before, "$what: whether the person is asked")
            assertEquals(listOf(visa.id, amex.id), store.ids(), what)
            assertTrue(first.readBytes().contentEquals(bytes), what)
        }
        first.writeBytes(good)
        assertTrue(store.fills(visa))
    }

    /** What anybody can make who has the public half: [card] under the name of [seen], with a key of [size] bytes. */
    private fun forged(card: PaymentCard, seen: SavedCard, size: Int = 32): ByteArray {
        val secret = ByteArray(size) { 7 }
        val nonce = ByteArray(12)
        val wrapped = Cipher.getInstance(CardStore.PADDING_NAME).run { init(Cipher.ENCRYPT_MODE, phone.vault.pair!!.public, CardStore.PADDING); doFinal(secret) }
        val fields = linkedMapOf("number" to card.number, "expiryMonth" to "${card.expiryMonth}", "expiryYear" to "${card.expiryYear}", "holderName" to card.holderName)
        val content = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(secret, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(byteArrayOf(1))
            updateAAD(phone.names().single().encodeToByteArray())
            check(phone.names().single().endsWith(seen.version.toString().uppercase()))
            doFinal(StoredJson.fields(fields).encodeToByteArray())
        }
        return byteArrayOf(1) + wrapped + nonce + content
    }

    /** The person says yes to what the list shows, and gets that or nothing. */
    @Test fun onlyTheCardThatWasSeenOpens() = test {
        val store = phone.start()
        store.save(visa)
        val seen = store.some().single()
        val others = with(seen.summary) {
            listOf(copy(id = UUID.randomUUID()), copy(brand = CardBrand.Mastercard), copy(lastFour = "4444"), copy(expiryMonth = 4), copy(expiryYear = 2098)).map { SavedCard(it, seen.version) } + SavedCard(this, UUID.randomUUID())
        }
        for (other in others) fails(Reason.NotFound) { val _ = store.card(other, person) }
        assertEquals(0, person.asks)

        val file = phone.files.resolve(phone.names().single())
        file.writeBytes(forged(visa, seen))
        assertTrue(works("made as Plain makes it") { store.card(seen, person) } == visa)
        val wrong = listOf(PaymentCard("4242424242424242", 4, 2099, id = visa.id), PaymentCard("4242424242424242", 3, 2098, id = visa.id), PaymentCard("5555555555554444", 3, 2099, id = visa.id))
        for (card in wrong) {
            file.writeBytes(forged(card, seen))
            fails(Reason.Store) { val _ = store.card(seen, person) }
        }
        for (size in listOf(16, 24)) {
            file.writeBytes(forged(visa, seen, size))
            fails(Reason.Store) { val _ = store.card(seen, person) }
        }
    }

    /** The list keeps the brand that Plain told when it was saved, and a later version may tell it better. */
    @Test fun aCardFillsUnderABrandThatIsToldBetterLater() = test {
        val store = phone.start()
        store.save(visa)
        val seen = store.some().single()
        val rows = StoredJson.rows(listOf(with(seen.summary) {
            linkedMapOf(
                "id" to phone.names().single().substringBefore('.'), "version" to phone.names().single().substringAfter('.'), "brand" to "x", "lastFour" to lastFour,
                "expiryMonth" to "$expiryMonth", "expiryYear" to "$expiryYear",
            )
        }))
        val list = SealedFiles("cards", phone.keys, KeyLosses { phone.folder }, "plain") { phone.files.resolve("list") }
        list.write("list", rows.encodeToByteArray(), replacesUnread = true)
        val listed = phone.start().some().single()
        assertEquals(CardBrand.Unknown, listed.summary.brand)
        assertTrue(works("a card under an older brand") { phone.start().card(listed, person) } == visa)
    }

    @Test fun aSaveIsFinishedWhenItsScreenGoes() = test {
        val began = Signal()
        val goOn = Signal()
        phone.vault.before = {
            began.fire()
            goOn.await()
        }
        val screen = launch(Dispatchers.Default) { phone.start().save(visa) }
        began.await()
        screen.cancel()
        goOn.fire()
        screen.cancelAndJoin()
        assertEquals(listOf(true), phone.isWhole().map { it == visa })
    }

    /** Every array that a cipher took or gave in the open is empty afterwards: the card and its key, at a save, a fill, and a fill of a damaged file. */
    @Test fun whatWasOpenInMemoryIsWiped() = test {
        val store = phone.start()
        val seen = WatchedCiphers.during { store.save(visa) }
        assertEquals(2, seen.size, "the card's key and the card")
        assertTrue(seen.all { array -> array.all { it == 0.toByte() } }, "after a save")
        val filled = WatchedCiphers.during { assertTrue(store.fills(visa)) }
        assertEquals(2, filled.size, "the card's key and the card")
        assertTrue(filled.all { array -> array.all { it == 0.toByte() } }, "after a fill")
        val file = phone.files.resolve(phone.names().single())
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it.last() + 1).toByte() })
        val damaged = WatchedCiphers.during { fails(Reason.Store) { val _ = store.fills(visa) } }
        assertEquals(1, damaged.size, "the card's key")
        assertTrue(damaged.single().all { it == 0.toByte() }, "after a fill that failed")
    }

    // Deaths and failures at each step

    private val edited = PaymentCard("5555555555554444", 9, 2091, "Ada", visa.id)

    /** What a person does, on a phone with two cards, and the cards after it. */
    private fun changes(): Map<String, Pair<suspend (CardStore) -> Unit, List<PaymentCard>>> = mapOf(
        "a new card" to Pair({ it.save(mastercard) }, listOf(visa, amex, mastercard)),
        "another number and expiry" to Pair({ it.save(edited) }, listOf(edited, amex)),
        "one deleted" to Pair({ it.delete(visa.id) }, listOf(amex)),
    )

    private suspend fun withTwo() = phone.apply { start().run { save(visa); save(amex) } }

    @Test fun aDeathAtAnyStepLeavesTheOldCardsOrTheNew() = test {
        withTwo()
        for ((what, change) in changes()) {
            val (work, after) = change
            val moments = phone.copy().moments(work)
            assertTrue(moments.size > 5, what)
            val seen = moments.map { it.isWhole() }.map { if (it == listOf(visa, amex)) "old" else if (it == after) "new" else "mixed" }
            assertEquals(listOf("old", "new"), seen.distinct(), what)
        }
    }

    @Test fun aDeathOfTheFirstSaveLeavesNoneOrOne() = test {
        val seen = phone.moments { it.save(visa) }.map { it.isWhole().size }
        assertEquals(listOf(0, 1), seen.distinct())
    }

    /** The disk fails after each step in turn: the change is refused, and what is there is whole. */
    @Test fun aFailureAtAnyStepLeavesTheOldCardsOrTheNew() = test {
        withTwo()
        for ((what, change) in changes()) {
            val (work, after) = change
            var failed = 0
            do {
                val one = phone.copy()
                var step = 0
                diskWatch = { _, _ -> if (step++ == failed) throw IOException("4242") }
                val failure = runCatching { work(one.start()) }.exceptionOrNull()
                diskWatch = null
                assertTrue(failure == null || (failure as? AutoFillFailure)?.reason == Reason.Store, "$what, step $failed: ${failure?.javaClass}")
                // A disk that fails once lets go of what was begun.
                if (failure != null) assertFalse("list.new" in one.listNames(), "$what, step $failed: an unfinished list, before any read")
                val cards = one.isWhole()
                assertTrue(cards == after || cards == listOf(visa, amex) && failure != null, "$what, step $failed")
                failed += 1
            } while (step >= failed)
            assertTrue(failed > 5, what)
        }
    }

    /** The disk is full, for the card's file or only later for the list: no write works, and a delete does. */
    @Test fun aFullDiskLeavesNoFileBehind() = test {
        withTwo()
        val names = phone.names()
        val works = mapOf<String, suspend (CardStore) -> Unit>("a new card" to { it.save(mastercard) }, "a change" to { it.save(edited) }, "a delete" to { it.delete(visa.id) })
        for (full in listOf(".new", "list.new")) for ((what, work) in works) {
            var failed = 0
            diskWatch = { step, file -> if (file.name.endsWith(full)) { failed += 1; throw IOException("full after $step") } }
            fails(Reason.Store) { work(phone.start()) }
            diskWatch = null
            assertTrue(failed > 0, "$what, $full")
            assertEquals(names, phone.names(), "$what, $full")
            assertEquals(setOf("list"), phone.listNames(), "$what, $full: before any read")
            assertTrue(phone.isWhole() == listOf(visa, amex), full)
        }
        // The last card needs no writing to go.
        phone.start().delete(visa.id)
        diskWatch = { _, file -> if (file.name.endsWith(".new")) throw IOException("full") }
        works("the last delete on a full disk") { phone.start().delete(amex.id) }
        diskWatch = null
        assertEquals(emptyList<String>(), phone.files.list().orEmpty().toList())
    }

    /** What a write of the list that was cut short left goes with the next good read, and not only with the next write. */
    @Test fun anUnfinishedListGoesWithTheNextRead() = test {
        withTwo()
        phone.files.resolve("list/list.new").writeText("cut short")
        assertEquals(2, phone.start().some().size)
        assertEquals(setOf("list"), phone.listNames())
    }

    /** A death while all cards go: the next read ends it, and no pair goes before the list. */
    @Test fun aDeathWhileAllCardsGoIsFinishedByTheNextRead() = test {
        withTwo()
        phone.vault.removeLock()
        val moments = phone.copy().moments { assertEquals(SavedCards.Gone, it.cards()) }
        assertTrue(moments.size > 5)
        var said = 0
        for ((place, one) in moments.withIndex()) {
            assertTrue(one.vault.pair != null || !one.files.resolve("list/list").exists(), "moment $place")
            if (one.start().cards() is SavedCards.Gone) said += 1
            assertNull(one.vault.pair, "moment $place: the next read ends it")
            assertEquals(emptyList<String>(), one.files.list().orEmpty().toList(), "moment $place")
            assertEquals(SavedCards.None, one.start().cards(), "moment $place")
        }
        assertTrue(said > 0)
    }

    /** The lock is set again before the next read: what the list still shows leaves it with the tap, and the next save begins anew. */
    @Test fun aNewLockAfterSuchADeathShowsNothingThatFills() = test {
        withTwo()
        phone.vault.removeLock()
        for (one in phone.copy().moments { val _ = it.cards() }) {
            one.vault.isDeviceSecure = true
            one.vault.refusal = KeyRefusal.Reason.Broken
            val store = one.start()
            (store.cards() as? SavedCards.Some)?.cards?.forEach { seen -> fails(Reason.NotFound) { val _ = store.card(seen, person) } }
            assertEquals(SavedCards.None, store.cards())
            store.save(mastercard)
            assertTrue(one.isWhole() == listOf(mastercard))
        }
    }
}
