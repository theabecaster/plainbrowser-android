package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.CardBrand
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PaymentCard
import com.plainbrowser.core.browsercore.PaymentCardSummary
import com.plainbrowser.core.browsercore.StoredJson
import com.plainbrowser.core.browsercore.autoFillCardLimit
import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.names
import com.plainbrowser.core.browsercore.replaceBytes
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.AutoFillFailure.Reason
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.AlgorithmParameterSpec
import java.security.spec.MGF1ParameterSpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The key pair of the cards, in the phone's Keystore (docs/plan/04, D13). Its private half needs the person for every use. What it cannot do it says with a
 * [KeyRefusal].
 *
 * [KeyRefusal.Reason.Gone] and [KeyRefusal.Reason.Broken] mean that no card opens ever again, and every card is deleted for them. So they need evidence: a
 * look-up of the private key that tells a key that is not there from a service that failed, or the system's own word that the key is dead. A null, a name that
 * is not listed or a certificate that is missing is none by itself, for a service that failed gives them too. All else is [KeyRefusal.Reason.NotNow].
 *
 * The process can die between the making of a pair and its check. So a pair that was there before is checked in full before its first use in each process, and
 * one that fails is deleted and [KeyRefusal.Reason.Gone].
 */
interface CardVault {
    /** The phone has a screen lock. Android's "no" can be wrong, so by itself it deletes nothing. */
    val isDeviceSecure: Boolean

    /**
     * The public half of a pair that is alive: the private one was asked for something, and refused only for want of a person. The vault makes this key anew from
     * its bytes, with the ordinary provider: a key of the Keystore's own class would lead the seal through the Keystore, where this pair may only decrypt.
     */
    fun publicKey(): PublicKey

    /** Makes the pair, in the place of one that is there, and checks that it needs the person as it should. If not, there is none after this. As [publicKey]. */
    fun make(): PublicKey

    /** A decryption that the private half has begun, with [CardStore.PADDING]. It works for one card, after the person has said yes. */
    fun cipher(): Cipher

    /** Also when there is none. */
    fun delete()
}

/**
 * Asks the person who holds the phone, in the window that wants the card. It comes with each fill, and the store does nothing else until it has its answer. So it
 * answers exactly once, whatever happens: [Answer.Cancelled] when its window goes, and when it is cancelled it ends the system's own question. It is asked off
 * the main thread.
 */
fun interface CardPrompt {
    enum class Answer {
        /** Yes, and the cipher works once now. */
        Confirmed,

        /** The person said no, or the window is gone. */
        Cancelled,

        /** Too many tries. */
        NotConfirmed,

        /** The screen lock is gone since. */
        NoLock,

        /** Nobody could be asked: the sensor or the system failed. */
        Failed,
    }

    suspend fun ask(cipher: Cipher): Answer
}

/** What a list shows of a card, and which writing of it that is: a fill gets that one or none. */
data class SavedCard(val summary: PaymentCardSummary, val version: UUID) {
    override fun toString() = "SavedCard"
}

/** What a question for the list is answered with. */
sealed interface SavedCards {
    /** The first saved comes first. */
    class Some(val cards: List<SavedCard>) : SavedCards

    data object None : SavedCards

    /** There were cards, and nothing can bring them back: the screen lock was taken away, or the list is lost. They are deleted. */
    data object Gone : SavedCards

    /** Nothing can be said now, and nothing was changed. */
    data object Unreadable : SavedCards
}

/**
 * The saved cards (iOS: Storage/AutoFillStore.swift; docs/plan/04, D13). They stay on this phone and in no backup. The security code is never here.
 *
 * A card is a file, `<id>.<version>`, sealed to the public half of the [vault]'s pair, so that saving asks nobody:
 *
 * ```
 * form (1 byte)  the card's key, sealed (256)  nonce (12)  the card and its tag
 * ```
 *
 * A sealed list in a folder beside them holds what may be shown without asking, and names the version of each card that counts. It is replaced whole, so a
 * summary and its card always fit. A file that it does not name is what a write or a delete that was cut short left, and the next read deletes it.
 */
