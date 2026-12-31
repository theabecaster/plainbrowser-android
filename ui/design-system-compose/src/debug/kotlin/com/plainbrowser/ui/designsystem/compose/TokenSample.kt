package com.plainbrowser.ui.designsystem.compose

import android.content.Context
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.Spacing

/** A card in Compose, in debug builds alone: the token screen shows it beside the same card in Views, and the two may not differ. */
fun tokenSample(context: Context, title: String, text: String): View = PlainComposeHost(context, "token") {
    val shape = RoundedCornerShape(Radius.large.dp)
    Column(
        Modifier.fillMaxWidth().background(Palette.paperCard.color, shape).border(with(LocalDensity.current) { hairline }, Palette.paperHairline.color, shape).padding(Spacing.l.dp),
        Arrangement.spacedBy(Spacing.s.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.titleSmall, color = Palette.inkSecondary.color)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s.dp)) {
            for (glyph in listOf(Glyph.Back, Glyph.PrivateBrowsing, Glyph.Share, Glyph.Disclosure)) PlainGlyph(glyph, GlyphSize.Row, description = null, color = Palette.accentOnPaper.color)
        }
    }
}
