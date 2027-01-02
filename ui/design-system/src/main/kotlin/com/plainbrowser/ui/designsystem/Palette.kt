package com.plainbrowser.ui.designsystem

import com.plainbrowser.ui.designsystem.PlainColor.Companion.each
import com.plainbrowser.ui.designsystem.PlainColor.Companion.of
import com.plainbrowser.ui.designsystem.PlainColor.Companion.outside
import com.plainbrowser.ui.designsystem.PlainColor.Companion.rgb

/**
 * The "Paper & Lagoon" colours and the roles features use: the iPhone's `Palette`, with its names and its numbers. Features never write a
 * colour: they take one from here with the [Look] of their surface, `Palette.ink[look]`. Views and Compose read the same object. Colours of
 * the wallpaper are never taken (docs/plan/03, 2.5 item 7).
 *
 * What the system must know before any code runs (the window's ground) stands in `res/values/colors.xml` a second time; a test holds the two
 * together. Names with `coal` or `private` are for this module and the private overlay alone (`sourceRules`): a feature that asks for `accent`
 * or `ink` gets Coal's by itself.
 */
object Palette {
    // --- Brand ---

    /** Lagoon Blue itself, whatever the surface (the brand's gradients). */
    val lagoon = of(0x2973FF)
    /** Shallows Mint, the light end of the focus rim and the progress gradient. */
    val mint = of(0x33DBC7)
    /** Curl Coral, used sparingly: the one thing that matters on screen (the tip of the progress bar). */
    val coral = of(0xFF6E5E)

    // --- Private browsing: Coal ---
    // Neutral in every step. On black a deeper step cannot be seen, so what stands on Coal is lifted.

    /** Black paper, the ground of everything private. */
    val coal = of(0x121212)
    /** Coal a step lifted: a card or the tab on screen, on Coal. */
    val coalLifted = of(0x2C2C2C)
    /** Half that step: the address capsule and the floating buttons on Coal. */
    val coalRaised = of(0x212121)
    /** The deepest black: words on Coal's ink, and the foot of the private mark's window. */
    val coalDeep = of(0x0C0C0C)
    /** The ink on Coal, a pale paper white: the private mark, the word "Private", the filled Private side. */
    val coalInk = of(0xECECEC)
    /** Text and hairlines on Coal, thinned as Paper's cream is by night: that cream turns brown on black. */
    val coalPaper = of(0xF4F4F4)
    /** The underside of a folded sheet of Coal, crease to free edge. */
    val coalUnderside = listOf(of(0x565656), of(0x303030))

    private val white = of(0xFFFFFF)
    private val black = of(0x000000)
    /** Paper's ink, by day. */
    private const val INK = 0x0A2133
    private const val CREAM = 0xFFF6E6

    /** The light ink that a dark surface thins for its supporting text and lines. */
    private fun darkInk(look: Look) = if (look.isPrivate) 0xF4F4F4 else CREAM

    /** Ink of two strengths: [regular], and [high] under higher contrast. Each is the alpha by day and the one on a dark ground. */
    private fun thinInk(regular: Pair<Double, Double>, high: Pair<Double, Double>) = each {
        val (day, night) = if (it.isHighContrast) high else regular
        if (it.isDark) rgb(darkInk(it), night) else rgb(INK, day)
    }

    // --- Accent ---

    /** Lagoon Blue, the tint for controls and links; Coal's ink inside what is private. */
    val accent = outside(lagoon, coalInk)
    /** Words on a button filled with [accent]. */
    val onAccent = outside(white, coalDeep)
    /** Lagoon for text and symbols on glass: a lighter step in the dark, so labels keep their contrast on dark glass. */
    val accentOnGlass = outside(of(light = lagoon, dark = of(0x8DB6FF)), coalInk)
    /** Lagoon for an action's words on a glass card: 4.5:1 or more whatever page is behind it. */
    val accentTextOnGlass = of(light = of(0x1A52D0), dark = of(0xB3CEFF))
    /** Lagoon as a filled button's ground under white words, one step deeper: 5.0:1 with white, where Lagoon itself gives 4.2:1. */
    val accentFill = of(0x2366F0)
    /** Lagoon for actions and check marks on paper: a step deeper by day, the lighter glass step by night. */
    val accentOnPaper = each {
        when {
            it.isPrivate -> rgb(0xECECEC)
            it.isDark -> rgb(if (it.isHighContrast) 0xB3CEFF else 0x8DB6FF)
            else -> rgb(if (it.isHighContrast) 0x1A52D0 else 0x2366F0)
        }
    }

