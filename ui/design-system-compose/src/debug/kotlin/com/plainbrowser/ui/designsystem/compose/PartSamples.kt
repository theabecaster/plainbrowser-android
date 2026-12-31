package com.plainbrowser.ui.designsystem.compose

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.ui.designsystem.ChromeScrim
import com.plainbrowser.ui.designsystem.GlassBackdrop
import com.plainbrowser.ui.designsystem.GlassShape
import com.plainbrowser.ui.designsystem.GlassTint
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionStage
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PaperToastView
import com.plainbrowser.ui.designsystem.PlaceMark
import com.plainbrowser.ui.designsystem.ProgressBarView
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.Toast
import com.plainbrowser.ui.designsystem.ToggleCircleButton
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.WaitingClock
import com.plainbrowser.ui.designsystem.WaitingRhythm
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.followReduceMotion
import com.plainbrowser.ui.designsystem.setTextStyle

// The parts of the chrome (docs/plan/03, step P3-06), in debug builds alone: on the token screen, and in the pictures that a test on a phone takes. The
// words are the samples' own, of no language file.

private fun Context.dp(value: Float) = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics))
private fun Context.sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

/** Toasts that stand, each in a place of its own. */
fun toastSamples(place: Context): View = column(place).apply {
    // The shadows reach past their places, the last one's past the column.
    clipChildren = false
    clipToPadding = false
    setPadding(0, 0, 0, place.dp(Spacing.xl))
    val samples = listOf(
        Toast("Tab closed", button = Toast.Button("Reopen"), stay = Toast.Stay.WhileWorking),
        Toast("Saving as PDF…", stay = Toast.Stay.WhileWorking),
        Toast("a-very-long-file-name-of-a-yearly-report-2026.pdf didn't download", name = "a-very-long-file-name-of-a-yearly-report-2026.pdf", stay = Toast.Stay.WhileWorking),
        Toast("", button = Toast.Button("Reopen Tab", Glyph.Retry), stay = Toast.Stay.WhileWorking),
        Toast("Plain has news about your account, and it takes a sentence of two lines.", button = Toast.Button("Show"), stay = Toast.Stay.UntilTouched),
    )
    for (sample in samples) {
        val host = SampleHost(place)
        val toast = PaperToastView(place)
        host.addView(toast, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(host, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, place.high(if (sample.text.length > 40) LONG else SHORT)))
        toast.show(sample, animated = false)
    }
}

/** The parts over a page, light or dark: a toast with a long action, one whose action is a glyph alone, glass with its glow, a load and a button that is on. */
fun pageSamples(place: Context, isDark: Boolean): View = FrameLayout(place).apply {
    val gap = place.dp(Spacing.m)
    addView(Behind(place, isDark), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    val parts = column(place).apply { clipChildren = false }
    addView(parts)
    val toasts = listOf(
        Toast("Se cerraron 12 pestañas", button = Toast.Button("Volver a abrir todas las pestañas que se cerraron", Glyph.Retry), stay = Toast.Stay.WhileWorking) to TALL,
        Toast("Desplázate para leer", button = Toast.Button("", Glyph.Close, spoken = "Cerrar"), stay = Toast.Stay.WhileWorking, takesOnlyItsButton = true) to LONG,
        Toast("Tab closed", button = Toast.Button("Reopen"), stay = Toast.Stay.WhileWorking) to SHORT,
    )
    for ((sample, high) in toasts) {
        val toast = PaperToastView(place)
        parts.addView(SampleHost(place).apply { addView(toast) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, place.high(high)))
        toast.show(sample, animated = false)
    }
    val control = FrameLayout(place).apply { clipChildren = false }
    val scrim = ChromeScrim(place, FixedChoices.chromeGlowFeather, FixedChoices.chromeGlowInset, FixedChoices.chromeGlowOpacity)
    control.addView(scrim)
    // Messages is on glass of its own beside the pill, as in the iPhone's bar.
    val glass = GlassView(place)
    val round = GlassView(place)
    control.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        scrim.shapes = listOf(glass, round).map { RectF(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
    }
    glass.addView(words(place, "example.com", Palette.ink), FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    val button = ToggleCircleButton.messages(place).apply { contentDescription = "Messages"; setOn(true, animated = false) }
    round.addView(button, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    val bar = ProgressBarView(place)
    // Along the foot, inside the capsule's straight run, as the pill has it (AddressPill.swift).
    glass.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, place.dp(2.5f), Gravity.BOTTOM).apply {
        val side = place.dp(BAR / 2 - Spacing.xs)
        setMargins(side, 0, side, place.dp(Spacing.xxs))
    })
    bar.setProgress(0.6, animated = false)
    control.addView(glass, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = place.dp(BAR + Spacing.s) })
    control.addView(round, FrameLayout.LayoutParams(place.dp(BAR), place.dp(BAR), Gravity.END))
    parts.addView(control, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, place.dp(BAR)).apply { setMargins(gap, gap, gap, gap * 2) })
}

/** What a toast's shadow and paper reach past. */
private class SampleHost(context: Context) : FrameLayout(context) { init { clipChildren = false } }

