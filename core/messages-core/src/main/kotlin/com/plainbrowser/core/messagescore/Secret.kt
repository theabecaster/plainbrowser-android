package com.plainbrowser.core.messagescore

/**
 * 32 secret bytes: a private key, a seed or a pre-shared secret. It shows its content to no one by accident: `toString` names only
 * the type, two of them are never equal unless they are the same object, and there is no copy and no getter. [close] clears it, and
 * then every [read] throws. Clearing and reading wait for each other, so no work goes on with a key that is half zero. A [close] inside a
 * read is a mistake of ours: it throws, no new read begins, and the bytes are cleared when the outermost read ends, however it ends.
 *
 * It clears its own array only. What a reader copies is the reader's, and the garbage collector may have left older copies.
 */
class Secret private constructor(private val value: ByteArray) : AutoCloseable {
    private var closed = false
    private var readers = 0

    /** Lends the bytes. They must not be kept, and not be changed. A secret that is cleared is a mistake of the caller, no refusal. */
    @Synchronized fun <T> read(use: (ByteArray) -> T): T {
        check(!closed) { "the secret is cleared" }
        readers++
        try {
            return use(value)
        } finally {
            if (--readers == 0 && closed) value.fill(0)
        }
    }

    @Synchronized override fun close() {
        closed = true
        check(readers == 0) { "the secret is closed while it is read" }
        value.fill(0)
    }

    override fun toString(): String = javaClass.simpleName

    companion object {
        const val SIZE = 32

        /** Takes the array over: nobody else may use it after this. An array of another length is cleared and refused. */
        fun owning(raw: ByteArray): Secret {
            if (raw.size != SIZE) {
                raw.fill(0)
                throw CanonicalException(CanonicalError.BadLength)
            }
            return Secret(raw)
        }

        /** The caller keeps its array, and clears it. */
        fun copyOf(raw: ByteArray): Secret = owning(raw.clone())

        fun random(): Secret = Secret(ByteArray(SIZE).also(secureRandom::nextBytes))
    }
}
