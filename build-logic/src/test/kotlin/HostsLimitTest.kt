import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** What [hostsIn] cannot read to its end is a fault, never a library without hosts. */
class HostsLimitTest {
    @TempDir lateinit var folder: File
    private val word = "https://a.example.org/".toByteArray()

    private fun hosts(bytes: ByteArray, largest: Int = 1000, deepest: Int = 5) = hostsIn(folder.resolve("a.aar").apply { writeBytes(bytes) }, largest, deepest).toList()
    private fun fails(says: String, block: () -> Unit) = assertEquals(true, says in assertThrows(IllegalStateException::class.java) { block() }.message!!)

    @Test fun tooDeepFails() {
        val three = zipOf("a.jar" to zipOf("b.gz" to gzip(word)))
        assertEquals(listOf("a.example.org"), hosts(three, deepest = 3))
        fails("b.gz is packed more than 2 deep") { hosts(three, deepest = 2) }
    }

    /** All that comes out counts, however it is shared out. */
    @Test fun tooMuchFails() {
        assertEquals(listOf("a.example.org"), hosts(zipOf("a" to ByteArray(978), "b" to word)))
        fails("a.aar holds more than 1000 bytes") { hosts(zipOf("a" to ByteArray(979), "b" to word)) }
        fails("a.aar holds more than 1000 bytes") { hosts(zipOf("a.gz" to gzip(ByteArray(100_000)))) }
    }
}