class CardStore(
    private val vault: CardVault,
    keys: WrappingKeys,
    losses: KeyLosses,
    keyNames: String = "plain",
    /** Theirs alone, and in no backup. Asked off the main thread. */
    private val folder: () -> File,
) {
    private val list = SealedFiles("cards", keys, losses, keyNames) { folder().resolve(LIST) }
    private val random = SecureRandom()

    /** One operation at a time, also while the person is asked. */
    private val turn = Mutex()

    /** The cards were lost, and [cards] has told nobody yet: another call found it out, or its caller had gone. */
    @Volatile private var isLossUntold = false

    /** Cards can be saved on this phone. */
    suspend fun canKeepCards(): Boolean = withContext(Dispatchers.IO) {
        try { vault.isDeviceSecure } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { false }
    }

    /** It never asks who holds the phone. */
    suspend fun cards(): SavedCards = try {
        inTurn {
            // Nothing is there where there never was a card, and then nobody asks the Keystore.
            if (folder().names().isEmpty()) return@inTurn noCards()
            if (!vault.isDeviceSecure) {
                if (list.names().isEmpty()) {
                    tidy(emptyList())
                    return@inTurn noCards()
                }
                // Android says "no lock" for other reasons too. When it is true, the pair went with the lock, and before it.
                if (!isPairGone()) throw AutoFillFailure(Reason.Store)
                deleteAll()
                isLossUntold = true
                return@inTurn noCards()
            }
            val cards = read()
            tidy(cards)
            if (cards.isEmpty()) noCards() else SavedCards.Some(cards)
        }.also { if (it is SavedCards.Gone) isLossUntold = false }
    } catch (_: AutoFillFailure) {
        SavedCards.Unreadable
    }

    /**
     * Adds the card, or replaces the one with its id. It asks nobody, and it is finished also when the screen goes. When it fails, the card is as it was.
     *
     * @throws AutoFillFailure
     */
    suspend fun save(card: PaymentCard) = withContext(NonCancellable) {
        inTurn {
            if (!vault.isDeviceSecure) throw AutoFillFailure(Reason.NoLock)
            val key = try {
                vault.publicKey()
            } catch (refusal: KeyRefusal) {
                if (!refusal.isForGood) throw refusal
                deleteAll()
                vault.make()
            }
            val cards = read()
            val place = cards.indexOfFirst { it.summary.id == card.id }
            if (place < 0 && cards.size >= FixedChoices.autoFillCardLimit) throw AutoFillFailure(Reason.Full)
            val saved = SavedCard(card.summary, UUID.randomUUID())
            val next = if (place < 0) cards + saved else cards.toMutableList().also { it[place] = saved }
            try {
                file(saved).replaceBytes(sealed(card, saved, key))
                // From here on the save counts.
                write(next)
            } catch (error: Exception) {
                // The list says which of the two files stays.
                tidy(read())
                throw error
            }
            // The new card is all there is to show, and "gone" would hide it.
            isLossUntold = false
            tidy(next)
        }
    }

    /**
     * The card itself, once [prompt] has said that its person holds the phone. It asks every time, and it opens the writing that was seen, or none.
     *
     * @throws AutoFillFailure
     */
    suspend fun card(seen: SavedCard, prompt: CardPrompt): PaymentCard = inTurn {
        if (!vault.isDeviceSecure) throw AutoFillFailure(Reason.NoLock)
        val cards = read()
        if (cards.isEmpty()) tidy(cards)
        if (seen !in cards) throw AutoFillFailure(Reason.NotFound)
        val bytes = try {
            Files.readAllBytes(file(seen).toPath())
        } catch (_: NoSuchFileException) {
            write(cards.filter { it.summary.id != seen.summary.id })
            throw AutoFillFailure(Reason.NotFound)
        }
        // Before the ask: nobody says yes to a card that cannot open.
        if (bytes.size < 1 + WRAPPED + NONCE + TAG || bytes[0] != FORM) throw AutoFillFailure(Reason.Store)
        val cipher = try {
            vault.cipher()
        } catch (refusal: KeyRefusal) {
            if (!refusal.isForGood) throw refusal
            deleteAll()
            throw AutoFillFailure(Reason.NotFound)
        }
        when (prompt.ask(cipher)) {
            CardPrompt.Answer.Cancelled -> throw AutoFillFailure(Reason.Cancelled)
            CardPrompt.Answer.NotConfirmed -> throw AutoFillFailure(Reason.NotConfirmed)
            CardPrompt.Answer.NoLock -> throw AutoFillFailure(Reason.NoLock)
            CardPrompt.Answer.Failed -> throw AutoFillFailure(Reason.Store)
            CardPrompt.Answer.Confirmed -> opened(bytes, seen, cipher)
        }
    }

    /** @throws AutoFillFailure */
    suspend fun delete(id: UUID) = withContext(NonCancellable) {
        inTurn {
            val cards = read()
            val left = cards.filter { it.summary.id != id }
            if (left.size < cards.size) write(left)
            tidy(left)
        }
    }

    private suspend fun <T> inTurn(work: suspend () -> T): T = withContext(Dispatchers.IO) {
        turn.withLock {
            Signposter.interval(Signposts.autoFillStore) {
                try {
                    work()
                } catch (failure: AutoFillFailure) {
                    throw failure
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A Keystore throws more than it says it does.
                    throw AutoFillFailure(Reason.Store)
                }
            }
        }
    }

    private fun noCards() = if (isLossUntold) SavedCards.Gone else SavedCards.None

    private fun isPairGone(): Boolean = try {
        val _ = vault.publicKey()
        false
    } catch (refusal: KeyRefusal) {
        refusal.isForGood
    }

    private val KeyRefusal.isForGood get() = reason == KeyRefusal.Reason.Gone || reason == KeyRefusal.Reason.Broken

    // The files

    private fun file(card: SavedCard) = folder().resolve(nameOf(card))
    private fun nameOf(card: SavedCard) = "${card.summary.id.iosText}.${card.version.iosText}"

    /**
     * Deletes every file that is not one of [cards], and what an unfinished write of the list left. Without cards the pair goes too, and then the list's folder:
     * while that is there, the end of the last cards is not finished. What cannot be deleted now holds nothing else up, and is tried again at the next read.
     */
    private suspend fun tidy(cards: List<SavedCard>) {
        val names = try { folder().names() } catch (_: IOException) { return }
        deleteFiles(names - LIST - cards.mapTo(HashSet(), ::nameOf))
        try {
            list.removeUnfinished()
            if (cards.isNotEmpty() || LIST !in names) return
            vault.delete()
            folder().resolve(LIST).deleteForGood()
        } catch (_: IOException) {
        } catch (_: KeyRefusal) {
        }
    }

    private fun deleteFiles(names: List<String>) {
        for (name in names) try { folder().resolve(name).deleteForGood() } catch (_: IOException) {}
    }

    /**
     * No card opens any more. While the list cannot be deleted this fails, and the pair stays: another one would stand under cards that it cannot open. Once
     * begun it goes to its end, for a list without its files would show cards that are gone.
     */
    private suspend fun deleteAll() = withContext(NonCancellable) {
        deleteFiles(folder().names() - LIST)
        list.delete(LIST)
        tidy(emptyList())
    }

    // The list

    /** Empty also when it is lost for good. */
    private suspend fun read(): List<SavedCard> = when (val answer = list.read(LIST, decode = ::cards)) {
        is SealedFiles.Answer.Present -> answer.content
        SealedFiles.Answer.Absent -> emptyList()
        SealedFiles.Answer.Lost -> emptyList<SavedCard>().also { isLossUntold = true }
        SealedFiles.Answer.NotNow, SealedFiles.Answer.Refused, SealedFiles.Answer.Shut -> throw AutoFillFailure(Reason.Store)
    }

    /** No cards are no list: where there is one, there are cards. */
    private suspend fun write(cards: List<SavedCard>) {
        if (cards.isEmpty()) return list.delete(LIST)
        val rows = cards.map { (summary, version) ->
            linkedMapOf(
                "id" to summary.id.iosText, "version" to version.iosText, "brand" to summary.brand.id, "lastFour" to summary.lastFour,
                "expiryMonth" to summary.expiryMonth.toString(), "expiryYear" to summary.expiryYear.toString(),
            )
        }
        try {
            list.write(LIST, StoredJson.rows(rows).encodeToByteArray())
        } catch (error: Exception) {
            // On a full disk it would keep the place that is missing.
            try { list.removeUnfinished() } catch (_: IOException) {}
            throw error
        }
    }

    /** Null when it is damaged. */
    private fun cards(bytes: ByteArray): List<SavedCard>? = StoredJson.rows(bytes.decodeToString())?.map { row ->
        fun text(name: String) = row[name] as? String
        val summary = PaymentCardSummary(
            id(text("id")) ?: return null, CardBrand.entries.firstOrNull { it.id == text("brand") } ?: CardBrand.Unknown, text("lastFour") ?: return null,
            text("expiryMonth")?.toIntOrNull() ?: return null, text("expiryYear")?.toIntOrNull() ?: return null,
        )
        SavedCard(summary, id(text("version")) ?: return null)
    }

    private fun id(text: String?) = try { text?.let(UUID::fromString) } catch (_: IllegalArgumentException) { null }

    // The seal

    private fun sealed(card: PaymentCard, saved: SavedCard, key: PublicKey): ByteArray {
        val secret = ByteArray(KEY).also(random::nextBytes)
        val plain = with(card) {
            StoredJson.fields(linkedMapOf("number" to number, "expiryMonth" to "$expiryMonth", "expiryYear" to "$expiryYear", "holderName" to holderName))
        }.encodeToByteArray()
        try {
            val wrapped = Cipher.getInstance(PADDING_NAME).run {
                init(Cipher.ENCRYPT_MODE, key, PADDING)
                doFinal(secret)
            }
            check(wrapped.size == WRAPPED)
            val nonce = ByteArray(NONCE).also(random::nextBytes)
            return byteArrayOf(FORM) + wrapped + nonce + content(Cipher.ENCRYPT_MODE, secret, nonce, saved).doFinal(plain)
        } finally {
            secret.fill(0)
            plain.fill(0)
        }
    }

    private fun opened(bytes: ByteArray, saved: SavedCard, cipher: Cipher): PaymentCard {
        val secret = cipher.doFinal(bytes, 1, WRAPPED)
        var plain = ByteArray(0)
        try {
            if (secret.size != KEY) throw AutoFillFailure(Reason.Store)
            val from = 1 + WRAPPED + NONCE
            plain = content(Cipher.DECRYPT_MODE, secret, bytes.copyOfRange(from - NONCE, from), saved).doFinal(bytes, from, bytes.size - from)
            val fields = StoredJson.fields(plain.decodeToString()).orEmpty()
            fun text(name: String) = fields[name] as? String ?: throw AutoFillFailure(Reason.Store)
            val card = PaymentCard(text("number"), text("expiryMonth").toInt(), text("expiryYear").toInt(), text("holderName"), saved.summary.id)
            // The brand is told from the number, and a later version of Plain may tell it better.
            if (card.summary.copy(brand = saved.summary.brand) != saved.summary) throw AutoFillFailure(Reason.Store)
            return card
        } finally {
            secret.fill(0)
            plain.fill(0)
        }
    }

    /** The card's name, its version and the form are bound to it: no file opens in the place of another. */
    private fun content(mode: Int, secret: ByteArray, nonce: ByteArray, saved: SavedCard) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(secret, "AES"), GCMParameterSpec(TAG * 8, nonce))
        updateAAD(byteArrayOf(FORM))
        updateAAD(nameOf(saved).encodeToByteArray())
    }

    companion object {
        /** How a card's key is sealed. MGF1 is on SHA-1 on both sides, because the defaults of Android's providers differ. */
        const val PADDING_NAME = "RSA/ECB/OAEPPadding"
        val PADDING: AlgorithmParameterSpec = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)

        private const val LIST = "list"
        private const val FORM: Byte = 1
        private const val KEY = 32
        private const val WRAPPED = 256
        private const val NONCE = 12
        private const val TAG = 16
    }
}
