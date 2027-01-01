package com.plainbrowser.ui.designsystem.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.Serif
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle

/** A row that opens another screen of its sheet: its name, what it stands at, and the chevron that says so. */
@Composable fun ScreenRow(place: CardPlace, name: String, value: String?, glyph: Glyph, id: String? = null, isEnabled: Boolean = true, onClick: () -> Unit) =
    CardRow(place, lineFrom = glyphRowLine(), id = id, isEnabled = isEnabled, onClick = onClick) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.s.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { ValueLabel(name, value, glyph = glyph, isEnabled = isEnabled) }
            PlainGlyph(Glyph.Disclosure, GlyphSize.Disclosure, null, color = Palette.textTertiary.color)
        }
    }

/** A row that asks the phone for something: its symbol and its words, in the ink of every other row. */
@Composable fun AskingRow(place: CardPlace, words: String, glyph: Glyph, modifier: Modifier = Modifier, id: String? = null, onClick: () -> Unit) =
    CardRow(place, modifier, lineFrom = glyphRowLine(), id = id, onClick = onClick) { ValueLabel(words, null, glyph = glyph) }

/** A row that leaves the sheet for a page: its name, and at the edge the arrow that says so. */
@Composable fun LeavingRow(place: CardPlace, name: String, id: String? = null, onClick: () -> Unit) = CardRow(place, id = id, onClick = onClick) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.m.dp), Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), style = style(TextStyle.Body, Palette.ink))
        PlainGlyph(Glyph.Leaves, GlyphSize.Row, null, Modifier.addsNoHeight(), color = Palette.inkSecondary.color)
    }
}

/** A row that does something at once: its words in the accent, and quiet while there is nothing to do. */
@Composable fun WordRow(place: CardPlace, words: String, isEnabled: Boolean = true, id: String? = null, onClick: () -> Unit) =
    CardRow(place, id = id, isEnabled = isEnabled, onClick = onClick) { Text(words, style = style(TextStyle.Body, ink(Palette.accentOnPaper, isEnabled))) }

/**
 * A row that takes something away for good: its words in red, and while that [runs] the turning sign at its end. It asks first.
 *
 * @param anchor its words and the room beside them, where the question points
 */
@Composable fun RemovingRow(place: CardPlace, words: String, runs: Boolean, anchor: MenuAnchor, id: String? = null, onClick: () -> Unit) = CardRow(place, id = id, isEnabled = !runs, onClick = onClick) {
    Row(Modifier.fillMaxWidth().anchors(anchor), Arrangement.spacedBy(Spacing.s.dp), Alignment.CenterVertically) {
        Text(words, Modifier.weight(1f), style = style(TextStyle.Body, Palette.destructive))
        if (runs) TurningSign()
    }
}

/** A text of a sheet in one of Plain's styles. */
@Composable fun composeStyle(style: TextStyle, color: PlainColor): ComposeTextStyle = style(style, color)

/** The app's name as the intro writes it (`DisplayText`): in the serif, over a coral stroke that ends like the fold of the icon. */
@Composable fun DisplayName(name: String) {
    val context = LocalContext.current
    var isRead by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { Serif.load(context) { isRead = true } }
    val face = remember(isRead) { FontFamily(Serif.face(DISPLAY)) }
    var words by remember { mutableStateOf<TextLayoutResult?>(null) }
    val coral = Palette.coral.color
    Text(
        name,
        Modifier.padding(horizontal = 10.dp).semantics { heading() }.drawBehind {
            val laid = words ?: return@drawBehind
            val base = laid.firstBaseline
            val descent = laid.getLineBottom(0) - base
            val thick = maxOf(3.dp.toPx(), (base - laid.getLineTop(0)) * 0.13f)
            val top = base + descent * UNDER
            val left = laid.getLineLeft(0) - 1.dp.toPx()
            val right = laid.getLineRight(0) + 1.dp.toPx()
            drawPath(Path().apply { moveTo(left, top); lineTo(right + thick, top); lineTo(right, top + thick); lineTo(left, top + thick); close() }, coral)
        },
        style = ComposeTextStyle(color = Palette.ink.color, fontFamily = face, fontSize = DISPLAY.sp, letterSpacing = (-0.3).sp), maxLines = 1, onTextLayout = { words = it },
    )
}

private const val DISPLAY = 36f
/** Where the stroke begins under the letters, as a part of the line's room there: as far from them as on the iPhone, whose line has less. */
private const val UNDER = 0.26f
