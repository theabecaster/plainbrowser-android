package com.plainbrowser.ui.designsystem.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.Edge
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.Serif
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle

/**
 * How a header is drawn. Every sheet of Plain's has [Paper]; a card that another app shows has the system's text in its own places.
 *
 * @param grows how far its words grow with the text
 * @param over the air over its 44 dp, and [under] them
 * @param action the colour of its buttons, which take the look themselves
 */
class SheetHeaderLook(val ink: PlainColor, val isSerif: Boolean, val grows: (Density) -> Density, val over: Float, val under: Float, val action: PlainColor, val hasLine: Boolean) {
    companion object { val Paper = SheetHeaderLook(Palette.ink, isSerif = true, { headerDensity(it, GlyphSize.HEADER_MOST) }, over = 12f, under = 6f, Palette.accentOnPaper, hasLine = true) }
}

/**
 * A sheet's pinned header (`SheetHeader` in FeatureUI/Style.swift): the title in the serif face, in the middle between the two sides, over a hairline. It
 * has no ground of its own: the sheet's paper is under it, and the list begins below it.
 *
 * @param shows whether the title is drawn: a screen that says its name itself keeps the header empty until that name has scrolled away. TalkBack has
 *   it all the time
 */
@Composable fun SheetHeader(
    title: String, modifier: Modifier = Modifier, shows: Boolean = true, look: SheetHeaderLook = SheetHeaderLook.Paper, leading: @Composable () -> Unit = {}, trailing: @Composable () -> Unit = {},
) {
    val density = LocalDensity.current
    val line = Palette.paperHairline.color
    CompositionLocalProvider(LocalDensity provides remember(density, look) { look.grows(density) }) {
        Layout(
            modifier = modifier.fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    if (!look.hasLine) return@drawWithContent
                    val thick = Edge.pixels(density.density).toFloat()
                    drawRect(line, Offset(0f, size.height - thick), Size(size.width, thick))
                }
                .padding(start = Spacing.l.dp, end = Spacing.l.dp, top = look.over.dp, bottom = look.under.dp),
            contents = listOf({ Box { leading() } }, { Title(title, shows, look) }, { Box { trailing() } }),
        ) { (leadings, titles, trailings), constraints ->
            val width = constraints.maxWidth
            val gap = Spacing.m.dp.roundToPx()
            fun needs(side: Measurable) = side.maxIntrinsicWidth(Constraints.Infinity)
            val (left, right) = HeaderPlace.sides(needs(leadings.first()), needs(trailings.first()), width, gap)
            val first = leadings.first().measure(Constraints(maxWidth = left))
            val last = trailings.first().measure(Constraints(maxWidth = right))
            val name = titles.first()
            val place = HeaderPlace.of(name.maxIntrinsicWidth(Constraints.Infinity), width, first.width, last.width, gap)
            val drawn = name.measure(Constraints(maxWidth = place.room))
            // The iPhone's height: a button's target is larger, and reaches into the air over and under the words.
            val over = (Metrics.tapTarget - Metrics.controlSize).dp.roundToPx()
            val height = maxOf(Metrics.controlSize.dp.roundToPx(), first.height - over, last.height - over, drawn.height)
            layout(width, height) {
                // TalkBack reads them in this order: the way out, the name, what the sheet does.
                first.placeRelative(0, (height - first.height) / 2)
                drawn.placeRelative(place.center - drawn.width / 2, (height - drawn.height) / 2)
                last.placeRelative(width - last.width, (height - last.height) / 2)
            }
        }
    }
}

@Composable private fun Title(title: String, shows: Boolean, look: SheetHeaderLook) {
    val style = TextStyle.Headline
    BasicText(
        title, Modifier.graphicsLayer { alpha = if (shows) 1f else 0f }.semantics { heading() },
        ComposeTextStyle(color = look.ink.color, fontFamily = if (look.isSerif) serif(style) else null, fontWeight = if (look.isSerif) null else FontWeight(style.weight), fontSize = style.sp.sp),
        overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
        autoSize = WholeOrLess(style.sp, LEAST),
    )
}

