package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.replaceBytes
import com.plainbrowser.core.browsercore.takesPlaceOf
import com.plainbrowser.core.signposts.CodedError
import com.plainbrowser.core.signposts.ErrorDomain
import com.plainbrowser.core.storage.KeyRefusal.Reason
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a question for a secret is answered with (docs/plan/05, 2.3). Only [Absent] and [Lost] ever lead to a new one, and nothing but [Lost] says that one is gone. */
sealed interface SecretRead<out T> {
    class Present<T>(val value: T) : SecretRead<T> { override fun toString() = "Present" }

    /** There is none, and nobody expects one. */
    data object Absent : SecretRead<Nothing>

    /** Nothing can be said now. Nothing is made, deleted or written over, and it is asked again. */
    data object Unavailable : SecretRead<Nothing>

    /** Two starts of the process saw that nothing on this phone can bring it back. Its file, if there is one, is kept. */
    data object Lost : SecretRead<Nothing>
}

/** When a secret opens. Each class has wrapping keys of its own. [number] is in the files. */
enum class SecretClass(internal val number: Int, internal val word: String) {
    /** From the first unlock after a start on, so that a push can be opened while the phone is locked. */
    Device(1, "device"),

    /** Only while the phone is unlocked. */
    Account(2, "account"),
}

/** It could not be done now: the phone is locked, or its Keystore or disk failed. It has no text and no cause, for those may name an account. */
class SecretsUnavailable internal constructor(override val domain: ErrorDomain, override val code: Int = 0) : IOException(), CodedError

/**
 * Secrets of 32 bytes, one file for each, which nobody opens without this phone's Keystore (docs/plan/04, D3; 05, 2.3).
 *
 * ```
 * "PLSK"  form (1 byte)  class (1)  number of the wrapping key (4)  length (1) and bytes of the name  |  nonce (12)  secret and its tag
 * ```
 *
 * What stands before the bar can be read by everybody and is bound to the secret. Unlike in [SealedFiles] the Keystore seals each secret itself, and no key to
 * them stays in memory: else one that was opened once would open again on a locked phone.
 *
 * A file that is lost for good gets [LOST] behind its name and is kept until [dropLost]. When it opens again before that, it was not lost, and has its name back.
 * No log and no error has a name of these files.
 */
