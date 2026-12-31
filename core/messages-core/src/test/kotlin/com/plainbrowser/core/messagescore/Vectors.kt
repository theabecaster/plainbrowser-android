package com.plainbrowser.core.messagescore

import java.io.File
import java.lang.management.ManagementFactory
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.function.ThrowingSupplier

// Reading what the pinned iPhone code wrote down (`contract/`). Strict on purpose: a missing file, a missing or doubled member, a member that
// no test reads and an empty list all fail. The reader of JSON here is not the one under test.

/** The bytes that [work] takes from the heap. It counts what is copied, however fast the machine is. */
fun allocated(work: () -> Unit): Long {
    val thread = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    val before = thread.currentThreadAllocatedBytes
    work()
    return thread.currentThreadAllocatedBytes - before
}

/** A file of `contract/vectors/messages/`. Every member but `_note` must be read by [use]. */
fun vectors(name: String, use: (Row) -> Unit) = contractFile("vectors/messages/$name", use)

/** A file that the server and the iPhone share, `contract/messages-fixtures/`. It is read in parts, by the steps they belong to. */
fun fixture(name: String): Row = Row.of(contractText("messages-fixtures/$name"), name)

/** The same as it is written. */
fun fixtureText(name: String): String = contractText("messages-fixtures/$name")

/** A file of `contract/vectors/messages/` that one test reads in part, and other steps read whole. */
fun fixtureOfVectors(name: String): Row = Row.of(contractText("vectors/messages/$name"), name)

private fun contractFile(path: String, use: (Row) -> Unit) {
    val file = Row.of(contractText(path), path)
    file.text("_note")
    use(file)
    file.done()
}

private fun contractText(path: String): String {
    val folder = System.getenv("CONTRACT_FILES") ?: "../../contract"
    val file = File(folder, path)
    check(file.isFile) { "${file.absolutePath} is not there" }
    return file.readText()
}

/** One object of such a file. It knows which members were read, and [done] fails when one was not. */
class Row private constructor(private val members: Map<String, Any?>, private val where: String) {
    private val read = HashSet<String>()

    fun has(name: String) = name in members

    private fun member(name: String): Any? {
        check(name in members) { "$where has no $name" }
        read += name
        return members[name]
    }

    fun isNull(name: String) = member(name) == null
    fun text(name: String): String = member(name) as? String ?: error("$where: $name is no text")
    fun textOrNull(name: String): String? = if (isNull(name)) null else text(name)
    fun on(name: String): Boolean = member(name) as? Boolean ?: error("$where: $name is no boolean")
    fun number(name: String): ULong = (member(name) as? Digits ?: error("$where: $name is no number")).text.toULong()
    fun int(name: String): Int = Math.toIntExact(number(name).toLong())
    fun hex(name: String): ByteArray = unhex(text(name))
    fun row(name: String): Row = of(member(name), "$where.$name")
    fun rowOrNull(name: String): Row? = if (isNull(name)) null else row(name)
    fun names(): Set<String> = members.keys
    fun texts(name: String): List<String> = list(name).map { it as String }
    fun numbers(name: String): List<ULong> = list(name).map { (it as Digits).text.toULong() }
    fun rows(name: String): List<Row> = list(name).mapIndexed { index, item -> of(item, "$where.$name[$index]") }
    fun raw(name: String): Any? = member(name)
    fun numberOrNull(name: String): ULong? = if (isNull(name)) null else number(name)

    /** Members that another test reads, or that are the exporter's own and say nothing about a phone. They still have to be there. */
    fun unused(vararg names: String) = names.forEach { raw(it) }
    private fun list(name: String): List<*> = member(name) as? List<*> ?: error("$where: $name is no list")

    /** Every row of a list, which must not be empty; [use] must read all of each. */
    fun each(name: String, use: (Row) -> Unit) {
        val rows = rows(name)
        assertTrue(rows.isNotEmpty(), "$where.$name is empty")
        for (row in rows) {
            use(row)
            row.done()
        }
    }

    fun done() = assertEquals(emptySet<String>(), members.keys - read, "$where has members that no test reads")

    override fun toString() = "$where $members"

    companion object {
        fun of(json: String, where: String): Row = of(TestJson(json).read(), where)

        @Suppress("UNCHECKED_CAST")
        private fun of(value: Any?, where: String): Row = Row(value as? Map<String, Any?> ?: error("$where is no object"), where)
    }
}

/** A number as it was written. */
class Digits(val text: String) {
    override fun toString() = text
}

private class TestJson(private val text: String) {
    private var at = 0

    fun read(): Any? = value().also { space(); check(at == text.length) { "bytes after the end" } }

    private fun value(): Any? {
        space()
        return when (val c = text[at]) {
            '{' -> LinkedHashMap<String, Any?>().also { all ->
                items('}') {
                    space()
                    val name = string()
                    space()
                    take(':')
                    check(name !in all) { "$name is there twice" }
                    all[name] = value()
                }
            }
            '[' -> ArrayList<Any?>().also { all -> items(']') { all += value() } }
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> {
                check(c == '-' || c in '0'..'9') { "no value at $at" }
                val start = at
                while (at < text.length && text[at] in "+-.eE0123456789") at++
                Digits(text.substring(start, at))
            }
        }
    }

    private fun items(end: Char, item: () -> Unit) {
        at++
        space()
        if (text[at] == end) { at++; return }
        while (true) {
            item()
            space()
            if (text[at] == end) { at++; return }
            take(',')
        }
    }

    private fun string(): String {
        take('"')
        val out = StringBuilder()
        while (true) {
            val c = text[at++]
            if (c == '"') return out.toString()
            if (c != '\\') { out.append(c); continue }
            when (val e = text[at++]) {
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> { out.append(text.substring(at, at + 4).toInt(16).toChar()); at += 4 }
                else -> { check(e in "\"\\/"); out.append(e) }
            }
        }
    }

    private fun word(word: String, value: Any?): Any? {
        check(text.startsWith(word, at))
        at += word.length
        return value
    }

    private fun take(c: Char) = check(text[at++] == c) { "$c expected before $at" }
    private fun space() { while (at < text.length && text[at] in " \t\r\n") at++ }
}

/** Bytes written as hex, read without the code under test. */
fun unhex(hex: String): ByteArray {
    check(hex.length % 2 == 0)
    return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

fun hexOf(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

/** A text given as its code points: `0061 1F600`. */
fun points(text: String): String = text.split(' ').filter { it.isNotEmpty() }.joinToString("") { Character.toString(it.toInt(16)) }
fun pointsOf(text: String): String = text.codePoints().toArray().joinToString(" ") { "%04X".format(it) }

/** What [work] gives. That it throws is a failed test here, not a fault of the test. */
fun <T> taken(message: String = "", work: () -> T): T = assertDoesNotThrow(ThrowingSupplier { work() }, message)

fun expect(holds: Boolean, message: String = "") = assertTrue(holds, message)
fun <T : Any> need(value: T?): T {
    assertTrue(value != null, "a value the test needs is missing")
    return checkNotNull(value)
}

/** The id with this byte sixteen times, as in the Swift tests. */
fun id(n: Int): ID16 = need(ID16.of(ByteArray(16) { n.toByte() }))
fun uuid(text: String): ID16 = need(ID16.parse(text))

fun refuses(error: CanonicalError, message: String = "", work: () -> Unit) =
    assertEquals(error, assertThrows<CanonicalException>(message) { work() }.error, message)

fun refuses(error: JSONError, message: String = "", work: () -> Unit) =
    assertEquals(error, assertThrows<JSONException>(message) { work() }.error, message)
