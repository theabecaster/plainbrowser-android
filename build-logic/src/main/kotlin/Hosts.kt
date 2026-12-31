import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Any address, and Google's own hosts also without one. A package such as com.google.common only begins like a host. What stands before an @ is a name, not the host. */
private val address = Regex("""https?://(?:[^\x00-\x20\x7f-\uffff/?#"'<>\\]*@)?([a-z0-9-]+(?:\.[a-z0-9-]+)+)""", RegexOption.IGNORE_CASE)
private val googles = Regex(
    """(?:(?<![\w.@/-])|(?<=dns:///))(?:[a-z0-9-]+\.)*(?:googleapis|google|gstatic|gvt1|gvt2|googleusercontent|google-analytics|googletagmanager|googleadservices|doubleclick|app-measurement|firebaseio|firebaseapp|crashlytics)\.(?:com|net)(?![\w-]|\.\w)""",
    RegexOption.IGNORE_CASE,
)

/** Nobody calls the addresses in a licence, nor those in what Android's build tools and R8 read. Only a text can be one: a file with a zero in it is read. */
private val texts = Regex("""(?:^|/)(?:(?=[^/]*(?:licen[cs]e|notice))(?:[^/.]*|[^/]*\.(?:txt|md|html?))|(?:proguard|R|public)\.txt)$""", RegexOption.IGNORE_CASE)
private val comment = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)

/**
 * The hosts that a JAR or an AAR names, in its classes, native code and files, and in what is packed inside those. One that the code puts together from
 * pieces does not show, such as that of `transport-backend-cct`: what is really asked, only a look at the traffic says.
 * Fails on a library that is packed deeper than [deepest] or holds more than [largest] bytes: nobody would know what is in the rest.
 */
fun hostsIn(library: File, largest: Int = 512 shl 20, deepest: Int = 5): Set<String> {
    val found = sortedSetOf<String>()
    var left = largest
    fun InputStream.all(): ByteArray = readNBytes(left + 1).also {
        left -= it.size
        if (left < 0) error("${library.name} holds more than $largest bytes, so nobody knows all its hosts")
    }
    fun read(name: String, bytes: ByteArray, depth: Int) {
        if (depth > deepest) error("${library.name}: $name is packed more than $deepest deep, so nobody knows its hosts")
        when {
            bytes.beginsWith(0x50, 0x4B, 3, 4) -> ZipInputStream(bytes.inputStream()).let { zip ->
                generateSequence { zip.nextEntry }.forEach { read(it.name, zip.all(), depth + 1) }
            }
            bytes.beginsWith(0x1F, 0x8B, 8) -> read(name, GZIPInputStream(bytes.inputStream()).all(), depth + 1)
            bytes.beginsWith(0xCA, 0xFE, 0xBA, 0xBE) && name.endsWith(".class") -> words(DataInputStream(bytes.inputStream())).forEach { look(it, found) }
            0.toByte() in bytes -> for (step in listOf(1, 2, 4)) look(letters(bytes, step), found)
            texts.containsMatchIn(name) -> Unit
            name.endsWith(".xml") -> look(bytes.decodeToString().replace(comment, ""), found)
            else -> look(bytes.toString(Charsets.ISO_8859_1), found)
        }
    }
    read(library.name, library.readBytes(), 0)
    return found
}

private fun ByteArray.beginsWith(vararg first: Int) = size >= first.size && first.indices.all { this[it] == first[it].toByte() }

/** The text in [bytes] when a letter takes [step] of them, 1, 2 (UTF-16) or 4 (UTF-32), in either order and from any byte on. */
private fun letters(bytes: ByteArray, step: Int): String {
    if (step == 1) return bytes.toString(Charsets.ISO_8859_1)
    fun areZero(from: Int): Boolean { for (at in from until from + step - 1) if (at in bytes.indices && bytes[at] != 0.toByte()) return false; return true }
    return buildString {
        for (start in 0 until step) {
            for (at in start until bytes.size step step) {
                if (bytes[at] in 0x20..0x7E && (areZero(at + 1) || areZero(at - step + 1))) append(bytes[at].toInt().toChar()) else if (isNotEmpty() && last() != '\n') append('\n')
            }
            append('\n')
        }
    }
}

private fun look(text: String, found: MutableSet<String>) {
    address.findAll(text).map { it.groupValues[1].lowercase() }.filterTo(found) { it != "schemas.android.com" }
    // type.googleapis.com names a protobuf type and is never called; in native code the byte before it can look like a part of it.
    googles.findAll(text).map { it.value.lowercase() }.filterNotTo(found) { it.endsWith("type.googleapis.com") }
}

/** The words in a class file's constant pool (JVM specification, 4.4). */
private fun words(file: DataInputStream): List<String> = buildList {
    file.readInt(); file.readInt()
    val end = file.readUnsignedShort()
    var at = 1
    while (at < end) {
        val tag = file.readUnsignedByte()
        when (tag) {
            1 -> add(file.readUTF())
            3, 4, 9, 10, 11, 12, 17, 18 -> file.readInt()
            5, 6 -> file.readLong()
            7, 8, 16, 19, 20 -> file.readUnsignedShort()
            15 -> { file.readUnsignedByte(); file.readUnsignedShort() }
            else -> error("a class file with an unknown constant: $tag")
        }
        at += if (tag == 5 || tag == 6) 2 else 1     // a long or a double takes two places
    }
}
