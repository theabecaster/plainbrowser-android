package com.plainbrowser.ui.designsystem.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.plainbrowser.ui.designsystem.BorderedButton
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.isLargestText
import kotlin.math.roundToInt

// The rows of Plain's sheets (FeatureUI/Style.swift). A list is a LazyColumn with [SheetList]'s margins; a card is a run of rows, each with its own part
// of the card's ground, so a long card is as lazy as its rows.

/** The window's menu: the shell gives it to what it shows in a sheet. */
val LocalPlainMenu = staticCompositionLocalOf<PlainMenu?> { null }

/** The list is as narrow as a side pane: it says so once, and no row measures itself. */
val LocalListWidth = staticCompositionLocalOf { Float.MAX_VALUE }

/** The measures of every list in a sheet, in dp. */
object SheetList {
    /** From the header to the first card, and from the sheet's side to a card. */
    const val top = Spacing.l
    const val side = Spacing.l
    /** Between two cards. */
    const val gap = Spacing.xl
    /** From a card's side to its rows' words. */
    const val inset = 20f
    const val corner = 26f
    /** What the words of a row have over and under them. */
    const val upright = 15f
    /** What a card's name has over and under it. */
    const val title = 10f
    /** The lowest row: one line of words. */
    const val lowest = 52f
}

/** A row's place in its card: the first and the last one have the card's corners, and all but the last a line under them. */
enum class CardPlace(internal val isFirst: Boolean, internal val isLast: Boolean) {
    Only(true, true), First(true, false), Middle(false, false), Last(false, true);

    companion object {
        fun of(at: Int, count: Int) = if (count == 1) Only else if (at == 0) First else if (at == count - 1) Last else Middle
    }
}

@Composable internal fun style(style: TextStyle, color: PlainColor) = ComposeTextStyle(color = color.color, fontSize = style.sp.sp, fontWeight = FontWeight(style.weight))

