package com.plainbrowser.ui.shell

import android.graphics.Color
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.ControlVisibility.Hidden
import com.plainbrowser.core.browsercore.ControlVisibility.Shown
import com.plainbrowser.core.browsercore.FirstFrame
import com.plainbrowser.core.browsercore.HistoryReach
import com.plainbrowser.core.browsercore.KeyHandOff
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageReport
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.PageTrackers
import com.plainbrowser.core.browsercore.PillPage
import com.plainbrowser.core.browsercore.SiteAppearance
import com.plainbrowser.core.browsercore.SiteFacts
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.SitePermissionValue
import com.plainbrowser.core.browsercore.SiteSettingsItem
import com.plainbrowser.core.browsercore.WindowMemory
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.Toast
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pictures of the bar for a person to look at, in `files/bar` of this test app: one sheet for each look, with a line of words over each state. The sheets of the
 * iPhone's bar have the same states in the same order (build/phone-bar-proof).
 */
@RunWith(AndroidJUnit4::class)
class BarPicturesTest {
    @Test fun day() = sheet("day")
    @Test fun night() = sheet("night", isDark = true)
    @Test fun private() = sheet("private", isPrivate = true)
    @Test fun largeText() = sheet("large-text", fontScale = 2f)
    @Test fun spanish() = sheet("spanish", language = "es")
    @Test fun mirrored() = sheet("mirrored", isMirrored = true)
    @Test fun narrow() = sheet("360-dp", width = 360)
    @Test fun narrowPrivateLargeText() = sheet("360-dp-private-large-text", width = 360, isPrivate = true, fontScale = 2f)

    // Beside the iPhone's own pictures: its width in points, its page, its ground, in the order they were taken in.
    @Test fun besideByDay() = sheet("beside-day", width = 440, rows = beside(0xFFE2EFDF))
    @Test fun besideByNight() = sheet("beside-night", isDark = true, width = 402, rows = beside(0xFF152354))
    @Test fun besidePrivate() = sheet("beside-private", isPrivate = true, width = 440, rows = beside(0xFF1A1A1A).filterIndexed { at, _ -> at < 2 })

    @Test fun besideNarrow() = sheet("beside-narrow", width = 375, rows = beside(0xFFE2EFDF, isNarrow = true))
    @Test fun besideLargeText() = sheet("beside-large-text", width = 402, fontScale = 2f, rows = beside(0xFFE2EFDF))
    @Test fun besideInSpanish() = sheet("beside-spanish", width = 440, language = "es", rows = beside(0xFFE2EFDF))

    /** On its side the phone is wider than this window: the same dp at half the density. */
    @Test fun besideLandscape() = sheet("beside-landscape", width = 874, density = 0.5f, rows = beside(0xFFE2EFDF))