    // --- Surfaces ---

    /** The window's ground: Paper by day, Deep Lagoon by night. */
    val background = of(light = of(CREAM), dark = of(INK))
    /** Something that sits on the ground: a favorite's tile, a pressed row. */
    val surface = outside(of(light = white, dark = of(0x16344A)), coalLifted)
    /** Words and digits on a fill of [accentOnPaper]. */
    val onAccentOnPaper = outside(of(light = white, dark = background), coalDeep)
    /** The start screen's quiet dawn at the bottom, behind the mark. */
    val startGlow = of(light = of(0x33DBC7, 0.16), dark = of(0x3A2FCF, 0.28))
    /** What dims the page behind the tab gallery's blur. */
    val galleryDim = of(INK, 0.42)
    /** The soft shadow under tab cards. */
    val floatingShadow = of(light = of(INK), dark = black)
    /** A row or a button under the finger. */
    val pressed = outside(of(light = of(0x2973FF, 0.10), dark = of(0x2973FF, 0.22)), coalInk.thinned(0.16))
    /** What dims the page and the bar under the sidebar's drawer. */
    val drawerScrim = outside(of(light = of(INK, 0.22), dark = of(0x000000, 0.4)), of(0x000000, 0.44))

    // --- Glass ---

    /** The tint of glass on floating controls. */
    val glassTint = of(light = of(CREAM, 0.55), dark = of(0x16344A, 0.6))
    /** The tint of a glass card of sentences by the bar: firmer, so words on it keep 4.5:1 over any page. */
    val cardGlassTint = of(light = of(CREAM, 0.88), dark = of(0x16344A, 0.84))
    /** The glass band across the top of a wide screen, a little lighter, so the capsules on it read as their own layer. */
    val bandGlassTint = of(light = of(CREAM, 0.3), dark = of(0x16344A, 0.42))
    /** Glass that floats over the paper itself, where the full tint doubles the paper and reads as gold. */
    val glassTintOnPaper = of(light = of(0xFFFFFF, 0.35), dark = of(0x16344A, 0.45))
    /** The search field's glass as it looks on the sheet, without the glass. */
    val fieldOnSheet = of(light = of(0xFCF4E2), dark = of(0x092031))

    // --- Private chrome ---

    /** A live glyph on the private glass. */
    val privateGlyph = white
    /** A bar glyph that cannot act right now, on the private glass. */
    val privateGlyphDimmed = privateGlyph.thinned(0.55)
    /** The tint of the chrome's glass while a private tab is on screen. */
    val privateGlassTint = coalRaised.thinned(0.96)
    /** The same on the switcher's paper, where the glass draws darker. */
    val privateGlassTintOnPaper = of(0x3A3A3A, 0.96)
    /** What lifts that glass to the raised step on screen. */
    val privateGlassLift = white.thinned(0.065)
    /** The line at that glass's edge. */
    val privateGlassEdge = coalPaper.thinned(0.24)
    /** The top band's private tint: Coal itself, so the band and the sidebar beside it are one sheet. */
    val privateBandGlassTint = coal
    /** What brings the band up to Coal on screen. */
    val privateBandLift = white.thinned(0.07)
    /** The side bar's ground in a private tab, where it is flat. */
    val privateBarGround = coal
    /** The private mark on the private glass and the start screen. */
    val privateAccent = coalInk
    /** The selected Private side of the Private | Tabs switch, and the text on it. */
    val privateSelection = coalInk
    val privateSelectionInk = coalDeep
    /** A private tab's title in the strip while it is not on screen. */
    val privateInactiveTitle = privateGlyph.thinned(0.8)
    /** The ground of what is private and drawn dark; a pale grey behind the status bar in a light app. */
    val privateBackground = of(light = of(0xE8E8E8), dark = coal)
    /** The search sheet's card in a private tab. */
    val privateSheetTint = each { rgb(0x121212, if (it.isHighContrast) 1.0 else 0.96) }
    /** The private start screen's glow, low at the bottom. */
    val privateGlow = coalInk.thinned(0.05)

    /** The start screen's light in the mode of [look]. */
    fun startLight(look: Look): PlainColor = if (look.isPrivate) privateGlow else startGlow

    // --- Tabs, cards and site icons ---

