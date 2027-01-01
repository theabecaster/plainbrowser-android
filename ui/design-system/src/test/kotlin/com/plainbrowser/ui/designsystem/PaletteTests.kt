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
        assertEquals(theirs.keys + setOf("textPrimary", "textSecondary", "textTertiary", "inkHalf", "inkOff", "placeholderInk", "destructive", "sheetDim", "floatingGrabber", "shareGrabber", "floatingLine", "floatingLineEnds"), ours.keys)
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
            "label" to Palette.textPrimary, "secondaryLabel" to Palette.textSecondary, "tertiaryLabel" to Palette.textTertiary, "placeholderInk" to Palette.placeholderInk,
            "systemRed" to Palette.destructive,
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

    /** White under a whole sheet, in pictures of an iPhone 17, with higher contrast too. */
    @Test fun `a sheet dims the page as on the iPhone`() {
        for (look in listOf(Look.Day, Look.Night, Look(isDark = false, isHighContrast = true), Look(isDark = true, isHighContrast = true))) {
            val dim = Palette.sheetDim[look]
            assertEquals("black", 0, dim and 0xFFFFFF)
            assertEquals("$look", if (look.isDark) 133 else 204, Math.round(255 * (1 - (dim ushr 24) / 255f)))
        }
    }

    /** On a card, as measured in pictures of an iPhone 17: a row's second line and its chevron. */
    @Test fun `the quiet tones of a row are the iPhone's`() {
        fun over(color: Int, ground: Int) = listOf(16, 8, 0).map { at ->
            val under = ground shr at and 0xFF
            Math.round(under + ((color shr at and 0xFF) - under) * (color ushr 24) / 255f)
        }
        val seen = mapOf(
            Look(isDark = false) to (listOf(132, 141, 144) to listOf(197, 193, 187)), Look(isDark = true) to (listOf(136, 144, 146) to listOf(82, 99, 116)),
            Look(isDark = false, isHighContrast = true) to (listOf(132, 144, 153) to listOf(119, 119, 124)),
            Look(isDark = true, isHighContrast = true) to (listOf(141, 151, 155) to listOf(141, 154, 171)),
        )
        for ((look, tones) in seen) for ((color, tone) in listOf(Palette.inkHalf to tones.first, Palette.textTertiary to tones.second)) {
            val ours = over(color[look], Palette.paperCard[look])
            assertTrue("$look: $ours, not $tone", ours.zip(tone).all { (a, b) -> Math.abs(a - b) <= 1 })
        }
        for ((look, tone) in listOf(Look.Day to listOf(166, 171, 170), Look.Night to listOf(108, 119, 126))) {
            val ours = over(Palette.inkOff[look], Palette.paperCard[look])
            assertTrue("a row that does nothing, $look: $ours, not $tone", ours.zip(tone).all { (a, b) -> Math.abs(a - b) <= 1 })
        }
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