    // The whole screen: the field with what is typed, and Back's list at its button.
    @Test fun field() = screen("field", typed = "wikipedia.org") {}
    @Test fun fieldLargeText() = screen("field-large-text", typed = "https://example.com/qu\u00e9", fontScale = 2f) {}
    @Test fun fieldInArabic() = screen("field-arabic-large-text", typed = "\u0627\u0644\u0637\u064a\u0648\u0631", fontScale = 2f, isDark = true) {}
    @Test fun fieldEmpty() = screen("field-empty", typed = "", then = caret("field-empty")) {}
    @Test fun fieldEmptyByNight() = screen("field-empty-night", isDark = true, typed = "", then = caret("field-empty-night")) {}
    @Test fun fieldEmptyPrivate() = screen("field-empty-private", isPrivate = true, typed = "", then = caret("field-empty-private")) {}
    @Test fun fieldWithRows() = screen("field-rows", typed = "long", height = 874, act = ::findsRows)
    @Test fun fieldWithRowsByNight() = screen("field-rows-night", isDark = true, typed = "long", height = 874, act = ::findsRows)
    @Test fun fieldWithRowsPrivate() = screen("field-rows-private", isDark = true, isPrivate = true, typed = "long", height = 874, act = ::findsRows)
    /** Over a light page, which the plain stills by night are not. */
    @Test fun fieldWithRowsByNightOverALightPage() = screen("field-rows-night-light", isDark = true, typed = "long", height = 874, ground = Color.WHITE, act = ::findsRows)
    @Test fun fieldWithRowsInHigherContrast() = inHigherContrast {
        for ((name, isDark) in listOf("day" to false, "night" to true)) screen("field-rows-contrast-$name", isDark = isDark, typed = "long", height = 874, ground = Color.WHITE, act = ::findsRows)
    }
    private fun findsRows(screen: BrowserScreen) {
        val page = AddressBarSuggestion.Page("https://localhost/long", "Plain Long Read", isFavorite = false)
        screen.found(FoundRows("long", emptyList(), listOf(page) + listOf("longhorn", "longhorn menu", "longchamp", "longchamp bag").map { AddressBarSuggestion.Search(it) }))
    }
    @Test fun fieldPrivate() = screen("field-private", isPrivate = true, typed = "wikipedia.org") {}
    @Test fun fieldWithTheReminder() = reminding("field-reminder", isDark = false)
    @Test fun fieldWithTheReminderByNight() = reminding("field-reminder-night", isDark = true)
    private fun reminding(name: String, isDark: Boolean) = screen(name, isDark = isDark, height = 874, typed = "", then = { screen, window ->
        for (isDone in listOf(false, true)) {
            onMain { screen.source = Reminding(isDone); screen.untypedChanged() }
            frames(60)
            window.picture().keep("screen-$name-${if (isDone) "done" else "asks"}")
        }
    }) {}

    // The microphone at rest, as it listens, and with the words it has heard.
    @Test fun microphone() = dictating("mic")
    @Test fun microphoneByNight() = dictating("mic-night", isDark = true)
    @Test fun microphonePrivate() = dictating("mic-private", isDark = true, isPrivate = true)
    @Test fun microphoneLargeText() = dictating("mic-large-text", fontScale = 2f)
    @Test fun microphoneMirrored() = dictating("mic-arabic", language = "ar")
    @Test fun microphoneInHigherContrast() = inHigherContrast { dictating("mic-contrast") }
    /** What a tap says while the language is on its way, over the field. */
    @Test fun microphoneWhoseLanguageComes() {
        for ((name, language, size) in listOf(Triple("mic-comes", "en", 1f), Triple("mic-comes-spanish", "es", 1f), Triple("mic-comes-spanish-large-text", "es", 2f))) screen(name, fontScale = size, language = language, typed = "") { screen ->
            val own = Locale.forLanguageTag(language)
            screen.say(Toast(screen.context.getString(Words.string.s_dictation_languagecomes_d9228032, own.getDisplayLanguage(own)), stay = Toast.Stay.UntilTouched), isFailure = true)
        }
    }
    private fun dictating(name: String, isDark: Boolean = false, isPrivate: Boolean = false, fontScale: Float = 1f, language: String = "en") {
        val ear = Ear()
        screen(name, isDark = isDark, isPrivate = isPrivate, fontScale = fontScale, language = language, typed = "", then = { screen, window ->
            val steps = listOf<Pair<String, () -> Unit>>(
                "listens" to { val _ = screen.findViewById<View>(R.id.fieldMic).performClick() }, "heard" to { ear.to!!.heard("plain browser", endsUtterance = false) },
                "stopped" to { val _ = screen.findViewById<View>(R.id.fieldMic).performClick() },
            )
            for ((step, act) in steps) {
                onMain(act)
                frames(60)
                window.picture().keep("screen-$name-$step")
            }
        }) { screen ->
            screen.hears(ear)
            screen.dictation?.look()
        }
    }