    /** The tab switcher's selected Tabs side, on the always dark gallery, and the text on it. */
    val galleryModeLight = of(0xF4F1EA)
    val galleryModeInk = of(INK)
    /** The plate under a tab that is not on screen. */
    val tabPlate = of(light = of(0xFFFFFF, 0.5), dark = of(0x16344A, 0.55))
    val privateTabPlate = of(light = of(0xE8E8E8, 0.85), dark = coalLifted.thinned(0.55))
    /** The hairline around a tab's plate. */
    val tabPlateEdge = outside(of(light = of(INK, 0.12), dark = of(CREAM, 0.14)), coalPaper.thinned(0.16))
    /** The hairline at a switcher card's edge in the dark. */
    val cardEdge = outside(of(light = of(INK, 0.12), dark = of(CREAM, 0.24)), coalPaper.thinned(0.24))
    /** The small plate behind a site icon that is one dark shape, on a dark ground. */
    val iconTileForDarkMark = outside(of(0xDCE5EC), of(0xE4E4E4))
    /** The small plate behind a site icon that is one light shape, on a light ground. */
    val iconTileForLightMark = of(0x16344A)
    /** The hairline at a square site icon's own edge. */
    val iconTileEdge = outside(of(light = of(INK, 0.10), dark = of(CREAM, 0.12)), coalPaper.thinned(0.12))
    /** The faint plate under a site's letter while it has no icon. */
    val iconLetterFill = outside(of(light = of(INK, 0.07), dark = of(CREAM, 0.10)), coalPaper.thinned(0.10))

    // --- Text and symbols ---

    /** Body text and symbols: the iPhone's `label`. */
    val textPrimary = of(light = black, dark = white)
    /** Supporting text: the iPhone's `secondaryLabel`. */
    val textSecondary = each {
        if (it.isDark) rgb(0xEBEBF5, if (it.isHighContrast) 0.698 else 0.6) else rgb(0x3C3C43, if (it.isHighContrast) 0.8 else 0.6)
    }
    /** A chevron, a handle, a field's hint: the iPhone's `tertiaryLabel`. */
    val textTertiary = each { rgb(if (it.isDark) 0xEBEBF5 else 0x3C3C43, if (!it.isHighContrast) 0.298 else if (it.isDark) 0.55 else 0.698) }
    /** What deletes or ends something for good, and the badge that counts what is unread: the iPhone's `systemRed`. */
    val destructive = each {
        rgb(if (it.isHighContrast) (if (it.isDark) 0xFF6165 else 0xE9152D) else if (it.isDark) 0xFF4245 else 0xFF383C)
    }
    /** The address pill's placeholder: [textSecondary] by day, a firmer step on the dark glass. */
    val placeholderInk = each { if (it.isDark) rgb(darkInk(it), if (it.isHighContrast) 0.9 else 0.76) else textSecondary[it] }

    // --- Paper sheets ---

    /** Ink on paper: the sheets' text. */
    val ink = outside(of(light = of(INK), dark = of(CREAM)), coalPaper)
    /** Ink for a control that is there but cannot act now. */
    val inkDisabled = thinInk(regular = 0.3 to 0.32, high = 0.5 to 0.5)
    /** The words of a row that does nothing now: the iPhone's list makes them a little stronger than [inkDisabled]. */
    val inkOff = thinInk(regular = 0.36 to 0.38, high = 0.5 to 0.5)
    /** Supporting text on paper, 4.5:1 on the ground and the cards. */
    val inkSecondary = thinInk(regular = 0.72 to 0.76, high = 0.88 to 0.9)
    /** A row's second line, its time and its value: the iPhone's `secondary` beside [ink], with more contrast too. */
    val inkHalf = thinInk(regular = 0.5 to 0.5, high = 0.5 to 0.5)
    /** A card of rows on the paper ground: flat and opaque, a hair lighter by day, a hair lifted by night. */
    val paperCard = each {
        val high = it.isHighContrast
        rgb(if (it.isPrivate) if (high) 0x3A3A3A else 0x2C2C2C else if (it.isDark) if (high) 0x1A3850 else 0x11293D else if (high) 0xFFFFFF else 0xFFF9EE)
    }
    /** The hairline between rows on a card. */
    val paperHairline = thinInk(regular = 0.12 to 0.14, high = 0.38 to 0.42)
    /** The search sheet's card: paper over a blur of the page. */
    val sheetTint = each {
        if (it.isDark) rgb(0x11293D, if (it.isHighContrast) 1.0 else 0.78) else rgb(0xFFFBF4, if (it.isHighContrast) 1.0 else 0.8)
    }
    /** The search sheet's handle, about 3:1 on the card. */
    val sheetGrabber = thinInk(regular = 0.42 to 0.5, high = 0.65 to 0.75)
    /** The handle of a sheet that floats, as it lies on the iPhone's paper in pictures. Private has none: it is as far from Coal as the night's from its paper. */
    val floatingGrabber = each {
        rgb(if (it.isPrivate) if (it.isHighContrast) 0x939393 else 0x5A5A5A else if (it.isDark) if (it.isHighContrast) 0x8BA2BA else 0x50677C else if (it.isHighContrast) 0x776F64 else 0xC5BCAE)
    }
    /** The share card's handle. */
    val shareGrabber = inkSecondary.thinned(0.35)
    /** The fine line around a sheet that floats, at its sides. */
    val floatingLine = each { rgb(0x000000, if (!it.isDark) 0.43 else if (it.isHighContrast) 0.93 else 0.66) }
    /** The same at its head and foot: at night there is none. */
    val floatingLineEnds = each { rgb(0x000000, if (it.isDark) 0.0 else 0.13) }
    /** Over the page while the address field is open. */
    val sheetScrim = outside(of(light = of(INK, 0.22), dark = of(0x000000, 0.36)), of(0x000000, 0.4))