/** A line as high as the iPhone's, whose face stands in a higher one: a row's words make the row's height. */
internal fun ComposeTextStyle.asHigh() = copy(lineHeight = 1.193.em, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

internal fun cardShape(place: CardPlace): RoundedCornerShape {
    val top = if (place.isFirst) SheetList.corner.dp else 0.dp
    val bottom = if (place.isLast) SheetList.corner.dp else 0.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

/** A card's name, over it. */
@Composable fun CardTitle(name: String, modifier: Modifier = Modifier) = Text(
    name, modifier.fillMaxWidth().padding(start = SheetList.inset.dp, end = SheetList.inset.dp).padding(vertical = SheetList.title.dp).semantics { heading() },
    style = style(TextStyle.Headline, Palette.ink).asHigh(),
)

/**
 * A row on its part of a card.
 *
 * @param lineFrom where the line under it begins, in dp from the card's side: under the name, past the symbol's column
 * @param onLongPress opens a row's menu
 */
@Composable fun CardRow(
    place: CardPlace, modifier: Modifier = Modifier, lineFrom: Float = SheetList.inset, id: String? = null, isEnabled: Boolean = true,
    onLongPress: (() -> Unit)? = null, onClick: (() -> Unit)? = null, content: @Composable () -> Unit,
) {
    val part = LocalSwipedPart.current
    val shape = if (part == null) cardShape(place) else RectangleShape
    val hasLine = !place.isLast && part != SwipedPart.Apart
    val line = Palette.paperHairline.color
    val isMirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val touches = remember { MutableInteractionSource() }
    val press = when {
        onLongPress != null -> Modifier.combinedClickable(touches, null, isEnabled, role = Role.Button, onLongClick = onLongPress, onClick = onClick ?: {})
        onClick != null -> Modifier.clickable(touches, null, isEnabled, role = Role.Button, onClick = onClick)
        else -> Modifier
    }
    val isPressed by touches.collectIsPressedAsState()
    val isFocused by touches.collectIsFocusedAsState()
    val wash = Palette.pressed.color
    Box(
        modifier.fillMaxWidth().clip(shape).background(Palette.paperCard.color)
            .drawWithContent {
                if (isPressed || isFocused) drawRect(wash)
                drawContent()
                if (hasLine) {
                    // A list's own line is a whole point, not a pixel, and ends as far from the card's end as its words.
                    val thick = 1.dp.toPx().roundToInt().toFloat()
                    val from = lineFrom.dp.toPx()
                    val end = SheetList.inset.dp.toPx()
                    drawRect(line, Offset(if (isMirrored) end else from, size.height - thick), Size(size.width - from - end, thick))
                }
            }
            .then(if (id != null) Modifier.testTag(id) else Modifier).then(press)
            .heightIn(min = SheetList.lowest.dp).padding(horizontal = SheetList.inset.dp, vertical = SheetList.upright.dp),
        Alignment.CenterStart,
    ) { content() }
}

/** A history or bookmark row's words: title, address and when (`TimedRowLabel`). */
@Composable fun TimedRowLabel(title: String, detail: String, time: String) {
    val shape = TimedRowShape.of(LocalListWidth.current, isLargestText(LocalResources.current))
    val quiet = style(TextStyle.Footnote, Palette.inkHalf).asHigh()
    val figures = quiet.copy(fontFeatureSettings = "tnum")
    val name = @Composable { Text(title, style = style(TextStyle.Body, Palette.ink).asHigh(), maxLines = if (shape == TimedRowShape.Stacked) 2 else 1, overflow = TextOverflow.Ellipsis) }
    val address = @Composable { modifier: Modifier -> Text(detail, modifier, style = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    // One thing for TalkBack: a row is a title, its address and its time.
    Box(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        when (shape) {
            TimedRowShape.Stacked -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                name()
                if (detail.isNotEmpty()) address(Modifier)
                Text(time, style = figures)
            }
            TimedRowShape.TimeBesideDetail -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                name()
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s.dp)) {
                    if (detail.isNotEmpty()) address(Modifier.weight(1f, fill = false).alignByBaseline())
                    Text(time, Modifier.alignByBaseline(), style = figures, maxLines = 1, softWrap = false)
                }
            }
            TimedRowShape.OneLine -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f).alignByBaseline(), Arrangement.spacedBy(2.dp)) {
                    name()
                    if (detail.isNotEmpty()) address(Modifier)
                }
                Text(time, Modifier.alignByBaseline(), style = figures)
            }
        }
    }
}

/** A page in a list that has no times: its name and its address. One thing for TalkBack. */
@Composable fun PageRowLabel(name: String, address: String, modifier: Modifier = Modifier, titleLines: Int = 1) = Column(modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
    Text(name, style = style(TextStyle.Body, Palette.ink).asHigh(), maxLines = titleLines, overflow = TextOverflow.Ellipsis)
    Text(address, style = style(TextStyle.Footnote, Palette.inkHalf).asHigh(), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The width of the symbols' column, in dp: it grows with the text, so the names of a card begin in one line. */
@Composable fun glyphColumn(): Float = with(LocalDensity.current) { COLUMN.sp.toDp().value }

private const val COLUMN = 28f

/** Where the line under a row with a symbol begins ([CardRow]). */
@Composable fun glyphRowLine(): Float = SheetList.inset + glyphColumn() + Spacing.m

/** How far the middle of a line stands over its baseline, as a part of the text's size. */
private const val MIDDLE_OF_LINE = 0.34f

/** A row's symbol in its own column, at the first line of what the row says beside it: words that take a second line begin under the first. */
@Composable fun GlyphRow(glyph: Glyph, isEnabled: Boolean = true, content: @Composable () -> Unit) {
    val middle = with(LocalDensity.current) { (style(TextStyle.Body, Palette.ink).fontSize.toPx() * MIDDLE_OF_LINE).roundToInt() }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.m.dp)) {
        Box(Modifier.width(glyphColumn().dp).alignBy { it.measuredHeight / 2 + middle }, Alignment.Center) {
            PlainGlyph(glyph, GlyphSize.Row, null, color = ink(Palette.accentOnPaper, isEnabled).color)
        }
        Box(Modifier.weight(1f).alignByBaseline()) { content() }
    }
}

