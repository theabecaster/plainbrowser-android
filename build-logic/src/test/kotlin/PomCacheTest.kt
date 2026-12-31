import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PomCacheTest {
    @TempDir lateinit var folder: File

    /** Eight modules ask at once for three libraries that take their licence from one parent. */
    @Test fun parallelCallersReadEachPomOnceAndSeeTheParent() {
        val children = (1..3).map { "org.example:child$it:1" }
        val parent = "org.example:parent:1"
        val licence = "<licenses><license><name>MIT</name></license></licenses>"
        val link = "<parent><groupId>org.example</groupId><artifactId>parent</artifactId><version>1</version></parent>"
        fun file(id: String) = folder.resolve(id.replace(':', '_'))
        children.forEach { file(it).writeText("<project>$link</project>") }
        file(parent).writeText("<project>$licence</project>")

        val fetched = ConcurrentLinkedQueue<String>()
        val cache = PomCache()
        val callers = 8
        val ready = CountDownLatch(callers)
        val pool = Executors.newFixedThreadPool(callers)
        try {
            val found = (1..callers).map {
                pool.submit<List<List<String>>> {
                    ready.countDown()
                    ready.await()
                    children.map { child ->
                        cache.licenses(child) { id ->
                            fetched += id
                            Thread.sleep(50) // long enough for the others to ask meanwhile
                            file(id)
                        }
                    }
                }
            }.map { it.get(30, TimeUnit.SECONDS) }
            assertEquals(List(callers) { List(3) { listOf("MIT|") } }, found)
            assertEquals((children + parent).sorted(), fetched.sorted())
        } finally {
            pool.shutdownNow()
        }
    }
}