/** The system's serif until ours is read. */
@Composable private fun serif(style: TextStyle): FontFamily {
    val context = LocalContext.current
    var isRead by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { Serif.load(context) { isRead = true } }
    val size = with(LocalDensity.current) { style.sp.sp.toDp().value }
    return remember(isRead, size) { FontFamily(Serif.face(size)) }
}

/**
 * A line at its own size wherever that fits, and else as large as does, down to [least] of it. Compose's steps count up from the least size and end a part of a
 * step under the largest.
 */
data class WholeOrLess(private val sp: Float, private val least: Float) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val whole = performLayout(constraints, text, sp.sp)
        if (whole.lineCount == 0 || !whole.isLineEllipsized(0)) return sp.sp
        return with(TextAutoSize.StepBased(minFontSize = (sp * least).sp, maxFontSize = sp.sp, stepSize = 0.25.sp)) { getFontSize(constraints, text) }
    }
}

/** How small the title gets before it is cut. */
private const val LEAST = 0.8f

/** Android's semibold is 8 % stronger than the iPhone's. At this weight the two have the same strokes, at 17 and at 28. */
private const val MAIN_WEIGHT = 525

/** Done, and any other word in the header. [isMain]: the one that ends the sheet. [spoken]: what TalkBack says, where that is not [words]. */
@Composable fun SheetHeaderButton(words: String, isMain: Boolean = false, isEnabled: Boolean = true, id: String? = null, spoken: String? = null, look: SheetHeaderLook = SheetHeaderLook.Paper, hint: String? = null, action: () -> Unit) {
    HeaderTarget(spoken, isEnabled, id, if (isMain) Alignment.CenterEnd else Alignment.CenterStart, action, hint) {
        val style = if (isMain) TextStyle.Headline else TextStyle.Body
        Text(words, color = headerInk(isEnabled, look), fontSize = style.sp.sp, fontWeight = FontWeight(if (isMain) MAIN_WEIGHT else style.weight), softWrap = false, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** What a button leads to, for TalkBack alone: it says [hint] after the name. */
fun Modifier.hinted(hint: String?) = if (hint == null) this else semantics { stateDescription = hint }

/** Back on a pushed screen. [name] is what TalkBack says. */
@Composable fun SheetBack(name: String, action: () -> Unit) = HeaderTarget(name, isEnabled = true, id = "BackButton", Alignment.CenterStart, action) {
    PlainGlyph(Glyph.Back, GlyphSize.SheetBack, null, Modifier.trims(0.264f, 0f), headerInk(true, SheetHeaderLook.Paper))
}

@Composable private fun headerInk(isEnabled: Boolean, look: SheetHeaderLook) = (if (isEnabled) look.action else Palette.inkSecondary).color

@Composable private fun HeaderTarget(name: String?, isEnabled: Boolean, id: String?, alignment: Alignment, action: () -> Unit, hint: String? = null, content: @Composable () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    Box(
        Modifier.then(if (id != null) Modifier.testTag(id) else Modifier)
            .clickable(touches, indication = null, enabled = isEnabled, onClickLabel = null, role = Role.Button, onClick = action)
            .then(if (name != null) Modifier.semantics { contentDescription = name } else Modifier)
            .hinted(hint)
            .sizeIn(minWidth = Metrics.tapTarget.dp, minHeight = Metrics.tapTarget.dp)
            .dims(touches),
        alignment,
    ) { content() }
}

/** Under a finger the words dim, as every plain button's do. */
@Composable fun Modifier.dims(touches: MutableInteractionSource, rest: Float = 1f): Modifier {
    val isPressed by touches.collectIsPressedAsState()
    val ink by animateFloatAsState(if (isPressed) PRESSED else rest, Curve.EaseOut.spec(Motion.quick.duration), label = "press")
    return graphicsLayer { alpha = ink }
}

private const val PRESSED = 0.35f