/** The check at the end of the row that is chosen. The row itself says so to TalkBack. */
@Composable fun ChosenMark() = PlainGlyph(Glyph.Copied, GlyphSize.Chosen, null, Modifier.trims(0f, 0.1f), Palette.accentOnPaper.color)

/** Takes air from a sign's sides, in parts of its width: our drawings have more around them than the iPhone's, and a sign stands where its ink does. */
internal fun Modifier.trims(start: Float, end: Float) = layout { sign, room ->
    val whole = sign.measure(room)
    layout((whole.width * (1 - start - end)).roundToInt(), whole.height) { whole.placeRelative(-(whole.width * start).roundToInt(), 0) }
}

/** The sign stands in the middle of its line and is higher than the text: the line stays as high as one without a sign. */
private fun Modifier.addsNoHeight() = layout { sign, room ->
    val whole = sign.measure(room)
    layout(whole.width, 0) { whole.placeRelative(0, -whole.height / 2) }
}

/** What nobody can choose now is as faint as a button that does nothing. */
internal fun ink(color: PlainColor, isEnabled: Boolean) = if (isEnabled) color else Palette.inkDisabled

/** A name and its value: side by side, and one under the other at the largest sizes or where the two do not fit a line. */
@Composable private fun Labeled(name: String, isEnabled: Boolean = true, value: (@Composable () -> Unit)?) = FlowRow(
    Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(Spacing.xs.dp), Alignment.CenterVertically,
    maxItemsInEachRow = if (valueStandsUnder(LocalDensity.current)) 1 else Int.MAX_VALUE,
) {
    Text(name, Modifier.padding(end = Spacing.m.dp), style = style(TextStyle.Body, ink(Palette.ink, isEnabled)))
    value?.invoke()
}

/**
 * A row's name and what it stands at ("Search Engine", "Google").
 *
 * @param value null: there is none now
 * @param spoken what TalkBack reads for a value that is short on the screen ("2": "2 friend requests")
 */
@Composable fun ValueLabel(name: String, value: String?, spoken: String? = null, glyph: Glyph? = null, isEnabled: Boolean = true) {
    val words = @Composable {
        Labeled(name, isEnabled, value?.let {
            {
                val mayBreak = isLargestText(LocalResources.current) && Hyphenation.mayBreak(it)
                Text(
                    it, if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier,
                    style = style(TextStyle.Body, Palette.inkHalf).copy(fontFeatureSettings = "tnum", hyphens = if (mayBreak) Hyphens.Auto else Hyphens.None),
                )
            }
        })
    }
    if (glyph != null) GlyphRow(glyph, isEnabled) { words() } else words()
}

/**
 * A row that picks one of a few values from a menu, which opens at the row's value. All of the row opens it.
 *
 * @param choices values that are equal to themselves when they are made anew: other ones close the menu
 * @param chosen null: nobody knows yet, and the row names none
 */
@Composable fun <Choice : Any> ChoiceRow(
    place: CardPlace, name: String, glyph: Glyph, choices: List<Choice>, title: (Choice) -> String, chosen: Choice?, id: String? = null, isEnabled: Boolean = true, choose: (Choice) -> Unit,
) {
    // The menu is this row's, and offers these choices. The row goes, becomes another in the same place, or has others to choose from: the menu goes.
    val anchor = rememberMenuAnchor(id, name, choices)
    CardRow(place, lineFrom = glyphRowLine(), id = id, isEnabled = isEnabled, onClick = {
        val rows = choices.map { MenuItem.Action(title(it), isOn = it == chosen) { choose(it) } }
        anchor.open(listOf(MenuSection(rows)), name)
    }) {
        GlyphRow(glyph, isEnabled) {
            Labeled(name, isEnabled, chosen?.let {
                {
                    Row(Modifier.anchors(anchor), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        Text(title(it), style = style(TextStyle.Body, ink(Palette.accentOnPaper, isEnabled)))
                        PlainGlyph(Glyph.Choose, GlyphSize.Row, null, Modifier.addsNoHeight().trims(0.32f, 0.24f), ink(Palette.accentOnPaper, isEnabled).color)
                    }
                }
            })
        }
    }
}

