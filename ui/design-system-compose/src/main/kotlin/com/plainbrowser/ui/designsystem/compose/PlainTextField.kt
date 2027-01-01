package com.plainbrowser.ui.designsystem.compose

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.caretBlink
import com.plainbrowser.ui.designsystem.Caret
import com.plainbrowser.ui.designsystem.Palette
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Every field in Compose: one line, with the caret of the address field in the accent of paper, where they all stand. Compose's own can be neither round nor higher than its line, so it is clear, and stays only
 * because the field scrolls along with it.
 *
 * @param decorator what stands around the words, which it is given
 */
@Composable fun PlainTextField(
    state: TextFieldState, textStyle: TextStyle, modifier: Modifier = Modifier, keyboardOptions: KeyboardOptions = KeyboardOptions.Default, onKeyboardAction: KeyboardActionHandler? = null,
    decorator: @Composable (words: @Composable () -> Unit) -> Unit = { it() },
) {
    val touches = remember { MutableInteractionSource() }
    val scroll = rememberScrollState()
    val lines = remember { Lines() }
    val hasKeys = touches.collectIsFocusedAsState().value && LocalWindowInfo.current.isWindowFocused
    var isLit by remember { mutableStateOf(false) }
    LaunchedEffect(hasKeys, state.text, state.selection) {
        isLit = hasKeys
        // Each letter begins the time anew, so it stands still while somebody types.
        while (hasKeys) {
            delay(FixedChoices.caretBlink)
            isLit = !isLit
        }
    }
    val color = Palette.accentOnPaper.color
    BasicTextField(
        state, modifier, textStyle = textStyle, keyboardOptions = keyboardOptions, onKeyboardAction = onKeyboardAction, lineLimits = TextFieldLineLimits.SingleLine, onTextLayout = { lines.now = it },
        interactionSource = touches, cursorBrush = SolidColor(Color.Transparent), scrollState = scroll,
        decorator = { words ->
            decorator {
                Box(Modifier.drawWithContent {
                    drawContent()
                    val at = state.selection
                    val layout = lines.now()
                    if (!isLit || !at.collapsed || layout == null) return@drawWithContent
                    val place = layout.getCursorRect(at.end.coerceAtMost(layout.layoutInput.text.length))
                    val wide = Caret.WIDTH.dp.toPx().roundToInt().toFloat()
                    val high = Caret.HEIGHT * textStyle.fontSize.toPx()
                    // In a mirrored layout the field scrolls from its other end.
                    val scrolled = if (layoutDirection == LayoutDirection.Rtl) scroll.maxValue - scroll.value else scroll.value
                    val left = (place.left - scrolled).coerceIn(0f, maxOf(0f, size.width - wide))
                    drawRoundRect(color, Offset(left, place.center.y - high / 2), Size(wide, high), CornerRadius(wide / 2))
                }) { words() }
            }
        },
    )
}

/** Where the words stand, asked for as the caret is drawn. */
private class Lines { var now: () -> TextLayoutResult? = { null } }