    // Beside the iPhone's focus-1-start-focus.png: its favorites and its recent pages.
    @Test fun fieldUntyped() = untyped("field-untyped")
    @Test fun fieldUntypedByNight() = untyped("field-untyped-night", isDark = true)
    @Test fun fieldUntypedPrivate() = untyped("field-untyped-private", isPrivate = true)
    @Test fun fieldUntypedLargeText() = untyped("field-untyped-large-text", fontScale = 2f)
    @Test fun fieldUntypedNarrow() = untyped("field-untyped-360", width = 360)
    @Test fun fieldUntypedMirrored() = untyped("field-untyped-arabic", language = "ar")
    @Test fun fieldWithNothingKept() = untyped("field-first", Untyped(listOf(SearchRow.Hint(isPrivate = false)), emptyList()))
    @Test fun fieldWithNothingKeptPrivate() = untyped("field-first-private", Untyped(listOf(SearchRow.Hint(isPrivate = true)), emptyList()), isPrivate = true)
    private fun untyped(name: String, source: Untyped? = null, isDark: Boolean = false, isPrivate: Boolean = false, fontScale: Float = 1f, language: String = "en", width: Int = 402) {
        fun page(title: String, address: String, isSaved: Boolean = false) = AddressBarSuggestion.Page("https://$address", title, isFavorite = false, isSaved = isSaved)
        val favorites = listOf("Wikipedia" to "wikipedia.org", "Hacker News" to "news.ycombinator.com", "GitHub" to "github.com", "Apple Developer" to "developer.apple.com", "The Verge" to "theverge.com", "Heron" to "heron.example")
        val recent = listOf(page("iPhone - Apple", "apple.com/iphone/"), page("A farewell to Arc", "arc.net/blog/farewell"), page("Food \u2014 The New York Times", "nytimes.com/section/food"), page("Liquid glass \u2014 Wikipedia", "en.wikipedia.org/wiki/Liquid_glass"))
        val rows = if (isPrivate) listOf(SearchRow.Suggested(page("Saved for later", "arc.net/later", isSaved = true))) else recent.map { SearchRow.Suggested(it) } + SearchRow.Closed(UUID.randomUUID(), "https://localhost/long", "Plain Long Read", 1)
        screen(name, isDark = isDark, isPrivate = isPrivate, fontScale = fontScale, language = language, width = width, height = 874, typed = "") {
            it.source = source ?: Untyped(rows, favorites.map { (title, address) -> page(title, address) })
            it.untypedChanged()
        }
    }

    private class Reminding(isDone: Boolean) : Untyped(listOf(SearchRow.DefaultBrowser(isDone)), emptyList())

    private open class Untyped(override val untyped: List<SearchRow>, override val favorites: List<AddressBarSuggestion.Page>) : SearchSource {
        override fun opened(comesBack: Boolean) = Unit
        override fun find(typed: String) = Unit
        override fun stop() = Unit
        override fun closed() = Unit
        override fun pick(row: SearchRow, typed: String?) = false
        override fun dismiss(row: SearchRow) = Unit
    }

    /** The caret blinks: it is in one of these. */
    private fun caret(name: String): (BrowserScreen, ComponentActivity) -> Unit = { _, window ->
        List(4) { frames(15); window.picture() }.forEachIndexed { at, picture -> picture.keep("screen-$name-caret-$at") }
    }

    /** The search as a finger has it, from open to nearly the pill: the same places of its way as in the iPhone's film. */
    @Test fun searchOnItsWay() = onItsWay("way", isPrivate = false)
    @Test fun searchOnItsWayPrivate() = onItsWay("way-private", isPrivate = true)

    private fun onItsWay(name: String, isPrivate: Boolean) = screen(name, isPrivate = isPrivate, height = 874, typed = "wikipedia.org", then = { screen, window ->
        val density = onMain { screen.resources.displayMetrics.density }
        val slop = onMain { ViewConfiguration.get(screen.context).scaledTouchSlop }
        val field = onMain { screen.findViewById<View>(R.id.browserFieldRow) }
        val travel = onMain { screen.findViewById<View>(R.id.browserAddress).let { (it.parent as View).top + it.top } - field.top }
        val from = onMain { field.bottom + 60 * density }
        fun tell(action: Int, way: Float) = onMain {
            val event = MotionEvent.obtain(0, SystemClock.uptimeMillis(), action, screen.width / 2f, from + way, 0)
            screen.dispatchTouchEvent(event)
            event.recycle()
        }
        tell(MotionEvent.ACTION_DOWN, 0f)
        for (progress in listOf(0.9f, 0.7f, 0.5f, 0.35f, 0.2f, 0.1f, 0.05f, 0.02f)) {
            tell(MotionEvent.ACTION_MOVE, slop + travel * (1 - progress))
            frames(3)
            window.picture().keep("screen-$name-${(progress * 100).roundToInt()}")
        }
        tell(MotionEvent.ACTION_CANCEL, 0f)
        frames(60)
        onMain { screen.back() }
        // Writing one takes longer than the whole way.
        List(16) { window.picture() }.forEachIndexed { at, picture -> picture.keep("screen-$name-closing-$at") }
        frames(60)
        window.picture().keep("screen-$name-closed")
    }) {}