    /** Over the page while any other sheet is open, as the iPhone's system dims it in pictures. By the phone's day or night, also in a private window ([Look.ofPhone]). */
    val sheetDim = of(light = of(0x000000, 0.2), dark = of(0x000000, 0.48))

    // --- Gradients, start to end ---

    /** The address field's rim while it is focused. */
    val focusRim = listOf(mint, lagoon)
    val privateFocusRim = listOf(coalInk, of(0x8C8C8C))

    /** The colours that the search field's border runs through, from left to right. */
    fun focusRim(look: Look) = (if (look.isPrivate) privateFocusRim else focusRim).map { it[look] }.toIntArray()
    /** The load progress. It ends in a coral tip. */
    val progress = listOf(mint, lagoon, coral)
    val privateProgress = listOf(of(0x8C8C8C), coalInk, privateGlyph)
    /** Pull to refresh's loop: dawn teal, Lagoon, the icon's violet bloom, Curl Coral. */
    val pullCycle = listOf(mint, lagoon, of(0x6B4BFF), coral)
    val privatePullCycle = listOf(coalInk, of(0xA6A6A6), of(0x6A6A6A))
    /** An armed pull's fill in a private tab, where a regular tab's is Lagoon. */
    val privatePullFill = of(0x565656)
    /** The pull's one colour without motion, in a private tab. */
    val privatePullRest = coalInk

    // --- Messages ---

    /** The user's own bubble: ink, the way a stamp sits on paper. */
    val messageOwnBubble = ink
    val messageOwnText = of(light = of(CREAM), dark = of(INK))
    /** Supporting text inside the user's bubble: 7:1 and above on it. */
    val messageOwnTextSecondary = of(light = of(CREAM, 0.74), dark = of(INK, 0.72))
    /** Something that did not go and can be tried again: Coral, deepened by day. */
    val messageFailed = of(light = of(0xC2362C), dark = of(0xFF8A7C))
    /** Soft washes for people with no picture; the ink initial reads on each. Which one is a rule of the account (`avatar-wash.json`). */
    val avatarWashes = listOf(
        of(light = of(0xCFE0FF), dark = of(0x254A85)),
        of(light = of(0xC5F2EA), dark = of(0x1C5A5A)),
        of(light = of(0xFFD9D2), dark = of(0x6E3A3C)),
        of(light = of(0xFFE3C7), dark = of(0x6A4A32)),
        of(light = of(0xE2DBFF), dark = of(0x443C86)),
    )
    /** The list's swipe actions: Pin and Mute. */
    val swipePin = of(0xC9722A)
    val swipeMute = of(0x5B6B7A)

    /** The app mark's colours, for the mark drawn in the app. */
    object Mark {
        /** The paper ring. */
        val paper = of(CREAM)
        /** The dawn sky, top to horizon. */
        val sky = listOf(of(0x3A2FCF), of(0x3F86FF), of(0xFFC08E))
        /** The planet, rim to depth, and its thin line of air. */
        val planet = listOf(of(0x1B2A8F), of(0x121552))
        val atmosphere = of(0x9CFFE8)
        /** The ring's shadow on the page under it. */
        val shadow = of(INK)
        /** The coral fold, crease to free edge. */
        val fold = listOf(of(0xFFB096), of(0xFF9174), of(0xFF6E5E), of(0xEC4A57))

        /** The fold's contact shadow on the paper, as the icon has it. */
        val foldShade = of(0x7A2E22)
    }
}
