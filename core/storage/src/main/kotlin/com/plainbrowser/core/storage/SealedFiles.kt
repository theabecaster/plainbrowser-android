package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.deleteForGood
import com.plainbrowser.core.browsercore.replaceBytes
import com.plainbrowser.core.storage.KeyRefusal.Reason
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Files that nobody reads without this phone's Keystore: one folder of them, of one [kind] (docs/plan/04, D3).
 *
 * A file is a header, which can be read by everybody, and its content, sealed with AES-256-GCM under a *file key*. The header holds that key as the
 * Keystore's *wrapping key* sealed it, and the number of the wrapping key. Header, kind and the file's name are bound to the content: a file under another
 * name does not open.
 *
 * ```
 * "PLSF"  form (1 byte)  number of the wrapping key (4)  length (2) and bytes of the sealed file key  |  nonce (12)  content and its tag
 * ```
 *
 * A wrapping key works only while the phone is unlocked, and files are written as Plain leaves the front. So a file key is unwrapped once and stays in
 * this process's memory, where it seals every later write. It is in no log, no text of an error and no saved state; a full copy of the memory holds it,
 * beside the tabs themselves.
 *
 * "Not now", "this file does not answer", "lost" and "absent" are four answers, and only the last two let anybody write where the file was. A key that
 * cannot be used leads to one with the next number, never to a new one of its name.
 */
