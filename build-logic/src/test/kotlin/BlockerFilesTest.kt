import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BlockerFilesTest {
    private val arm = "arm64-v8a/libplainblocker.so"
    private val intel = "x86_64/libplainblocker.so"
    private val files = setOf("network.engine", "pages.engine", "cookies.engine", "index.tsv", "easylist.txt", "easyprivacy.txt", "fanboy-cookiemonster.txt")

    @Test fun aWholeBuild() {
        assertEquals(emptyList<String>(), blockerFaults(isDebug = true, isWithout = false, setOf(arm, intel, "arm64-v8a/libother.so"), files + "composition.json", "linux"))
        assertEquals(emptyList<String>(), blockerFaults(isDebug = false, isWithout = false, setOf(arm), files, "mac"))
    }

    @Test fun eachFileIsMissed() {
        for (file in files) assertEquals(listOf("it has no assets/$file"), blockerFaults(isDebug = false, isWithout = false, setOf(arm), files - file, "mac"))
        assertEquals(listOf("it has no $intel"), blockerFaults(isDebug = true, isWithout = false, setOf(arm), files, "mac"))
        assertEquals(listOf("it has no $arm"), blockerFaults(isDebug = false, isWithout = false, setOf(intel), files, "mac"))
    }

    @Test fun onlyADebugBuildGoesWithout() {
        assertEquals(emptyList<String>(), blockerFaults(isDebug = true, isWithout = true, emptySet(), emptySet(), null))
        assertEquals(1, blockerFaults(isDebug = false, isWithout = true, setOf(arm), files, "mac").size)
    }

    /** What ships has the files of the computer that builds it. */
    @Test fun onlyADebugBuildTakesTheLinuxBoxs() {
        for (other in listOf("linux", null)) {
            assertEquals(emptyList<String>(), blockerFaults(isDebug = true, isWithout = false, setOf(arm, intel), files, other))
            assertEquals(true, "run engine/content-blocking/rust/build.sh" in blockerFaults(isDebug = false, isWithout = false, setOf(arm), files, other).single())
        }
        assertEquals(emptyList<String>(), blockerFaults(isDebug = false, isWithout = false, setOf(arm), files, "linux", wanted = "linux"))
        assertEquals(1, blockerFaults(isDebug = false, isWithout = false, setOf(arm), files, "mac", wanted = "linux").size)
    }
}