    @Test fun list() = screen("list") { it.findViewById<View>(R.id.browserBack).performLongClick() }
    @Test fun listByNight() = screen("list-night", isDark = true) { it.findViewById<View>(R.id.browserBack).performLongClick() }
    @Test fun listLargeText() = screen("list-large-text", fontScale = 2f) { it.findViewById<View>(R.id.browserBack).performLongClick() }
    @Test fun reloadInSpanish() = screen("reload-spanish", language = "es") { it.findViewById<View>(R.id.browserReload).performLongClick() }
    @Test fun listNarrow() = screen("list-375", width = 375, height = 667) { it.findViewById<View>(R.id.browserBack).performLongClick() }
    /** On its side, at half the density ([besideLandscape]). */
    @Test fun listLandscape() = screen("list-landscape", width = 874, height = 402, density = 0.5f) { it.findViewById<View>(R.id.browserBack).performLongClick() }

    /** Page Appearance in the pill, and its choices. */
    @Test fun appearance() = appearance("appearance")
    @Test fun appearanceByNight() = appearance("appearance-night", isDark = true)
    @Test fun appearancePrivate() = appearance("appearance-private", isPrivate = true)
    @Test fun appearanceInSpanish() = appearance("appearance-spanish", language = "es", width = 375)
    @Test fun appearanceLargeText() = appearance("appearance-large-text", fontScale = 2f)

    private fun appearance(name: String, isDark: Boolean = false, isPrivate: Boolean = false, fontScale: Float = 1f, language: String = "en", width: Int = 402) =
        screen(name, isDark, isPrivate, fontScale, language, width, isWebPage = true, appearance = PageAppearance.Dark) { it.findViewById<View>(R.id.browserPageAppearance).performClick() }

    /** The suggestion of a page appearance: dark colors are offered Dark, light ones Light. */
    @Test fun suggestion() = screen("suggestion", opensList = false) { assertTrue("it has room", it.suggest(PageAppearanceOffer(PageAppearance.Light) {})) }
    @Test fun suggestionByNight() = screen("suggestion-night", isDark = true, opensList = false) { assertTrue("it has room", it.suggest(PageAppearanceOffer(PageAppearance.Dark) {})) }
    @Test fun suggestionInSpanish() = screen("suggestion-spanish", isDark = true, language = "es", width = 375, opensList = false) { assertTrue("it has room", it.suggest(PageAppearanceOffer(PageAppearance.Dark) {})) }
    @Test fun suggestionLargeText() = screen("suggestion-large-text", isDark = true, fontScale = 2f, opensList = false) { assertTrue("it has room", it.suggest(PageAppearanceOffer(PageAppearance.Dark) {})) }

    /** Every row, over a sheet of bare paper. */
    @Test fun site() = siteSettings("site")
    @Test fun siteByNight() = siteSettings("site-night", isDark = true)
    @Test fun sitePrivate() = siteSettings("site-private", isPrivate = true)
    @Test fun siteLargeText() = siteSettings("site-large-text", fontScale = 2f)
    @Test fun siteInSpanish() = siteSettings("site-spanish", language = "es")

    private val more = FakeMore(isThere = null, high = 700, builds = SiteSettingsItem.entries.toSet())
    private val site = SiteFacts(
        zoom = 1.15, wasOpenedAnyway = true, report = PageReport("news.example", PageTrackers(List(7) { "t$it.example" }.associateWith { setOf(it) }), isPrivate = false), popups = false, appearance = SiteAppearance(PageAppearance.Dark, isOwn = true),
        permissions = mapOf(SitePermission.Camera to SitePermissionValue.ALLOWED, SitePermission.Location to SitePermissionValue.OFF_IN_SETTINGS),
    )

