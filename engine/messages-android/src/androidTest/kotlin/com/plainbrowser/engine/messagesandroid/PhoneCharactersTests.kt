package com.plainbrowser.engine.messagesandroid

import android.icu.lang.UCharacter
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.messagescore.IPhoneEmoji
import com.plainbrowser.core.messagescore.MessageText
import com.plainbrowser.core.messagescore.PhoneOfUnicode
import com.plainbrowser.core.messagescore.ReactionEmoji
import com.plainbrowser.core.messagescore.ReportNote
import com.plainbrowser.core.messagescore.ShownName
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The text rules of Messages with the tables of the phone itself: the vectors the JVM tests read (they read them strictly, so this does not),
 * and the tables the JVM tests stand on, character by character.
 */
@RunWith(AndroidJUnit4::class)
class PhoneCharactersTests {
    private val unicode = UCharacter.getUnicodeVersion()
    private val rule = ReactionEmoji(PhoneCharacters)
    private val vectors by lazy {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        JSONObject(assets.open("text-rules.json").use { it.readBytes().decodeToString() })
    }

    private fun each(name: String, use: (JSONObject) -> Unit) {
        val rows = vectors.getJSONArray(name)
        assertTrue("$name is empty", rows.length() > 0)
        for (i in 0..<rows.length()) use(rows.getJSONObject(i))
    }

    private fun points(text: String) = text.split(' ').filter { it.isNotEmpty() }.joinToString("") { String(Character.toChars(it.toInt(16))) }
    private fun pointsOf(text: String) = text.codePoints().toArray().joinToString(" ") { "%04X".format(it) }
    private fun JSONObject.pointsOrNull(name: String) = if (isNull(name)) null else points(getString(name))

