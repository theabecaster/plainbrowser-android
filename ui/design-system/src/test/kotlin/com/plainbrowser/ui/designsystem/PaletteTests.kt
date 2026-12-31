package com.plainbrowser.ui.designsystem

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Palette] against what the pinned Swift answered, in contract/generated/palette.json (tools/parity/palette.py). */
class PaletteTests {
    private val root = File("../..")
    private val ours = PaletteRoles.groups.flatMap { it.second }.associate { it.name to it.colors }
    private val looks = listOf("light", "dark", "light private", "dark private", "light high", "dark high", "light private high", "dark private high")

    private fun hex(color: Int) = "%08X".format(color)
    private fun answers(color: PlainColor) = looks.withIndex().associate { (i, name) ->
        name to hex(color[Look(isDark = i and 1 != 0, isPrivate = i and 2 != 0, isHighContrast = i and 4 != 0)])
    }

    /** The file has one color, `{"dark": "FF…", …}`, after the other under its name. */
    private fun theirs(): Map<String, List<Map<String, String>>> {
        val text = root.resolve("contract/generated/palette.json").readText()
        val colors = text.substringAfter("\"colors\": {").substringBefore("\"count\"")
        return Regex("\"([\\w.]+)\": \\[(.*?)]", RegexOption.DOT_MATCHES_ALL).findAll(colors).associate { role ->
            role.groupValues[1] to Regex("\\{(.*?)}", RegexOption.DOT_MATCHES_ALL).findAll(role.groupValues[2]).map { color ->
                Regex("\"([a-z ]+)\": \"([0-9A-F]{8})\"").findAll(color.value).associate { it.groupValues[1] to it.groupValues[2] }
            }.toList()
        }
    }

    @Test fun `every colour is the iPhone's in every look`() {
        val theirs = theirs()
        assertTrue("only ${theirs.size} were read", theirs.size > 80)
        assertEquals(theirs.keys + setOf("textPrimary", "textSecondary", "placeholderInk", "destructive"), ours.keys)
        for ((name, colors) in theirs) assertEquals(name, colors, ours.getValue(name).map(::answers))
    }

    /** The system's own colours, as an iPhone gave them (contract/vectors/browser/system-colors.json). They know no private look. */
    @Test fun `the system's colours are the iPhone's in every look`() {
        val text = root.resolve("contract/vectors/browser/system-colors.json").readText()
        val theirs = Regex("\\{([^{}]*\"name\"[^{}]*)}").findAll(text).associate { color ->
            val cells = Regex("\"([a-z ]+)\": \"(\\w+)\"").findAll(color.value).associate { it.groupValues[1] to it.groupValues[2] }
            cells.getValue("name") to cells - "name"
        }
        val used = mapOf(
            "label" to Palette.textPrimary, "secondaryLabel" to Palette.textSecondary, "placeholderInk" to Palette.placeholderInk, "systemRed" to Palette.destructive,
        )
        // A colour that comes into the file needs a role.
        assertEquals(used.keys, theirs.keys)
        for ((name, color) in used) {
            val ours = answers(color)
            assertEquals(name, theirs.getValue(name), ours.filterKeys { "private" !in it })
            assertEquals("$name, private by day", theirs.getValue(name).filterKeys { "light" in it }, ours.filterKeys { "light private" in it }.mapKeys { it.key.replace(" private", "") })
            if (color !== Palette.placeholderInk)
                assertEquals("$name, private", theirs.getValue(name).filterKeys { "dark" in it }, ours.filterKeys { "dark private" in it }.mapKeys { it.key.replace(" private", "") })
        }
        // The private placeholder at night is the coal's ink with the same strength.
        assertEquals("C2F4F4F4", hex(Palette.placeholderInk[Look.Coal]))
        assertEquals("E6F4F4F4", hex(Palette.placeholderInk[Look(isDark = true, isPrivate = true, isHighContrast = true)]))
    }

    /** What the debug screen shows is all there is. */
    @Test fun `no role is missing in the list of roles`() {
        fun names(type: Class<*>, before: String) = type.declaredFields
            .filter { it.type == PlainColor::class.java || it.type == List::class.java }.map { before + it.name }
        val all = names(Palette::class.java, "") - setOf("white", "black") + names(Palette.Mark::class.java, "Mark.")
        assertEquals(all.toSet(), ours.keys)
    }

    /** The colours the system reads before our code runs. */
    @Test fun `the resources say the same as the palette`() {
        fun colors(folder: String) = Regex("<color name=\"(\\w+)\">#(\\w{6})</color>")
            .findAll(File("src/main/res/$folder/colors.xml").readText()).associate { it.groupValues[1] to "FF" + it.groupValues[2] }
        assertEquals(
            mapOf(
                "plain_background" to hex(Palette.background[Look.Day]), "plain_accent" to hex(Palette.accent[Look.Day]),
                "plain_coal" to hex(Palette.privateBackground[Look.Coal]), "plain_coal_ink" to hex(Palette.accent[Look.Coal]),
            ),
            colors("values"),
        )
        assertEquals(mapOf("plain_background" to hex(Palette.background[Look.Night])), colors("values-night"))
    }

    @Test fun `a look says what it was made of`() {
        for (dark in listOf(false, true)) for (private in listOf(false, true)) for (high in listOf(false, true)) {
            val look = Look(dark, private, high)
            assertEquals(listOf(dark, private, high), listOf(look.isDark, look.isPrivate, look.isHighContrast))
            assertEquals(Look(isDark = true, isPrivate = true, isHighContrast = high), look.inPrivate)
        }
    }

    /** Android's contrast runs from 0 to 1. */
    @Test fun `higher contrast begins in the middle`() =
        assertEquals(listOf(false, false, true, true), listOf(0f, 0.49f, 0.5f, 1f).map(Look.Companion::isHigh))
}