    private fun siteSettings(name: String, isDark: Boolean = false, isPrivate: Boolean = false, fontScale: Float = 1f, language: String = "en") =
        screen(name, isDark, isPrivate, fontScale, language, isWebPage = true) {
            it.findViewById<View>(R.id.browserMore).performClick()
            more.actions.chosen(PageSheetItem.SiteSettings)
        }

    private object Nothing : BrowserActions {
        override fun goTo(text: String) = true
        override fun copy(address: String) = Unit
        override fun held(address: String) = com.plainbrowser.core.browsercore.HeldPage(address, null, null)
        override fun marks(page: com.plainbrowser.core.browsercore.HeldPage, then: (com.plainbrowser.core.browsercore.PageMarks?) -> Unit) = then(null)
        override fun setFavorite(page: com.plainbrowser.core.browsercore.HeldPage, isOne: Boolean) = {}
        override fun setSaved(page: com.plainbrowser.core.browsercore.HeldPage, isOne: Boolean) = {}
        override fun share(page: com.plainbrowser.core.browsercore.HeldPage) = Unit
        override fun back() = Unit
        override fun forward() = Unit
        override fun reload() = Unit
        override fun stop() = Unit
        override fun previousTab() = Unit
        override fun nextTab() = Unit
        override fun newTab() = Unit
        override fun showAllTabs() = Unit
        override fun reopenClosedTab() = Unit
        override val canReopen = false
        override fun closes() = null
        override fun site(choice: com.plainbrowser.core.browsercore.SiteChoice, of: com.plainbrowser.core.browsercore.PageOrigin) = null
        override fun reloadFromOrigin() = Unit
        override fun history(forward: Boolean) = listOf(PageStep("The grey heron", "https://birds.example/heron", -1) {}, PageStep("Birds of the shallow water, and where they stand", "https://birds.example/", -2) {})
    }

    /** @param typed the field is open, with this in it */
    private fun screen(
        name: String, isDark: Boolean = false, isPrivate: Boolean = false, fontScale: Float = 1f, language: String = "en", width: Int = 402, height: Int = 800, density: Float = 1f, typed: String? = null, isWebPage: Boolean = false, opensList: Boolean = typed == null,
        appearance: PageAppearance = PageAppearance.Off, ground: Int? = null,
        then: (BrowserScreen, ComponentActivity) -> Unit = { _, _ -> }, act: (BrowserScreen) -> Unit,
    ) = inWindow { activity ->
        val screen = onMain {
            val place = activity.looking(isDark, isPrivate, fontScale, language, density)
            val screen = BrowserScreen(place, WindowMemory().values(UUID.randomUUID(), isPrivate), FirstFrame().apply { drawn() }, KeyHandOff { act -> activity.window.decorView.post(act) }, Nothing, more = more)
            screen.layoutDirection = place.resources.configuration.layoutDirection
            fun px(dp: Int) = (dp * place.resources.displayMetrics.density).roundToInt()
            activity.setContentView(FrameLayout(activity).apply { setBackgroundColor(Color.GRAY); addView(screen, FrameLayout.LayoutParams(px(width), px(height), Gravity.CENTER_HORIZONTAL)) })
            screen.show(ChromeState(hasTab = true, hasPage = true, isWebPage = isWebPage, canGoBack = true, listCount = 2, others = 1, pageAppearance = appearance, pageAppearanceIsOwn = appearance != PageAppearance.Off), PillPage("https://birds.example/", isPrivate = isPrivate), HistoryReach(back = true), site)
            ground?.let {
                screen.pages.setBackgroundColor(it)
                screen.ground(it)
            }
            screen
        }
        eventually("the screen stands", true) { screen.width > 0 && activity.hasWindowFocus() }
        if (typed != null) {
            onMain { screen.focusField() }
            onMain { screen.findViewById<EditText>(R.id.browserField).setText(typed) }
        }
        // Whoever asks for a list and gets none would have a picture of nothing.
        onMain { act(screen) }
        if (opensList) assertTrue("the list is open", (0 until screen.childCount).any { screen.getChildAt(it) is PlainMenu })
        // The springs come to rest, and the keyboard is up.
        frames(90)
        activity.picture().keep("screen-$name")
        then(screen, activity)
    }

