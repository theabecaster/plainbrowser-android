package com.plainbrowser.ui.designsystem

/**
 * Every role of [Palette] by its name, in debug builds alone: for the screen that shows them (app/src/devFullDebug) and for the tests.
 * `PaletteTests` fails when a role is missing here.
 */
object PaletteRoles {
    class Role(val name: String, val colors: List<PlainColor>) {
        constructor(name: String, color: PlainColor) : this(name, listOf(color))
    }

    val groups: List<Pair<String, List<Role>>> = listOf(
        "Brand" to listOf(
            Role("lagoon", Palette.lagoon),
            Role("mint", Palette.mint),
            Role("coral", Palette.coral),
        ),
        "Coal" to listOf(
            Role("coal", Palette.coal),
            Role("coalLifted", Palette.coalLifted),
            Role("coalRaised", Palette.coalRaised),
            Role("coalDeep", Palette.coalDeep),
            Role("coalInk", Palette.coalInk),
            Role("coalPaper", Palette.coalPaper),
            Role("coalUnderside", Palette.coalUnderside),
        ),
        "Accent" to listOf(
            Role("accent", Palette.accent),
            Role("onAccent", Palette.onAccent),
            Role("accentOnGlass", Palette.accentOnGlass),
            Role("accentTextOnGlass", Palette.accentTextOnGlass),
            Role("accentFill", Palette.accentFill),
            Role("accentOnPaper", Palette.accentOnPaper),
        ),
        "Surfaces" to listOf(
            Role("background", Palette.background),
            Role("surface", Palette.surface),
            Role("onAccentOnPaper", Palette.onAccentOnPaper),
            Role("startGlow", Palette.startGlow),
            Role("galleryDim", Palette.galleryDim),
            Role("floatingShadow", Palette.floatingShadow),
            Role("pressed", Palette.pressed),
            Role("drawerScrim", Palette.drawerScrim),
        ),
        "Glass" to listOf(
            Role("glassTint", Palette.glassTint),
            Role("cardGlassTint", Palette.cardGlassTint),
            Role("bandGlassTint", Palette.bandGlassTint),
            Role("glassTintOnPaper", Palette.glassTintOnPaper),
            Role("fieldOnSheet", Palette.fieldOnSheet),
        ),
        "Private chrome" to listOf(
            Role("privateGlyph", Palette.privateGlyph),
            Role("privateGlyphDimmed", Palette.privateGlyphDimmed),
            Role("privateGlassTint", Palette.privateGlassTint),
            Role("privateGlassTintOnPaper", Palette.privateGlassTintOnPaper),
            Role("privateGlassLift", Palette.privateGlassLift),
            Role("privateGlassEdge", Palette.privateGlassEdge),
            Role("privateBandGlassTint", Palette.privateBandGlassTint),
            Role("privateBandLift", Palette.privateBandLift),
            Role("privateBarGround", Palette.privateBarGround),
            Role("privateAccent", Palette.privateAccent),
            Role("privateSelection", Palette.privateSelection),
            Role("privateSelectionInk", Palette.privateSelectionInk),
            Role("privateInactiveTitle", Palette.privateInactiveTitle),
            Role("privateBackground", Palette.privateBackground),
            Role("privateSheetTint", Palette.privateSheetTint),
            Role("privateGlow", Palette.privateGlow),
        ),
        "Tabs, cards and site icons" to listOf(
            Role("galleryModeLight", Palette.galleryModeLight),
            Role("galleryModeInk", Palette.galleryModeInk),
            Role("tabPlate", Palette.tabPlate),
            Role("privateTabPlate", Palette.privateTabPlate),
            Role("tabPlateEdge", Palette.tabPlateEdge),
            Role("cardEdge", Palette.cardEdge),
            Role("iconTileForDarkMark", Palette.iconTileForDarkMark),
            Role("iconTileForLightMark", Palette.iconTileForLightMark),
            Role("iconTileEdge", Palette.iconTileEdge),
            Role("iconLetterFill", Palette.iconLetterFill),
        ),
        "Text and symbols" to listOf(
            Role("textPrimary", Palette.textPrimary),
            Role("textSecondary", Palette.textSecondary),
            Role("destructive", Palette.destructive),
            Role("placeholderInk", Palette.placeholderInk),
        ),
        "Paper sheets" to listOf(
            Role("ink", Palette.ink),
            Role("inkDisabled", Palette.inkDisabled),
            Role("inkSecondary", Palette.inkSecondary),
            Role("inkHalf", Palette.inkHalf),
            Role("textTertiary", Palette.textTertiary),
            Role("paperCard", Palette.paperCard),
            Role("paperHairline", Palette.paperHairline),
            Role("sheetTint", Palette.sheetTint),
            Role("sheetGrabber", Palette.sheetGrabber),
            Role("floatingGrabber", Palette.floatingGrabber),
            Role("shareGrabber", Palette.shareGrabber),
            Role("floatingLine", Palette.floatingLine),
            Role("floatingLineEnds", Palette.floatingLineEnds),
            Role("sheetScrim", Palette.sheetScrim),
            Role("sheetDim", Palette.sheetDim),
        ),
        "Gradients" to listOf(
            Role("focusRim", Palette.focusRim),
            Role("privateFocusRim", Palette.privateFocusRim),
            Role("progress", Palette.progress),
            Role("privateProgress", Palette.privateProgress),
            Role("pullCycle", Palette.pullCycle),
            Role("privatePullCycle", Palette.privatePullCycle),
            Role("privatePullFill", Palette.privatePullFill),
            Role("privatePullRest", Palette.privatePullRest),
        ),
        "Messages" to listOf(
            Role("messageOwnBubble", Palette.messageOwnBubble),
            Role("messageOwnText", Palette.messageOwnText),
            Role("messageOwnTextSecondary", Palette.messageOwnTextSecondary),
            Role("messageFailed", Palette.messageFailed),
            Role("avatarWashes", Palette.avatarWashes),
            Role("swipePin", Palette.swipePin),
            Role("swipeMute", Palette.swipeMute),
        ),
        "The app mark" to listOf(
            Role("Mark.paper", Palette.Mark.paper),
            Role("Mark.sky", Palette.Mark.sky),
            Role("Mark.planet", Palette.Mark.planet),
            Role("Mark.atmosphere", Palette.Mark.atmosphere),
            Role("Mark.shadow", Palette.Mark.shadow),
            Role("Mark.fold", Palette.Mark.fold),
            Role("Mark.foldShade", Palette.Mark.foldShade),
        ),
    )
}
