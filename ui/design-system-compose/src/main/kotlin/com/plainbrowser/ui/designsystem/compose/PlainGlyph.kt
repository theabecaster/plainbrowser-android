package com.plainbrowser.ui.designsystem.compose

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize

/** A glyph, as big as the Views draw it in the same place; an arrow points the way the text around it is read. [description] is null where words say the same. */
@Composable fun PlainGlyph(glyph: Glyph, size: GlyphSize, description: String?, modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    val context = LocalContext.current
    val side = with(LocalDensity.current) { size.pixels(context).toDp() }
    Icon(painterResource(glyph.drawable(size)), description, modifier.size(side), color)
}