    /** A line for whoever runs this. */
    private fun say(line: String) = InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("plain", line) })

    @Test fun everyTextIsJudgedAsTheIPhoneJudgesIt() {
        each("sanitized") {
            val clean = MessageText.sanitized(points(it.getString("text")))
            assertEquals("$it", it.getString("is"), pointsOf(clean))
            assertEquals("$it", it.getInt("scalars"), clean.codePointCount(0, clean.length))
        }
        each("mentions") {
            assertEquals("$it", it.getBoolean("is"), MessageText.mentions(points(it.getString("handle")), points(it.getString("text"))))
        }
        each("report_notes") { assertEquals("$it", it.getString("is"), pointsOf(ReportNote.normalized(points(it.getString("note"))))) }
        each("shown_names") {
            assertEquals("$it", it.getString("is"), pointsOf(ShownName.of(it.pointsOrNull("name"), points(it.getString("handle")))))
        }
        each("reactions") { assertEquals("$it", it.pointsOrNull("is"), rule.single(points(it.getString("text")))) }
    }

    /** The table of the JVM tests is that of the phone: every character, for the version of Unicode that this phone has. */
    @Test fun thisPhoneKnowsTheEmojiOfItsVersion() {
        say("Android ${android.os.Build.VERSION.SDK_INT}, Unicode $unicode")
        assertTrue("Unicode $unicode: PhoneTables.kt needs to know it", unicode.major in 15..17)
        val expected = PhoneOfUnicode(unicode.major)
        val emoji = ArrayList<String>()
        val bases = ArrayList<String>()
        for (scalar in 0..0x10FFFF) {
            if (PhoneCharacters.isEmoji(scalar) != expected.isEmoji(scalar)) emoji += "%X".format(scalar)
            if (PhoneCharacters.isModifierBase(scalar) != expected.isModifierBase(scalar)) bases += "%X".format(scalar)
        }
        assertEquals("emoji", emptyList<String>(), emoji)
        assertEquals("takes a tone", emptyList<String>(), bases)
    }

    /** Where emoji live: whatever this phone knows the iPhone knows, and what only the iPhone knows is an emoji of a later version or no emoji. */
    @Test fun whatThisPhoneDoesNotKnowIsNewer() {
        val expected = PhoneOfUnicode(unicode.major)
        val newer = ArrayList<String>()
        for (scalar in 0x1F000..0x1FAFF) {
            val name = "%X".format(scalar)
            if (PhoneCharacters.isAssigned(scalar)) {
                assertTrue(name, IPhoneEmoji.isAssigned(scalar))
            } else if (IPhoneEmoji.isAssigned(scalar)) {
                newer += name
                assertTrue(name, !expected.isEmoji(scalar))
            }
        }
        say("${newer.size} characters of the iPhone's are not on this phone${if (newer.isEmpty()) "" else ": $newer"}")
        if (unicode.major == 17) assertEquals(emptyList<String>(), newer)
    }

    @Test fun eachVersionOfUnicodeSendsWhatItKnowsAndTakesWhatIsNewer() {
        val tone = points("1F3FD")
        for ((point, since) in listOf("1FAE9" to 16, "1FAEA" to 17)) {
            val emoji = points(point)
            val isKnown = unicode.major >= since
            assertEquals(point, emoji, rule.received(emoji, PhoneCharacters))
            assertEquals(point, if (isKnown) emoji else null, rule.single(emoji))
            assertEquals(point, if (isKnown) null else emoji + tone, rule.received(emoji + tone, PhoneCharacters))
            assertNull(point, rule.single(emoji + tone))
        }
        for (future in listOf("1FAFF", "1FAFF 1F3FD", "1F469 200D 1FAFF")) {
            assertEquals(future, points(future), rule.received(points(future), PhoneCharacters))
            assertNull(future, rule.single(points(future)))
        }
    }

    /** The cases of the JVM test of the same name, with the phone's characters. */
    @Test fun ofABodyTheFirstCounts() {
        fun first(text: String) = rule.received(text, PhoneCharacters)
        for ((text, one) in listOf(
            "👩🏽‍🚀" to "👩🏽‍🚀", "🇲🇽" to "🇲🇽", "🔥😂" to "🔥", "\u200E🔥lol" to "🔥", "👍🏽👎" to "👍🏽", "🇲🇽🇯🇵" to "🇲🇽",
            "1️⃣2" to "1️⃣", "❤️‍🔥❤️" to "❤️‍🔥", "🔥".repeat(8) to "🔥",
        )) assertEquals(text, one, first(text))
        for (bad in listOf("", "x", "lol", "x🔥", " 🔥", "👍\u0301", "🔥".repeat(8) + "a")) assertNull(bad, first(bad))
    }

    @Test fun aCharacterEndsWhereAPersonSeesItsEnd() {
        for ((text, parts) in listOf(
            "" to emptyList(),
            "ab" to listOf("a", "b"),
            "e\u0301a" to listOf("e\u0301", "a"),
            "\r\n\n" to listOf("\r\n", "\n"),
            "👩‍👩‍👧‍👦👍🏽" to listOf("👩‍👩‍👧‍👦", "👍🏽"),
            "🇲🇽🇯🇵🇲" to listOf("🇲🇽", "🇯🇵", "🇲"),
            "1️⃣🏴󠁧󠁢󠁥󠁮󠁧󠁿a" to listOf("1️⃣", "🏴󠁧󠁢󠁥󠁮󠁧󠁿", "a"),
            "\u1112\u1161\u11AB각" to listOf("\u1112\u1161\u11AB", "각"),
        )) {
            val found = ArrayList<String>()
            var at = 0
            while (at < text.length) at = PhoneCharacters.end(text, at).also { found += text.substring(at, it) }
            assertEquals(pointsOf(text), parts, found)
            assertEquals(text.length, PhoneCharacters.end(text, text.length))
        }
        // Half a pair counts as one character, and never stops the work.
        assertEquals(1, PhoneCharacters.end("\uD83Da", 0))
        assertEquals(1, PhoneCharacters.end("\uDE00", 0))
    }

    @Test fun manyThreadsAskAtOnce() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val texts = listOf("🇲🇽🇯🇵" to 4, "e\u0301a" to 2, "👩‍👩‍👧‍👦👍" to 11, "ab" to 1)
            val work = texts.map { (text, end) -> Callable { (1..500).all { PhoneCharacters.end(text, 0) == end } } }
            assertTrue(pool.invokeAll(work).all { it.get() })
        } finally {
            pool.shutdownNow()
        }
    }
}
