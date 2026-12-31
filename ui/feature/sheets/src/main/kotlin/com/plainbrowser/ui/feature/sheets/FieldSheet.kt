package com.plainbrowser.ui.feature.sheets

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.compose.ComposeSheetContent
import com.plainbrowser.ui.designsystem.compose.color

/** One field in Compose, for tests of the window. Only the app's measured and debug builds ask for it, so R8 leaves it out of a release. */
fun fieldSheet(context: Context, name: String): SheetContent = ComposeSheetContent(context, name) { foot ->
    val words = stringResource(Words.string.s_address_56ef8f20)
    BasicTextField(
        rememberTextFieldState(),
        Modifier.fillMaxWidth().padding(Spacing.xl.dp).padding(bottom = foot).semantics { contentDescription = words },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.ink.color), lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(Palette.accentOnPaper.color),
    )
}