class SealedFiles(
    private val kind: String,
    private val keys: WrappingKeys,
    private val losses: KeyLosses,
    /** Before the name of each key: [com.plainbrowser.core.browsercore.TestIsolation.storeName] in an isolated run. */
    keyNames: String = "plain",
    /** In bytes. A larger file is damaged, and nobody reads it into memory. A later Plain that writes larger ones says so in the header. */
    private val largest: Long = Long.MAX_VALUE,
    private val on: CoroutineDispatcher = Dispatchers.IO,
    /** Theirs alone. Asked off the main thread. */
    private val folder: () -> File,
) {
    sealed interface Answer<out T> {
        class Present<T>(val content: T) : Answer<T>

        /** There is no such file. */
        data object Absent : Answer<Nothing>

        /** The phone is locked, or its Keystore does nothing for anybody. All of it will be asked again. */
        data object NotNow : Answer<Nothing>

        /** The Keystore works, and this file does not open. It stays as it is. */
        data object Refused : Answer<Nothing>

        /** As [Refused], and it will be the same as long as this process lives: nothing is won by another question. Only for who does not lose with the key. */
        data object Shut : Answer<Nothing>

        /** It was the same at an earlier start, and nothing can bring it back. It is deleted. */
        data object Lost : Answer<Nothing>
    }

    /** The file is there and was not read: nothing may take its place. */
    class UnreadException : IOException()

    private class FileKey(val number: Int, val wrapped: ByteArray, val secret: SecretKeySpec)

    private class Header(val number: Int, val wrapped: ByteArray, val size: Int)

    /** Whether the Keystore works, asked at most once in one operation. */
    private inner class Check {
        private val works by lazy { keys.canMakeAndUse(prefix + CHECK) }
        val holds get() = keys.isPhoneUnlocked && works
    }

    private val prefix = "$keyNames.$kind."
    private val random = SecureRandom()

    /** So long a content fits in the [largest] file, with room for its header. */
    internal val room get() = largest - MOST_OF_A_HEADER

    /** One operation at a time. It guards what follows. */
    private val turn = Mutex()

    /** The file keys of this process, by their sealed form. */
    private val opened = HashMap<ByteBuffer, FileKey>()

    /** The number of the newest wrapping key as this process first saw it. An older one opens what it sealed, and seals nothing more. */
    private val newest by lazy { try { keyNumbers().maxOrNull() } catch (_: KeyRefusal) { null } }

    /** The one for writing. */
    private var current: FileKey? = null

    /** The files that this process has read or written, or found absent. */
    private val known = HashSet<String>()

    private suspend fun <T> inTurn(work: () -> T): T = withContext(on) { turn.withLock { work() } }

    /** Reads several files in one turn. */
    internal suspend fun names(): List<String> = inTurn(::fileNames)

    /**
     * [decode] makes something of the content: null when it is damaged. It may throw [NewerFormException]. [losesWithKey]: a file whose key is gone for good is lost as
     * one that is damaged. Without that it stays, and [Answer.Shut] says so.
     */
    internal suspend fun <T : Any> read(name: String, losesWithKey: Boolean = true, decode: (ByteArray) -> T?): Answer<T> = inTurn { read(name, Check(), losesWithKey, decode) }

    /** Reads [name], and writes what [change] makes of it. Null: nothing changes. The answer is what was read. Throws when it cannot be written. */
    internal suspend fun <T : Any> rewrite(names: List<String>, decode: (ByteArray) -> T?, change: (String, T) -> ByteArray?): List<Answer<T>> {
        // The Keystore is asked once for all of them, and other callers get their turn in between.
        val check = Check()
        return names.map { name ->
            inTurn {
                read(name, check, losesWithKey = true, decode).also { answer -> if (answer is Answer.Present) change(name, answer.content)?.let { write(name, it) } }
            }
        }
    }

    /**
     * [content] is in the file and on the disk when this returns, or the file is as it was and this throws. [UnreadException]: it holds something that this
     * process has not read. [replacesUnread]: the person has left what it held behind.
     */
    internal suspend fun write(name: String, content: ByteArray, replacesUnread: Boolean = false) = inTurn {
        if (!replacesUnread && name !in known && !Files.notExists(file(name).toPath())) throw UnreadException()
        write(name, content)
    }

    internal suspend fun delete(name: String) = inTurn {
        file(name).deleteForGood()
        known += name
        losses.forget(item(name))
    }

    /** Gets a key ready while the phone is unlocked, so that a write after it was locked needs none. */
    internal suspend fun prepare() = inTurn { val _ = current ?: newFileKey().also { current = it } }

    /**
     * Once at a start: takes away what a write that was cut short left, then the keys that no file names. A file whose header cannot be read may name any
     * of them, and then all stay. So does the newest one.
     */
    internal suspend fun tidy() {
        removeUnfinished()
        inTurn { deleteUnusedKeys() }
    }

    internal suspend fun removeUnfinished() = inTurn { for (file in files()) if (file.name.endsWith(UNFINISHED)) file.deleteForGood() }

    private fun file(name: String) = folder().resolve(name)
    private fun item(name: String) = "$kind/$name"
    private fun files(): List<File> {
        val folder = folder()
        if (Files.notExists(folder.toPath())) return emptyList()
        return folder.listFiles()?.toList() ?: throw IOException("a folder that cannot be read")
    }

    private fun fileNames() = files().map { it.name }.filterNot { it.endsWith(UNFINISHED) }

    // Reading

    /**
     * What locks or fails for a moment says nothing about a file. So nothing it says of one that does not open counts unless the phone was unlocked before it
     * was asked, the Keystore works now, and a second question has the same answer.
     */
    private fun <T : Any> read(name: String, check: Check, losesWithKey: Boolean, decode: (ByteArray) -> T?): Answer<T> {
        val wasUnlocked = keys.isPhoneUnlocked
        val first = look(name, decode)
        if (first !is Look.Fails) return first.answer(name)
        if (!wasUnlocked || !check.holds) return Answer.NotNow
        val second = look(name, decode)
        if (second !is Look.Fails) return second.answer(name)
        if (!check.holds) return Answer.NotNow
        if (!first.isFirm || !second.isFirm || first.loss != second.loss) return Answer.Refused
        val answer = if (first.loss == null || first.isKeys && !losesWithKey) Answer.Refused else damaged(name, first.loss)
        return if (answer == Answer.Refused && !losesWithKey) Answer.Shut else answer
    }

    /** One question. */
    private sealed interface Look<out T> {
        class Holds<T>(val content: T) : Look<T>
        data object None : Look<Nothing>

        /** [loss]: why nothing can bring it back, if that is so. [isKeys]: the Keystore says so, and not the file. [isFirm]: a later question has the same answer. */
        class Fails(val loss: String?, val isKeys: Boolean = false, val isFirm: Boolean = loss != null) : Look<Nothing>
    }

    private fun <T : Any> look(name: String, decode: (ByteArray) -> T?): Look<T> = try {
        val path = file(name).toPath()
        if (Files.size(path) > largest) Look.Fails("size").also { val _ = headerOf(path.toFile()) } else open(name, Files.readAllBytes(path))?.let(decode)?.let { Look.Holds(it) } ?: Look.Fails("content")
    } catch (_: NoSuchFileException) {
        Look.None
    } catch (_: IOException) {
        Look.Fails(null)
    } catch (_: NewerFormException) {
        Look.Fails(null, isFirm = true)
    } catch (refusal: KeyRefusal) {
        Look.Fails(refusal.reason.takeIf { it != Reason.NotNow }?.name, isKeys = refusal.reason != Reason.WrongSeal)
    }

    private fun <T> Look<T>.answer(name: String): Answer<T> = when (this) {
        is Look.Holds -> Answer.Present(content).also { seen(name) }
        Look.None -> absent(name)
        is Look.Fails -> Answer.NotNow
    }

    private fun absent(name: String): Answer<Nothing> = Answer.Absent.also { seen(name) }

    private fun seen(name: String) {
        known += name
        losses.forget(item(name))
    }

    private fun damaged(name: String, reason: String): Answer<Nothing> {
        if (!losses.wasSeenBefore(item(name), reason)) return Answer.Refused
        try {
            file(name).deleteForGood()
        } catch (_: IOException) {
            return Answer.Refused
        }
        seen(name)
        // At the next start, if not now.
        val _ = runCatching { deleteUnusedKeys() }
        return Answer.Lost
    }

    /** Null when the file is damaged. */
    private fun open(name: String, bytes: ByteArray): ByteArray? {
        val header = header(bytes) ?: return null
        val wrapped = ByteBuffer.wrap(header.wrapped)
        val key = opened[wrapped] ?: run {
            val secret = keys.open(keyName(header.number), header.wrapped, bound(header.number))
            // The seal was right, and this is not what was sealed: the Keystore's fault.
            if (secret.size != KEY) throw KeyRefusal(Reason.NotNow)
            FileKey(header.number, header.wrapped, SecretKeySpec(secret, "AES")).also { secret.fill(0) }
        }
        val from = header.size
        if (bytes.size < from + NONCE + TAG) return null
        val content = try {
            cipher(Cipher.DECRYPT_MODE, key, bytes.copyOfRange(from, from + NONCE), name, bytes.copyOf(from)).doFinal(bytes, from + NONCE, bytes.size - from - NONCE)
        } catch (_: GeneralSecurityException) {
            return null
        }
        // It counts from here on: a wrong key that the Keystore gave once is asked for anew, and shuts no other file.
        opened[wrapped] = key
        if (current == null && key.number == newest) current = key
        return content
    }

    /** Null when it is damaged. */
    private fun header(bytes: ByteArray): Header? {
        val data = DataInputStream(ByteArrayInputStream(bytes))
        if (bytes.size < MARK.size + 7 || !bytes.copyOf(MARK.size).contentEquals(MARK)) return null
        val _ = data.skipBytes(MARK.size)
        val form = data.readUnsignedByte()
        if (form > FORM) throw NewerFormException()
        val number = data.readInt()
        val size = data.readUnsignedShort()
        if (form != FORM || number < 1 || size == 0 || data.available() < size) return null
        val wrapped = ByteArray(size).also(data::readFully)
        return Header(number, wrapped, MARK.size + 7 + size)
    }

    // Writing

    private fun write(name: String, content: ByteArray) {
        val key = current ?: newFileKey().also { current = it }
        val header = ByteBuffer.allocate(MARK.size + 7 + key.wrapped.size).put(MARK).put(FORM.toByte()).putInt(key.number).putShort(key.wrapped.size.toShort()).put(key.wrapped).array()
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        val sealed = cipher(Cipher.ENCRYPT_MODE, key, nonce, name, header).doFinal(content)
        file(name).replaceBytes(header + nonce + sealed)
        known += name
        losses.forget(item(name))
    }

    private fun cipher(mode: Int, key: FileKey, nonce: ByteArray, name: String, header: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key.secret, GCMParameterSpec(TAG * 8, nonce))
        updateAAD(header)
        updateAAD(item(name).encodeToByteArray())
    }

    // Keys

    private fun keyName(number: Int) = prefix + number
    private fun bound(number: Int) = keyName(number).encodeToByteArray()
    private fun keyNumbers() = keys.names().mapNotNull { name -> name.removePrefix(prefix).toIntOrNull()?.takeIf { it > 0 && keyName(it) == name } }

    /** Under the newest wrapping key. If that one alone does nothing any more, or there is none, under a new one with the next number. */
    private fun newFileKey(): FileKey {
        val numbers = keyNumbers()
        val secret = ByteArray(KEY).also(random::nextBytes)
        try {
            val newest = numbers.maxOrNull()
            if (newest != null) try {
                return fileKey(newest, secret)
            } catch (refusal: KeyRefusal) {
                if (!Check().holds) throw refusal
            }
            // Not one that a file names: its key is gone, and with another key of that number it would seem to be sealed wrongly. Only that one number is
            // left out, for anybody who can write a file can put any number there.
            val named = headers().mapNotNullTo(HashSet()) { it?.number }
            var next = (newest ?: 0) + 1
            while (next in named) next += 1
            keys.make(keyName(next))
            return fileKey(next, secret)
        } finally {
            secret.fill(0)
        }
    }

    /** A key counts only when it has opened what it sealed. */
    private fun fileKey(number: Int, secret: ByteArray): FileKey {
        val wrapped = keys.seal(keyName(number), secret, bound(number))
        if (!keys.open(keyName(number), wrapped, bound(number)).contentEquals(secret)) throw KeyRefusal(Reason.WrongSeal)
        return FileKey(number, wrapped, SecretKeySpec(secret, "AES")).also { opened[ByteBuffer.wrap(wrapped)] = it }
    }

    /** Null for one that cannot be read. */
    private fun headers(): List<Header?> = files().map { file ->
        try { headerOf(file) } catch (_: IOException) { null } catch (_: NewerFormException) { null }
    }

    private fun headerOf(file: File): Header? = DataInputStream(file.inputStream()).use { header(headOf(it)) }

    /** No more of the file than that. */
    private fun headOf(file: DataInputStream): ByteArray {
        val start = ByteArray(MARK.size + 7).also(file::readFully)
        return start + ByteArray(ByteBuffer.wrap(start).getShort(MARK.size + 5).toUShort().toInt()).also(file::readFully)
    }

    private fun deleteUnusedKeys() {
        val headers = headers()
        if (headers.any { it == null }) return
        val used = headers.mapTo(HashSet()) { it!!.number }
        opened.values.mapTo(used) { it.number }
        val numbers = keyNumbers()
        for (number in numbers) if (number !in used && number != numbers.max()) keys.delete(keyName(number))
    }

    internal companion object {
        private val MARK = "PLSF".encodeToByteArray()
        private const val FORM = 1
        private const val KEY = 32
        private const val NONCE = 12
        private const val TAG = 16
        private const val CHECK = "check"

        /** With the nonce and the tag. A Keystore seals a file key in some dozen bytes. */
        private const val MOST_OF_A_HEADER = 1024

        /** What [prepareBytes] calls a file that is not whole yet. */
        const val UNFINISHED = ".new"
    }
}
