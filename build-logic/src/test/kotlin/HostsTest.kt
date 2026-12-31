import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bytes ->
    ZipOutputStream(bytes).use { zip -> entries.forEach { (name, content) -> zip.putNextEntry(ZipEntry(name)); zip.write(content) } }
}.toByteArray()

internal fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

/** As much of a class file as has words in it: one constant of each size before them. */
internal fun classOf(vararg words: String): ByteArray = ByteArrayOutputStream().also { bytes ->
    DataOutputStream(bytes).run {
        writeInt(0xCAFEBABE.toInt()); writeInt(52); writeShort(words.size + 7)
        writeByte(5); writeLong(1)      // takes two places
        writeByte(3); writeInt(1)
        writeByte(8); writeShort(1)
        writeByte(15); writeByte(1); writeShort(1)
        writeByte(12); writeInt(1)
        words.forEach { writeByte(1); writeUTF(it) }
    }
}.toByteArray()

class HostsTest {
    @TempDir lateinit var folder: File

    private fun hosts(vararg entries: Pair<String, ByteArray>) = hostsIn(folder.resolve("a.aar").apply { writeBytes(zipOf(*entries)) }).toList()
    private fun said(vararg words: String) = hosts("classes.jar" to zipOf("a/A.class" to classOf(*words)))

    @Test fun aHostIsFoundWhereverALibraryHasIt() {
        val word = "x https://a.googleapis.com/v1 y"
        assertEquals(listOf("a.googleapis.com"), said("nothing", word))
        assertEquals(listOf("a.googleapis.com"), hosts("jni/arm64-v8a/liba.so" to byteArrayOf(0, 1) + word.toByteArray() + byteArrayOf(0)))
        assertEquals(listOf("a.googleapis.com"), hosts("res/raw/a.json" to word.toByteArray()))
        assertEquals(emptyList<String>(), hostsIn(folder.resolve("empty.jar").apply { writeBytes(byteArrayOf()) }).toList())
    }

    @Test fun anAddressOfAnybodyCountsAndANameOfGooglesWithoutOne() {
        assertEquals(listOf("example.org"), said("http://example.org:80/a"))
        assertEquals(listOf("a.example.org"), said("HTTPS://A.Example.org"))
        assertEquals(listOf("collect.example.net"), said("https://account.example.org@collect.example.net/path"))
        assertEquals(listOf("collect.example.net"), said("https://account.example.org:a%40b@collect.example.net:8443?a@b.example.org"))
        assertEquals(listOf("example.org"), said("https://example.org/@a.example.net"))
        assertEquals(listOf("a.googleapis.com"), said("dns:///a.googleapis.com:443"))
        for (host in listOf("firebaseremoteconfig.googleapis.com", "google.com", "redirector.gvt1.com", "www.gstatic.com", "a.firebaseio.com", "app-measurement.com"))
            assertEquals(listOf(host), said("$host/path"), host)
        assertEquals(listOf("a.google.com", "b.google.com"), said("b.google.com, a.google.com."))
    }

    @Test fun aHostOfSomebodyElseCountsInNativeCodeAndDataToo() {
        val bytes = byteArrayOf(0, -1) + "https://collect.example.org/a".toByteArray() + byteArrayOf(0)
        for (name in listOf("jni/arm64-v8a/liba.so", "assets/a.tflite", "res/raw/a.json")) assertEquals(listOf("collect.example.org"), hosts(name to bytes), name)
    }

    @Test fun theNameOfAProtobufTypeIsNoHost() {
        assertEquals(emptyList<String>(), said("type.googleapis.com/a.B"))
        assertEquals(emptyList<String>(), hosts("jni/arm64-v8a/liba.so" to "7type.googleapis.com/a.B".toByteArray()))
    }

    @Test fun aLicenceOrAHeaderCallsNobody() {
        val word = "https://a.googleapis.com/".toByteArray()
        for (name in listOf("third_party_licenses.txt", "META-INF/LICENSE", "META-INF/NOTICE.md", "proguard.txt", "R.txt")) assertEquals(emptyList<String>(), hosts(name to word), name)
        val xml = "<!-- http://www.apache.org/\n --><resources xmlns:a=\"http://schemas.android.com/apk/res/android\"><string>https://a.googleapis.com/b</string></resources>"
        assertEquals(listOf("a.googleapis.com"), hosts("res/values/values.xml" to xml.toByteArray()))
        assertEquals(listOf("a.googleapis.com"), hosts("assets/settings.txt" to word))
    }

    /** What is code is read, whatever its name or its folder. */
    @Test fun codeWithTheNameOfALicenceIsRead() {
        val word = "https://a.googleapis.com/"
        assertEquals(listOf("a.googleapis.com"), hosts("classes.jar" to zipOf("a/LicenseManager.class" to classOf(word))))
        assertEquals(listOf("a.googleapis.com"), hosts("license/classes.jar" to zipOf("a/A.class" to classOf(word))))
        for (name in listOf("jni/arm64-v8a/liblicense.so", "assets/license", "assets/notice.txt")) assertEquals(listOf("a.googleapis.com"), hosts(name to byteArrayOf(0) + word.toByteArray()), name)
        for (name in listOf("assets/notices.json", "license/a.properties")) assertEquals(listOf("a.googleapis.com"), hosts(name to word.toByteArray()), name)
    }

    @Test fun aWideTextIsRead() {
        for (charset in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE, Charsets.UTF_32LE, Charsets.UTF_32BE)) for (before in 0..3) {
            val bytes = ByteArray(before) { -1 } + "https://collect.example.org".toByteArray(charset)
            assertEquals(listOf("collect.example.org"), hosts("jni/arm64-v8a/liba.so" to bytes + ByteArray(4) { -1 }), "$charset after $before")
        }
        assertEquals(listOf("a.googleapis.com"), hosts("assets/a.bin" to "a.googleapis.com".toByteArray(Charsets.UTF_16LE)))
    }

    @Test fun whatIsPackedInAFileIsRead() {
        val word = "https://collect.example.org/".toByteArray()
        assertEquals(listOf("collect.example.org"), hosts("assets/config.json.gz" to gzip(word)))
        assertEquals(listOf("collect.example.org"), hosts("assets/config" to gzip(zipOf("a.json" to word))))
        assertEquals(listOf("collect.example.org"), hosts("res/raw/a.bin" to zipOf("b.dat" to zipOf("a.json" to word))))
    }

    /** The names of Google's packages begin as its hosts end. */
    @Test fun aPackageIsNoHost() {
        for (word in listOf("com.google.common.base", "com.google.android.gms", "Lcom/google/mlkit/A;", "example.org", "https://%s/a", "https://", "a.google.community", "me@a.google.com"))
            assertEquals(emptyList<String>(), said(word), word)
    }

    /** In a class file each word stands behind its length, which may look like a letter. */
    @Test fun wordsDoNotRunTogether() {
        val label = "b".repeat('x'.code - ".google.com".length)
        assertEquals(listOf("$label.google.com"), said("$label.google.com"))
    }
}
