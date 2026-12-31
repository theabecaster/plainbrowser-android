package com.plainbrowser.platform.android

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PaymentCard
import com.plainbrowser.core.browsercore.autoFillCardLimit
import com.plainbrowser.core.storage.AutoFillFailure
import com.plainbrowser.core.storage.AutoFillFailure.Reason
import com.plainbrowser.core.storage.CardPrompt
import com.plainbrowser.core.storage.CardPrompt.Answer
import com.plainbrowser.core.storage.CardStore
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.core.storage.SavedCards
import com.plainbrowser.testing.phone.PhoneSettings
import java.io.File
import java.security.KeyPairGenerator
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The cards' key with a real screen lock and Android's own prompt (docs/plan/04, D13 and SP-49). It sets a PIN and takes it away, so it runs on an emulator only, and
 * only through `scripts/card-key-emulator.sh`, which looks afterwards that no lock is left. No assertion shows what a card holds.
 */
@RunWith(AndroidJUnit4::class)
class CardKeyOnTheEmulatorTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.context
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val folder: File = context.noBackupFilesDir.resolve("card-tests")
    private val vault = KeystoreCards(context, KEY, isSoftwareEnough = true)
    private var window: Activity? = null
    private var began = false

    // The card networks' published test numbers.
    private val visa = PaymentCard("4242424242424242", 3, 2099, "Ada Example")
    private val mastercard = PaymentCard("5555555555554444", 11, 2098, "Ada Example")

    @Before fun onlyOnAnEmulator() {
        assumeTrue(PhoneSettings.isEmulator && InstrumentationRegistry.getArguments().getString("lockPhone") == "yes" && !keyguard.isDeviceSecure)
        began = true
        clean()
    }

    @After fun takeTheLockAway() {
        if (!began) return
        window?.finish()
        if (keyguard.isDeviceSecure) removeLock()
        clean()
    }

    private fun clean() {
        vault.delete()
        KeystoreKeys(context).run { for (name in names()) if (name.startsWith("plain.card-tests")) delete(name) }
        folder.deleteRecursively()
    }

    private fun waitFor(what: String, holds: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 20_000
        while (!holds()) {
            check(SystemClock.elapsedRealtime() < end) { "$what: it never happened" }
            SystemClock.sleep(50)
        }
    }

    private fun setLock() {
        PhoneSettings.setPin(PIN)
        waitFor("a screen lock") { keyguard.isDeviceSecure }
    }

    private fun removeLock() {
        PhoneSettings.clearPin(PIN)
        waitFor("no screen lock") { !keyguard.isDeviceSecure }
    }

    /** As a new process has it. */
    private fun store() = CardStore(vault, KeystoreKeys(context), KeyLosses { folder }, "plain.card-tests") { folder.resolve("cards") }
    private suspend fun CardStore.first() = (cards() as SavedCards.Some).cards.first()

    private suspend fun fails(what: String, reason: Reason, work: suspend () -> Unit) =
        assertEquals(what, reason, (runCatching { work() }.exceptionOrNull() as? AutoFillFailure)?.reason)

    private fun refusal(work: () -> Unit) = (runCatching(work).exceptionOrNull() as? KeyRefusal)?.reason
    private fun opens(cipher: Cipher) = runCatching { cipher.doFinal(ByteArray(256) { 1 }) }.exceptionOrNull().let { error ->
        // The bytes are no seal: a key that works says so, and one that wants a person never gets that far.
        generateSequence(error) { it.cause }.none { it is android.security.KeyStoreException && it.numericErrorCode == android.security.KeyStoreException.ERROR_USER_AUTHENTICATION_REQUIRED }
    }

    private fun window() = window ?: instrumentation.startActivitySync(Intent(context, BareActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).also { window = it }

    /** What a person does while the question is on the screen. */
    private suspend fun onceAsked(act: () -> Unit) {
        // The system's question takes the focus from the window under it.
        waitFor("the question") { !window().hasWindowFocus() }
        SystemClock.sleep(1_500)
        act()
    }

    private fun questionIsGone() = waitFor("the end of the question") { window().hasWindowFocus() }

    /** The prompt that Plain has, answered as [act] does it. */
    private inner class Person(private val act: () -> Unit) : CardPrompt {
        var cipher: Cipher? = null

        override suspend fun ask(cipher: Cipher): Answer = coroutineScope {
            this@Person.cipher = cipher
            val window = window()
            waitFor("the window") { window.hasWindowFocus() }
            val answer = async { SystemCardPrompt(window, "Plain test").ask(cipher) }
            launch { onceAsked(act) }
            withTimeout(25_000) { answer.await() }
        }
    }

    private fun withPin() = Person { PhoneSettings.enter(PIN) }

    /** An ordinary pair under the name of ours, as a process leaves it that died before the check. */
    private fun makeOneThatAsksNobody() {
        val spec = KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_DECRYPT).setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP).build()
        val _ = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
    }

    @Test fun aPairThatWasNeverCheckedTakesNoCard() = runBlocking {
        setLock()
        makeOneThatAsksNobody()
        assertEquals(KeyRefusal.Reason.Gone, refusal { val _ = KeystoreCards(context, KEY, isSoftwareEnough = true).cipher() })
        makeOneThatAsksNobody()
        // A new process: the save makes a pair that asks.
        CardStore(KeystoreCards(context, KEY, isSoftwareEnough = true), KeystoreKeys(context), KeyLosses { folder }, "plain.card-tests") { folder.resolve("cards") }.save(visa)
        fails("nobody is asked", Reason.Store) { val _ = store().card(store().first()) { Answer.Confirmed } }
    }

    @Test fun theQuestionEndsOnceWhateverHappens() = runBlocking {
        setLock()
        store().save(visa)
        val store = store()
        val seen = store.first()
        fails("Back", Reason.Cancelled) { val _ = store.card(seen, Person { val _ = instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }) }
        questionIsGone()

        // Nobody wants the card any more: the system's question goes, and the store goes on.
        val given = launch(Dispatchers.Default) { val _ = store.card(seen, SystemCardPrompt(window(), "Plain test")) }
        onceAsked { given.cancel() }
        given.join()
        questionIsGone()
        assertTrue(store.cards() is SavedCards.Some)

        fails("the window goes", Reason.Cancelled) { val _ = store.card(seen, Person { window().finish() }) }
        window = null
        fails("a window that has gone", Reason.Cancelled) {
            val old = window()
            instrumentation.runOnMainSync { old.finish() }
            waitFor("its end") { old.isDestroyed }
            window = null
            val _ = store.card(seen, SystemCardPrompt(old, "Plain test"))
        }
        assertTrue("and then a yes", store.card(seen, withPin()) == visa)
    }

    @Test fun withoutALockNoPairIsMade() = runBlocking {
        assertTrue("a pair without a lock", refusal { val _ = vault.make() } != null)
        assertEquals(KeyRefusal.Reason.Gone, refusal { val _ = vault.publicKey() })
        fails("a save", Reason.NoLock) { store().save(visa) }
        assertFalse(store().canKeepCards())
    }

    @Test fun thePairIsAsPlainWantsItAndOpensForAPersonAlone() = runBlocking {
        setLock()
        // An emulator has no safe hardware. The app itself refuses such a key, and leaves none behind.
        assertTrue("a key in software", refusal { val _ = KeystoreCards(context, KEY).make() } != null)
        assertEquals(KeyRefusal.Reason.Gone, refusal { val _ = vault.cipher() })

        store().save(visa)
        // Sealing with it never goes through the Keystore.
        assertFalse(vault.publicKey().javaClass.name.startsWith("android."))
        val seen = store().first()
        fails("with no prompt at all", Reason.Store) { val _ = store().card(seen) { Answer.Confirmed } }
        val cancelled = Person { val _ = instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
        fails("cancelled", Reason.Cancelled) { val _ = store().card(seen, cancelled) }
        assertFalse("the cipher of a cancelled prompt", opens(cancelled.cipher!!))
        val prompt = withPin()
        assertTrue("the card", store().card(seen, prompt) == visa)
        assertFalse("the cipher of an earlier yes", opens(prompt.cipher!!))
        fails("a second fill without a prompt", Reason.Store) { val _ = store().card(seen) { Answer.Confirmed } }

        // No operation stays open: each save begins one and ends it.
        val store = store()
        repeat(100) {
            store.save(visa)
            assertTrue(store.cards() is SavedCards.Some)
        }
        assertTrue("a fill after 100 saves", store.card(store.first(), withPin()) == visa)
    }

    /** Each begun decryption holds one of the few places that the Keystore has for them, and nobody ends those of a question that got a no. */
    @Test fun manyQuestionsThatAreCancelledLeaveRoomForAYes() = runBlocking {
        setLock()
        store().save(visa)
        val store = store()
        val seen = store.first()
        val began = SystemClock.elapsedRealtime()
        repeat(40) { time ->
            val given = launch(Dispatchers.Default) { val _ = store.card(seen, SystemCardPrompt(window(), "Plain test")) }
            waitFor("question $time") { !window().hasWindowFocus() }
            given.cancel()
            given.join()
            questionIsGone()
        }
        println("SP-49 40 cancelled questions took ${(SystemClock.elapsedRealtime() - began) / 1_000} s")
        assertTrue("and then a yes", store.card(seen, withPin()) == visa)
    }

    @Test fun withoutTheLockTheCardsAreGone() = runBlocking {
        setLock()
        store().save(visa)
        removeLock()
        println("SP-49 lock removed: publicKey ${refusal { val _ = vault.publicKey() }}, cipher ${refusal { val _ = vault.cipher() }}")
        assertEquals(SavedCards.Gone, store().cards())
        assertEquals(SavedCards.None, store().cards())
        assertEquals(KeyRefusal.Reason.Gone, refusal { val _ = vault.publicKey() })
    }

    @Test fun aNewLockDoesNotBringTheCardsBack() = runBlocking {
        for (isFill in listOf(true, false)) {
            setLock()
            for (month in 1..FixedChoices.autoFillCardLimit) store().save(PaymentCard("4242424242424242", month, 2099))
            removeLock()
            setLock()
            val reasons = listOf(refusal { val _ = vault.publicKey() }, refusal { val _ = vault.cipher() })
            for (reason in reasons) assertTrue("$reason", reason == KeyRefusal.Reason.Gone || reason == KeyRefusal.Reason.Broken)
            // Nobody has asked the key yet, so the list still shows them.
            assertEquals(10, (store().cards() as SavedCards.Some).cards.size)
            if (isFill) {
                fails("a fill", Reason.NotFound) { val _ = store().card(store().first(), withPin()) }
                assertEquals(SavedCards.None, store().cards())
            } else {
                store().save(mastercard)
                assertEquals(1, (store().cards() as SavedCards.Some).cards.size)
                assertTrue("the new card", store().card(store().first(), withPin()) == mastercard)
            }
            removeLock()
            clean()
        }
    }

    private companion object {
        const val PIN = "1111"
        const val KEY = "plain.card-tests.pair"
    }
}