class SealedSecrets(
    /** Before the names of the wrapping keys, which are `<keyNames>.<class>.<number>`. */
    private val keyNames: String,
    private val keys: WrappingKeys,
    private val losses: KeyLosses,
    /** Theirs alone, and in no backup. Asked off the main thread. */
    private val folder: () -> File,
) {
    private class Header(val kind: SecretClass, val number: Int, val name: String, val size: Int)

    /** One question to one file. */
    private sealed interface Look {
        class Holds(val value: ByteArray) : Look
        data object None : Look

        /** [loss]: why nothing can bring it back, if that is so. */
        class Fails(val loss: String?) : Look
    }

    /** One operation at a time. */
    private val turn = Mutex()

    private suspend fun <T> inTurn(work: () -> T): T = withContext(Dispatchers.IO) {
        turn.withLock {
            try {
                // Before the first unlock the folder looks empty.
                if (!keys.wasPhoneUnlocked) throw SecretsUnavailable(ErrorDomain.keystore)
                work()
            } catch (error: SecretsUnavailable) {
                throw error
            } catch (refusal: KeyRefusal) {
                throw SecretsUnavailable(ErrorDomain.keystore, refusal.code)
            } catch (_: IOException) {
                throw SecretsUnavailable(ErrorDomain.inputOutput)
            }
        }
    }

    /** [isExpected]: something else on this phone says that there is one. Then a file that is not there is no "none". The array is the caller's. */
    suspend fun read(name: String, kind: SecretClass, isExpected: Boolean): SecretRead<ByteArray> {
        var opened: ByteArray? = null
        return try {
            inTurn { answer(name, kind, isExpected).also { if (it is SecretRead.Present) opened = it.value } }
        } catch (_: SecretsUnavailable) {
            SecretRead.Unavailable
        } catch (error: CancellationException) {
            // It was opened for somebody who has gone.
            opened?.fill(0)
            throw error
        }
    }

    /**
     * It is on the disk when this returns, or what was there is there still. [replacesUnread]: what stood there is of no use any more, also when it cannot be
     * read. Else one that does not open now is not written over, and one that is lost stays beside the new one.
     *
     * @throws SecretsUnavailable
     */
    suspend fun write(name: String, kind: SecretClass, value: ByteArray, replacesUnread: Boolean = false) {
        require(value.size == SIZE && NAME.matches(name) && name.length <= NAME_LIMIT)
        inTurn {
            if (!replacesUnread) when (val there = answer(name, kind, isExpected = false)) {
                is SecretRead.Present -> {
                    val isSame = there.value.contentEquals(value)
                    there.value.fill(0)
                    if (isSame) return@inTurn
                }
                SecretRead.Unavailable -> throw SecretsUnavailable(ErrorDomain.keystore)
                SecretRead.Absent, SecretRead.Lost -> {}
            }
            file(name).replaceBytes(sealed(name, kind, value))
            losses.forget(item(name))
        }
    }

    /**
     * The names of all that are here, lost ones too.
     *
     * @throws SecretsUnavailable
     */
    suspend fun names(): Set<String> = inTurn { files().mapNotNullTo(HashSet()) { nameOf(it) } }

    /**
     * Takes [names] away in this order, with what is kept of lost ones, and then the wrapping keys that no file needs any more. Each is tried, whatever happens
     * to the others. Every unfinished file goes too.
     *
     * @throws SecretsUnavailable something may be left
     */
    suspend fun delete(names: List<String>) = inTurn {
        val tries = Tries()
        // Nobody writes now, so each is from a write that died, and it may hold a whole secret. Its name is in no list.
        tries.attempt { deleteUnfinished() }
        for (name in names) {
            tries.attempt { for (lost in lostOnes(name)) tries.attempt { lost.deleteForGood() } }
            tries.attempt { file(name).deleteForGood() }
            losses.forget(item(name))
        }
        tries.attempt(::deleteUnusedKeys)
        tries.end()
    }

    /**
     * What was lost is needed no more: something else serves in its place, and the server knows it.
     *
     * @throws SecretsUnavailable
     */
    suspend fun dropLost(isOver: (String) -> Boolean) = inTurn {
        val lost = files().filter { LOST_NAME.matches(it.name) && isOver(nameOf(it)!!) }
        val tries = Tries()
        for (file in lost) tries.attempt { file.deleteForGood() }
        val _ = losses.forget { it.startsWith(item("")) && isOver(it.removePrefix(item(""))) }
        if (lost.isNotEmpty()) tries.attempt(::deleteUnusedKeys)
        tries.end()
    }

    /**
     * Once at a start: what a write or a delete that was cut short left behind.
     *
     * @throws SecretsUnavailable
     */
    suspend fun tidy() = inTurn {
        val tries = Tries()
        tries.attempt { deleteUnfinished() }
        tries.attempt(::deleteUnusedKeys)
        tries.end()
    }

    /** Each is tried, and [end] throws what the first of them threw. */
    private class Tries {
        private var first: Exception? = null
        fun attempt(work: () -> Unit) {
            try { work() } catch (error: IOException) { first = first ?: error } catch (error: KeyRefusal) { first = first ?: error }
        }
        fun end() { first?.let { throw it } }
    }

    private fun deleteUnfinished() {
        val tries = Tries()
        for (file in files()) if (file.name.endsWith(UNFINISHED)) tries.attempt { file.deleteForGood() }
        tries.end()
    }

    private fun file(name: String) = folder().resolve(name)
    private fun item(name: String) = "$keyNames/$name"
    private fun files(): List<File> {
        val folder = folder()
        if (Files.notExists(folder.toPath())) return emptyList()
        return folder.listFiles()?.toList() ?: throw IOException()
    }

    /** Null for a file that is not whole. */
    private fun nameOf(file: File) = if (file.name.endsWith(UNFINISHED)) null else LOST_NAME.matchEntire(file.name)?.groupValues?.get(1) ?: file.name

    /** The newest first. */
    private fun lostOnes(name: String) = files().filter { LOST_NAME.matches(it.name) && nameOf(it) == name }.sortedByDescending(::placeOf)
    private fun placeOf(lost: File) = LOST_NAME.matchEntire(lost.name)!!.groupValues[2].toInt()

    // Reading

    private fun answer(name: String, kind: SecretClass, isExpected: Boolean): SecretRead<ByteArray> {
        val wasUnlocked = keys.isPhoneUnlocked
        val first = look(file(name), name, kind)
        if (first is Look.Holds) return found(name, first)
        if (first is Look.None) return if (isExpected) missing(name, kind) else SecretRead.Absent
        // What locks or fails for a moment says nothing about a file: it counts when the phone was unlocked before, all else works, and it is so twice.
        if (!wasUnlocked || !works(kind)) return SecretRead.Unavailable
        val second = look(file(name), name, kind)
        if (second is Look.Holds) return found(name, second)
        val loss = (first as Look.Fails).loss
        if (loss == null || (second as? Look.Fails)?.loss != loss || !works(kind)) return SecretRead.Unavailable
        if (!losses.wasSeenBefore(item(name), loss)) return SecretRead.Unavailable
        file(name).takesPlaceOf(file("$name$LOST${(lostOnes(name).firstOrNull()?.let(::placeOf) ?: 0) + 1}"))
        losses.forget(item(name))
        return SecretRead.Lost
    }

    private fun found(name: String, look: Look.Holds): SecretRead<ByteArray> {
        losses.forget(item(name))
        return SecretRead.Present(look.value)
    }

    /** Something says that there is one, and it has no file of its name. */
    private fun missing(name: String, kind: SecretClass): SecretRead<ByteArray> {
        val lost = lostOnes(name)
        for (file in lost) when (val look = look(file, name, kind)) {
            is Look.Holds -> {
                try { file.takesPlaceOf(file(name)) } catch (error: IOException) {
                    look.value.fill(0)
                    throw error
                }
                return found(name, look)
            }
            is Look.Fails -> if (look.loss == null) return SecretRead.Unavailable
            Look.None -> {}
        }
        if (!works(kind)) return SecretRead.Unavailable
        return if (lost.isNotEmpty() || losses.wasSeenBefore(item(name), "missing")) SecretRead.Lost else SecretRead.Unavailable
    }

    private fun look(file: File, name: String, kind: SecretClass): Look {
        val bytes = try {
            Files.readAllBytes(file.toPath())
        } catch (_: NoSuchFileException) {
            return Look.None
        } catch (_: IOException) {
            return Look.Fails(null)
        }
        return try {
            val header = header(bytes) ?: return Look.Fails("content")
            val value = keys.open(keyName(header.kind, header.number), bytes.copyOfRange(header.size, bytes.size), bytes.copyOf(header.size))
            if (value.size == SIZE && header.name == name && header.kind == kind) return Look.Holds(value)
            // The seal is right, and it is not what belongs here: a fault of ours, and no loss.
            value.fill(0)
            Look.Fails(null)
        } catch (_: NewerFormException) {
            Look.Fails(null)
        } catch (refusal: KeyRefusal) {
            Look.Fails(refusal.reason.takeIf { it != Reason.NotNow }?.name)
        }
    }

    /** Null when it is damaged. */
    private fun header(bytes: ByteArray): Header? {
        if (bytes.size < MARK.size + 7 || !bytes.copyOf(MARK.size).contentEquals(MARK)) return null
        val data = DataInputStream(ByteArrayInputStream(bytes, MARK.size, bytes.size - MARK.size))
        val form = data.readUnsignedByte()
        if (form > FORM) throw NewerFormException()
        val kind = data.readUnsignedByte().let { number -> SecretClass.entries.firstOrNull { it.number == number } }
        val number = data.readInt()
        val length = data.readUnsignedByte()
        if (form != FORM || kind == null || number < 1 || data.available() < length + SEAL) return null
        return Header(kind, number, ByteArray(length).also(data::readFully).decodeToString(), MARK.size + 7 + length)
    }

    // The wrapping keys

    private fun prefix(kind: SecretClass) = "$keyNames.${kind.word}."
    private fun keyName(kind: SecretClass, number: Int) = prefix(kind) + number
    private fun works(kind: SecretClass) = keys.isPhoneUnlocked && keys.canMakeAndUse(prefix(kind) + "check", worksWhileLocked = kind == SecretClass.Device)
    private fun keyNumbers(kind: SecretClass) =
        keys.names().mapNotNull { name -> name.removePrefix(prefix(kind)).toIntOrNull()?.takeIf { it > 0 && keyName(kind, it) == name } }

    /** The whole file, under the newest key of its class. If that one alone does nothing any more, or there is none, under a new one with the next number. */
    private fun sealed(name: String, kind: SecretClass, value: ByteArray): ByteArray {
        val newest = keyNumbers(kind).maxOrNull()
        if (newest != null) try {
            return sealed(name, kind, newest, value)
        } catch (refusal: KeyRefusal) {
            // "Not now" passes, and no key is made for it.
            if (refusal.reason == Reason.NotNow || !works(kind)) throw refusal
        }
        // Not a number that a file names: with another key of that number it would seem to be sealed wrongly.
        val named = headers().mapNotNullTo(HashSet()) { header -> header?.takeIf { it.kind == kind }?.number }
        var next = (newest ?: 0) + 1
        while (next in named) next += 1
        keys.make(keyName(kind, next), worksWhileLocked = kind == SecretClass.Device)
        return sealed(name, kind, next, value)
    }

    /** It counts only when it has been opened again. */
    private fun sealed(name: String, kind: SecretClass, number: Int, value: ByteArray): ByteArray {
        val words = name.encodeToByteArray()
        val header = ByteBuffer.allocate(MARK.size + 7 + words.size).put(MARK).put(FORM.toByte()).put(kind.number.toByte()).putInt(number).put(words.size.toByte()).put(words).array()
        val sealed = keys.seal(keyName(kind, number), value, header)
        val opened = keys.open(keyName(kind, number), sealed, header)
        val isRight = opened.contentEquals(value)
        opened.fill(0)
        if (!isRight) throw KeyRefusal(Reason.WrongSeal)
        return header + sealed
    }

    /** Null for one that cannot be read. */
    private fun headers(): List<Header?> = files().map { file ->
        try { header(Files.readAllBytes(file.toPath())) } catch (_: IOException) { null } catch (_: NewerFormException) { null }
    }

    /**
     * A key goes when no file names it, lost and unfinished ones too, and only while every header can be read. The newest goes as well: without its key nobody opens
     * what the disk may still hold of a deleted file.
     */
    private fun deleteUnusedKeys() {
        val headers = headers()
        if (headers.any { it == null }) return
        for (kind in SecretClass.entries) {
            val used = headers.mapNotNullTo(HashSet()) { header -> header!!.takeIf { it.kind == kind }?.number }
            for (number in keyNumbers(kind)) if (number !in used) keys.delete(keyName(kind, number))
        }
    }

    internal companion object {
        private val MARK = "PLSK".encodeToByteArray()
        private const val FORM = 1
        private const val SIZE = 32

        /** What a seal adds, its nonce and its tag. Less than that was never sealed, and a Keystore may give no reason for it. */
        private const val SEAL = 12 + 16

        /** What [prepareBytes] calls a file that is not whole yet. */
        private const val UNFINISHED = ".new"

        /** Behind it stands a number: a second one may be lost before the first is needed no more. */
        private const val LOST = ".lost"
        private val LOST_NAME = Regex("""(.+)\.lost(\d{1,6})""")
        private val NAME = Regex("""[a-z0-9-]+(\.[a-z0-9-]+)*(?<!\.lost\d{1,6})(?<!\.new)""")

        /** A file's name has 255 bytes at most, and one of ours goes up to that with its endings. */
        private const val NAME_LIMIT = 200
    }
}