/** A page's load early and late, and a transfer before it began and half way. */
fun progressSamples(place: Context): View = column(place).apply {
    for ((share, track) in listOf(0.2 to false, 0.8 to false, 0.0 to true, 0.5 to true)) {
        val bar = ProgressBarView(place, track)
        addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, place.dp(2.5f)).apply { topMargin = place.dp(Spacing.m) })
        bar.begin()
        bar.setProgress(share, animated = false)
    }
}

/** Off and on. A tap turns each. */
fun toggleSamples(place: Context): View = LinearLayout(place).apply {
    val messages = { ToggleCircleButton.messages(place).apply { contentDescription = "Messages" } }
    for ((button, isOn) in listOf(messages() to false, messages() to true)) {
        button.setOn(isOn, animated = false)
        button.setOnClickListener { button.setOn(!button.isOn) }
        addView(button)
    }
}

/** Someone types: the one thing on this screen that moves by itself, while it is seen. */
@SuppressLint("ViewConstructor")
class WaitingSample(context: Context) : LinearLayout(context), WaitingClock.Wait {
    override val stage: MotionStage = ViewStage(this)
    private val dots = List(3) { View(context) }

    init {
        setPadding(0, context.dp(Spacing.s), 0, context.dp(Spacing.s))
        // The dots rise into the padding.
        clipToPadding = false
        val side = context.dp(Spacing.s)
        for (dot in dots) {
            val shape = ShapeDrawable(OvalShape())
            dot.background = shape
            dot.followLook { shape.setTint(Palette.textSecondary[it]) }
            addView(dot, LayoutParams(side, side).apply { marginEnd = context.dp(Spacing.xs) })
        }
        followReduceMotion { if (isShown) WaitingClock.shared.start(this) }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) WaitingClock.shared.start(this) else WaitingClock.shared.stop(this)
    }

    override fun beat(seconds: Double) = dots.forEachIndexed { at, dot ->
        val up = WaitingRhythm.dot(at, seconds)
        dot.alpha = WaitingRhythm.ink(up).toFloat()
        dot.translationY = -(up * Motion.typingDotLift * resources.displayMetrics.density).toFloat()
    }

    override fun rest() = dots.forEach {
        it.alpha = Motion.typingDotStill.toFloat()
        it.translationY = 0f
    }
}

/** Glass over cards that Plain draws, which it blurs, and over a page, which it cannot: there it has a glow under it. A tap marks its place. */
fun glassSamples(place: Context): View = column(place).apply {
    for (isPage in listOf(false, true)) {
        val host = FrameLayout(place)
        val drawing = Behind(place)
        val behind = GlassBackdrop(place).apply { addView(drawing) }
        host.addView(behind)
        val gap = place.dp(Spacing.m)
        val high = place.dp(44f)
        for ((at, tint) in listOf(GlassTint.Control, GlassTint.Card).withIndex()) {
            val control = FrameLayout(place).apply { clipChildren = false }
            val glass = GlassView(place, if (at == 0) GlassShape.Capsule else GlassShape.Rounded(Radius.large), tint)
            if (isPage) {
                val scrim = ChromeScrim(place, FixedChoices.chromeGlowFeather, FixedChoices.chromeGlowInset, FixedChoices.chromeGlowOpacity)
                control.addView(scrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                control.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ -> scrim.shapes = listOf(RectF(0f, 0f, (right - left).toFloat(), (bottom - top).toFloat())) }
            } else glass.backdrop = behind
            glass.addView(words(place, if (at == 0) "example.com" else "A card of words over it", Palette.ink), FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            control.addView(glass, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            control.setOnClickListener { PlaceMark.show(control) }
            host.addView(control, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, high).apply { setMargins(gap, gap + at * (high + gap), gap, 0) })
        }
        addView(host, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (high + gap) * 2 + gap).apply { topMargin = if (isPage) gap else 0 })
    }
}

/** What a page or a list of cards may look like at its worst: small dark words on white beside strong colours. */
private class Behind(context: Context, private val isDark: Boolean = false) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = context.dp(13f).toFloat() }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(if (isDark) Color.BLACK else Color.WHITE)
        paint.color = if (isDark) Color.WHITE else Color.BLACK
        val line = context.dp(16f)
        for (at in 1..height / line) canvas.drawText("The quick brown fox jumps over the lazy dog and runs on and on", 0f, (at * line).toFloat(), paint)
        val third = width / 3f
        for ((at, color) in listOf(if (isDark) Color.WHITE else Color.BLACK, Color.rgb(230, 40, 60)).withIndex()) {
            paint.color = color
            canvas.drawRect(third * (at + 1), 0f, third * (at + 1.6f), height.toFloat(), paint)
        }
    }
}

private fun column(place: Context) = LinearLayout(place).apply { orientation = LinearLayout.VERTICAL }

private fun words(place: Context, text: String, color: com.plainbrowser.ui.designsystem.PlainColor) = TextView(place).apply {
    this.text = text
    maxLines = 1
    setTextStyle(TextStyle.Subheadline)
    followLook { setTextColor(color[it]) }
}

/** A place for a toast that grows with its text: so many times the size of its letters, and the room around it. */
private fun Context.high(letters: Float) = dp(Spacing.xl) + (sp(TextStyle.Subheadline.sp) * letters).toInt()

private const val SHORT = 4.3f
private const val LONG = 7.5f
private const val TALL = 11.4f
/** The address bar's height in dp. */
private const val BAR = 48f
