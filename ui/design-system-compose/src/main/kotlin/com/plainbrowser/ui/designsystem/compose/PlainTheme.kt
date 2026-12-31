package com.plainbrowser.ui.designsystem.compose

import android.app.UiModeManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.isPrivateLook
import com.plainbrowser.ui.designsystem.withPrivateLook

/** Whether a [PlainTheme] around this is private. Not the whole answer, which is [isPrivateHere]: a view around it may be private too. */
private val LocalPrivateLook = staticCompositionLocalOf { false }

/**
 * Whether what is composed here belongs to private browsing. Private wins: a private view around it says so, or a [PlainTheme] around it, also
 * one that opened the dialog or the sheet this stands in. So nothing inside turns regular because somebody forgot to pass it on.
 */
val isPrivateHere: Boolean
    @Composable @ReadOnlyComposable get() = LocalPrivateLook.current || LocalContext.current.isPrivateLook

/** The look that [PlainTheme] gives what is in it. */
val LocalLook = staticCompositionLocalOf<Look> { error("No PlainTheme around this") }

/** A role of [Palette] on this surface: `Palette.ink.color`. The same numbers as the Views'. */
val PlainColor.color: Color
    @Composable @ReadOnlyComposable get() = Color(this[LocalLook.current])

/**
 * Around everything of ours in Compose. Material's parts get Plain's colours and type; the wallpaper's are never taken.
 * The content of a window of its own, a dialog, a popup or a sheet, begins with it as well: that window has a context of its own, and the
 * views in there take their look from it.
 *
 * [isPrivate]: what is in it is private, and Coal by itself, in a light app too. It comes from around it; `true` is the way in, and `false`
 * the only way out, for a part of a private surface that is not.
 */
@Composable fun PlainTheme(isPrivate: Boolean = isPrivateHere, content: @Composable () -> Unit) {
    val around = LocalContext.current
    val context = remember(around, isPrivate) { around.withPrivateLook(isPrivate) }
    val dark = isSystemInDarkTheme()
    val manager = remember(context) { context.getSystemService(UiModeManager::class.java) }
    var contrast by remember(manager) { mutableStateOf(manager.contrast) }
    DisposableEffect(manager) {
        val listener = UiModeManager.ContrastChangeListener { contrast = it }
        manager.addContrastChangeListener(context.mainExecutor, listener)
        onDispose { manager.removeContrastChangeListener(listener) }
    }
    val look = Look(isDark = dark, isHighContrast = Look.isHigh(contrast)).let { if (isPrivate) it.inPrivate else it }
    CompositionLocalProvider(LocalContext provides context, LocalPrivateLook provides isPrivate, LocalLook provides look) {
        MaterialTheme(colorScheme = remember(look) { plainColorScheme(look) }, typography = plainTypography) {
            CompositionLocalProvider(LocalContentColor provides Palette.ink.color, content = content)
        }
    }
}

/** Every role of Material's that a part of it could show, from [Palette]. */
fun plainColorScheme(look: Look): ColorScheme {
    fun PlainColor.on() = Color(this[look])
    val ground = (if (look.isPrivate) Palette.privateBackground else Palette.background).on()
    val card = Palette.paperCard.on()
    val ink = Palette.ink.on()
    val quiet = Palette.inkSecondary.on()
    val accent = Palette.accentOnPaper.on()
    val onAccent = Palette.onAccentOnPaper.on()
    return (if (look.isDark) darkColorScheme() else lightColorScheme()).copy(
        primary = accent, onPrimary = onAccent, primaryContainer = accent, onPrimaryContainer = onAccent, inversePrimary = accent,
        secondary = accent, onSecondary = onAccent, secondaryContainer = Palette.surface.on(), onSecondaryContainer = ink,
        tertiary = accent, onTertiary = onAccent, tertiaryContainer = Palette.surface.on(), onTertiaryContainer = ink,
        background = ground, onBackground = ink, surface = ground, onSurface = ink, surfaceVariant = card, onSurfaceVariant = quiet, surfaceTint = Color.Transparent,
        inverseSurface = ink, inverseOnSurface = ground, error = Palette.messageFailed.on(), onError = ground, errorContainer = card, onErrorContainer = Palette.messageFailed.on(),
        outline = Palette.sheetGrabber.on(), outlineVariant = Palette.paperHairline.on(), scrim = Palette.sheetScrim.on(),
        surfaceBright = card, surfaceDim = ground, surfaceContainer = card, surfaceContainerHigh = card, surfaceContainerHighest = card,
        surfaceContainerLow = card, surfaceContainerLowest = ground,
        primaryFixed = accent, primaryFixedDim = accent, onPrimaryFixed = onAccent, onPrimaryFixedVariant = onAccent,
        secondaryFixed = card, secondaryFixedDim = card, onSecondaryFixed = ink, onSecondaryFixedVariant = quiet,
        tertiaryFixed = card, tertiaryFixedDim = card, onTertiaryFixed = ink, onTertiaryFixedVariant = quiet,
    )
}

private fun TextStyle.compose() = ComposeTextStyle(fontSize = sp.sp, fontWeight = FontWeight(weight))

/** Plain's sizes in Material's slots, so a part of Material that nobody styled is not the odd one out. */
internal val plainTypography = Typography(
    displayLarge = TextStyle.LargeTitle.compose(), displayMedium = TextStyle.LargeTitle.compose(), displaySmall = TextStyle.LargeTitle.compose(),
    headlineLarge = TextStyle.LargeTitle.compose(), headlineMedium = TextStyle.Title1.compose(), headlineSmall = TextStyle.Title2.compose(),
    titleLarge = TextStyle.Title3.compose(), titleMedium = TextStyle.Headline.compose(), titleSmall = TextStyle.Subheadline.compose(),
    bodyLarge = TextStyle.Body.compose(), bodyMedium = TextStyle.Subheadline.compose(), bodySmall = TextStyle.Footnote.compose(),
    labelLarge = TextStyle.Headline.compose(), labelMedium = TextStyle.Caption1.compose(), labelSmall = TextStyle.Caption2.compose(),
)
