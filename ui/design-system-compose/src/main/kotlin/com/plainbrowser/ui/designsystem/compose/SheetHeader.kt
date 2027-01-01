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
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.Edge
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Serif
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle

/** The iPhone's header grows with the text up to its first accessibility size, 28 for 17. */
internal const val HEADER_CAP = 28f / 17f

/**
 * A sheet's pinned header (`SheetHeader` in FeatureUI/Style.swift): the title in the serif face, in the middle between the two sides, over a hairline. It
 * has no ground of its own: the sheet's paper is under it, and the list begins below it.
 *
 * @param shows whether the title is drawn: a screen that says its name itself keeps the header empty until that name has scrolled away. TalkBack has
 *   it all the time
 */
@Composable fun SheetHeader(title: String, modifier: Modifier = Modifier, shows: Boolean = true, leading: @Composable () -> Unit = {}, trailing: @Composable () -> Unit = {}) {
    val density = LocalDensity.current
    val line = Palette.paperHairline.color
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, HEADER_CAP))) {
        Layout(
            modifier = modifier.fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    val thick = Edge.pixels(density.density).toFloat()
                    drawRect(line, Offset(0f, size.height - thick), Size(size.width, thick))
                }
                .padding(start = Spacing.l.dp, end = Spacing.l.dp, top = 12.dp, bottom = 6.dp),
            contents = listOf({ Box { leading() } }, { Title(title, shows) }, { Box { trailing() } }),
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

@Composable private fun Title(title: String, shows: Boolean) {
    val context = LocalContext.current
    val style = TextStyle.Headline
    // The system's serif until ours is read.
    var isRead by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { Serif.load(context) { isRead = true } }
    val face = remember(isRead) { FontFamily(Serif.face(style.sp)) }
    BasicText(
        title, Modifier.graphicsLayer { alpha = if (shows) 1f else 0f }.semantics { heading() },
        ComposeTextStyle(color = Palette.ink.color, fontFamily = face, fontSize = style.sp.sp),
        overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = (style.sp * LEAST).sp, maxFontSize = style.sp.sp, stepSize = 0.25.sp),
    )
}

/** How small the title gets before it is cut. */
private const val LEAST = 0.8f

/** Done, and any other word in the header. [isMain]: the one that ends the sheet. */
@Composable fun SheetHeaderButton(words: String, isMain: Boolean = false, isEnabled: Boolean = true, id: String? = null, action: () -> Unit) {
    HeaderTarget(null, isEnabled, id, if (isMain) Alignment.CenterEnd else Alignment.CenterStart, action) {
        val style = if (isMain) TextStyle.Headline else TextStyle.Body
        Text(words, color = headerInk(isEnabled), fontSize = style.sp.sp, fontWeight = FontWeight(style.weight), softWrap = false, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Back on a pushed screen. [name] is what TalkBack says. */
@Composable fun SheetBack(name: String, action: () -> Unit) = HeaderTarget(name, isEnabled = true, id = "BackButton", Alignment.CenterStart, action) {
    PlainGlyph(Glyph.Back, GlyphSize.SheetBack, null, color = headerInk(true))
}

@Composable private fun headerInk(isEnabled: Boolean) = (if (isEnabled) Palette.accentOnPaper else Palette.inkSecondary).color

@Composable private fun HeaderTarget(name: String?, isEnabled: Boolean, id: String?, alignment: Alignment, action: () -> Unit, content: @Composable () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    Box(
        Modifier.then(if (id != null) Modifier.testTag(id) else Modifier)
            .clickable(touches, indication = null, enabled = isEnabled, onClickLabel = null, role = Role.Button, onClick = action)
            .then(if (name != null) Modifier.semantics { contentDescription = name } else Modifier)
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
