package com.plainbrowser.core.messagescore

import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** `ReactionEmojiTests.swift`: a reaction is one emoji, whichever the keyboard offers, and never text. */
class ReactionEmojiTests {
    private val rule = ReactionEmoji(IPhoneEmoji)

    @Test fun everyKindOfEmojiIsOne() {
        val ok = listOf(
            "❤️", "👍", "👎", "😂", "‼️", "❓", "⏳", "🔥", "🫠", "🥹", "👍🏽", "🧑🏿",
            "👩‍👩‍👧‍👦", "🧑‍💻", "👩🏽‍🚀", "❤️‍🔥", "🏳️‍🌈", "🇲🇽", "🇯🇵",
            points("1F3F4 E0067 E0062 E0073 E0063 E0074 E007F"),
            "1️⃣", "#️⃣", "*️⃣", "❤", "©️", "🏴‍☠️", "👁️‍🗨️", "🧑🏽‍🤝‍🧑🏻", "🫱🏼‍🫲🏿", "1⃣",
        )
        for (emoji in ok) assertEquals(emoji, rule.single(emoji), pointsOf(emoji))
        assertEquals("🔥", rule.single("\u200E🔥"))
    }

    @Test fun textIsNever() {
        val refused = listOf(
            "", "a", "A", "1", "#", "*", "é", "ß", "字", "?", "!", " ", "\n", "ok", "👍👍", "🔥a", "a🔥", "👍 ",
            points("1F3FD"), "\u200D", "\uFE0F", "\u20E3", points("1F1F2"), "a\u20E3", points("203C FE0E"),
            points("1F525 1F3FD"), points("1F525 200D"), points("1F525 200D 200D 1F525"), points("1F525 E0067 E007F"),
            points("1F3F4 E0067 E0062"), "1\u20E3\u20E3", "1\uFE0F\uFE0F\u20E3",
            // A cancel tag among the tags, and nothing between the flag and its end.
            points("1F3F4 E0067 E007F E007F"), points("1F1F2 1F525"), points("1F525 1F1F2"),
        )
        for (text in refused) assertNull(rule.single(text), pointsOf(text))
    }

    /** From a newer phone an emoji counts that this one does not know, with a tone too; a person here cannot send it. */
    @Test fun aFutureEmojiCountsWhenItArrives() {
        for (future in listOf("1F2FF", "1FAFF", "1FAFF 1F3FD", "1F469 200D 1FAFF")) {
            assertEquals(points(future), rule.received(points(future), JvmCharacters), future)
            assertNull(rule.single(points(future)), future)
        }
        // Assigned and no emoji; and just outside of the blocks where emoji live.
        for (none in listOf("1F000", "1F8B0", "1FB00", "1EFFF", "0378")) {
            assertNull(rule.received(points(none), JvmCharacters), none)
            assertNull(rule.single(points(none)), none)
        }
    }

    /**
     * U+1FAE9 came with Unicode 16 and U+1FAEA with 17, neither takes a tone (emoji-data.txt of both). A phone that knows one judges it as the
     * iPhone does; one that does not takes what arrives, and sends nothing of it.
     */
    @Test fun eachVersionOfUnicodeSendsWhatItKnowsAndTakesWhatIsNewer() {
        val bags = points("1FAE9")
        val distorted = points("1FAEA")
        val tone = points("1F3FD")
        for ((version, known) in listOf(15 to emptySet(), 16 to setOf(bags), 17 to setOf(bags, distorted))) {
            val phone = ReactionEmoji(PhoneOfUnicode(version))
            fun received(text: String) = phone.received(text, JvmCharacters)
            for (emoji in listOf(bags, distorted)) {
                val isKnown = emoji in known
                assertEquals(emoji, received(emoji), "$version received ${pointsOf(emoji)}")
                assertEquals(if (isKnown) emoji else null, phone.single(emoji), "$version sends ${pointsOf(emoji)}")
                assertEquals(if (isKnown) null else emoji + tone, received(emoji + tone), "$version received ${pointsOf(emoji)} with a tone")
                assertNull(phone.single(emoji + tone), "$version sends ${pointsOf(emoji)} with a tone")
            }
            assertEquals("👍🏽", received("👍🏽"))
            assertEquals("👍🏽", phone.single("👍🏽"))
        }
    }

    @Test fun theDefaultsAreEmoji() {
        for (emoji in listOf("❤️", "👍", "👎", "😂", "‼️", "❓")) assertEquals(emoji, rule.single(emoji))
    }

    /** The part of `bodiesTakeAnyEmojiAndRefuseText` that is the rule: of several, a body's first one counts. */
    @Test fun ofABodyTheFirstCounts() {
        fun first(text: String) = rule.received(text, JvmCharacters)
        assertEquals("👩🏽‍🚀", first("👩🏽‍🚀"))
        assertEquals("🇲🇽", first("🇲🇽"))
        assertEquals("🔥", first("🔥😂"))
        assertEquals("🔥", first("\u200E🔥lol"))
        assertEquals("👍🏽", first("👍🏽👎"))
        for (bad in listOf("", "x", "lol", "x🔥", " 🔥", "👍\u0301")) assertNull(first(bad), bad)
        // All of it counts for the 32 bytes, as on the iPhone.
        assertEquals("🔥", first("🔥".repeat(8)))
        assertNull(first("🔥".repeat(8) + "a"))
    }

    @Test fun theLimitIs32Bytes() {
        val family = "👩‍👩‍👧‍👦"
        assertEquals(25, family.toByteArray().size)
        // A flag with six tags is 32 bytes long to the byte.
        val flag = points("1F3F4" + " E0061".repeat(6) + " E007F")
        assertEquals(32, flag.toByteArray().size)
        assertEquals(flag, rule.single(flag))
        assertNull(rule.single(points("1F3F4" + " E0061".repeat(7) + " E007F")))
    }

    /**
     * The iPhone also asks that the text is one character. The shape alone says so: everything it takes is one for the JVM too. So the
     * answer hangs on no table of characters.
     */
    @Test fun whatTheShapeTakesIsOneCharacter() {
        val parts = listOf(
            0x1F468, 0x1F44D, 0x2764, 0x1F3F4, 0x1F3FD, 0x1F3FB, 0xFE0F, 0xFE0E, 0x200D, 0x20E3, 0x31, 0x23, 0x61, 0x1F1F2, 0x1F1FD,
            0xE0067, 0xE007F, 0x1FAFF, 0x203C, 0x301, 0x1F525,
        )
        val random = Random(7)
        var taken = 0
        repeat(300_000) {
            val text = (0..<random.nextInt(1, 7)).joinToString("") { Character.toString(parts[random.nextInt(parts.size)]) }
            val one = rule.single(text) ?: return@repeat
            taken++
            assertEquals(one.length, JvmCharacters.end(one, 0), pointsOf(one))
        }
        expect(taken > 5_000, "$taken")
    }
}
