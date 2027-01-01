package com.plainbrowser.ui.feature.sheets

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.SharedInput
import com.plainbrowser.core.storage.ImportedFavorites
import com.plainbrowser.core.storage.ShareAnswer
import com.plainbrowser.core.storage.SharePlace
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.Edge
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.compose.ComposeSheetContent
import com.plainbrowser.ui.designsystem.compose.PlainGlyph
import com.plainbrowser.ui.designsystem.compose.SheetHeader
import com.plainbrowser.ui.designsystem.compose.SheetHeaderButton
import com.plainbrowser.ui.designsystem.compose.SheetHeaderLook
import com.plainbrowser.ui.designsystem.compose.color
import com.plainbrowser.ui.designsystem.compose.dims
import com.plainbrowser.ui.designsystem.compose.headerDensity
import com.plainbrowser.ui.designsystem.compose.rememberReducesMotion
import com.plainbrowser.ui.designsystem.compose.spec
import com.plainbrowser.ui.designsystem.isLargestText
import java.text.NumberFormat

/** What the card of a share shows (iOS: PlainShare/ShareViewController.swift, without the people). On the main thread. */
class ShareCard {
    var input: SharedInput by mutableStateOf(SharedInput.Nothing)
    /** The buttons are there: a link that can be kept, or a list. */
    var canSave by mutableStateOf(false)
    var isSaving by mutableStateOf(false)
    /** What went wrong with the last tap. */
    var failure: ShareAnswer? by mutableStateOf(null)
    /** Where it went. */
    var saved: SharePlace? by mutableStateOf(null)
    /** What came of a list, once it is saved. */
    var counted: ImportedFavorites? by mutableStateOf(null)
}

fun shareCard(context: Context, name: String, card: ShareCard, save: (SharePlace) -> Unit, cancel: () -> Unit): SheetContent = ComposeSheetContent(context, name) { foot ->
    Column(Modifier.fillMaxWidth().semantics { testTagsAsResourceId = true }.testTag("share.card")) {
        SheetHeader(name, look = HEADER, leading = {
            val ink by animateFloatAsState(if (card.saved == null) 1f else 0f, Curve.EaseOut.spec(Motion.quick.duration), label = "cancel")
            Box(Modifier.graphicsLayer { alpha = ink }) {
                SheetHeaderButton(stringResource(Words.string.s_cancel_19766ed6), isEnabled = !card.isSaving && card.saved == null, id = "share.cancel", look = HEADER, action = cancel)
            }
        })
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).fillMaxWidth()
                .padding(start = Spacing.l.dp, end = Spacing.l.dp, top = Spacing.s.dp, bottom = Spacing.l.dp + if (card.canSave) 0.dp else foot),
            Arrangement.spacedBy(Spacing.m.dp),
        ) {
            card.failure?.let { Notice(it) }
            when (val input = card.input) {
                SharedInput.Nothing -> CannotShare()
                is SharedInput.Link -> Preview(Glyph.CopyLink, input.title ?: input.host, if (input.title == null) input.path else input.host)
                is SharedInput.Links -> Preview(Glyph.SharedText, input.urls.take(2).joinToString("\n") { it.take(SharedInput.MAX_TITLE_CHARACTERS) }, null)
                is SharedInput.Text -> Preview(Glyph.SharedText, input.text, null)
            }
        }
        if (card.canSave) Saves(card, foot, save)
    }
}

@Composable private fun words(style: TextStyle, color: PlainColor, weight: FontWeight = FontWeight(style.weight)) = ComposeTextStyle(color = color.color, fontSize = style.sp.sp, fontWeight = weight)

