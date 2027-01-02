package com.plainbrowser.ui.feature.sheets

import android.content.Context
import android.content.res.Configuration
import android.graphics.RectF
import android.view.ContextThemeWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageSheetActions
import com.plainbrowser.core.browsercore.PageSheetAddress
import com.plainbrowser.core.browsercore.PageSheetCell
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.PageSheetModel
import com.plainbrowser.core.browsercore.PageSheetRow
import com.plainbrowser.core.browsercore.pageSheetChipScale
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Edge
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.LargeLabelled
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.compose.ComposeSheetContent
import com.plainbrowser.ui.designsystem.compose.PlainGlyph
import com.plainbrowser.ui.designsystem.compose.WholeOrLess
import com.plainbrowser.ui.designsystem.compose.color
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * The page sheet: the page's address and what can be done with it (PageSheet.swift, SH-063). It draws [model] and tells [actions] of each tap; what the sheet does then is the shell's.
 *
 * It has one size of text, the phone's usual one. Three or four cells share its width, and their words would be cut as the text grew. A finger that rests on a cell shows it large.
 */
fun pageSheet(context: Context, name: String, model: StateFlow<PageSheetModel>, actions: PageSheetActions): SheetContent {
    val place = context.withUsualText()
    val taps = Taps(place, actions)
    lateinit var content: ComposeSheetContent
    content = ComposeSheetContent(place, name) { foot ->
        val shown by model.collectAsState()
        BoxWithConstraints { PageSheetColumn(shown, taps, foot, constraints.maxHeight, content.isPopover) }
    }
    return object : SheetContent by content {
        private val inWindow = IntArray(2)

        override fun labelled(x: Float, y: Float) = taps.at(x, y)
        override fun place(id: String, into: RectF): Boolean {
            val place = taps.place(id) ?: return false
            view.getLocationInWindow(inWindow)
            into.set(inWindow[0] + place.left, inWindow[1] + place.top, inWindow[0] + place.right, inWindow[1] + place.bottom)
            return true
        }
        override fun gone() {
            taps.copies = 0
            content.gone()
        }
    }
}

private fun Context.withUsualText(): Context =
    if (resources.configuration.fontScale <= 1f) this else ContextThemeWrapper(this, 0).apply { applyOverrideConfiguration(Configuration().apply { fontScale = 1f }) }

/** Where the cells stand, and what a tap on one does. */
private class Taps(private val context: Context, val actions: PageSheetActions) {
    private class Spot(val cell: PageSheetCell, val place: Rect)
    private val spots = HashMap<PageSheetItem, Spot>()

    /** Copy Link answers where it stands. */
    var copies by mutableIntStateOf(0)

    fun press(cell: PageSheetCell) {
        actions.chosen(cell.item)
        if (cell.item == PageSheetItem.CopyLink) copies++
    }

    fun stands(cell: PageSheetCell, place: Rect) { spots[cell.item] = Spot(cell, place) }
    fun left(item: PageSheetItem) { spots.remove(item) }
    fun place(id: String) = spots.values.firstOrNull { it.cell.item.id == id }?.place

    fun at(x: Float, y: Float): LargeLabelled? = spots.values.firstOrNull { it.place.contains(Offset(x, y)) }?.cell?.let { cell ->
        val face = face(cell.item, cell.isOn)
        object : LargeLabelled {
            override val label = context.getString(face.name)
            override val glyph = face.glyph
            override val hasMenu = false
            override val isEnabled = cell.isEnabled
            override fun press() = press(cell)
        }
    }
}