    private class Row(val words: String, val model: PhoneBarModel, val ground: Int)

    /** @param isNarrow with nowhere back, Forward has the one place that a narrow bar has for both ([ControlRules.back]) */
    private fun beside(paper: Long, isNarrow: Boolean = false): List<Row> {
        val page = PillPage("http://localhost/", notSecure = true)
        fun on(canGoBack: Boolean = true, canGoForward: Boolean = false, isLoading: Boolean = false, page: PillPage) =
            onPage(canGoBack = canGoBack, canGoForward = canGoForward, isLoading = isLoading, hasMessages = true, page = page, hasGrabber = true)
        return listOf(
            Row("", start.copy(messages = Shown), paper.toInt()), Row("", on(canGoBack = false, page = page), Color.WHITE),
            Row("", on(canGoBack = false, canGoForward = true, page = page).let { if (isNarrow) it.copy(back = Hidden) else it }, Color.WHITE), Row("", on(page = page), Color.WHITE),
            Row("", on(page = page).copy(isOverDark = true), 0xFF0D0D0F.toInt()), Row("", on(isLoading = true, page = page), Color.WHITE), Row("", on(page = PillPage("http://nip-short.127.0.0.1.nip.io/", notSecure = true)), Color.WHITE),
        )
    }

    private fun states() = listOf(
        "Start" to start,
        "A page" to onPage("wikipedia.org"),
        "A subdomain" to onPage(),
        "Nothing to go back to" to onPage("apple.com", canGoBack = false),
        "Forward" to onPage(canGoForward = true),
        "Forward and Messages" to onPage(canGoForward = true, hasMessages = true),
        "A long host" to onPage("a-very-long-subdomain.of-an-even-longer-host-name.example.com", canGoForward = true),
        "A long site" to onPage("a-very-long-host-name-for-one-site.com", canGoForward = true),
        "Not secure" to onPage(page = PillPage("http://neverssl.com/", notSecure = true)),
        "Reader" to onPage(page = PillPage("https://heron.example/", isReader = true)),
        "Loading" to onPage("wikipedia.org", isLoading = true),
        "A search, with the grabber" to onPage(page = PillPage("https://www.google.com/search?q=x", query = "how high can a heron fly"), hasGrabber = true),
    ).mapIndexed { at, (name, model) ->
        // A white page and one in strong colour, by turns: the glass is over both.
        Row(name, model, if (at % 2 == 0) Color.WHITE else 0xFF3E7D5A.toInt())
    }

    private fun sheet(
        name: String, isDark: Boolean = false, isPrivate: Boolean = false, fontScale: Float = 1f, language: String = "en", isMirrored: Boolean = false, width: Int? = null, density: Float = 1f,
        rows: List<Row> = states(),
    ) = inWindow { activity ->
        val bars = onMain {
            val place = activity.looking(isDark, isPrivate, fontScale, language, density)
            val density = place.resources.displayMetrics.density
            fun px(dp: Int) = (dp * density).roundToInt()
            val column = LinearLayout(place).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = if (isMirrored) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                setBackgroundColor(Color.GRAY)
                setOnApplyWindowInsetsListener { view, insets ->
                    val system = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(0, system.top, 0, 0)
                    insets
                }
            }
            val bars = rows.map { row ->
                val model = row.model.copy(pill = row.model.pill.copy(page = row.model.pill.page.copy(isPrivate = isPrivate)))
                val bar = PhoneBarView(place).apply { show(model) }
                val strip = FrameLayout(place).apply {
                    clipChildren = false
                    setBackgroundColor(row.ground)
                    addView(TextView(activity).apply { text = row.words; textSize = 10f; setTextColor(if (row.ground == Color.WHITE) Color.DKGRAY else Color.WHITE); setPadding(px(12), px(1), 0, 0) })
                    addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = px(6) })
                }
                column.addView(strip, LinearLayout.LayoutParams(width?.let(::px) ?: -1, px(72)))
                bar
            }
            activity.setContentView(column)
            bars
        }
        eventually("laid out", true) { bars.all { it.width > 0 } && activity.hasWindowFocus() }
        // The load's line creeps: a moment later it can be seen.
        frames(30)
        activity.picture().keep(name)
    }
}
