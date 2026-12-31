package sp2

/**
 * 32 secret bytes: a private key, a seed or a pre-shared secret. It shows its content to no one by accident: `toString` names only
 * the type, two of them are never equal unless they are the same object, and there is no copy and no getter. [close] clears it, and
 * then every [read] throws. Clearing and reading wait for each other, so no work goes on with a key that is half zero.
 *
 * It clears its own array only. What a reader copies is the reader's, and the garbage collector may have left older copies.
 */
class Secret private constructor(private val value: ByteArray) : AutoCloseable {
    private var cleared = false

    /** Lends the bytes. They must not be kept, and not be changed. */
    @Synchronized fun <T> read(use: (ByteArray) -> T): T {
        check(!cleared) { "the secret is cleared" }
        return use(value)
    }

    @Synchronized override fun close() {
        cleared = true
        value.fill(0)
    }

    override fun toString() = "Secret"

    companion object {
        const val SIZE = 32

        /** Takes the array over: nobody else may use it after this. An array of another length is cleared and refused. */
        fun owning(raw: ByteArray): Secret {
            if (raw.size != SIZE) {
                raw.fill(0)
                throw IllegalArgumentException("a secret has $SIZE bytes")
            }
            return Secret(raw)
        }

        /** The caller keeps its array, and clears it. */
        fun copyOf(raw: ByteArray): Secret = owning(raw.clone())
    }
}