/** What is shared: a header, not the content, so it is short whatever the other app sent. */
@Composable private fun Preview(glyph: Glyph, title: String, detail: String?) = Row(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("share.link"), Arrangement.spacedBy(Spacing.m.dp), Alignment.CenterVertically,
) {
    Box(Modifier.size(PLATE).background(Palette.paperCard.color, RoundedCornerShape(Radius.large.dp)), Alignment.Center) {
        PlainGlyph(glyph, GlyphSize.Row, null, color = Palette.inkSecondary.color)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp)) {
        Text(title, style = words(TextStyle.Subheadline, Palette.textPrimary, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(detail, style = words(TextStyle.Footnote, Palette.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable private fun Notice(answer: ShareAnswer) = Row(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }.testTag("share.notice"), Arrangement.spacedBy(Spacing.s.dp),
) {
    PlainGlyph(Glyph.NotSent, GlyphSize.Status, null, color = Palette.messageFailed.color)
    Text(
        stringResource(if (answer == ShareAnswer.DiskFull) Words.string.s_couldnt_save_this_free_up_space_then_try_1dfd1128 else Words.string.s_couldnt_save_this_try_again_8ceac343),
        style = words(TextStyle.Subheadline, Palette.textPrimary),
    )
}

@Composable private fun CannotShare() = Column(
    Modifier.fillMaxWidth().padding(vertical = Spacing.l.dp).semantics(mergeDescendants = true) {}.testTag("share.status"), Arrangement.spacedBy(Spacing.l.dp), Alignment.CenterHorizontally,
) {
    PlainGlyph(Glyph.CopyLink, GlyphSize.Row, null, Modifier.size(STATUS), Palette.inkSecondary.color)
    Text(stringResource(Words.string.s_plain_can_send_links_and_text_78bc6eef), style = words(TextStyle.Body, Palette.textPrimary), textAlign = TextAlign.Center)
}

/** The two side by side, or one under the other at the largest text and wherever a word would break inside. Their words stop growing where they still fit, as a toolbar's do. */
@Composable private fun Saves(card: ShareCard, foot: Dp, save: (SharePlace) -> Unit) {
    val line = Palette.paperHairline.color
    val isLargest = isLargestText(LocalResources.current)
    // As they last stood with their own words: "Added to Favorites" is longer, and moves nothing.
    val stands = remember(isLargest) { Stands(isLargest) }
    val density = LocalDensity.current
    val spec = Curve.EaseOut.spec<Float>(Motion.crossfadeDuration)
    val list = card.input as? SharedInput.Links
    val places = if (list == null) SharePlace.entries else listOf(SharePlace.Favorites)
    AnimatedContent(
        card.saved, Modifier.fillMaxWidth().drawBehind { drawRect(line, size = Size(size.width, Edge.pixels(density.density).toFloat())) }
            .padding(start = Spacing.l.dp, end = Spacing.l.dp, top = Spacing.m.dp, bottom = Spacing.s.dp + foot),
        transitionSpec = { fadeIn(spec) togetherWith fadeOut(spec) }, label = "saves",
    ) { saved ->
        CompositionLocalProvider(LocalDensity provides remember(density) { headerDensity(density, SAVES_MOST, TextStyle.Subheadline.sp) }) {
            @Composable fun button(place: SharePlace, modifier: Modifier) = 
                SaveButton(place, title(place, isSaved = saved == place, list?.urls?.size, card.counted), isSaved = saved == place, isEnabled = !card.isSaving && card.saved == null, modifier) { save(place) }
            when {
                saved == null -> Beside(stands, isLargest) { for (place in places) button(place, Modifier) }
                // It keeps the height of the two, so nothing moves.
                stands.isStacked -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.s.dp)) {
                    for (place in places) button(place, Modifier.fillMaxWidth().then(if (saved == place) Modifier else Modifier.graphicsLayer { alpha = 0f }))
                }
                else -> button(saved, Modifier.fillMaxWidth())
            }
        }
    }
}

private class Stands(var isStacked: Boolean)

/** All equally wide and high in one line, or each in a line of its own if [isLargest] or if one is too narrow for its longest word. */
@Composable private fun Beside(stands: Stands, isLargest: Boolean, buttons: @Composable () -> Unit) = Layout(buttons, Modifier.fillMaxWidth()) { all, limits ->
    val gap = Spacing.s.dp.roundToPx()
    val wide = limits.maxWidth
    val each = (wide - gap * (all.size - 1)) / all.size
    stands.isStacked = isLargest || all.any { it.minIntrinsicWidth(Constraints.Infinity) > each }
    if (stands.isStacked) {
        val placed = all.map { it.measure(Constraints.fixedWidth(wide)) }
        layout(wide, placed.sumOf { it.height } + gap * (all.size - 1)) { var y = 0; for (one in placed) { one.placeRelative(0, y); y += one.height + gap } }
    } else {
        val high = all.maxOf { it.minIntrinsicHeight(each) }
        val placed = all.map { it.measure(Constraints.fixed(each, high)) }
        layout(wide, high) { placed.forEachIndexed { at, one -> one.placeRelative(at * (each + gap), 0) } }
    }
}

/** @param count how many addresses a list has; null for one link */
@Composable private fun title(place: SharePlace, isSaved: Boolean, count: Int?, counted: ImportedFavorites?): String = when {
    count != null && isSaved && counted != null -> result(count, counted)
    count != null -> stringResource(Words.string.s_share_addtofavorites_f68d4154, count)
    place == SharePlace.ReadingList -> stringResource(if (isSaved) Words.string.s_added_to_reading_list_7fed6aa9 else Words.string.s_read_later_14a22988)
    else -> stringResource(if (isSaved) Words.string.s_added_to_favorites_6f9845c7 else Words.string.s_add_to_favorites_2461cfb0)
}

/** iOS: ImportModel.resultText. Its "Everything in this file" would be wrong here, so nothing new is said as "12 were already in Plain." */
@Composable private fun result(count: Int, counted: ImportedFavorites): String {
    val already = count - counted.added - counted.overLimit
    return listOfNotNull(
        if (counted.added > 0) stringResource(Words.string.s_added_542bf2c0, pluralStringResource(Words.plurals.s_favorites_2436348d, counted.added, counted.added)) else null,
        if (already > 0) pluralStringResource(Words.plurals.s_were_already_in_plain_5f180838, already, already) else null,
        if (counted.overLimit > 0) stringResource(Words.string.s_plain_keeps_up_to_favorites_from_one_imp_9465db2e, NumberFormat.getIntegerInstance().format(FixedChoices.importMaxFavorites)) else null,
    ).joinToString(" ")
}

@Composable private fun SaveButton(place: SharePlace, title: String, isSaved: Boolean, isEnabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val isLater = place == SharePlace.ReadingList
    val size = remember { Animatable(1f) }
    val reducesMotion = rememberReducesMotion()
    LaunchedEffect(isSaved) {
        if (!isSaved || reducesMotion) return@LaunchedEffect
        val _ = size.animateTo(BOUNCE, Curve.EaseOut.spec(Motion.quick.duration))
        val _ = size.animateTo(1f, Motion.quick.spec())
    }
    Row(
        modifier.testTag(if (isLater) "share.readLater" else "share.favorite")
            .then(if (isSaved) Modifier.semantics(mergeDescendants = true) { selected = true; liveRegion = LiveRegionMode.Assertive } else Modifier.clickable(touches, null, isEnabled, role = Role.Button, onClick = onClick))
            .dims(touches).background(Palette.paperCard.color, RoundedCornerShape(50))
            .heightIn(min = Metrics.tapTarget.dp).padding(horizontal = Spacing.m.dp, vertical = Spacing.s.dp),
        Arrangement.spacedBy(Spacing.s.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        PlainGlyph(if (isLater) Glyph.ReadLater else if (isSaved) Glyph.Favorited else Glyph.Favorite, GlyphSize.Row, null, Modifier.graphicsLayer { scaleX = size.value; scaleY = size.value }, Palette.accentOnPaper.color)
        Text(title, style = words(TextStyle.Subheadline, if (isSaved) Palette.accentOnPaper else Palette.textPrimary), textAlign = TextAlign.Center)
    }
}

/** The iPhone's: 48 high from 4 under the edge, in the system's face, which grows up to the last size before the accessibility ones, and no line under it. */
private val HEADER = SheetHeaderLook(Palette.textPrimary, isSerif = false, { headerDensity(it, most = 23f) }, over = 6f, under = 2f, Palette.accent, hasLine = false)
/** ShareChoices.linkPlate. */
private val PLATE = 36.dp
private val STATUS = 32.dp
/** The iPhone's body text at its largest standard size, 21 for 15. */
private const val SAVES_MOST = 21f
/** How far the symbol jumps: the iPhone's bounce by eye, whose size Apple does not name. */
private const val BOUNCE = 1.2f
