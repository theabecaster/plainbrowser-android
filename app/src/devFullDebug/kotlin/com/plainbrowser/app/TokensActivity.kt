package com.plainbrowser.app

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.plainbrowser.platform.android.installSignposts
import com.plainbrowser.ui.designsystem.Edge
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PaletteRoles
import com.plainbrowser.ui.designsystem.Paper
import com.plainbrowser.ui.designsystem.PlainColor
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.Serif
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.compose.WaitingSample
import com.plainbrowser.ui.designsystem.compose.glassSamples
import com.plainbrowser.ui.designsystem.compose.progressSamples
import com.plainbrowser.ui.designsystem.compose.toastSamples
import com.plainbrowser.ui.designsystem.compose.toggleSamples
import com.plainbrowser.ui.designsystem.compose.tokenSample
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.setTextStyle
import com.plainbrowser.ui.designsystem.withPrivateLook

/**
 * Plain Dev's screen for the design tokens (docs/plan/03, step P3-01): those that are built, drawn by the code that every
 * later screen uses. It stays and follows while the phone goes dark or takes higher contrast; the palette is there in every look at once. The
 * parts of the chrome (P3-06) are the real ones and can be pressed.
 *
 * `--ez private true` shows it as a private surface and `--ez mirrored true` as for a language that is read from the right, both in the same
 * activity (scripts/token-shots.sh). An Arabic phone does not show the second: Android lays out for the language the app has, which is English there.
 */
class TokensActivity : ComponentActivity() {
    private var isPrivate = false
    private lateinit var scroll: ScrollView
    /** The activity, or the private context in it: every view is made with it. */
    private lateinit var place: Context

    override fun onCreate(savedInstanceState: Bundle?) {
        installSignposts()
        super.onCreate(savedInstanceState)
        // Its pictures show every tier, also from an emulator, which has no blurs across windows.
        GlassForTests.set(isOpaque = false)
        isPrivate = intent.getBooleanExtra(PRIVATE, false)
        show()
        mirror(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        mirror(intent)
        val wanted = intent.getBooleanExtra(PRIVATE, false)
        if (wanted == isPrivate) return scroll.scrollTo(0, 0)
        isPrivate = wanted
        show()
    }

    private fun mirror(intent: Intent) {
        window.decorView.layoutDirection = if (intent.getBooleanExtra(MIRRORED, false)) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LOCALE
    }

    private fun show() {
        place = withPrivateLook(isPrivate)
        val column = vertical()
        fun add(view: View, above: Float) = column.addView(
            view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(above) },
        )
        fun heading(text: String) = add(label(text, TextStyle.Title2, Palette.ink), above = Spacing.xl * 1.5f)

        add(label("Plain Dev", TextStyle.LargeTitle, Palette.ink), above = Spacing.xl)
        add(label("Colours, type, glyphs and paper. The browser comes next.", TextStyle.Body, Palette.inkSecondary), above = Spacing.xs)

        heading("Toasts")
        add(toastSamples(place), above = Spacing.s)
        heading("Progress")
        add(progressSamples(place), above = 0f)
        heading("On and off, and waiting")
        add(toggleSamples(place), above = Spacing.s)
        add(WaitingSample(place), above = Spacing.s)
        heading("Glass over cards, and over a page")
        add(glassSamples(place), above = Spacing.m)
        heading("One card, drawn twice")
        add(Columns(place, minimum = maxOf(sp(HALF).toInt(), 4 * (GlyphSize.Row.pixels(place) + dp(Spacing.s)) + 2 * dp(Spacing.l)), gap = dp(Spacing.m)).apply {
            addView(card("Views", "Drawn by Android's Views"))
            addView(tokenSample(place, "Compose", "Drawn by Jetpack Compose"))
        }, above = Spacing.m)
        heading("Type")
        add(typeSizes(), above = Spacing.s)
        heading("Serif")
        add(serifs(), above = Spacing.s)
        heading("Read from the left, and from the right")
        for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) add(bar(direction), above = Spacing.m)
        heading("Our own drawings")
        add(ownDrawings(), above = Spacing.m)
        heading("Glyphs")
        add(GlyphsView(place), above = Spacing.m)
        heading("Springs")
        add(SpringsView(place), above = Spacing.m)
        heading("Palette")
        add(Columns(place, minimum = dp(PANEL), gap = dp(Spacing.l)).apply { looks.forEach { (name, look) -> addView(panel(name, look)) } }, above = Spacing.m)

