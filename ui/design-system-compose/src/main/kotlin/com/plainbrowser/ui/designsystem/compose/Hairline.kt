package com.plainbrowser.ui.designsystem.compose

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.plainbrowser.ui.designsystem.Edge

/** The width for `Modifier.border` that draws as many pixels as the Views' line. Compose rounds a width up, so it is a hair under the whole pixels. */
val Density.hairline: Dp get() = ((Edge.pixels(density) - 0.01f) / density).dp