@Composable private fun PageSheetColumn(model: PageSheetModel, taps: Taps, foot: Dp, room: Int, isPopover: Boolean) = Rows(
    Modifier.fillMaxWidth().semantics { testTagsAsResourceId = true }.testTag("pageSheet").verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l.dp), foot, room, isPopover,
) {
    model.address?.let { AddressRow(it, taps) }
    if (model.tiles.isNotEmpty()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = scaleFor(model.tiles, maxWidth, gap = Spacing.s.dp, inset = Spacing.xs.dp)
            // One height for all, also when one has a second line.
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(Spacing.s.dp)) { for (cell in model.tiles) Tile(cell, taps, scale, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
    for (row in model.rows) when (row) {
        is PageSheetRow.One -> FullRow(row.cell, taps)
        is PageSheetRow.Chips -> ChipsRow(row.cells, taps)
    }
}

/** The rows with the space that [PageSheetSpacing] gives them in [room], in pixels, which the foot is a part of. */
@Composable private fun Rows(modifier: Modifier, foot: Dp, room: Int, isPopover: Boolean, rows: @Composable () -> Unit) = Layout(rows, modifier) { parts, limits ->
    val placed = parts.map { it.measure(limits.copy(minHeight = 0)) }
    val own = placed.sumOf { it.height }
    val gaps = maxOf(placed.size - 1, 0)
    val spacing = PageSheetSpacing.of(own, gaps, room - foot.roundToPx(), isPopover) { it.dp.toPx().toInt() }
    layout(limits.maxWidth, spacing.height(own, gaps) + foot.roundToPx()) {
        var y = spacing.top
        for (part in placed) {
            part.place(0, y)
            y += part.height + spacing.gap
        }
    }
}

private val corner = RoundedCornerShape(Radius.large.dp)
private const val DIMMED = 0.35f

@Composable private fun Modifier.card(shape: RoundedCornerShape = corner, isOn: Boolean = false): Modifier {
    val density = LocalDensity.current
    val thin = with(density) { Edge.pixels(this.density).toDp() }
    return clip(shape).background(Palette.paperCard.color).border(if (isOn) thin * 1.5f else thin, if (isOn) Palette.accentOnPaper.color else Palette.paperHairline.color, shape)
}

/** A tap, the look of a press, and what TalkBack and the large label ask of [cell]. */
@Composable private fun Modifier.cell(cell: PageSheetCell, taps: Taps, says: String = stringResource(face(cell.item, cell.isOn).name)): Modifier {
    DisposableEffect(cell.item) { onDispose { taps.left(cell.item) } }
    val running = if (cell.running > 0) stringResource(Words.string.s_in_progress_64fa50e8, cell.running) else null
    return onGloballyPositioned { taps.stands(cell, it.boundsInRoot()) }.testTag(cell.item.id)
        .press(cell.isEnabled) { taps.press(cell) }
        // After the press, or this would take the press away too. With a child that says something, Compose would give the name to a node of its own.
        .clearAndSetSemantics {
            contentDescription = says
            if (running != null) stateDescription = running
            if (cell.isOn) selected = true
        }
}

@Composable private fun Modifier.press(isEnabled: Boolean = true, label: String? = null, act: () -> Unit): Modifier {
    val touches = remember { MutableInteractionSource() }
    val isPressed by touches.collectIsPressedAsState()
    val isFocused by touches.collectIsFocusedAsState()
    val wash = Palette.pressed.color
    return drawBehind { if (isPressed || isFocused) drawRect(wash) }.clickable(touches, null, isEnabled, label, Role.Button, act)
}

@Composable private fun PageSheetCell.ink(on: Color = Palette.accentOnPaper.color, off: Color): Color = (if (isOn) on else off).let { if (isEnabled) it else it.copy(alpha = it.alpha * DIMMED) }

@Composable private fun Words(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, lines: Int = 1, align: TextAlign = TextAlign.Center, scale: Float = 1f) = BasicText(
    text, modifier, androidx.compose.ui.text.TextStyle(color = color, fontSize = (style.sp * scale).sp, fontWeight = FontWeight(style.weight), textAlign = align),
    overflow = TextOverflow.Ellipsis, maxLines = lines,
)

// --- The address ---

@Composable private fun AddressRow(address: PageSheetAddress, taps: Taps) {
    var isCopied by remember { mutableStateOf(false) }
    LaunchedEffect(taps.copies) {
        isCopied = taps.copies > 0
        delay(FixedChoices.copiedConfirmation)
        isCopied = false
    }
    Row(
        Modifier.fillMaxWidth().card(RoundedCornerShape(ADDRESS_HEIGHT.dp / 2)).height(IntrinsicSize.Min).heightIn(min = ADDRESS_HEIGHT.dp).padding(horizontal = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (cell in listOfNotNull(address.back, address.forward)) RoundButton(cell, taps)
        Host(address, taps, Modifier.weight(1f).fillMaxHeight())
        RoundButton(address.copy, taps, isCopied)
        address.reload?.let { RoundButton(it, taps) }
    }
}

@Composable private fun Host(address: PageSheetAddress, taps: Taps, modifier: Modifier) {
    // The profile first, then what is wrong, in one quiet line.
    val notes = listOfNotNull(address.profile, if (address.isNotSecure) stringResource(Words.string.s_not_secure_b819a647) else null)
    val says = (listOf(address.host) + notes).joinToString(", ")
    val most = TextStyle.Headline.sp
    Column(
        modifier.testTag("pageSheet.address").clip(corner)
            .press(label = stringResource(Words.string.s_edits_the_address_3e642508), act = taps.actions::editAddress).clearAndSetSemantics { contentDescription = says }.padding(Spacing.xs.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        // It shrinks a little before its front is cut: a site is known by its end.
        BasicText(
            address.host, style = androidx.compose.ui.text.TextStyle(color = Palette.ink.color, fontSize = most.sp, fontWeight = FontWeight(TextStyle.Headline.weight), textAlign = TextAlign.Center),
            overflow = TextOverflow.StartEllipsis, softWrap = false, maxLines = 1, autoSize = WholeOrLess(most, FixedChoices.pageSheetHostScale.toFloat()),
        )
        if (notes.isNotEmpty()) Words(notes.joinToString(" · "), TextStyle.Caption1, Palette.inkSecondary.color)
    }
}

@Composable private fun RoundButton(cell: PageSheetCell, taps: Taps, isCopied: Boolean = false) {
    val copied = stringResource(Words.string.s_copied_8d525e5f)
    val face = face(cell.item, cell.isOn)
    Box(
        Modifier.width(Metrics.controlSize.dp).height(ADDRESS_HEIGHT.dp).clip(corner)
            .semantics { if (cell.item == PageSheetItem.CopyLink) liveRegion = LiveRegionMode.Polite }
            .cell(cell, taps, says = if (isCopied) copied else stringResource(face.name)),
        Alignment.Center,
    ) { PlainGlyph(if (isCopied) Glyph.Copied else face.glyph, GlyphSize.SheetButton, null, color = cell.ink(off = Palette.ink.color)) }
}

// --- Tiles, chips and rows ---

/** A sign is drawn from the middle of less room than its box takes: the iPhone's words stand that close to it. */
private fun Modifier.signRoom(height: Float) = width(SIGN_WIDTH.dp).height(height.dp).wrapContentSize(unbounded = true)

private val PageSheetFace.cellSize get() = if (glyph == Glyph.ReadLater) GlyphSize.SheetButtonWide else GlyphSize.SheetButton

@Composable private fun Tile(cell: PageSheetCell, taps: Taps, scale: Float, modifier: Modifier) {
    val face = face(cell.item, cell.isOn)
    Column(
        modifier.heightIn(min = TILE_HEIGHT.dp).card(isOn = cell.isOn).cell(cell, taps).padding(Spacing.xs.dp, Spacing.m.dp, Spacing.xs.dp, Spacing.s.dp),
        Arrangement.spacedBy(Spacing.s.dp), Alignment.CenterHorizontally,
    ) {
        PlainGlyph(face.glyph, if (face.glyph == Glyph.Translate) GlyphSize.TileWide else GlyphSize.Tile, null, Modifier.signRoom(TILE_SIGN), color = cell.ink(off = Palette.ink.color))
        Words(stringResource(face.caption), TextStyle.Footnote, cell.ink(off = Palette.inkSecondary.color), scale = scale)
    }
}

@Composable private fun ChipsRow(cells: List<PageSheetCell>, taps: Taps) = BoxWithConstraints(Modifier.fillMaxWidth().card().padding(Spacing.xs.dp)) {
    val isByWords = cells.size > EVEN_CHIPS
    val scale = scaleFor(cells, maxWidth, gap = if (isByWords) Spacing.xs.dp else 0.dp, isByWords = isByWords)
    SharedRow(Modifier.fillMaxWidth(), isByWords) { Chips(cells, taps, scale) }
}

/** One size for all words of a row, so that none is cut while they could all be a little smaller. Cells of one width have [inset] at each side of their word. */
@Composable private fun scaleFor(cells: List<PageSheetCell>, width: Dp, gap: Dp, inset: Dp = 0.dp, isByWords: Boolean = false): Float {
    val words = cells.map { stringResource(face(it.item, it.isOn).caption) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(words, width, density) {
        val style = androidx.compose.ui.text.TextStyle(fontSize = TextStyle.Footnote.sp.sp, fontWeight = FontWeight(TextStyle.Footnote.weight))
        val own = words.map { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width }
        val room = with(density) { width.roundToPx() - gap.roundToPx() * (words.size - 1) }
        if (isByWords) wordScale(own.sum(), room) else wordScale(own.max(), room / words.size - with(density) { inset.roundToPx() } * 2)
    }
}

/** Letters do not shrink evenly: a hair less than what would just fit. */
internal fun wordScale(own: Int, room: Int): Float = if (own <= room) 1f else (room.toFloat() / own - 0.01f).coerceAtLeast(FixedChoices.pageSheetChipScale)

@Composable private fun Chips(cells: List<PageSheetCell>, taps: Taps, scale: Float) {
    for (cell in cells) {
        val face = face(cell.item, cell.isOn)
        Column(
            Modifier.clip(corner).cell(cell, taps).heightIn(min = Metrics.controlSize.dp).padding(vertical = Spacing.s.dp),
            Arrangement.spacedBy(Spacing.xs.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            PlainGlyph(face.glyph, face.cellSize, null, Modifier.signRoom(CHIP_SIGN), color = cell.ink(off = Palette.ink.color))
            Words(stringResource(face.caption), TextStyle.Footnote, cell.ink(off = Palette.inkSecondary.color), scale = scale)
        }
    }
}

/**
 * Its cells side by side, equally wide. Five places do not fit so ("Reading List" needs more than a fifth): by their words, each is as wide as its own and gets an equal share of what is left.
 */
@Composable private fun SharedRow(modifier: Modifier, isByWords: Boolean, cells: @Composable () -> Unit) = Layout(cells, modifier) { parts, limits ->
    val gap = if (isByWords) Spacing.xs.dp.roundToPx() else 0
    val room = limits.maxWidth - gap * (parts.size - 1)
    val own = if (isByWords) parts.map { it.maxIntrinsicWidth(Constraints.Infinity) } else parts.map { 0 }
    val share = (room - own.sum()) / parts.size
    val widths = own.map { maxOf(it + share, 0) }
    val height = parts.zip(widths).maxOf { (part, width) -> part.maxIntrinsicHeight(width) }
    val placed = parts.zip(widths).map { (part, width) -> part.measure(Constraints.fixed(width, height)) }
    layout(limits.maxWidth, height) {
        var x = 0
        for (part in placed) {
            part.placeRelative(x, 0)
            x += part.width + gap
        }
    }
}

@Composable private fun FullRow(cell: PageSheetCell, taps: Taps) {
    val face = face(cell.item, cell.isOn)
    Row(
        Modifier.fillMaxWidth().card().cell(cell, taps).heightIn(min = ROW_HEIGHT.dp).padding(PaddingValues(Spacing.l.dp, Spacing.m.dp)),
        Arrangement.spacedBy(Spacing.m.dp), Alignment.CenterVertically,
    ) {
        PlainGlyph(face.glyph, face.cellSize, null, Modifier.signRoom(CHIP_SIGN), color = cell.ink(off = Palette.ink.color))
        Column(Modifier.weight(1f)) {
            Words(stringResource(face.name), TextStyle.Body, cell.ink(on = Palette.ink.color, off = Palette.ink.color), lines = Int.MAX_VALUE, align = TextAlign.Start)
            if (cell.running > 0) Words(stringResource(Words.string.s_in_progress_64fa50e8, cell.running), TextStyle.Footnote, Palette.inkSecondary.color, lines = Int.MAX_VALUE, align = TextAlign.Start)
        }
        if (cell.item.opensMenu) PlainGlyph(Glyph.Disclosure, GlyphSize.Disclosure, null, color = Palette.inkSecondary.color)
    }
}

// The iPhone's cards, measured from hairline to hairline. Compose lets a finger and TalkBack find a row 48 high: it reaches into the gaps.
private const val ADDRESS_HEIGHT = 50f
private const val TILE_HEIGHT = 69.3f
private const val ROW_HEIGHT = 46f
/** The room of a sign over or beside its words, so that both stand where the iPhone's do. */
private const val TILE_SIGN = 24f
private const val CHIP_SIGN = 18f
private const val SIGN_WIDTH = 24f
/** So many share a row equally. */
private const val EVEN_CHIPS = 4