/**
 * A list's search field, its first row: it scrolls away with the rows.
 *
 * @param clear what TalkBack says for the cross that empties it
 */
@Composable fun SheetSearchRow(state: TextFieldState, prompt: String, clear: String, modifier: Modifier = Modifier, id: String? = null) {
    val ink = Palette.ink.color
    // As on the iPhone the field is 36 high, or as its text, in a row of 52 that takes the finger.
    Box(modifier.fillMaxWidth().heightIn(min = SheetList.lowest.dp).padding(vertical = 6.dp), Alignment.Center) {
        Row(
            // Not clipped: at the largest text the caret is higher than the field.
            Modifier.fillMaxWidth().background(ink.copy(alpha = 0.07f), RoundedCornerShape(50)).heightIn(min = 36.dp).padding(start = 10.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            val isPrivate = isPrivateHere
            FieldGlyph(if (isPrivate) Glyph.PrivateMark else Glyph.Search, GlyphSize.FieldMark, if (isPrivate) Palette.privateAccent else Palette.inkSecondary)
            PlainTextField(
                state, style(TextStyle.Body, Palette.ink), Modifier.weight(1f).then(if (id != null) Modifier.testTag(id) else Modifier),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                decorator = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (state.text.isEmpty()) Text(prompt, style = style(TextStyle.Body, Palette.textTertiary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    }
                },
            )
            if (state.text.isNotEmpty()) {
                val touches = remember { MutableInteractionSource() }
                Box(
                    Modifier.clickable(touches, null, role = Role.Button) { state.clearText() }.semantics { contentDescription = clear }.sizeIn(minWidth = Metrics.tapTarget.dp, minHeight = 36.dp).padding(end = 10.dp).dims(touches),
                    Alignment.CenterEnd,
                ) { FieldGlyph(Glyph.Dismiss, GlyphSize.FieldCross, Palette.inkSecondary) }
            } else Box(Modifier.width(10.dp))
        }
    }
}

/** A sign in a search field. It takes the room of the iPhone's, 1.2 of the text; our drawings have more air around them, which must not make the field higher. */
@Composable private fun FieldGlyph(glyph: Glyph, size: GlyphSize, color: PlainColor) =
    Box(Modifier.size(with(LocalDensity.current) { TextStyle.Body.sp.sp.toDp() } * 1.2f), Alignment.Center) { PlainGlyph(glyph, size, null, Modifier.wrapContentSize(unbounded = true), color.color) }

/**
 * An empty list: its symbol and one sentence, and at most one main button under them.
 *
 * @param shown the sentence with a control's symbol in it, given the place of that symbol; [message] is what TalkBack reads
 */
@Composable fun PaperEmptyState(message: String, glyph: Glyph, modifier: Modifier = Modifier, footer: String? = null, shown: Pair<Glyph, (String) -> String>? = null, action: (@Composable () -> Unit)? = null) =
    Column(modifier.fillMaxWidth().padding(horizontal = Spacing.xl.dp), Arrangement.spacedBy(Spacing.l.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Column(Modifier.semantics(mergeDescendants = true) {}.testTag("sheetEmptyState"), Arrangement.spacedBy(Spacing.s.dp), Alignment.CenterHorizontally) {
            EmptySign(glyph, Modifier.padding(bottom = Spacing.xs.dp))
            if (shown == null) Text(message, style = style(TextStyle.Body, Palette.inkSecondary), textAlign = TextAlign.Center) else WithGlyph(message, shown.first, shown.second)
            footer?.let { Text(it, style = style(TextStyle.Footnote, Palette.inkSecondary), textAlign = TextAlign.Center) }
        }
        action?.invoke()
    }

/** As on the iPhone the sentence stands as far under the sign's strokes whatever their height. Our signs lie in square boxes, and the glasses are low and wider than theirs. */
@Composable private fun EmptySign(glyph: Glyph, modifier: Modifier) {
    val isLow = glyph == Glyph.ReadLater
    val high = with(LocalDensity.current) { (if (isLow) 26.sp else 34.sp).toDp() }
    Box(modifier.height(high), Alignment.Center) {
        PlainGlyph(glyph, if (isLow) GlyphSize.EmptyWide else GlyphSize.Empty, null, Modifier.wrapContentSize(unbounded = true), Palette.inkSecondary.color)
    }
}

@Composable private fun WithGlyph(message: String, glyph: Glyph, words: (String) -> String) {
    val (before, after) = words(SYMBOL).split(SYMBOL).let { it.first() to it.drop(1).joinToString("") }
    val text = buildAnnotatedString {
        append(before)
        appendInlineContent(SYMBOL)
        append(after)
    }
    val inline = InlineTextContent(Placeholder(1.1.em, 1.2.em, PlaceholderVerticalAlign.TextCenter)) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { PlainGlyph(glyph, GlyphSize.Row, null, Modifier.wrapContentSize(unbounded = true), Palette.inkSecondary.color) }
    }
    Text(text, Modifier.clearAndSetSemantics { contentDescription = message }, style = style(TextStyle.Body, Palette.inkSecondary), textAlign = TextAlign.Center, inlineContent = mapOf(SYMBOL to inline))
}

private const val SYMBOL = "\uFFFC"

/** A search that found nothing: [words] repeat what was typed, [advice] stands under them. */
@Composable fun NothingFound(words: String, advice: String, modifier: Modifier = Modifier) =
    Column(modifier.fillMaxWidth().padding(horizontal = Spacing.xl.dp).semantics(mergeDescendants = true) {}.testTag("nothingFound"), Arrangement.spacedBy(Spacing.xs.dp), Alignment.CenterHorizontally) {
        PlainGlyph(Glyph.Search, GlyphSize.NothingFound, null, Modifier.padding(bottom = 10.dp), Palette.textSecondary.color)
        Text(words, style = style(TextStyle.Title3, Palette.textPrimary).copy(fontWeight = FontWeight.Bold), textAlign = TextAlign.Center)
        Text(advice, style = style(TextStyle.Title3, Palette.textSecondary), textAlign = TextAlign.Center)
    }

/** A list that could not be read: one sentence and [again], never the empty state. */
@Composable fun ReadFailed(message: String, glyph: Glyph, again: String, modifier: Modifier = Modifier, retry: () -> Unit) = PaperEmptyState(message, glyph, modifier) {
    WordButton(again, style(TextStyle.Body, Palette.accentOnPaper), id = "sheetTryAgain", onClick = retry)
}

/** A rare action that deletes, last on its screen and set apart: red words with no ground. Beside the words a tap does nothing. */
@Composable fun QuietDestructiveButton(words: String, modifier: Modifier = Modifier, isEnabled: Boolean = true, id: String? = null, onClick: () -> Unit) =
    WordButton(words, style(TextStyle.Body, BorderedButton.destructive), modifier, isEnabled, id, onClick)

/** A target as high as Android asks for in the place of the iPhone's: it reaches a little over and under it, where nothing else takes a finger. */
private fun Modifier.reachesOver() = layout { target, room ->
    val whole = target.measure(room)
    val over = (Metrics.tapTarget - Metrics.controlSize).dp.roundToPx()
    layout(whole.width, whole.height - over) { whole.place(0, -over / 2) }
}

@Composable private fun WordButton(words: String, style: ComposeTextStyle, modifier: Modifier = Modifier, isEnabled: Boolean = true, id: String? = null, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    Box(
        modifier.reachesOver().then(if (id != null) Modifier.testTag(id) else Modifier).clickable(touches, null, isEnabled, role = Role.Button, onClick = onClick)
            .sizeIn(minWidth = Metrics.tapTarget.dp, minHeight = Metrics.tapTarget.dp).padding(horizontal = Spacing.l.dp).dims(touches, rest = if (isEnabled) 1f else 0.45f),
        Alignment.Center,
    ) { Text(words, style = style, textAlign = TextAlign.Center) }
}
