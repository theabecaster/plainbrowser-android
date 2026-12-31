package com.plainbrowser.engine.contentblocking

import com.plainbrowser.core.browsercore.JsonText
import java.io.File
import java.util.regex.Pattern
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Held to `java.util.regex`, which reads the same expressions and has no end of its own. */
class AddressExpressionTests {
    private val host = "^[^:]+://+([^:/]+\\.)?"

    private fun same(expression: String, address: String): Boolean {
        val theirs = Pattern.compile(expression, Pattern.CASE_INSENSITIVE).matcher(address).find()
        assertEquals(theirs, checkNotNull(AddressExpression.of(expression)) { expression }.isIn(address), "$expression in $address")
        return theirs
    }

    @Test fun `each sign`() {
        val expressions = listOf(
            "ab", "a\\.b", "a[/:]", "a[/:&?]b", "a.*b", "a.*b.*a", "ab$", "a.*ab$", "^a", "^ab$", "^a.*b", "^.*b$", ".*", "a.*", "a.*$", ".*.*a", "\\$", "a\\$", "$", "^",
            "${host}b", "${host}a\\.b", "${host}a\\.b$", "${host}b[/:]", "${host}b.*a", "${host}b.*a$", "${host}a\\.b\\/a", "${host}b.*\\/b.*a", host,
        )
        val random = Random(7)
        // Chance seldom writes these.
        val seldom = listOf("a://a.b", "a://b.a.b", "a://a.b/a", "A://B.A.B/A", "a:///a.b", "a://ba.b", "a://.a.b", "a://b/b/ba")
        val addresses = seldom + List(10_000) { n -> (if (n % 3 == 0) "" else "a://") + CharArray(random.nextInt(12)) { "abAB./:&?$".random(random) }.concatToString() }
        for (expression in expressions) {
            val found = addresses.count { same(expression, it) }
            assertTrue(found > 0, "$expression is in none")
        }
    }

    @Test fun `what is not of the index cannot be read`() {
        for (text in listOf("a.b", "a+", "a?", "(a)", "a|b", "a{2}", "[", "[a", "[]a", "[^a]", "[a-c]", "[a&&b]", "[\\d]", "\\d", "a\\", "a^", "a\$b", "*", "a]")) assertNull(AddressExpression.of(text), text)
    }

    /** Every one that the app ships, over an address made from it, and that address with one letter less or in capitals. */
    @Test fun `all that the index has`() {
        val folder = File("../../contract/blocklists")
        val rules = folder.resolve(TrackerJudge.TRACKERS).readLines().filter { !it.startsWith("#") }.map { it.split('\t') }.filter { it.size > 2 }
        val filters = (JsonText(folder.resolve(TrackerJudge.EXCEPTIONS).readText()).read() as List<*>).map { (it as Map<*, *>)["filter"] as String }
        assertTrue(rules.size > 10_000 && filters.size > 1_000)
        for ((domain, rest) in rules.map { it[0] to it[2] }) assertNotNull(AddressExpression.of(domain, rest))
        var found = 0
        for (expression in rules.map { "$host${it[0].replace(".", "\\.")}${it[2]}" } + filters) {
            val behind = expression.removePrefix(host)
            val text = behind.removePrefix("^").removeSuffix("$").replace(".*", "x/y").replace(Regex("\\[(.)[^]]*]"), "$1").replace("\\", "")
            val address = if (behind.length < expression.length) "https://www.$text" else if (expression.startsWith("^")) text else "https://a.example/$text"
            for (one in listOf(address, address.uppercase(), address.dropLast(1), address + "z", address.replaceFirst("www.", "x"))) if (same(expression, one)) found++
        }
        assertTrue(found > 2 * (rules.size + filters.size), "$found")
    }
}