        scroll = ScrollView(place).apply {
            clipToPadding = false
            addView(column)
        }
        // The page ends below the status bar, so its marks never lie on what scrolls by. At the bottom it runs on under the gesture bar.
        val ground = FrameLayout(place).apply {
            Paper.applyTo(this)
            addView(scroll)
        }
        ground.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val side = dp(Spacing.l)
            view.setPadding(0, bars.top, 0, 0)
            scroll.setPadding(bars.left + side, 0, bars.right + side, bars.bottom + dp(Spacing.xl))
            WindowInsets.CONSUMED
        }
        setContentView(ground)
        // The theme gave the window its first ground and the marks of its bars; from here on they go with the look.
        ground.followLook { look ->
            window.setBackgroundDrawable(ColorDrawable(Paper.flat(look)))
            val light = APPEARANCE_LIGHT_STATUS_BARS or APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (look.isDark) 0 else light, light)
        }
    }

    /** One list on a phone, so nothing stands between its halves there. */
    private fun typeSizes() = Columns(place, minimum = dp(PANEL), gap = dp(Spacing.l), rowGap = 0).apply {
        for (half in TextStyle.entries.chunked((TextStyle.entries.size + 1) / 2)) addView(vertical().apply {
            for (style in half) addView(label("${style.name} ${style.sp.toInt()}", style, Palette.ink).apply { setPadding(0, dp(Spacing.xs), 0, dp(Spacing.xs)) })
        })
    }

    /** The three weights with the letters that Spanish adds, at Android's usual and its largest text setting, whichever the phone has. */
    private fun serifs() = Columns(place, minimum = dp(PANEL), gap = dp(Spacing.l)).apply {
        for (percent in listOf(100, 200)) addView(vertical().apply {
            val scaled = createConfigurationContext(Configuration(resources.configuration).apply { fontScale = percent / 100f }).resources.displayMetrics
            for (weight in listOf(Serif.REGULAR, Serif.SEMIBOLD, Serif.BLACK)) {
                val size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TextStyle.Title3.sp, scaled)
                addView(label("$weight, $percent %", TextStyle.Caption1, Palette.inkSecondary).apply { setPadding(0, dp(Spacing.s), 0, 0) })
                addView(label("Mañana, pingüino: ¿qué tal? ¡Así!", TextStyle.Title3, Palette.ink).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
                    fun face() { typeface = Serif.face(size / scaled.density, weight) }
                    face()
                    Serif.load(context, ::face)
                })
            }
        })
    }

    /** Back at the beginning of the line and the disclosure mark at its end. */
    private fun bar(direction: Int) = LinearLayout(place).apply {
        layoutDirection = direction
        gravity = Gravity.CENTER_VERTICAL
        val side = cell(GlyphSize.Header)
        val cell = LinearLayout.LayoutParams(side, side)
        addView(GlyphView(place, Glyph.Back, GlyphSize.Header, Palette.accentOnPaper), cell)
        addView(label("Back, and where a row leads", TextStyle.Body, Palette.ink), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(GlyphView(place, Glyph.Disclosure, GlyphSize.Disclosure, Palette.inkSecondary), cell)
    }

    /** What no set of symbols has: the plane and the seal beside text and large, and the private mark in its three drawings. */
    private fun ownDrawings() = vertical().apply {
        val sizes = listOf(GlyphSize.Status, GlyphSize.Row, GlyphSize.Disclosure, GlyphSize.Header)
        val side = sizes.maxOf(::cell)
        val cell = LinearLayout.LayoutParams(side + dp(Spacing.s), side)
        addView(LinearLayout(place).apply { for (glyph in listOf(Glyph.SendInPlain, Glyph.Verified)) addView(GlyphView(place, glyph, GlyphSize.Row, Palette.accentOnPaper), cell) })
        val large = dp(LARGE)
        addView(LinearLayout(place).apply {
            for (glyph in listOf(Glyph.SendInPlain, Glyph.Verified)) {
                addView(GlyphView(place, glyph, GlyphSize.Row, Palette.accentOnPaper, side = large), LinearLayout.LayoutParams(large + dp(Spacing.xl), large))
            }
        })
        for (glyph in listOf(Glyph.PrivateBrowsing, Glyph.PrivateMark, Glyph.LeavePrivate)) addView(LinearLayout(place).apply {
            for (size in sizes) addView(GlyphView(place, glyph, size, Palette.accentOnPaper), cell)
        })
    }

    private fun card(title: String, text: String) = vertical().apply {
        val edge = dp(Spacing.l)
        setPadding(edge, edge, edge, edge)
        val shape = GradientDrawable().apply { cornerRadius = dp(Radius.large).toFloat() }
        background = shape
        followLook { look ->
            shape.setColor(Palette.paperCard[look])
            shape.setStroke(Edge.pixels(resources.displayMetrics.density), Palette.paperHairline[look])
        }
        addView(label(title, TextStyle.Headline, Palette.ink))
        addView(label(text, TextStyle.Subheadline, Palette.inkSecondary).apply { setPadding(0, dp(Spacing.s), 0, dp(Spacing.s)) })
        addView(LinearLayout(place).apply {
            val side = GlyphSize.Row.pixels(place)
            for (glyph in listOf(Glyph.Back, Glyph.PrivateBrowsing, Glyph.Share, Glyph.Disclosure)) {
                addView(GlyphView(place, glyph, GlyphSize.Row, Palette.accentOnPaper), LinearLayout.LayoutParams(side, side).apply { marginEnd = dp(Spacing.s) })
            }
        })
    }

    /** One look on its own paper, with every role of the palette. It stays in that look, whatever the phone does. */
    private fun panel(name: String, look: Look) = vertical().apply {
        Paper.applyTo(this, look)
        val edge = dp(Spacing.l)
        setPadding(edge, edge, edge, edge)
        clipToOutline = true
        outlineProvider = RoundedEdge(dp(PANEL_CORNER).toFloat())
        val title = LinearLayout(place).apply { gravity = Gravity.CENTER_VERTICAL }
        title.addView(label(name, TextStyle.Title3, Palette.ink, look), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        for (glyph in listOf(if (look.isPrivate) Glyph.PrivateMark else Glyph.PrivateBrowsing, Glyph.Reader, Glyph.Share, Glyph.More)) {
            title.addView(GlyphView(place, glyph, GlyphSize.Row, Palette.accentOnPaper, look), LinearLayout.LayoutParams(cell(GlyphSize.Row), cell(GlyphSize.Row)))
        }
        addView(title)
        for ((group, roles) in PaletteRoles.groups) {
            addView(label(group, TextStyle.Footnote, Palette.inkSecondary, look).apply { setPadding(0, dp(Spacing.l), 0, dp(Spacing.s)) })
            addView(SwatchesView(place, look, roles))
        }
    }

    /** Room for a glyph, which grows with the text. */
    private fun cell(size: GlyphSize) = maxOf(dp(GLYPH_CELL), size.pixels(place))

    private fun vertical() = LinearLayout(place).apply { orientation = LinearLayout.VERTICAL }

    /** In the look of the screen, or in [look] for good. */
    private fun label(text: String, style: TextStyle, color: PlainColor, look: Look? = null) = TextView(place).apply {
        this.text = text
        setTextStyle(style)
        // By the side the screen is read from, as Compose and the iPhone do it; left alone, a TextView goes by the words.
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        if (look == null) followLook { setTextColor(color[it]) } else setTextColor(color[look])
    }

    private companion object {
        const val PRIVATE = "private"
        const val MIRRORED = "mirrored"
        const val PANEL = 300f
        const val HALF = 150f
        const val PANEL_CORNER = 24f
        const val GLYPH_CELL = 32f
        const val LARGE = 112f
        val looks = listOf(
            "Day" to Look.Day, "Night" to Look.Night, "Coal" to Look.Coal, "Day, high contrast" to Look(isDark = false, isHighContrast = true),
            "Night, high contrast" to Look(isDark = true, isHighContrast = true),
            "Coal, high contrast" to Look(isDark = true, isPrivate = true, isHighContrast = true),
        )
    }
}
