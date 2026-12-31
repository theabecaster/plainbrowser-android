package com.plainbrowser.core.messagescore

import java.util.regex.Pattern

/**
 * Emoji as the pinned iPhone's own system sees them: `Unicode.Scalar.Properties` of the Swift library of macOS 27 (Unicode 17), printed as
 * ranges. The JVM of the tests knows no emoji at all. On a phone `android.icu` answers.
 */
object IPhoneEmoji : EmojiProperties {
    private fun table(ranges: String): (Int) -> Boolean {
        val all = ranges.trim().split(Regex("\\s+")).map { range -> range.split('-').map { it.toInt(16) }.let { it.first()..it.last() } }
        return { point -> all.any { point in it } }
    }

    private val emoji = table(
        """23 2a 30-39 a9 ae 203c 2049 2122 2139 2194-2199 21a9-21aa 231a-231b 2328 23cf 23e9-23f3 23f8-23fa 24c2 25aa-25ab 25b6 25c0 25fb-25fe
        2600-2604 260e 2611 2614-2615 2618 261d 2620 2622-2623 2626 262a 262e-262f 2638-263a 2640 2642 2648-2653 265f-2660 2663 2665-2666 2668 267b
        267e-267f 2692-2697 2699 269b-269c 26a0-26a1 26a7 26aa-26ab 26b0-26b1 26bd-26be 26c4-26c5 26c8 26ce-26cf 26d1 26d3-26d4 26e9-26ea 26f0-26f5
        26f7-26fa 26fd 2702 2705 2708-270d 270f 2712 2714 2716 271d 2721 2728 2733-2734 2744 2747 274c 274e 2753-2755 2757 2763-2764 2795-2797 27a1
        27b0 27bf 2934-2935 2b05-2b07 2b1b-2b1c 2b50 2b55 3030 303d 3297 3299 1f004 1f0cf 1f170-1f171 1f17e-1f17f 1f18e 1f191-1f19a 1f1e6-1f1ff
        1f201-1f202 1f21a 1f22f 1f232-1f23a 1f250-1f251 1f300-1f321 1f324-1f393 1f396-1f397 1f399-1f39b 1f39e-1f3f0 1f3f3-1f3f5 1f3f7-1f4fd
        1f4ff-1f53d 1f549-1f54e 1f550-1f567 1f56f-1f570 1f573-1f57a 1f587 1f58a-1f58d 1f590 1f595-1f596 1f5a4-1f5a5 1f5a8 1f5b1-1f5b2 1f5bc
        1f5c2-1f5c4 1f5d1-1f5d3 1f5dc-1f5de 1f5e1 1f5e3 1f5e8 1f5ef 1f5f3 1f5fa-1f64f 1f680-1f6c5 1f6cb-1f6d2 1f6d5-1f6d8 1f6dc-1f6e5 1f6e9
        1f6eb-1f6ec 1f6f0 1f6f3-1f6fc 1f7e0-1f7eb 1f7f0 1f90c-1f93a 1f93c-1f945 1f947-1f9ff 1fa70-1fa7c 1fa80-1fa8a 1fa8e-1fac6 1fac8 1facd-1fadc
        1fadf-1faea 1faef-1faf8""",
    )
    private val bases = table(
        """261d 26f9 270a-270d 1f385 1f3c2-1f3c4 1f3c7 1f3ca-1f3cc 1f442-1f443 1f446-1f450 1f466-1f478 1f47c 1f481-1f483 1f485-1f487 1f48f 1f491
        1f4aa 1f574-1f575 1f57a 1f590 1f595-1f596 1f645-1f647 1f64b-1f64f 1f6a3 1f6b4-1f6b6 1f6c0 1f6cc 1f90c 1f90f 1f918-1f91f 1f926 1f930-1f939
        1f93c-1f93e 1f977 1f9b5-1f9b6 1f9b8-1f9b9 1f9bb 1f9cd-1f9cf 1f9d1-1f9dd 1fac3-1fac5 1faf0-1faf8""",
    )
    // Of U+1F000 to U+1FAFF, the only place that is asked for, and two outside of it, to see that nobody asks there.
    private val unassigned = table(
        """378-379 1eef2-1efff 1f02c-1f02f 1f094-1f09f 1f0af-1f0b0 1f0c0 1f0d0 1f0f6-1f0ff 1f1ae-1f1e5 1f203-1f20f 1f23c-1f23f 1f249-1f24f 1f252-1f25f 1f266-1f2ff
        1f6d9-1f6db 1f6ed-1f6ef 1f6fd-1f6ff 1f7da-1f7df 1f7ec-1f7ef 1f7f1-1f7ff 1f80c-1f80f 1f848-1f84f 1f85a-1f85f 1f888-1f88f 1f8ae-1f8af
        1f8bc-1f8bf 1f8c2-1f8cf 1f8d9-1f8ff 1fa58-1fa5f 1fa6e-1fa6f 1fa7d-1fa7f 1fa8b-1fa8d 1fac7 1fac9-1facc 1fadd-1fade 1faeb-1faee 1faf9-1faff""",
    )

    override fun isEmoji(scalar: Int) = emoji(scalar)
    override fun isModifierBase(scalar: Int) = bases(scalar)
    override fun isAssigned(scalar: Int) = !unassigned(scalar)
}

/** The same on a phone with Unicode 15.1, 16 or 17: it does not know the emoji that came later (emoji-data.txt of 17.0, "E16.0" and "E17.0"). */
class PhoneOfUnicode(version: Int) : EmojiProperties {
    private val newer = buildSet {
        if (version < 16) addAll(listOf(0x1FA89, 0x1FA8F, 0x1FABE, 0x1FAC6, 0x1FADC, 0x1FADF, 0x1FAE9))
        if (version < 17) addAll(listOf(0x1F6D8, 0x1FA8A, 0x1FA8E, 0x1FAC8, 0x1FACD, 0x1FAEA, 0x1FAEF))
    }

    override fun isEmoji(scalar: Int) = scalar !in newer && IPhoneEmoji.isEmoji(scalar)
    override fun isModifierBase(scalar: Int) = scalar !in newer && IPhoneEmoji.isModifierBase(scalar)
    override fun isAssigned(scalar: Int) = scalar !in newer && IPhoneEmoji.isAssigned(scalar)
}

/** Characters as a person counts them, by the JVM's `\X`. Its `BreakIterator` cuts a family into its people. */
object JvmCharacters : GraphemeSegmenter {
    private val character = Pattern.compile("\\X")

    override fun end(text: String, start: Int): Int = character.matcher(text).run {
        region(start, text.length)
        if (lookingAt()) end() else text.length
    }
}
