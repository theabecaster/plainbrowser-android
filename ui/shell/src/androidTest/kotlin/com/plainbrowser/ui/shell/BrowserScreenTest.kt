package com.plainbrowser.ui.shell

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Insets
import android.graphics.Rect
import android.graphics.drawable.InsetDrawable
import android.os.SystemClock
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.BackState
import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.FieldText
import com.plainbrowser.core.browsercore.FirstFrame
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HeldPage
import com.plainbrowser.core.browsercore.HistoryReach
import com.plainbrowser.core.browsercore.KeyHandOff
import com.plainbrowser.core.browsercore.OpenSheet
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageCondition
import com.plainbrowser.core.browsercore.PageMarks
import com.plainbrowser.core.browsercore.PageReport
import com.plainbrowser.core.browsercore.PageSheetCell
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.PageSheetRow
import com.plainbrowser.core.browsercore.PageTrackers
import com.plainbrowser.core.browsercore.PillPage
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.SiteAppearance
import com.plainbrowser.core.browsercore.SiteChoice
import com.plainbrowser.core.browsercore.SiteFacts
import com.plainbrowser.core.browsercore.SiteSettingsItem
import com.plainbrowser.core.browsercore.StartMaking
import com.plainbrowser.core.browsercore.StartShortcut
import com.plainbrowser.core.browsercore.WindowMemory
import com.plainbrowser.core.browsercore.WindowValues
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.Found
import com.plainbrowser.engine.web.PageFinds
import com.plainbrowser.engine.web.PageSearch
import com.plainbrowser.platform.android.SpeechAnswer
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.LargeLabelled
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PaperDrawable
import com.plainbrowser.ui.designsystem.PaperToastView
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.SheetPages
import com.plainbrowser.ui.designsystem.Toast
import java.lang.reflect.Proxy
import java.util.UUID
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The screen around the bar: where the bar rests over what the system keeps, what its buttons ask for, and which of its covers Back closes. */
@RunWith(AndroidJUnit4::class)
class BrowserScreenTest {
    private val asked = ArrayList<String>()
    private val covers = ArrayList<Boolean>()
    private val keptFor = ArrayList<String>()

    private var behind = listOf(step("Second", "https://www.example.com/2", -1), step("", "https://en.example.org/1", -2))
    private var ahead = listOf(step("Fourth", "https://example.com/4", 1))

    private fun step(title: String, address: String, offset: Int) = PageStep(title, address, offset) { asked += "step $offset" }

    /** The storage: it answers at once, unless a test holds the answer. */
    private var answersMarks: ((PageMarks?) -> Unit) -> Unit = { it(PageMarks(isFavorite = false, isSaved = false)) }
    private var profile: ProfileID? = null
    /** The engine's search in the page: a test answers for it. */
    private val searched = PageFinds(object : PageSearch {
        override fun seek(words: String) { asked += "seek $words" }
        override fun step(isForward: Boolean) { asked += if (isForward) "onwards" else "backwards" }
        override fun clear() { asked += "clear" }
    })
    private val actions = object : BrowserActions {
        override val profile get() = this@BrowserScreenTest.profile
        override fun goTo(text: String): Boolean { asked += "go $text"; return text.isNotEmpty() }
        override fun copy(address: String) { asked += "copy $address" }
        override fun share(page: HeldPage) { asked += "share ${page.address}, ${page.title}" }
        override fun held(address: String) = HeldPage(address, "Title of $address", null)
        override fun marks(page: HeldPage, then: (PageMarks?) -> Unit) = answersMarks(then)
        override fun setFavorite(page: HeldPage, isOne: Boolean): () -> Unit {
            asked += "${if (isOne) "keep" else "drop"} ${page.address}, ${page.title}"
            return { asked += "felt" }
        }
        override fun setSaved(page: HeldPage, isOne: Boolean): () -> Unit {
            asked += "${if (isOne) "save" else "remove"} ${page.address}, ${page.title}"
            return { asked += "felt" }
        }
        override fun back() { asked += "back" }
        override fun forward() { asked += "forward" }
        override fun reload() { asked += "reload" }
        override fun stop() { asked += "stop" }
        override fun previousTab() { asked += "previous" }
        override fun nextTab() { asked += "next" }
        override fun newTab() { asked += "new" }
        override fun showAllTabs() { asked += "all" }
        override fun reopenClosedTab() { asked += "reopen" }
        override val canReopen = false
        override fun closes() = TabCloses(2, 3, { asked += "close" }, { asked += "close others" }, { asked += "close all" })
        override fun site(choice: SiteChoice, of: com.plainbrowser.core.browsercore.PageOrigin): () -> Unit { asked += if (choice is SiteChoice.PrivacyReport) "PrivacyReport" else "$choice"; chosen = choice; keptFor += of.address; return { asked += "seen" } }
        override fun reloadFromOrigin() { asked += "fresh" }
        override fun find(found: (Found?) -> Unit, ended: () -> Unit) = searched.open(found, ended)
        override fun history(forward: Boolean) = if (forward) ahead else behind
    }

    /** What a phone tells its window, in dp. */
    private class Edge(val mandatory: Int, val tappable: Int, val drawn: Int, val sides: Int, var keyboard: Int = 0, var hasFloatingKeyboard: Boolean = false)

    /** Gives the screen the insets that the test wants, and never the phone's own. */
    private class Told(context: Context, private val insets: () -> WindowInsets) : FrameLayout(context) {
        override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets = super.dispatchApplyWindowInsets(this.insets())
    }

    private fun inScreen(edge: Edge = Edge(32, 0, 24, 30), isFirstFrameDrawn: Boolean = true, width: Int? = null, fontScale: Float = 1f, isPrivate: Boolean = false, isDark: Boolean = isPrivate, more: FakeMore = FakeMore(), values: WindowValues? = null, arePlacesReady: Boolean = true, begins: (WindowValues) -> Unit = {}, test: (BrowserScreen, FirstFrame) -> Unit) = inWindow { activity: ComponentActivity ->
        val frame = FirstFrame()
        val screen = onMain {
            val density = activity.resources.displayMetrics.density
            fun px(dp: Int) = (dp * density).toInt()
            if (isFirstFrameDrawn) frame.drawn()
            val screen = BrowserScreen(
                activity.looking(isDark = isDark, fontScale = fontScale, isPrivate = isPrivate), (values ?: WindowMemory().values(UUID.randomUUID(), isPrivate = isPrivate)).also(begins), frame, KeyHandOff { act -> activity.window.decorView.post(act) }, actions, more = more, features = features,
            )
            screen.arePlacesReady = arePlacesReady
            screen.coverChanged = { covers += it }
            val root = Told(activity) {
                WindowInsets.Builder()
                    .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, px(40), 0, 0))
                    .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, px(edge.drawn)))
                    .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, px(edge.keyboard)))
                    .setVisible(WindowInsets.Type.ime(), edge.keyboard > 0 || edge.hasFloatingKeyboard)
                    .setInsets(WindowInsets.Type.mandatorySystemGestures(), Insets.of(0, px(40), 0, px(edge.mandatory)))
                    .setInsets(WindowInsets.Type.tappableElement(), Insets.of(0, px(40), 0, px(edge.tappable)))
                    .setInsets(WindowInsets.Type.systemGestures(), Insets.of(px(edge.sides), px(40), px(edge.sides), px(edge.mandatory)))
                    .build()
            }
            root.addView(screen, FrameLayout.LayoutParams(width?.let(::px) ?: -1, -1))
            activity.setContentView(root)
            screen
        }
        eventually("the screen stands", true) { screen.height > 0 && screen.findViewById<View>(R.id.browserAddress).width > 0 && activity.hasWindowFocus() }
        test(screen, frame)
    }

    /** The suggestion stands above the pill and as wide, each answer comes once, and what comes over the page takes it away. */
    @Test
    fun theSuggestionStandsAboveThePill() = inScreen { screen, _ ->
        val told = mutableListOf<PageAppearanceCard.Outcome>()
        fun card() = screen.find(R.id.pageAppearanceSuggestion)
        fun suggest(theme: PageAppearance) {
            onMain { assertTrue("there is room", screen.suggest(PageAppearanceOffer(theme) { told += it })) }
            eventually("it stands", 0f to true) { card().translationY to (card().isShown && card().height > 0) }
        }
        onMain { screen.show(onPage, page) }
        suggest(PageAppearance.Dark)
        // The bar's buttons are still coming, and the pill shrinks for them.
        eventually("as wide as the pill", true) { card().width == minOf(screen.find(R.id.browserAddress).width, (420 * screen.resources.displayMetrics.density).toInt()) }
        onMain {
            fun edges(view: View) = IntArray(2).also(view::getLocationInWindow).let { Rect(it[0], it[1], it[0] + view.width, it[1] + view.height) }
            val (card, pill) = edges(card()) to edges(screen.find(R.id.browserAddress))
            assertEquals("over its middle", pill.centerX(), card.centerX())
            assertEquals(8f, (pill.top - card.bottom) / screen.resources.displayMetrics.density, 0.6f)
        }
        screen.press(R.id.pageAppearanceTurnOn)
        screen.press(R.id.pageAppearanceNoThanks)
        assertEquals("one answer", listOf(PageAppearanceCard.Outcome.TurnOn), told)
        eventually("it is gone", View.GONE) { card().visibility }
        suggest(PageAppearance.Light)
        val second = PageAppearanceOffer(PageAppearance.Dark) { error("it never showed") }
        onMain { assertFalse("a second one is refused", screen.suggest(second)) }
        assertEquals("and the first goes on", 1, told.size)
        onMain { screen.say(Toast("heron")) }
        assertEquals("a toast takes its place", PageAppearanceCard.Outcome.Hidden, told.last())
        eventually("no room under a toast", false) { screen.hasRoomForSuggestion }
    }

    /** By its ink: as large as the iPhone's 19 points, and round also where it reaches over its line. */
    @Test
    fun theSuggestionsSignIsWhole() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page); assertTrue(screen.suggest(PageAppearanceOffer(PageAppearance.Light) {})) }
        eventually("it stands", true) { screen.find(R.id.pageAppearanceSuggestion).let { it.isShown && it.height > 0 } }
        onMain {
            fun signs(view: View): List<ImageView> = if (view is ImageView) listOf(view) else (view as? ViewGroup)?.let { group -> List(group.childCount, group::getChildAt).flatMap(::signs) }.orEmpty()
            val sign = signs(screen.find(R.id.pageAppearanceSuggestion)).single()
            val column = sign.parent.parent as View
            fun ink(view: View, end: Int, foot: Int) = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
                .let { drawn -> (0 until foot).flatMap { y -> (0 until end).filter { x -> drawn.getPixel(x, y) ushr 24 > 127 }.map { x -> x to y } } }
            // Not the answers under it.
            val ink = ink(column, (sign.parent as View).left + sign.right, (sign.parent as View).bottom)
            val density = screen.resources.displayMetrics.density
            assertEquals("its width", 19.1f, (ink.maxOf { it.first } - ink.minOf { it.first } + 1) / density, 0.5f)
            assertEquals("its height", 19.1f, (ink.maxOf { it.second } - ink.minOf { it.second } + 1) / density, 0.5f)
            assertEquals("nothing of it is cut", ink(sign, sign.width, sign.height).size, ink.size)
        }
    }

    @Test
    fun answersUnderEachOtherHaveTheWholeLine() = inScreen(width = 320, fontScale = 2f) { screen, _ ->
        onMain { screen.show(onPage, page); assertTrue(screen.suggest(PageAppearanceOffer(PageAppearance.Dark) {})) }
        eventually("it stands", true) { screen.find(R.id.pageAppearanceSuggestion).let { it.isShown && it.height > 0 } }
        onMain {
            val (no, yes) = screen.find(R.id.pageAppearanceNoThanks) to screen.find(R.id.pageAppearanceTurnOn)
            val density = screen.resources.displayMetrics.density
            assertEquals("No Thanks first, and room between them", 4f, (yes.top - no.bottom) / density, 0.6f)
            assertEquals("the same line for both", no.left to no.right, yes.left to yes.right)
            assertEquals("all of the card's", (320 - 2 * 16 - 16 - 8).toFloat(), no.width / density, 1.1f)
        }
    }

    /** Cut off it could not be answered, so it is not shown at all, and leaves when the window becomes that low. */
    @Test
    fun theSuggestionNeedsRoomForAllOfIt() = inScreen(width = 320, fontScale = 2f) { screen, _ ->
        val told = mutableListOf<PageAppearanceCard.Outcome>()
        fun offer() = PageAppearanceOffer(PageAppearance.Dark) { told += it }
        fun low(dp: Int) {
            val high = if (dp < 0) dp else (dp * screen.resources.displayMetrics.density).toInt()
            onMain { screen.layoutParams = screen.layoutParams.apply { height = high } }
            eventually("the window's height", true) { if (dp < 0) screen.height == (screen.parent as View).height else screen.height == high }
        }
        onMain { screen.show(onPage, page); assertTrue(screen.suggest(offer())) }
        eventually("all of it is seen", true) { screen.find(R.id.pageAppearanceTurnOn).let { it.height > 0 && it.getGlobalVisibleRect(Rect()) } }
        low(360)
        eventually("it leaves", listOf(PageAppearanceCard.Outcome.Hidden)) { told.toList() }
        eventually("it is gone", View.GONE) { screen.find(R.id.pageAppearanceSuggestion).visibility }
        onMain { assertFalse("no room", screen.suggest(offer())) }
        assertEquals("nobody saw it", View.GONE, onMain { screen.find(R.id.pageAppearanceSuggestion).visibility })
        low(-1)
        onMain { assertTrue("room again", screen.suggest(offer())) }
    }

    /** It stands over the whole bar alone: a bar that goes with the page's scroll takes it along, and brings none back. */
    @Test
    fun aSmallBarHasNoSuggestion() = inScreen { screen, _ ->
        val told = mutableListOf<PageAppearanceCard.Outcome>()
        fun offer() = PageAppearanceOffer(PageAppearance.Dark) { told += it }
        val density = onMain { screen.resources.displayMetrics.density }
        val down = SystemClock.uptimeMillis()
        fun tell(action: Int, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 200f, y * density, 0).let { screen.barTravel.finger(it); it.recycle() }
        onMain {
            screen.show(onPage, page)
            assertTrue("there is room", screen.suggest(offer()))
            tell(MotionEvent.ACTION_DOWN, 400f)
            tell(MotionEvent.ACTION_MOVE, 360f)
            screen.barTravel.scrolled(0, (200 * density).toInt(), (8000 * density).toInt(), screen.width)
            tell(MotionEvent.ACTION_UP, 360f)
        }
        eventually("it leaves", listOf(PageAppearanceCard.Outcome.Hidden)) { told.toList() }
        onMain {
            assertFalse("no room", screen.hasRoomForSuggestion)
            assertFalse("none shows", screen.suggest(offer()))
        }
        onMain { screen.barTravel.stand() }
        eventually("room again with the whole bar", true) { screen.hasRoomForSuggestion }
    }

    @Test
    fun theKeyboardTakesTheSuggestionAway() {
        val edge = Edge(32, 0, 24, 30)
        inScreen(edge) { screen, _ ->
            val told = mutableListOf<PageAppearanceCard.Outcome>()
            onMain { screen.show(onPage, page); assertTrue(screen.suggest(PageAppearanceOffer(PageAppearance.Dark) { told += it })) }
            // A field of the page has it: nothing of Plain's opens.
            edge.keyboard = 300
            onMain { screen.requestApplyInsets() }
            eventually("it goes unanswered", listOf(PageAppearanceCard.Outcome.Hidden)) { told.toList() }
            onMain { assertFalse("none while it is up", screen.suggest(PageAppearanceOffer(PageAppearance.Dark) {})) }
        }
    }

    @Test
    fun noSuggestionIsUnderTheGallery() = inScreen { screen, _ ->
        val told = mutableListOf<PageAppearanceCard.Outcome>()
        fun offer() = PageAppearanceOffer(PageAppearance.Dark) { told += it }
        onMain {
            screen.show(onPage, page)
            assertTrue(screen.suggest(offer()))
            screen.isUnderGallery = true
        }
        eventually("it goes unanswered", listOf(PageAppearanceCard.Outcome.Hidden)) { told.toList() }
        eventually("it is gone", View.GONE) { screen.find(R.id.pageAppearanceSuggestion).visibility }
        onMain { assertFalse("nobody would see it", screen.suggest(offer())) }
        onMain { screen.isUnderGallery = false }
        onMain { assertTrue("the page is there again", screen.suggest(offer())) }
    }

    @Test
    fun aScreenThatIsTakenAwayEndsItsSuggestion() = inScreen { screen, _ ->
        val told = mutableListOf<PageAppearanceCard.Outcome>()
        onMain { screen.show(onPage, page); assertTrue(screen.suggest(PageAppearanceOffer(PageAppearance.Dark) { told += it })) }
        onMain {
            val root = screen.parent as ViewGroup
            root.removeView(screen)
            assertEquals(listOf(PageAppearanceCard.Outcome.Hidden), told)
            root.addView(screen)
            assertEquals("nothing of it comes back", View.GONE, screen.find(R.id.pageAppearanceSuggestion).visibility)
            screen.find(R.id.pageAppearanceTurnOn).performClick()
        }
        assertEquals("no late answer", 1, told.size)
    }

    /** With TalkBack there is no clock. Switched off, the card has its whole time again. */
    @Test
    fun talkBackStopsTheSuggestionsClock() = inScreen { screen, _ ->
        val told = mutableListOf<PageAppearanceCard.Outcome>()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val reader = screen.context.getSystemService(AccessibilityManager::class.java)
        fun explore(isOn: Boolean) {
            val flag = AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE
            automation.serviceInfo = automation.serviceInfo.apply { flags = if (isOn) flags or flag else flags and flag.inv() }
            eventually("a finger explores", isOn) { reader.isTouchExplorationEnabled }
        }
        onMain { screen.show(onPage, page); assertTrue(screen.suggest(PageAppearanceOffer(PageAppearance.Dark) { told += it })) }
        try {
            explore(true)
            val eight = FixedChoices.darkPagesSuggestionDuration.inWholeMilliseconds
            pass(eight + 1_000)
            assertEquals("it waits for its answer", 0, told.size)
            explore(false)
            pass(eight / 2)
            assertEquals("its whole time, not what was left", 0, told.size)
            eventually("its time is over", listOf(PageAppearanceCard.Outcome.TimedOut)) { told.toList() }
        } finally {
            explore(false)
        }
    }

    private fun pass(ms: Long) {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) frames(1)
    }

    private val onPage = ChromeState(hasTab = true, hasPage = true, canGoBack = true, canGoForward = true, listCount = 2, others = 1)
    private val page = PillPage("https://www.example.com/")

    private fun BrowserScreen.find(id: Int): View = findViewById(id)
    private fun BrowserScreen.press(id: Int) = onMain { find(id).performClick() }

    /** From the bar's bottom to the window's, in dp. */
    private fun BrowserScreen.under(): Double = onMain {
        val bar = find(R.id.browserAddress).parent as View
        (height - bar.bottom) / resources.displayMetrics.density.toDouble()
    }

    private class Kept { var texts: List<String>? = listOf("heron", "secret") }

    /** Android has taken the window away: nobody answers, once, nothing of it stays, and the next question comes. */
    @Test fun aQuestionThatCannotBeShownLeavesNothing() = inScreen { screen, frame ->
        val said = mutableListOf<String>()
        onMain {
            val gone = BrowserScreen(
                ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_DeviceDefault_NoActionBar), WindowMemory().values(UUID.randomUUID(), isPrivate = false), frame, KeyHandOff {}, actions, more = FakeMore(), features = features,
            )
            var at = gone
            val kept = Kept()
            val prompts = PagePrompts({ at }) { true }
            val _ = prompts.signIn("example.com", isInClear = false, hasFailed = false, Typed(kept::texts)) { user, password -> said += "$user $password" }
            assertEquals(listOf("null null"), said)
            assertEquals(listOf(null, null), listOf(gone.clearPartChanged, kept.texts))
            at = screen
            val close = prompts.says("https://example.com", "Hello") { said += "heard" }
            assertNotNull("the next one is there", screen.clearPartChanged)
            close()
        }
        eventually("once each", listOf("null null", "heard")) { said.toList() }
    }

    @Test fun theBarRestsOnTheGestureLinesInset() = inScreen(Edge(32, 0, 24, 30)) { screen, _ -> assertEquals(32.0, screen.under(), 0.6) }
    @Test fun aPhoneWithATallerInsetLiftsIt() = inScreen(Edge(41, 0, 24, 30)) { screen, _ -> assertEquals(41.0, screen.under(), 0.6) }
    @Test fun threeButtonsLiftItOverThem() = inScreen(Edge(48, 48, 48, 0)) { screen, _ -> assertEquals(48.0, screen.under(), 0.6) }
    @Test fun aHiddenGestureLineLeavesTheFloor() = inScreen(Edge(0, 0, 0, 30)) { screen, _ -> assertEquals(16.0, screen.under(), 0.6) }

    @Test
    fun noPartOfTheBarLiesWhereASwipeIsTheSystems() {
        for (edge in listOf(Edge(32, 0, 24, 30), Edge(48, 48, 48, 0), Edge(24, 0, 24, 40))) inScreen(edge) { screen, _ ->
            onMain { screen.show(onPage, page) }
            frames(3)
            onMain {
                val bar = screen.find(R.id.browserAddress).parent as View
                val least = (screen.height - edge.mandatory * screen.resources.displayMetrics.density).toInt()
                assertTrue("${bar.bottom} is under $least", bar.bottom <= least + 1)
            }
        }
    }

    /**
     * What Plain says of the field while the search is open, as the iPhone's dictation does: over the card and the keyboard. With the
     * largest letters.
     */
    @Test
    fun aToastOfTheSearchStandsOverTheKeyboard() {
        val high = instrumentation.targetContext.resources.configuration.screenHeightDp
        for (keyboard in listOf(high * 2 / 5, 0)) inScreen(Edge(48, 48, 48, 0, keyboard), width = 360, fontScale = 2f) { screen, _ ->
            onMain {
                screen.focusField()
                screen.say(Toast("El dictado no está disponible en este momento"))
            }
            val toast = onMain { screen.children().filterIsInstance<PaperToastView>().single() }
            val capsule = onMain { toast.getChildAt(0) }
            eventually("it stands", true) { toast.isShown && capsule.height > 0 && capsule.alpha == 1f }
            onMain {
                val density = screen.resources.displayMetrics.density
                val pill = (screen.find(R.id.browserAddress).parent as View).top
                val line = minOf(pill, screen.height - (keyboard * density).toInt())
                // The view is larger than what one sees of it, by its shadow.
                val shadow = 33 * density
                assertEquals("8 dp over the keyboard, or over the pill's place", line - 8 * density, capsule.bottom - shadow, 1.5f)
                assertTrue("under the field, which stays in sight", capsule.top + shadow >= screen.find(R.id.browserFieldRow).bottom)
                assertTrue("over the card", screen.children().indexOf(toast) > screen.children().indexOfFirst { it is SearchSheet })
                assertTrue("the field keeps the keys", screen.isFieldFocused)
            }
        }
    }

    /** One that offers something of the page would lie over the rows. One that stays comes back. */
    @Test
    fun theSearchPutsAToastAside() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page); screen.say(Toast("heron", stay = Toast.Stay.UntilTouched)) }
        val toast = onMain { screen.children().filterIsInstance<PaperToastView>().single() }
        eventually("it shows", true) { toast.isShown }
        onMain { screen.focusField() }
        eventually("the search has it put aside", false) { toast.isShown }
        onMain { assertTrue(screen.back()) }
        eventually("it is back", "heron" to true) { "${toast.message}" to toast.isShown }
    }

    /** The search has arrived: the bar that rode up with it has gone. */
    private fun BrowserScreen.awaitSearch() = eventually("the search stands open", true) { isFieldShown && !(find(R.id.browserAddress).parent as View).isShown }

    private fun BrowserScreen.children() = List(childCount, ::getChildAt)

    @Test
    fun eachButtonOfASentenceDoesItsOwn() = inScreen { screen, _ ->
        val done = mutableListOf<String>()
        fun button(name: String) = PageStateView.State.Button(name) { done += name }
        onMain { screen.pages.say(PageStateView.State("Mobile data is off for Plain.", button("Open Settings"), button("Reload"))) }
        for (id in listOf(R.id.pageStateButton, R.id.pageStateSecond)) screen.press(id)
        assertEquals(listOf("Open Settings", "Reload"), done)
        onMain {
            screen.pages.say(PageStateView.State("You're offline.", button("Reload")))
            assertEquals("no second one is left", View.GONE, screen.find(R.id.pageStateSecond).visibility)
        }
    }

    /** The iPhone's place and sizes: 48 above the middle of the safe area, and buttons seen 44 high that take a finger on 48. */
    @Test
    fun aSentenceStandsWhereTheIPhonesDoes() = inScreen(Edge(mandatory = 40, tappable = 0, drawn = 24, sides = 0)) { screen, _ ->
        onMain { screen.pages.say(PageStateView.State("The site refused the connection.", PageStateView.State.Button("Go Back") {}, PageStateView.State.Button("Open Anyway") {})) }
        frames(3)
        onMain {
            val density = screen.resources.displayMetrics.density
            fun top(view: View) = IntArray(2).also(view::getLocationInWindow)[1] - IntArray(2).also(screen::getLocationInWindow)[1]
            val (sentence, main, second) = listOf(R.id.pageStateMessage, R.id.pageStateButton, R.id.pageStateSecond).map { screen.find(it) }
            // The quiet one has no ground: it is seen as far from its words as the other.
            val beside = (7 * density).roundToInt()
            fun seen(button: View) = (button.background as? InsetDrawable)?.drawable?.bounds?.let { top(button) + it.top to top(button) + it.bottom }
                ?: (top(button) + button.paddingTop - beside to top(button) + button.height - button.paddingBottom + beside)
            assertNotNull("the main one has a ground", main.background as? InsetDrawable)
            for (button in listOf(main, second)) {
                assertEquals("what takes a finger", 48f, button.height / density, 0.5f)
                assertEquals("what is seen", 44f, (seen(button).second - seen(button).first) / density, 0.5f)
            }
            assertEquals("under the sentence", 16f, (seen(main).first - top(sentence) - sentence.height) / density, 0.5f)
            assertEquals("between the buttons", 4f, (seen(second).first - seen(main).second) / density, 0.5f)
            val words = (main as TextView).run { paint.measureText("$text") }
            assertEquals("no wider than its words ask", words / density + 24, main.width / density, 1f)
            // The safe area ends over the gestures, which are higher than the phone's bar here.
            val middle = (top(screen.pages) + screen.height - 40 * density) / 2
            assertEquals("its place", -48f, ((top(sentence) + seen(second).second) / 2f - middle) / density, 1f)
            val look = Look.of(screen.context)
            assertEquals(Palette.textPrimary[look], (sentence as TextView).currentTextColor)
            assertEquals(Palette.onAccent[look], main.currentTextColor)
            assertEquals(Palette.accent[look], (second as TextView).currentTextColor)
        }
    }

    /** The bar lies behind the keyboard then, and its room is nobody's. */
    @Test
    fun aSentenceStandsInTheMiddleOfWhatTheKeyboardLeaves() = inScreen(Edge(mandatory = 24, tappable = 0, drawn = 24, sides = 0, keyboard = 300)) { screen, _ ->
        onMain { screen.pages.say(PageStateView.State("The site refused the connection.", PageStateView.State.Button("Go Back") {})) }
        frames(5)
        onMain {
            val density = screen.resources.displayMetrics.density
            fun top(view: View) = IntArray(2).also(view::getLocationInWindow)[1] - IntArray(2).also(screen::getLocationInWindow)[1]
            val (sentence, main) = listOf(R.id.pageStateMessage, R.id.pageStateButton).map { screen.find(it) }
            val middle = (top(screen.pages) + screen.height - 300 * density) / 2
            assertEquals(-48f, ((top(sentence) + top(main) + main.height) / 2f - middle) / density, 2f)
        }
    }

    @Test
    fun whatStandsForAPrivatePageIsOnPrivatesPaper() {
        for (isPrivate in listOf(false, true)) inScreen(isPrivate = isPrivate) { screen, _ ->
            val offer = DidYouMeanView.Content("a.clm", listOf("a.com"), "a.clm", {}, {}, {})
            onMain {
                for (comes in listOf({ screen.pages.offer(offer) }, { screen.pages.say(PageStateView.State("You're offline.", null)) })) {
                    comes()
                    val paper = screen.pages.let { pages -> List(pages.childCount, pages::getChildAt) }.filterIsInstance<StatePaper>().single()
                    val look = (paper.background as PaperDrawable).look
                    assertEquals(paper.javaClass.simpleName, isPrivate, look.isPrivate)
                    if (isPrivate) assertEquals("black, on a light phone too", Look.Coal, look)
                }
            }
        }
    }

    /** In a window that is too low for it, with the largest letters. */
    @Test
    fun theLastButtonOfALongSentenceCanBeReached() = inScreen(Edge(48, 48, 48, 0), width = 360, fontScale = 2f) { screen, _ ->
        val high = (340 * onMain { screen.resources.displayMetrics.density }).toInt()
        onMain {
            screen.layoutParams = screen.layoutParams.apply { height = high }
            screen.pages.say(PageStateView.State("Plain necesita una versión más nueva de Android System WebView", PageStateView.State.Button("Actualizar") {}, PageStateView.State.Button("Reintentar") {}))
        }
        eventually("the window is low", high) { screen.height }
        frames(3)
        fun place(id: Int) = IntArray(2).also(screen.find(id)::getLocationInWindow)[1].let { it to it + screen.find(id).height }
        onMain {
            val state = screen.find(R.id.pageStateMessage).parent.parent as PageStateView
            val bar = place(R.id.browserAddress).first
            assertTrue("the control: it is not in sight yet: ${place(R.id.pageStateSecond)}, the bar begins at $bar", place(R.id.pageStateSecond).second > bar)
            state.scrollTo(0, state.getChildAt(0).height)
            assertTrue("clear of the bar: ${place(R.id.pageStateSecond)}, that begins at $bar", place(R.id.pageStateSecond).second <= bar)
        }
    }

    @Test
    fun nobodyReadsOrReachesThePageUnderASentence() = inScreen { screen, _ ->
        val page = onMain { screen.addPage() }
        fun reached() = onMain { (page in screen.read()) to (page in screen.stepped()) }
        assertEquals("the control: before", true to true, reached())
        onMain { screen.pages.say(PageStateView.State("The site refused the connection.", PageStateView.State.Button("Reload") {})) }
        assertEquals("under it", false to false, reached())
        onMain { screen.pages.say(PageStateView.State("", null)) }
        assertEquals("while it is tried again", false to false, reached())
        onMain { screen.pages.say(null) }
        assertEquals("after it", true to true, reached())
    }

    /** A launch to the search, before anything is drawn. */
    @Test
    fun aLaunchOpensTheFieldBeforeTheFirstFrame() = inScreen(isFirstFrameDrawn = false) { screen, _ ->
        val told = ArrayList<Boolean>()
        onMain {
            screen.fieldFocusChanged = { told += screen.isFieldFocused }
            assertFalse(screen.isFieldFocused)
            screen.focusField()
            assertTrue("the field has the keys", screen.isFieldFocused)
            assertEquals("AutoFill is asked in the first layout", View.AUTOFILL_TYPE_NONE, screen.find(R.id.browserField).autofillType)
        }
        frames(3)
        onMain {
            assertTrue("room for a finger", screen.find(R.id.browserField).height >= 48 * screen.resources.displayMetrics.density)
            val typed = screen.find(R.id.browserField) as EditText
            typed.setText("heron")
            screen.focusField()
            assertEquals("asked again, it keeps what is typed", "heron", "${typed.text}")
            assertTrue(screen.back())
            assertFalse(screen.isFieldFocused)
            assertEquals(listOf(true, false), told)
        }
    }

    /** Android ended Plain under an open sheet. Only that comes back, and closing it leaves the bar and no field that nobody asked for. */
    @Test
    fun aLaunchOpensNoFieldUnderASheetThatComesBack() = inScreen(isFirstFrameDrawn = false, begins = { it.sheet = OpenSheet(BrowserScreen.SHEET, "Large") }) { screen, frame ->
        fun isFieldThere() = screen.findViewById<View>(R.id.browserFieldRow)?.visibility == View.VISIBLE
        onMain {
            screen.focusField()
            assertFalse("before the first frame", isFieldThere())
            frame.drawn()
        }
        eventually("the sheet is back", true) { screen.covers().any { it is PlainSheet && it.isOpen } }
        onMain {
            assertFalse("under the sheet", isFieldThere())
            assertTrue(screen.back())
            assertFalse("after it", isFieldThere())
            screen.focusField()
            assertTrue("the control: asked for without a sheet, it opens", isFieldThere())
        }
    }

    @Test
    fun theLastTabsPictureLiesOverThePagesAlone() = inScreen(isFirstFrameDrawn = false) { screen, _ ->
        val picture = Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        onMain {
            screen.showPicture(picture, fades = false)
            assertEquals("at once", 255, screen.pages.foreground?.alpha)
            screen.hidePicture()
        }
        eventually("it goes", true) { screen.pages.foreground == null }
    }

    @Test
    fun eachButtonAsksForItsOwn() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page) }
        for (id in listOf(R.id.browserBack, R.id.browserForward, R.id.browserReload)) screen.press(id)
        onMain { screen.show(onPage.copy(condition = com.plainbrowser.core.browsercore.PageCondition.Loading), page) }
        screen.press(R.id.browserReload)
        assertEquals(listOf("back", "forward", "reload", "stop"), asked)
    }

    @Test
    fun beforeTheFirstFrameAPressWaits() = inScreen(isFirstFrameDrawn = false) { screen, frame ->
        onMain { screen.show(onPage, page) }
        screen.press(R.id.browserBack)
        screen.press(R.id.browserAddress)
        assertEquals(emptyList<String>(), asked)
        assertNull("no field before it", onMain { screen.findViewById<View>(R.id.browserField) })
        onMain(frame::drawn)
        eventually("both came", true) { asked == listOf("back") && screen.findViewById<View>(R.id.browserField) != null }
    }

    @Test
    fun theFieldTakesTheAddressAndTheBarStepsAside() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page) }
        screen.press(R.id.browserAddress)
        val field = onMain { screen.find(R.id.browserField) as EditText }
        eventually("it has the keys", true) { field.isFocused }
        screen.awaitSearch()
        onMain {
            assertEquals("https://www.example.com/", "${field.text}")
            assertEquals("all of it is chosen", 0 to field.length(), field.selectionStart to field.selectionEnd)
            field.setText("heron")
            field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_GO)
            assertTrue((screen.find(R.id.browserMore).parent as View).isShown)
        }
        assertEquals(listOf("go heron"), asked)
        assertEquals(listOf(true, false), covers)
    }

    @Test
    fun backClosesWhatCoversThePageAndNothingElse() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page) }
        assertFalse("nothing is open: the page's Back", onMain { screen.back() })
        screen.press(R.id.browserAddress)
        assertTrue(onMain { screen.back() })
        assertFalse(onMain { screen.back() })
        screen.press(R.id.browserMore)
        eventually("the sheet is open", true) { covers.lastOrNull() == true }
        assertTrue(onMain { screen.back() })
        eventually("and gone", false) { covers.last() }
        assertFalse(onMain { screen.back() })
        assertEquals("Back never reached the page", emptyList<String>(), asked)
    }

    @Test
    fun theGlassTakesItsLightFromADarkPage() = inScreen { screen, _ ->
        onMain {
            screen.show(onPage, page)
            val pill = screen.find(R.id.browserAddress) as PillView
            assertFalse("a page is bright until its ground is known", pill.isOverDark)
            screen.ground(0x0D0D0F)
            assertTrue(pill.isOverDark)
            screen.ground(null)
            assertTrue("the next load has not told its own yet", pill.isOverDark)
            screen.ground(0xFFF6E6)
            assertFalse(pill.isOverDark)
        }
    }

    /** A window has one screen after the other, and a finger may hold Back all the while. */
    @Test
    fun noTwoScreensNameAnOpeningTheSame() {
        val named = ArrayList<UUID?>()
        for (round in 1..2) inScreen { screen, _ ->
            onMain {
                screen.focusField()
                named += screen.backState(BackState()).search
            }
        }
        assertEquals(2, named.filterNotNull().toSet().size)
    }

    /** Nothing is under a finger that comes down on a sheet that still leaves. */
    @Test
    fun aTouchOnALeavingSheetDoesNotCloseTheField() = inScreen(isFirstFrameDrawn = false, begins = { it.address = FieldText("heron", 5, 5); it.sheet = OpenSheet(BrowserScreen.SHEET, "Large") }) { screen, frame ->
        onMain { frame.drawn() }
        eventually("the sheet is back", true) { screen.covers().any { it is PlainSheet && it.isOpen } }
        frames(40)
        fun touches() = listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val event = MotionEvent.obtain(0, 0, action, screen.width / 2f, 2f, 0)
            screen.dispatchTouchEvent(event)
            event.recycle()
        }
        onMain {
            assertTrue(screen.back())
            assertEquals("it is on its way out", 1, screen.covers().size)
            touches()
            assertEquals("what they typed", "heron", "${screen.field.text}")
        }
        eventually("the sheet has gone", 0) { screen.covers().size }
        onMain {
            assertTrue(screen.isFieldShown)
            assertEquals("and still", "heron", "${screen.field.text}")
            touches()
        }
        eventually("the control: over the card a touch closes it", false) { screen.isFieldShown }
    }

    // --- The search under a finger ---

    private val BrowserScreen.card get() = children().filterIsInstance<SearchSheet>().single().card
    private val BrowserScreen.travel get() = find(R.id.browserAddress).let { (it.parent as View).run { top + it.top } } - find(R.id.browserFieldRow).top
    private fun BrowserScreen.onCard() = find(R.id.browserFieldRow).bottom + 60 * resources.displayMetrics.density

    /** One finger that goes from [y] through [ways], in pixels, 16 ms from one to the next, and lifts there unless it [stays]. */
    private fun BrowserScreen.finger(y: Float, ways: List<Float>, across: Float = 0f, stays: Boolean = false) = onMain {
        val down = SystemClock.uptimeMillis() - 16L * (ways.size + 2)
        fun tell(action: Int, step: Int, way: Float) {
            val event = MotionEvent.obtain(down, down + 16L * step, action, width / 2f + across * way, y + way, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            dispatchTouchEvent(event)
            event.recycle()
        }
        tell(MotionEvent.ACTION_DOWN, 0, 0f)
        ways.forEachIndexed { step, way -> tell(MotionEvent.ACTION_MOVE, step + 1, way) }
        if (!stays) tell(MotionEvent.ACTION_UP, ways.size + 1, ways.last())
    }

    /** Down by [way] and then at rest, so that the lift has no speed. */
    private fun slowly(way: Float) = List(20) { way * (it + 1) / 20 } + List(20) { way }

    private fun searching(isPrivate: Boolean = false, begins: (WindowValues) -> Unit = {}, test: (BrowserScreen) -> Unit) = inScreen(isPrivate = isPrivate, begins = begins) { screen, _ ->
        onMain { screen.show(onPage, page) }
        screen.press(R.id.browserAddress)
        screen.awaitSearch()
        test(screen)
    }

    @Test
    fun theSearchFollowsAFingerAndTheBarComesBackUnderIt() = searching { screen ->
        val slop = onMain { android.view.ViewConfiguration.get(screen.context).scaledTouchSlop }
        for ((name, y) in listOf("the card" to { screen.onCard() }, "the field" to { screen.find(R.id.browserFieldRow).run { top + height / 2f } })) {
            val half = onMain { screen.travel / 5f }
            screen.finger(onMain(y), slowly(half + slop), stays = true)
            onMain {
                assertEquals("$name goes with it", half, screen.card.translationY, 2f)
                assertEquals("and the field on it", half, screen.find(R.id.browserFieldRow).translationY, 2f)
                assertTrue("the bar is under it", (screen.find(R.id.browserAddress).parent as View).isShown)
                assertTrue("the field stays open", screen.isFieldFocused)
                val event = MotionEvent.obtain(0, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                screen.dispatchTouchEvent(event)
                event.recycle()
            }
            eventually("$name is back", 0f) { screen.card.translationY }
            screen.awaitSearch()
        }
    }

    /** Closing, the site's name is there from the first frame and what was typed is not: one would run under the other. */
    @Test
    fun theSitesNameIsBackAsTheSearchCloses() = searching { screen ->
        val window = onMain { (screen.parent as View).context as ComponentActivity }
        val density = onMain { screen.resources.displayMetrics.density }
        val top = onMain { screen.find(R.id.browserFieldRow).top }
        val bottom = onMain { (screen.find(R.id.browserAddress).parent as View).run { this.top + screen.find(R.id.browserAddress).top } }
        /** Whether letters stand in the middle, on the way between the open field and the resting pill, and beside the grabber. They are dark in every channel, which the blue border is not. */
        fun hasName(): Boolean {
            val picture = window.picture()
            return onMain {
                val at = IntArray(2).also(screen::getLocationInWindow)
                val middle = at[0] + screen.find(R.id.browserAddress).run { left + width / 2 }
                val across = middle + (20 * density).toInt() until middle + (34 * density).toInt()
                (at[1] + top until at[1] + bottom).any { y -> across.any { x -> picture.getPixel(x, y).let { maxOf(Color.red(it), Color.green(it), Color.blue(it)) } < 110 } }
            }
        }
        onMain { screen.field.setText("x") }
        frames(3)
        assertFalse("the control: open there is only what was typed", hasName())
        onMain { assertTrue(screen.back()) }
        frames(3)
        val seen = hasName()
        onMain {
            assertTrue("the control: it is still on its way", screen.find(R.id.browserFieldRow).isShown)
            assertEquals("what was typed", 0f, screen.field.alpha)
        }
        assertTrue("the site's name", seen)
        eventually("closed", false) { screen.isFieldShown }
        frames(40)
        onMain { assertEquals("the pill is whole", 1f, screen.find(R.id.browserAddress).alpha) }
    }

    /** The colours of the iPhone's picture: the card is paler than the field that lies on it, and in private darker. */
    @Test
    fun theCardAndTheFieldHaveTheirOwnGrounds() {
        for ((isPrivate, card, field) in listOf(Triple(false, 0xFCF9F3, 0xFFF6E6), Triple(true, 0x121212, 0x212121))) searching(isPrivate) { screen ->
            val picture = onMain { (screen.parent as View).context as ComponentActivity }.picture()
            onMain {
                val row = screen.find(R.id.browserFieldRow)
                val at = IntArray(2).also(row::getLocationInWindow)
                val density = screen.resources.displayMetrics.density
                fun ground(y: Float) = "%06X".format(picture.getPixel(at[0] + row.width / 2, y.toInt()) and 0xFFFFFF)
                assertEquals("the field, private: $isPrivate", "%06X".format(field), ground(at[1] + 6 * density))
                assertEquals("the card, private: $isPrivate", "%06X".format(card), ground(at[1] + row.height + 60 * density))
            }
        }
    }

    /** What the card is drawn in, beside its rows, while the search stands open. */
    private fun BrowserScreen.cardGround(): String {
        frames(3)
        val picture = onMain { (parent as View).context as ComponentActivity }.picture()
        return onMain {
            val at = IntArray(2).also(card::getLocationInWindow)
            val density = resources.displayMetrics.density
            "%06X".format(picture.getPixel(at[0] + (4 * density).toInt(), at[1] + (120 * density).toInt()) and 0xFFFFFF)
        }
    }

    /** By night a light page under it makes the card lighter. What is not told yet is Plain's own paper, and a card that stands there keeps its colour. */
    @Test
    fun byNightTheCardHasTheGroundOfWhatLiesUnderIt() {
        val (paper, overLight) = "152939" to "1C2F3E"
        inScreen(isDark = true) { screen, _ ->
            onMain { screen.show(onPage, page) }
            fun opensOver(ground: Int?, isOfPageBefore: Boolean = false, told: () -> Unit = {}): String {
                onMain { screen.ground(ground, isOfPageBefore) }
                screen.press(R.id.browserAddress)
                screen.awaitSearch()
                onMain(told)
                val seen = screen.cardGround()
                onMain { assertTrue(screen.back()) }
                eventually("closed", false) { screen.isFieldShown }
                return seen
            }
            assertEquals("nothing is told", paper, opensOver(null))
            assertEquals("a light page", overLight, opensOver(0xFFFFFF))
            assertEquals("the next page of the tab is on its way", overLight, opensOver(null, isOfPageBefore = true))
            assertEquals("the start screen or another tab", paper, opensOver(null))
            assertEquals("a dark page", paper, opensOver(0x0D0D0F))
            assertEquals("the page turns light under it", paper, opensOver(null) { screen.ground(0xFFFFFF) })
            assertEquals("the page turns dark under it", overLight, opensOver(0xFFFFFF) { screen.ground(0x0D0D0F) })
            assertEquals("opened again while it still leaves", paper, opensOver(null) {
                screen.ground(0xFFFFFF)
                assertTrue(screen.back() && screen.focusField())
            })
        }
    }

    /** The card that stands there follows the look, and the next one is chosen in the new look. */
    @Test
    fun theCardFollowsAChangeOfLook() = inScreen(isDark = true) { screen, _ ->
        // The screen's own resources alone. Others with the same key may share them, so they get their night back.
        @Suppress("DEPRECATION")
        fun turn(night: Int) = onMain {
            val resources = screen.resources
            val now = Configuration(resources.configuration).apply { uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or night }
            resources.updateConfiguration(now, resources.displayMetrics)
            // As on a phone: the Activity tells the views in it.
            ((screen.parent as View).context as ComponentActivity).onConfigurationChanged(now)
        }
        try {
            onMain { screen.show(onPage, page) }
            screen.press(R.id.browserAddress)
            screen.awaitSearch()
            assertEquals("at night", "152939", screen.cardGround())
            turn(Configuration.UI_MODE_NIGHT_NO)
            assertEquals("the day came", "FCF9F3", screen.cardGround())
            onMain { assertTrue(screen.back()) }
            eventually("closed", false) { screen.isFieldShown }
            onMain { screen.ground(0xFFFFFF) }
            screen.press(R.id.browserAddress)
            screen.awaitSearch()
            assertEquals("by day over a light page", "FCF9F3", screen.cardGround())
        } finally {
            turn(Configuration.UI_MODE_NIGHT_YES)
        }
    }

    /** By day and in private one colour stands over every page. In higher contrast the card is the iPhone's own colour, and nothing shows through. */
    @Test
    fun theCardsOtherGroundsAreTheSameOverEveryPage() {
        fun cards(vararg looks: Triple<Boolean, Boolean, String>) = looks.forEach { (isDark, isPrivate, colour) ->
            for (ground in listOf(0xFFFFFF, 0x0D0D0F)) inScreen(isDark = isDark, isPrivate = isPrivate) { screen, _ ->
                onMain {
                    screen.show(onPage, page)
                    screen.ground(ground)
                }
                screen.press(R.id.browserAddress)
                screen.awaitSearch()
                assertEquals("dark $isDark, private $isPrivate, over %06X".format(ground), colour, screen.cardGround())
            }
        }
        cards(Triple(false, false, "FCF9F3"), Triple(true, true, "121212"))
        inHigherContrast { cards(Triple(false, false, "FFFBF4"), Triple(true, false, "11293D"), Triple(true, true, "121212")) }
    }

    /**
     * iOS's continuous corner of 32, read where a circle lies furthest from it on a steep part: 1.4 and 0.7 from the edge, where the circle has 1.0 and 0.25.
     * Each row and column is measured to a part of a pixel, by how much of it the card covers.
     */
    @Test
    fun theCardsCornersAreTheIPhones() = searching { screen ->
        val picture = onMain { (screen.parent as View).context as ComponentActivity }.picture()
        onMain {
            val at = IntArray(2).also(screen.card::getLocationInWindow)
            val density = screen.resources.displayMetrics.density
            val wide = screen.card.width
            fun sum(color: Int) = Color.red(color) + Color.green(color) + Color.blue(color)
            fun pixel(x: Int, y: Int) = sum(picture.getPixel(at[0] + x, at[1] + y))
            val outside = pixel(0, 0)
            val inside = pixel((48 * density).toInt(), (4 * density).toInt())
            assertTrue("the control: the card stands out", inside - outside > 60)
            fun open(pixel: (Int) -> Int) = (0 until (4 * density).toInt()).sumOf { (1 - (pixel(it) - outside).toDouble() / (inside - outside)).coerceIn(0.0, 1.0) } / density
            for ((from, inset) in listOf(24 to 1.39, 28 to 0.70)) {
                val far = (from * density).toInt()
                assertEquals("left, $from down", inset, open { pixel(it, far) }, 0.2)
                assertEquals("right, $from down", inset, open { pixel(wide - 1 - it, far) }, 0.2)
                assertEquals("above, $from from the left", inset, open { pixel(far, it) }, 0.2)
                assertEquals("above, $from from the right", inset, open { pixel(wide - 1 - far, it) }, 0.2)
            }
        }
    }

    /** Over a black page the line goes round the corner with the card. */
    @Test
    fun aPrivateCardsLineGoesRoundTheCorner() = searching(isPrivate = true) { screen ->
        val picture = onMain { (screen.parent as View).context as ComponentActivity }.picture()
        onMain {
            val at = IntArray(2).also(screen.card::getLocationInWindow)
            val density = screen.resources.displayMetrics.density
            fun red(x: Double, y: Int) = Color.red(picture.getPixel(at[0] + (x * density).toInt(), at[1] + (y * density).toInt()))
            for ((down, inset) in listOf(4 to 16.8, 8 to 10.8, 16 to 4.3)) {
                val line = (-4..4).maxOf { red(inset + it / 4.0, down) }
                assertTrue("$down down: $line", line > red(inset + 4, down) + 8 && line > red(inset - 3, down) + 8)
            }
        }
    }

    /** The border's ink as it is drawn, against the place that the field has in the same frame. */
    private fun theBorderFades(closes: (BrowserScreen) -> Unit) = searching { screen ->
        val seen = ArrayList<Pair<Double, Int>>()
        val ends = onMain {
            val field = screen.find(R.id.browserFieldRow) as AddressField
            val travel = screen.travel.toDouble()
            val density = screen.resources.displayMetrics.density
            val line = Bitmap.createBitmap(field.rim.width, (2 * density).toInt(), Bitmap.Config.ARGB_8888);
            {
                if (field.isShown) {
                    line.eraseColor(0)
                    field.rim.draw(Canvas(line))
                    seen += 1 - field.translationY / travel to Color.alpha(line.getPixel(screen.find(R.id.browserAddress).width / 2, density.toInt()))
                }
            }
        }.let { look -> eachFrame { look() } }
        try {
            eventually("the control: whole over the open field", true) { seen.isNotEmpty() && seen.last() == 1.0 to 255 }
            closes(screen)
            eventually("closed", false) { screen.isFieldShown }
        } finally { ends() }
        val way = seen.dropWhile { it.first >= 1 }
        assertTrue("the control: frames on the way: $way", way.count { it.first in 0.2..0.9 } >= 2)
        for ((place, ink) in way) assertEquals("at $place of $way", 255 * FocusRimMotion.leaving(place, from = 1.0), ink.toDouble(), 3.0)
    }

    @Test fun theBorderFadesAfterTheHandle() = theBorderFades { it.press(R.id.searchClose) }
    @Test fun theBorderFadesAfterBack() = theBorderFades { screen -> onMain { assertTrue(screen.back()) } }
    @Test fun theBorderFadesAfterEscape() = theBorderFades { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE) }
    @Test fun theBorderFadesAfterAFinger() = theBorderFades { screen -> screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.4f })) }
    @Test fun theBorderFadesAfterAHeldBack() = theBorderFades { screen ->
        onMain { screen.backHeld(0.5f) }
        frames(3)
        onMain { assertTrue(screen.back()) }
    }

    /** The field's button keeps its place while the field gets smaller, and is cut where the field ends. */
    @Test
    fun nothingOfTheFieldShowsPastItsEnds() = searching { screen ->
        val window = onMain { (screen.parent as View).context as ComponentActivity }
        val slop = onMain { android.view.ViewConfiguration.get(screen.context).scaledTouchSlop }
        val gap = onMain { (4 * screen.resources.displayMetrics.density).toInt() }
        /** The darkest there is in the field's row, in its right half or beside its right end. */
        fun darkest(share: Float, isInside: Boolean): Int {
            frames(3)
            val picture = window.picture()
            return onMain {
                val field = screen.find(R.id.browserFieldRow)
                val pill = screen.find(R.id.browserAddress)
                val at = IntArray(2).also(field::getLocationInWindow)
                val end = at[0] + (pill.width + (field.width - pill.width) * share).toInt()
                val across = if (isInside) at[0] + field.width / 2 until end - gap else end + gap until picture.width
                across.minOf { x -> (at[1] + field.height / 4 until at[1] + field.height * 3 / 4).minOf { y -> Color.red(picture.getPixel(x, y)) } }
            }
        }
        assertTrue("the control: the button is seen", darkest(1f, isInside = true) < 120)
        screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.4f } + slop), stays = true)
        val beside = darkest(0.6f, isInside = false)
        assertTrue("beside the field is only the card: $beside", beside > 200)
    }

    @Test
    fun aLongPullClosesTheSearchAndAShortOneDoesNot() = searching { screen ->
        val travel = onMain { screen.travel }
        val typed = onMain { "${screen.field.text}" }
        screen.finger(onMain { screen.onCard() }, slowly(travel * 0.2f))
        frames(40)
        onMain {
            assertTrue("a brush", screen.isFieldFocused)
            assertEquals(typed, "${screen.field.text}")
            assertEquals(0f, screen.card.translationY)
        }
        screen.finger(onMain { screen.onCard() }, slowly(travel * 0.4f))
        eventually("a pull", false) { screen.isFieldShown }
        onMain { assertTrue((screen.find(R.id.browserAddress).parent as View).isShown) }
        assertEquals(listOf(true, false), covers)
    }

    @Test
    fun aFlickClosesTheSearch() = searching { screen ->
        val step = onMain { 12 * screen.resources.displayMetrics.density }
        screen.finger(onMain { screen.onCard() }, List(6) { step * (it + 1) })
        eventually("750 dp a second", false) { screen.isFieldShown }
    }

    @Test
    fun aFingerThatGoesUpOrSidewaysMovesNoSearch() = searching { screen ->
        val far = onMain { screen.travel * 0.4f }
        for ((name, way, across) in listOf(Triple("up", -far, 0f), Triple("sideways", far / 2, 2f))) {
            screen.finger(onMain { screen.onCard() }, slowly(way), across, stays = true)
            onMain {
                assertEquals(name, 0f, screen.card.translationY)
                assertFalse("$name takes nothing up", (screen.find(R.id.browserAddress).parent as View).isShown)
            }
            screen.finger(onMain { screen.onCard() }, listOf(0f))
        }
        onMain { assertTrue(screen.isFieldFocused) }
    }

    /** As on the iPhone the page closes it with a tap: at the lift, and not where the finger went on. */
    @Test
    fun onlyATapOnThePageClosesTheSearch() = searching { screen ->
        screen.finger(2f, slowly(onMain { screen.travel * 0.4f }))
        frames(40)
        onMain { assertTrue("a finger that goes on", screen.isFieldFocused) }
        screen.finger(2f, listOf(0f), stays = true)
        onMain { assertTrue("before it lifts", screen.isFieldFocused) }
        screen.finger(2f, listOf(0f))
        eventually("a tap", false) { screen.isFieldShown }
    }

    @Test
    fun theHandleClosesTheSearch() = searching { screen ->
        onMain {
            val handle = screen.find(R.id.searchClose)
            assertEquals("Close Search", handle.createAccessibilityNodeInfo().run { "$contentDescription" })
            assertTrue(handle.performClick())
        }
        eventually("closed", false) { screen.isFieldShown }
    }

    /** Down by a quarter of its way at most, and back when it is let go. */
    @Test
    fun theSearchFollowsAHeldBack() = searching { screen ->
        val travel = onMain { screen.travel }
        onMain {
            screen.backHeld(0f)
            screen.backHeld(0.5f)
            assertEquals(travel / 8f, screen.card.translationY, 2f)
            assertTrue("the bar is under it", (screen.find(R.id.browserAddress).parent as View).isShown)
            screen.backCancelled()
        }
        eventually("back", 0f) { screen.card.translationY }
        screen.awaitSearch()
        onMain {
            screen.backHeld(1f)
            assertEquals(travel / 4f, screen.card.translationY, 2f)
            assertTrue(screen.back())
        }
        eventually("closed", false) { screen.isFieldShown }
    }

    private class Heard(val type: Int, val words: String)

    /** What the window tells the services in [act], but for "something in here has changed", which nobody reads out. */
    private fun heardIn(act: () -> Unit): List<Heard> {
        val heard = java.util.Collections.synchronizedList(ArrayList<Heard>())
        val automation = instrumentation.uiAutomation
        // What came before is told late.
        automation.waitForIdle(500, 5_000)
        val spoken = AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED or AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED or AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE
        automation.setOnAccessibilityEventListener { event ->
            val isOurs = event.packageName == instrumentation.targetContext.packageName
            val isQuiet = event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && event.contentChangeTypes and spoken == 0
            if (isOurs && !isQuiet) heard += Heard(event.eventType, "${event.text} ${event.contentDescription}")
        }
        try { act(); frames(60) } finally { automation.setOnAccessibilityEventListener(null) }
        return heard.toList()
    }

    @Test
    fun aSearchThatSpringsBackKeepsTheKeysAndTheWordsAndSaysNothing() = searching { screen ->
        onMain { screen.field.setText("heron"); screen.field.setSelection(2) }
        frames(10)
        val said = heardIn { screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.2f })) }
        assertEquals(emptyList<String>(), said.map { "${it.type} ${it.words}" })
        screen.awaitSearch()
        onMain {
            assertTrue("the keys", screen.isFieldFocused)
            assertEquals("the words and the caret", "heron 2 2", "${screen.field.text} ${screen.field.selectionStart} ${screen.field.selectionEnd}")
        }
        assertTrue("the control: it hears", heardIn { onMain { screen.find(R.id.searchClose).performClick() } }.isNotEmpty())
    }

    /** Under the last row, and with none, the card is the sheet's like the rest of it. */
    @Test
    fun aFingerOnTheListHasTheSearch() = searching { screen ->
        val way = onMain { screen.travel * 0.4f }
        screen.finger(onMain { screen.find(R.id.searchRows).let { (it.parent as View).top + it.top + it.height / 3f } }, slowly(way))
        eventually("closed", false) { screen.isFieldShown }
    }

    // --- The rows in it ---

    /** Answers each text at once, with a page whose address begins with it and so many more. */
    private inner class Source(private val screen: BrowserScreen, private val more: Int = 0) : SearchSource {
        var isThere = true
        /** Off: the test answers. */
        var answers = true
        fun page(name: String) = AddressBarSuggestion.Page("https://$name.example/", null, isFavorite = false)
        override var untyped = emptyList<SearchRow>()
        override var favorites = emptyList<AddressBarSuggestion.Page>()
        override fun editFavorites() { asked += "edit" }
        override fun opened(comesBack: Boolean) { asked += "opened" }
        override fun dismiss(row: SearchRow) { asked += "dismiss ${row.identity}" }
        override fun find(typed: String) {
            asked += "find $typed"
            if (answers) screen.found(FoundRows(typed, emptyList(), listOf(page("heron"), page("egret")) + List(more) { page("bird$it") }))
        }
        override fun stop() { asked += "stop" }
        override fun closed() { asked += "closed" }
        override fun pick(row: SearchRow, typed: String?) = isThere.also { asked += "pick ${row.identity} for $typed" }
    }

    private val BrowserScreen.list get() = find(R.id.searchRows) as SearchRows

    private fun finding(more: Int = 0, keyboard: Int = 0, test: (BrowserScreen, Source) -> Unit) = inScreen(Edge(32, 0, 24, 30, keyboard)) { screen, _ ->
        val source = onMain { Source(screen, more).also { screen.source = it; screen.show(onPage, page) } }
        screen.press(R.id.browserAddress)
        screen.awaitSearch()
        eventually("the keys", true) { screen.isFieldFocused }
        test(screen, source)
    }

    /** The source says when its rows are others, and a typed text keeps its own. */
    @Test
    fun otherRowsUnderTheUntouchedFieldComeWhenTheyAreTold() = finding { screen, source ->
        val reminds = SearchRow.DefaultBrowser(isDone = false)
        onMain { source.untyped = listOf(reminds); screen.untypedChanged() }
        eventually("the reminder", listOf<SearchRow>(reminds) to true) { screen.list.shown to screen.showsReminder }
        typing(screen, "h")
        onMain { source.untyped = listOf(SearchRow.DefaultBrowser(isDone = true)); screen.untypedChanged() }
        frames(3)
        assertEquals(false to false, onMain { screen.list.shown.any { it is SearchRow.DefaultBrowser } to screen.showsReminder })
    }

    // --- Dictation ---

    private val BrowserScreen.mic get() = findViewById<View>(R.id.fieldMic)?.takeIf { it.visibility == View.VISIBLE }?.contentDescription

    private fun dictating(test: (BrowserScreen, Ear) -> Unit) = finding { screen, _ ->
        val ear = Ear()
        onMain { screen.hears(ear) { asked += "told $it" }; screen.dictation?.look(); screen.field.setText("") }
        eventually("the microphone", "Dictate") { screen.mic }
        screen.press(R.id.fieldMic)
        eventually("it listens", true to "Stop Dictation") { (ear.to != null) to screen.mic }
        onMain { asked.clear() }
        test(screen, ear)
    }

    @Test
    fun whatIsHeardIsSearchedAsItComesAndStaysWhenATapEndsIt() = dictating { screen, ear ->
        onMain { ear.to?.heard("heron", endsUtterance = false) }
        eventually("its rows", listOf("find heron") to true) { asked.toList() to screen.list.shown.isNotEmpty() }
        screen.press(R.id.fieldMic)
        eventually("the microphone has gone", null) { screen.mic }
        onMain {
            assertNull("nothing listens", ear.to)
            assertEquals("heron", "${screen.field.text}")
            assertTrue("the keys", screen.isFieldFocused)
        }
    }

    /** Whatever the person does instead. */
    @Test
    fun aLetterARowAndAClosedSearchEndIt() {
        for ((name, act) in listOf<Pair<String, (BrowserScreen) -> Unit>>(
            "a letter" to { instrumentation.sendStringSync("s") },
            "Return" to { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER) },
            "a row" to { screen -> onMain { screen.list.let { (it.getChildAt(0) as ViewGroup).getChildAt(1) }.performClick() } },
            "Cancel" to { screen -> screen.press(R.id.searchClose) },
        )) dictating { screen, ear ->
            onMain { ear.to?.heard("her", endsUtterance = false) }
            eventually("its rows", true) { screen.list.shown.isNotEmpty() }
            act(screen)
            eventually("$name ends it", null) { ear.to }
            assertEquals("$name: nobody is told", emptyList<String>(), onMain { asked.filter { it.startsWith("told") } })
        }
    }

    /** The question closed the field, and the page has an address: that one would bring Copy, and no stop button. */
    @Test
    fun anAllowListensInTheEmptyFieldThatAskedForIt() = inScreen { screen, _ ->
        val ear = Ear()
        lateinit var allow: () -> Unit
        onMain {
            screen.source = Source(screen)
            screen.show(ChromeState(hasTab = true), page)
            screen.hears(ear, { question, answer ->
                check(question.mayCome())
                allow = {
                    question.isOver()
                    answer(DictationDoor.Verdict.Allowed)
                }
            }) { asked += "told $it" }
            screen.dictation?.look()
            val _ = screen.focusField()
            screen.field.setText("")
        }
        eventually("the microphone", "Dictate") { screen.mic }
        screen.press(R.id.fieldMic)
        onMain { val _ = screen.back() }
        eventually("closed", false) { screen.isFieldShown }
        onMain {
            assertNull(ear.to)
            allow()
            assertEquals("", "${screen.field.text}")
            assertEquals("its stop button, from the first frame on", "Stop Dictation", screen.mic)
            assertNotNull("it listens", ear.to)
        }
    }

    /** The search takes the bar as it finds it, and what the page still scrolls under it reaches neither the field nor its stop button. */
    @Test
    fun aBarThatIsSmallOrHalfWayLeavesTheStopButtonInSight() {
        for (isSmall in listOf(false, true)) for (isAllowed in listOf(false, true)) inScreen { screen, _ ->
            val name = "small $isSmall, by an answer $isAllowed"
            val ear = Ear()
            val density = onMain { screen.resources.displayMetrics.density }
            val down = SystemClock.uptimeMillis()
            fun tell(action: Int, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 200f, y * density, 0).let { screen.barTravel.finger(it); it.recycle() }
            fun scrolls(from: Int, to: Int) = screen.barTravel.scrolled((from * density).toInt(), (to * density).toInt(), (8000 * density).toInt(), screen.width)
            var allow: (() -> Unit)? = null
            onMain {
                screen.source = Source(screen)
                screen.show(ChromeState(hasTab = true), PillPage())
                screen.hears(ear, { question, answer ->
                    if (isAllowed) {
                        check(question.mayCome())
                        allow = { question.isOver(); answer(DictationDoor.Verdict.Allowed) }
                    } else answer(DictationDoor.Verdict.Allowed)
                }) { asked += "told $it" }
                screen.dictation?.look()
            }
            if (isAllowed) {
                onMain { val _ = screen.focusField() }
                eventually("the microphone", "Dictate") { screen.mic }
                screen.press(R.id.fieldMic)
                onMain { val _ = screen.back() }
                eventually("closed", false) { screen.isFieldShown }
            }
            onMain {
                tell(MotionEvent.ACTION_DOWN, 400f)
                tell(MotionEvent.ACTION_MOVE, 360f)
                scrolls(0, 28)
                if (isSmall) scrolls(28, 200)
                assertEquals(name, if (isSmall) 1.0 else 0.5, screen.barTravel.progress, 0.05)
                if (isAllowed) checkNotNull(allow)() else { val _ = screen.focusField() }
                assertEquals("$name: the whole bar", 0.0, screen.barTravel.progress, 0.0)
            }
            if (!isAllowed) {
                eventually("the microphone", "Dictate") { screen.mic }
                screen.press(R.id.fieldMic)
            }
            eventually("$name: it listens", true to "Stop Dictation") { (ear.to != null) to screen.mic }
            onMain {
                scrolls(200, 320)
                tell(MotionEvent.ACTION_UP, 100f)
                ear.to?.heard("heron", endsUtterance = false)
            }
            frames(40)
            onMain {
                assertEquals(name, Triple(true, "Stop Dictation", "heron"), Triple(ear.to != null, screen.mic, "${screen.field.text}"))
                val mic = screen.find(R.id.fieldMic)
                assertTrue("$name: all of it is seen", mic.isShown && Rect().let { mic.getGlobalVisibleRect(it) && it.height() == mic.height && it.width() == mic.width })
            }
        }
    }

    /** Nobody could end it there. */
    @Test
    fun whatLiesOverTheStopButtonEndsIt() {
        var goes = {}
        for ((name, comes) in listOf<Pair<String, (BrowserScreen) -> Unit>>(
            "the private cover" to { screen -> screen.veil(BrowserScreen.Veil.PrivateCover, isUp = true); goes = { screen.veil(BrowserScreen.Veil.PrivateCover, isUp = false) } },
            "a page's question" to { screen -> goes = PagePrompts({ screen }) { true }.says(null, "Hello") {} },
            "the gallery" to { screen -> screen.isUnderGallery = true; goes = { screen.isUnderGallery = false } },
            "another window" to { screen -> screen.dictation?.inUse(false); goes = { screen.dictation?.inUse(true) } },
        )) dictating { screen, ear ->
            onMain {
                ear.to?.heard("heron", endsUtterance = false)
                comes(screen)
                assertNull(name, ear.to)
                assertEquals(name, "heron", "${screen.field.text}")
                goes()
            }
            // A dialog tells of its end a little later.
            eventually("$name has gone, and a tap listens again", true) {
                if (ear.to == null) screen.dictation?.tap()
                ear.to != null
            }
        }
    }

    /** The stop button goes with the field. A finger that hardly moves it ends nothing. */
    @Test
    fun aSearchThatIsPulledDownEndsItInTheHand() = dictating { screen, ear ->
        onMain {
            val down = SystemClock.uptimeMillis()
            fun tell(action: Int, share: Float, at: Long) = MotionEvent.obtain(down, down + at, action, screen.width / 2f, screen.height * (0.45f + share), 0)
                .apply { setSource(InputDevice.SOURCE_TOUCHSCREEN) }.also { screen.dispatchTouchEvent(it); it.recycle() }
            tell(MotionEvent.ACTION_DOWN, 0f, 0)
            for (step in 1..6) tell(MotionEvent.ACTION_MOVE, step / 100f, 16L * step)
            assertNotNull("a small way", ear.to)
            for (step in 7..45) tell(MotionEvent.ACTION_MOVE, step / 100f, 16L * step)
            assertNull("in the hand", ear.to)
            assertTrue(screen.isFieldShown)
            tell(MotionEvent.ACTION_CANCEL, 0.45f, 16L * 46)
        }
        eventually("it is back, and rests", "Dictate") { screen.mic }
        assertNull(onMain { ear.to })
    }

    /** One on its way out is still seen where the next one comes. */
    @Test
    fun aMicrophoneOnItsWayOutTakesNoTap() = dictating { screen, ear ->
        onMain {
            ear.to?.heard("heron", endsUtterance = false)
            val mic = screen.findViewById<View>(R.id.fieldMic)
            screen.dictation?.stop()
            assertEquals("it is still seen", View.VISIBLE, mic.visibility)
            assertFalse(mic.isClickable)
            val _ = mic.performClick()
            assertNull("nothing listens", ear.to)
            assertEquals("heron", "${screen.field.text}")
        }
    }

    /** Nothing new moves in a field that moves. */
    @Test
    fun aMicrophoneThatIsKnownLateWaitsForTheFieldToRest() = inScreen { screen, _ ->
        val ear = Ear()
        var answer: ((SpeechAnswer) -> Unit)? = null
        ear.answers = { answer = it }
        onMain {
            screen.source = Source(screen)
            screen.show(ChromeState(hasTab = true), PillPage())
            screen.hears(ear) { asked += "told $it" }
            val _ = screen.focusField()
            answer?.invoke(SpeechAnswer.Languages(listOf("en-US"), emptyList(), emptyList()))
            assertNull("it is on its way", screen.mic)
        }
        eventually("at rest", "Dictate") { screen.mic }
        // The next one has it from its first frame on.
        onMain { val _ = screen.back() }
        eventually("closed", false) { screen.isFieldShown }
        onMain {
            val _ = screen.focusField()
            assertEquals("Dictate", screen.mic)
        }
    }

    /** Read late, they do not come into the motion. */
    @Test
    fun theFirstRowsWaitUntilTheSearchStands() = inScreen { screen, _ ->
        val source = onMain { Source(screen).also { screen.source = it; screen.show(ChromeState(hasTab = true), PillPage()) } }
        var early = 0
        val stop = eachFrame { screen.findViewById<View>(R.id.searchRows)?.let { if ((it.parent as View).translationY != 0f && (it as SearchRows).shown.isNotEmpty()) early++ } }
        onMain {
            screen.focusField()
            source.untyped = listOf(SearchRow.Hint(isPrivate = false))
            source.favorites = listOf(source.page("heron"))
            screen.untypedChanged()
        }
        eventually("they came", 1) { screen.list.shown.size }
        stop()
        assertEquals(0, early)
        assertTrue(onMain { screen.list.findViewById<View>(R.id.searchFavorites).isShown })
    }

    /** Through the sheet, which takes a pull for itself: sideways is the strip's, and down closes the search. */
    @Test
    fun aDragOnTheFavoritesIsTheirsAndAPullIsTheSheets() = finding { screen, source ->
        onMain { source.favorites = List(12) { source.page("bird$it") }; screen.untypedChanged() }
        eventually("the favorites", true) { screen.list.findViewById<View>(R.id.searchFavorites)?.isShown == true }
        frames(3)
        val strip = onMain { screen.list.findViewById<View>(R.id.searchFavorites) }
        val y = onMain { IntArray(2).also(strip::getLocationInWindow)[1] - IntArray(2).also(screen::getLocationInWindow)[1] + strip.height / 3f }
        val slant = 0.577f
        fun drag(byX: Float, byY: Float) = onMain {
            val down = SystemClock.uptimeMillis()
            fun tell(action: Int, share: Float, at: Long) = MotionEvent.obtain(down, at, action, screen.width * 0.6f + byX * share, y + byY * share, 0).apply { setSource(InputDevice.SOURCE_TOUCHSCREEN) }.also { screen.dispatchTouchEvent(it); it.recycle() }
            tell(MotionEvent.ACTION_DOWN, 0f, down)
            for (step in 1..10) tell(MotionEvent.ACTION_MOVE, step / 10f, down + 16L * step)
            tell(MotionEvent.ACTION_UP, 1f, down + 500)
        }
        val far = onMain { screen.width * 0.4f }
        drag(-far, far * slant)
        assertTrue("sideways", onMain { strip.scrollX } > 0)
        frames(5)
        assertEquals("the sheet stays", true to 0f, onMain { screen.isFieldShown to screen.card.translationY })
        val stood = onMain { strip.scrollX }
        drag(far * slant, far * 2)
        eventually("a pull closes", false) { screen.isFieldShown }
        assertTrue("and scrolls nothing", onMain { strip.scrollX } in listOf(stood, 0))
        assertEquals("neither opens one", emptyList<String>(), onMain { asked.filter { it.startsWith("pick") } })
    }

    /** The answer is slow. */
    @Test
    fun aFavoriteTakesNothingOnceALetterIsTyped() = finding { screen, source ->
        onMain { source.answers = false; source.favorites = listOf(source.page("heron")); screen.untypedChanged() }
        eventually("the favorites", true) { screen.list.findViewById<View>(R.id.searchFavorites)?.isShown == true }
        instrumentation.sendStringSync("h")
        eventually("it is asked", true) { "find h" in asked }
        val tile = onMain { (screen.list.findViewById<ViewGroup>(R.id.searchFavorites).getChildAt(0) as ViewGroup).getChildAt(0) }
        onMain { tile.performClick(); tile.performLongClick() }
        frames(3)
        assertEquals(true to emptyList<String>(), onMain { screen.isFieldShown to asked.filter { it.startsWith("pick") || it == "edit" } })
    }

    /** Held by a finger, the favorites offer to be edited, and the field stays under the menu. */
    @Test
    fun theFavoritesAreEditedFromTheirMenu() = finding { screen, source ->
        onMain { source.favorites = listOf(source.page("heron")); screen.untypedChanged() }
        eventually("the favorites", true) { screen.list.findViewById<View>(R.id.searchFavorites)?.isShown == true }
        frames(3)
        val (x, y) = onMain {
            val strip = screen.list.findViewById<View>(R.id.searchFavorites)
            val (there, here) = IntArray(2).also(strip::getLocationInWindow) to IntArray(2).also(screen::getLocationInWindow)
            there[0] - here[0] + strip.height / 3f to there[1] - here[1] + strip.height / 3f
        }
        val down = SystemClock.uptimeMillis()
        fun tell(action: Int) = onMain { MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply { this.source = InputDevice.SOURCE_TOUCHSCREEN }.also { screen.dispatchTouchEvent(it); it.recycle() } }
        tell(MotionEvent.ACTION_DOWN)
        eventually("its menu", true) { screen.children().any { it is PlainMenu && it.isShown } }
        tell(MotionEvent.ACTION_UP)
        assertEquals("a hold opens none", emptyList<String>(), onMain { asked.filter { it.startsWith("pick") } })
        frames(30)
        assertTrue(onMain { screen.isFieldShown })
        screen.pressRow("menu.editFavorites")
        eventually("edits", true) { "edit" in asked }
    }

    /** Each turn is told once: in a search that stands open and is held by nobody, the row is in sight. */
    @Test
    fun theReminderIsInSightInASearchThatStandsOpen() = inScreen { screen, _ ->
        val told = ArrayList<Boolean>()
        onMain {
            screen.source = Source(screen, 0).also { it.untyped = listOf(SearchRow.DefaultBrowser(isDone = false)) }
            screen.show(ChromeState(hasTab = true), PillPage())
            screen.reminderSightChanged = { told += screen.showsReminder }
            screen.focusField()
            assertFalse("it is still on its way", screen.showsReminder)
        }
        eventually("it stands open", listOf(true)) { told.toList() }
        onMain {
            screen.backHeld(0.5f)
            assertEquals("it is held", listOf(true, false), told)
            screen.backCancelled()
        }
        eventually("it is let go", listOf(true, false, true)) { told.toList() }
        onMain {
            for (isUnder in listOf(true, false)) screen.isUnderGallery = isUnder
            assertEquals("the tab gallery lay over it", listOf(true, false, true, false, true), told)
            repeat(2) { told.removeAt(told.lastIndex) }
            assertTrue(screen.back())
            assertEquals("it closes", listOf(true, false, true, false), told)
        }
        // Asked for again in the same turn it would not have moved, and stand open at once.
        frames(3)
        onMain {
            screen.focusField()
            assertEquals("it comes back from halfway", 4, told.size)
        }
        eventually("and stands open again", 5 to true) { told.size to told.last() }
    }

    /** What lies over the field hides the row until it has gone altogether. */
    @Test
    fun theReminderIsInSightOnceTheSheetOverItHasGone() {
        val begins = { values: WindowValues ->
            values.address = FieldText("", 0, 0)
            values.sheet = OpenSheet(BrowserScreen.SHEET, "Large")
        }
        inScreen(isFirstFrameDrawn = false, begins = begins) { screen, frame ->
            val told = ArrayList<Boolean>()
            onMain {
                screen.source = Source(screen, 0).also { it.untyped = listOf(SearchRow.DefaultBrowser(isDone = false)) }
                // By the sheet itself: the layout that the soft keyboard brings would tell it too, and beside a keyboard of keys there is none.
                screen.reminderSightChanged = { told += screen.showsReminder && screen.sheet.visibility == View.GONE && !screen.isInLayout }
                frame.drawn()
            }
            eventually("both are open", true) { screen.isSheetOpen && screen.isFieldShown }
            frames(30)
            assertEquals("under the sheet", emptyList<Boolean>(), onMain { told.toList() })
            assertTrue(onMain { screen.back() })
            eventually("the sheet has gone", listOf(true)) { told.toList() }
        }
    }

    private fun typing(screen: BrowserScreen, text: String) {
        instrumentation.sendStringSync(text)
        eventually("the rows of it", true) { asked.lastOrNull { it.startsWith("find") } == "find $text" && screen.list.shown.isNotEmpty() }
        frames(2)
    }

    @Test
    fun whatIsTypedIsFoundAndThePagesOwnAddressIsNot() = finding { screen, _ ->
        assertEquals(listOf("opened", "stop"), onMain { asked.toList() })
        typing(screen, "her")
        assertEquals(listOf("find h", "find he", "find her"), onMain { asked.drop(2) })
        assertEquals(listOf("page heron.example", "page egret.example"), onMain { screen.list.shown.map { it.identity.removeSuffix("/") } })
        onMain { screen.field.setText("") }
        eventually("an empty field has none", emptyList<SearchRow>()) { screen.list.shown }
        assertEquals("stop", onMain { asked.last() })
        screen.press(R.id.searchClose)
        eventually("closed", false) { screen.isFieldShown }
        assertEquals("closed", onMain { asked.last() })
    }

    @Test
    fun aRowIsTakenForWhatWasTyped() = finding { screen, source ->
        typing(screen, "her")
        source.isThere = false
        onMain { screen.list.let { (it.getChildAt(0) as ViewGroup).getChildAt(1) }.performClick() }
        frames(3)
        assertTrue("the field stays for one that is gone", onMain { screen.isFieldFocused })
        source.isThere = true
        onMain { screen.list.let { (it.getChildAt(0) as ViewGroup).getChildAt(1) }.performClick() }
        eventually("closed", false) { screen.isFieldShown }
        assertEquals(2, onMain { asked.count { it.startsWith("pick page egret.example") && it.endsWith("for her") } })
        assertEquals("nothing of it stays", 0, onMain { (screen.list.getChildAt(0) as ViewGroup).childCount })
    }

    /** Return opens the page that the field completes, and that is the row nearest the field. */
    @Test
    fun returnTakesTheCompletionsPage() = finding { screen, _ ->
        typing(screen, "her")
        assertEquals("on.example", onMain { (screen.field as AddressText).drawnCompletion })
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
        eventually("closed", false) { screen.isFieldShown }
        assertEquals(1, onMain { asked.count { it.startsWith("pick page heron.example") && it.endsWith("for her") } })
        assertEquals(0, onMain { asked.count { it.startsWith("go") } })
    }

    /** The rows of the letter before stand until the next answer, and for a frame after it. What is seen is what is taken. */
    @Test
    fun aRowOfTheLetterBeforeOpensWhatItShows() {
        for (isAnswered in listOf(false, true)) finding { screen, source ->
            typing(screen, "her")
            source.answers = false
            instrumentation.sendStringSync("o")
            eventually("the next letter", "find hero") { asked.last() }
            onMain {
                if (isAnswered) screen.found(FoundRows("hero", emptyList(), listOf(source.page("heroine"), source.page("herold"))))
                assertEquals("the control: the rows of before", listOf("page heron.example", "page egret.example"), screen.list.shown.map { it.identity.removeSuffix("/") })
                screen.list.let { (it.getChildAt(0) as ViewGroup).getChildAt(1) }.performClick()
            }
            eventually("closed", false) { screen.isFieldShown }
            assertEquals(listOf("page egret.example"), onMain { asked.filter { it.startsWith("pick") }.map { it.removePrefix("pick ").substringBefore(" for").removeSuffix("/") } })
            onMain { asked.clear() }
        }
    }

    /** Return goes by the field: to the page that it completes there, or with the bare text. */
    @Test
    fun returnBeforeTheNextRowsOpensWhatTheFieldShows() {
        for (isAnswered in listOf(false, true)) finding { screen, source ->
            typing(screen, "her")
            source.answers = false
            instrumentation.sendStringSync("o")
            eventually("the next letter", "find hero") { asked.last() }
            val shown = onMain {
                if (isAnswered) screen.found(FoundRows("hero", emptyList(), listOf(source.page("heroine"), source.page("herold"))))
                val completed = (screen.field as AddressText).drawnCompletion
                screen.field.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                screen.field.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                completed?.let { "pick page hero$it" } ?: "go hero"
            }
            eventually("closed", false) { screen.isFieldShown }
            if (isAnswered) assertEquals("the control: it completes the new page", "pick page heroine.example", shown)
            assertEquals(listOf(shown), onMain { asked.filter { it.startsWith("pick") || it.startsWith("go") }.map { it.substringBefore(" for").removeSuffix("/") } })
            onMain { asked.clear() }
        }
    }

    /** The first takes the completion away, the next one the search. */
    @Test
    fun escapeWithRowsClosesTheSearch() = finding { screen, _ ->
        typing(screen, "her")
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        eventually("no completion", null) { (screen.field as AddressText).drawnCompletion }
        assertTrue(onMain { screen.isFieldFocused && screen.list.shown.size == 2 })
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        eventually("closed", false) { screen.isFieldShown }
    }

    @Test
    fun theRowsEndOverTheKeyboardAndScrollThere() {
        val high = instrumentation.targetContext.resources.configuration.screenHeightDp
        finding(more = 6, keyboard = high * 2 / 5) { screen, _ ->
            typing(screen, "her")
            val density = screen.resources.displayMetrics.density
            val end = onMain { IntArray(2).also(screen.list::getLocationInWindow)[1] + screen.list.height }
            assertEquals("2 dp over it", onMain { screen.height } - (high * 2 / 5 + 2) * density, end.toFloat(), 2f)
            val most = onMain { (screen.list.getChildAt(0) as ViewGroup).height - screen.list.height }
            assertTrue("the control: they do not fit", most > 60 * density)
            onMain { screen.list.scrollTo(0, most) }
            // Scrolled down, a way down is theirs, and the search stays.
            val y = onMain { IntArray(2).also(screen.list::getLocationInWindow)[1] + 20 * density }
            screen.finger(y, slowly(40 * density))
            frames(5)
            assertTrue("they went back: ${onMain { screen.list.scrollY }}", onMain { screen.list.scrollY } < most)
            assertEquals(0f, onMain { screen.card.translationY }, 0.01f)
            onMain { screen.list.scrollTo(0, 0) }
            screen.finger(y, slowly(onMain { screen.travel * 0.4f }))
            eventually("at their top it is the search's", false) { screen.isFieldShown }
        }
    }

    /** With keys of its own a phone shows no keyboard. */
    @Test
    fun withoutAKeyboardTheRowsEndOverThePhonesBar() = finding(more = 20) { screen, _ ->
        typing(screen, "her")
        val density = screen.resources.displayMetrics.density
        val end = onMain { IntArray(2).also(screen.list::getLocationInWindow)[1] + screen.list.height }
        assertEquals("2 dp over it", onMain { screen.height } - 26 * density, end.toFloat(), 2f)
    }

    /** The window changes to private tabs, or its words change, while the search is open. */
    @Test
    fun aScreenThatIsReplacedLetsItsSearchGo() = finding { screen, _ ->
        typing(screen, "her")
        assertEquals("the control", 0, onMain { asked.count { it == "closed" } })
        onMain { (screen.parent as ViewGroup).removeView(screen) }
        assertEquals(1, onMain { asked.count { it == "closed" } })
    }

    /** The first finger lifts and the second goes on: nothing jumps, and the last lift decides. */
    @Test
    fun aSecondFingerTakesTheSearchOver() = searching { screen ->
        val (y, tenth) = onMain { screen.onCard() to screen.travel * 0.1f }
        val slop = onMain { android.view.ViewConfiguration.get(screen.context).scaledTouchSlop }
        onMain {
            val down = SystemClock.uptimeMillis() - 400
            var at = down
            fun tell(action: Int, vararg fingers: Pair<Int, Float>) {
                at += 16
                val places = fingers.map { (_, to) -> MotionEvent.PointerCoords().apply { x = screen.width / 2f; this.y = to; pressure = 1f; size = 1f } }.toTypedArray()
                val names = fingers.map { (id, _) -> MotionEvent.PointerProperties().apply { this.id = id; toolType = MotionEvent.TOOL_TYPE_FINGER } }.toTypedArray()
                val event = MotionEvent.obtain(down, at, action, fingers.size, names, places, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                screen.dispatchTouchEvent(event)
                event.recycle()
            }
            val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
            tell(MotionEvent.ACTION_DOWN, 0 to y)
            tell(MotionEvent.ACTION_MOVE, 0 to y + slop + tenth)
            tell(MotionEvent.ACTION_POINTER_DOWN or second, 0 to y + slop + tenth, 1 to y + 300)
            tell(MotionEvent.ACTION_POINTER_UP, 0 to y + slop + tenth, 1 to y + 300)
            assertEquals("no jump", tenth, screen.card.translationY, 2f)
            tell(MotionEvent.ACTION_MOVE, 1 to y + 300 + tenth)
            assertEquals("the second one's way", 2 * tenth, screen.card.translationY, 2f)
            repeat(10) { tell(MotionEvent.ACTION_MOVE, 1 to y + 300 + tenth) }
            tell(MotionEvent.ACTION_UP, 1 to y + 300 + tenth)
        }
        eventually("0.8 open is open", 0f) { screen.card.translationY }
        screen.awaitSearch()
    }

    /** The window has another size in the middle of it. Android then takes the finger away, or it goes on to its lift. */
    @Test
    fun aTurnInTheMiddleOfAPullLeavesNothingBetween() {
        for (lifts in listOf(false, true)) searching { screen ->
            screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.4f }), stays = true)
            val (wide, high) = onMain { screen.width to screen.height }
            onMain { screen.layoutParams = screen.layoutParams.apply { width = high * 3 / 4; height = wide * 3 / 4 } }
            eventually("it has turned", high * 3 / 4) { screen.width }
            onMain {
                val event = MotionEvent.obtain(0, SystemClock.uptimeMillis(), if (lifts) MotionEvent.ACTION_UP else MotionEvent.ACTION_CANCEL, 0f, screen.onCard(), 0)
                screen.dispatchTouchEvent(event)
                event.recycle()
            }
            frames(60)
            onMain {
                val isBarShown = (screen.find(R.id.browserAddress).parent as View).isShown
                if (lifts) assertEquals("open or closed, and nothing between", !isBarShown, screen.isFieldShown) else assertTrue("taken away, so it stays", screen.isFieldShown && !isBarShown)
                if (screen.isFieldShown) assertEquals(0f, screen.card.translationY)
            }
        }
    }

    @Test
    fun aCommandInTheMiddleOfAPullClosesTheSearch() = searching { screen ->
        screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.2f }), stays = true)
        var isClear = false
        onMain { screen.clear { isClear = true } }
        onMain {
            assertTrue(isClear)
            assertFalse("at once", screen.isFieldShown)
            assertTrue((screen.find(R.id.browserAddress).parent as View).isShown)
            // The finger still lies there.
            val event = MotionEvent.obtain(0, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, screen.width / 2f, screen.height * 0.8f, 0)
            screen.dispatchTouchEvent(event)
            event.recycle()
            assertFalse(screen.isFieldShown)
            assertEquals("the bar is where it rests", 0f, (screen.find(R.id.browserAddress).parent as View).translationY, 0.01f)
        }
        // And the next finger has the next search.
        screen.press(R.id.browserAddress)
        screen.awaitSearch()
        screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.4f }))
        eventually("closed", false) { screen.isFieldShown }
    }

    /** What is over the search takes the finger, and one that has the search when it closes has nothing any more. */
    @Test
    fun aSearchThatClosesLeavesTheFinger() = searching { screen ->
        screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.1f }), stays = true)
        onMain { assertTrue(screen.back()) }
        eventually("closed", false) { screen.isFieldShown }
        screen.press(R.id.browserAddress)
        screen.awaitSearch()
        onMain { assertEquals(0f, screen.card.translationY) }
    }

    // --- A finger or a held Back whose end never comes ---

    private fun BrowserScreen.touch(action: Int, y: Float) = onMain {
        val event = MotionEvent.obtain(0, SystemClock.uptimeMillis(), action, width / 2f, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        dispatchTouchEvent(event)
        event.recycle()
    }

    /** It came down on the search and has not moved yet as [closes] ends that. Then it moves, and lifts at once. */
    private fun aRestingFingerHasNothing(closes: (BrowserScreen) -> Unit) = searching { screen ->
        val (y, tenth) = onMain { screen.onCard() to screen.travel / 10f }
        val slop = onMain { android.view.ViewConfiguration.get(screen.context).scaledTouchSlop }
        screen.touch(MotionEvent.ACTION_DOWN, y)
        closes(screen)
        onMain { assertTrue("it closes, before the finger moves", (screen.find(R.id.browserAddress).parent as View).isShown) }
        screen.touch(MotionEvent.ACTION_MOVE, y + slop + tenth)
        screen.touch(MotionEvent.ACTION_MOVE, y + slop + tenth)
        screen.touch(MotionEvent.ACTION_UP, y + slop + tenth)
        eventually("the field has gone", false) { screen.find(R.id.browserFieldRow).isShown }
        onMain {
            // It may be a negative zero.
            assertEquals("the bar rests", 0f, (screen.find(R.id.browserAddress).parent as View).translationY, 0f)
        }
        screen.press(R.id.browserAddress)
        screen.awaitSearch()
        screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.4f }))
        eventually("the next finger has the next search", false) { screen.isFieldShown }
    }

    /** The keyboard has each key first and hands it on, so the call can be back a moment before the field hears of it. */
    @Test fun aRestingFingerHasNothingAfterEscape() = aRestingFingerHasNothing { screen ->
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        eventually("Escape has closed it", true) { (screen.find(R.id.browserAddress).parent as View).isShown }
    }
    @Test fun aRestingFingerHasNothingAfterTheHandle() = aRestingFingerHasNothing { it.press(R.id.searchClose) }
    @Test fun aRestingFingerHasNothingAfterBack() = aRestingFingerHasNothing { screen -> onMain { assertTrue("Back is the search's", screen.back()) } }

    /** The same finger, but another search under it. */
    @Test
    fun aFingerPullsOnlyTheSearchThatItCameDownOn() = searching { screen ->
        val (y, half) = onMain { screen.onCard() to screen.travel / 2f }
        screen.touch(MotionEvent.ACTION_DOWN, y)
        onMain { assertTrue("Back is the search's", screen.back()) }
        screen.press(R.id.browserAddress)
        screen.awaitSearch()
        screen.touch(MotionEvent.ACTION_MOVE, y + half)
        frames(2)
        onMain { assertEquals("the finger moves nothing", 0f, screen.card.translationY, 0f) }
        screen.touch(MotionEvent.ACTION_UP, y + half)
        screen.awaitSearch()
    }

    /** [ends] comes instead of the lift: the search stands open again, and the display's high rate is given back. */
    private fun withNoEnd(isFinger: Boolean = true, ends: (BrowserScreen) -> Unit) = searching { screen ->
        frames(40)
        val rate = onMain { screen.card.requestedFrameRate }
        if (isFinger) screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.2f }), stays = true) else onMain { screen.backHeld(0.8f) }
        onMain {
            assertTrue("the control: it is held", screen.card.translationY > 0)
            assertTrue("the control: at the high rate", rate != screen.card.requestedFrameRate)
        }
        ends(screen)
        eventually("open again", 0f) { screen.card.translationY }
        eventually("and at rest", rate) { screen.card.requestedFrameRate }
        onMain { assertTrue("the search is there", screen.isFieldShown) }
        screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.4f }))
        eventually("the next finger closes it", false) { screen.isFieldShown }
    }

    private fun BrowserScreen.leavesTheWindow() = onMain {
        val (parent, place) = parent as ViewGroup to layoutParams
        parent.removeView(this)
        parent.addView(this, place)
    }

    private fun BrowserScreen.losesTheFocus() = onMain { dispatchWindowFocusChanged(false); dispatchWindowFocusChanged(true) }
    private fun BrowserScreen.isHidden() = onMain { dispatchWindowVisibilityChanged(View.GONE); dispatchWindowVisibilityChanged(View.VISIBLE) }

    @Test fun aPullEndsWithTheNextFinger() = withNoEnd { screen ->
        // The card is lower by now, and a tap over it would close the search.
        val y = onMain { screen.onCard() + screen.card.translationY }
        screen.touch(MotionEvent.ACTION_DOWN, y)
        screen.touch(MotionEvent.ACTION_UP, y)
    }
    @Test fun aPullEndsWithTheFocus() = withNoEnd { it.losesTheFocus() }
    @Test fun aPullEndsWithTheWindow() = withNoEnd { it.isHidden() }
    @Test fun aPullEndsWithTheScreen() = withNoEnd { it.leavesTheWindow() }
    @Test fun aHeldBackEndsWithTheFocus() = withNoEnd(isFinger = false) { it.losesTheFocus() }
    @Test fun aHeldBackEndsWithTheWindow() = withNoEnd(isFinger = false) { it.isHidden() }
    @Test fun aHeldBackEndsWithTheScreen() = withNoEnd(isFinger = false) { it.leavesTheWindow() }

    @Test
    fun privateWordsStayWhileTheCardCloses() = searching(isPrivate = true) { screen ->
        onMain { screen.field.setText("heron") }
        val seen = ArrayList<Pair<Float, String>>()
        val ends = eachFrame { if (screen.isFieldShown) seen += screen.card.translationY / screen.travel to "${screen.field.text}" }
        screen.press(R.id.searchClose)
        eventually("closed", false) { screen.isFieldShown }
        ends()
        assertTrue("the control: frames on the way, $seen", seen.any { it.first in 0.3f..0.9f })
        assertEquals("the words in each frame", setOf("heron"), seen.map { it.second }.toSet())
        onMain { assertEquals("none are left", "", "${screen.field.text}") }
    }

    @Test
    fun privateWordsGoWithTheScreen() {
        for (isClosing in listOf(false, true)) searching(isPrivate = true) { screen ->
            onMain { screen.field.setText("heron") }
            if (isClosing) {
                screen.press(R.id.searchClose)
                eventually("on its way", true) { screen.card.translationY > screen.travel * 0.3f }
            }
            onMain {
                val field = screen.field
                assertEquals("the control, closing: $isClosing", "heron", "${field.text}")
                (screen.parent as ViewGroup).removeView(screen)
                assertEquals("closing: $isClosing", "", "${field.text}")
            }
        }
    }

    private fun glassIn(view: View): List<GlassView> = (view as? GlassView)?.let(::listOf) ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { glassIn(group.getChildAt(it)) } }.orEmpty()

    /** [way] ends with the bar as it was. Android's own `alpha` would cut the glass's shadow off, so no frame of the way may have it. */
    private fun leavesTheGlassWhole(way: (BrowserScreen) -> Unit) = searching { screen ->
        val pieces = onMain { glassIn(screen.find(R.id.browserAddress).parent as View) }
        assertEquals("the glass at the start, at the end and of the pill", 3, pieces.size)
        val inks = ArrayList<Float>()
        val alphas = HashSet<Float>()
        val ends = eachFrame { for (piece in pieces) { inks += piece.ink; alphas += piece.alpha } }
        // The look at how it was away: a way without motion may be over before the first frame.
        frames(2)
        way(screen)
        eventually("closed", false) { screen.isFieldShown }
        frames(5)
        ends()
        assertTrue("the control: it was away", 0f in inks)
        assertEquals("never the view's own", setOf(1f), alphas)
        onMain { assertEquals("whole again", listOf(1f, 1f, 1f), pieces.map { it.ink }) }
    }

    @Test fun theGlassIsWholeAfterAClose() = leavesTheGlassWhole { it.press(R.id.searchClose) }

    @Test
    fun theGlassIsWholeAfterACloseThatWasCancelled() = leavesTheGlassWhole { screen ->
        onMain { screen.backHeld(0.8f) }
        frames(3)
        onMain { screen.backCancelled() }
        eventually("open again", 0f) { screen.card.translationY }
        screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.1f }))
        eventually("open once more", 0f) { screen.card.translationY }
        screen.press(R.id.searchClose)
    }

    @Test
    fun theGlassIsWholeAfterATurnInTheMiddle() = leavesTheGlassWhole { screen ->
        screen.press(R.id.searchClose)
        eventually("on its way", true) { screen.card.translationY > screen.travel * 0.5f }
        screen.press(R.id.browserAddress)
        eventually("open again", 0f) { screen.card.translationY }
        screen.awaitSearch()
        screen.press(R.id.searchClose)
    }

    @Test
    fun theGlassIsWholeAfterACloseWithoutMotion() = leavesTheGlassWhole { screen ->
        val row = Settings.Global.ANIMATOR_DURATION_SCALE
        val was = Settings.Global.getString(screen.context.contentResolver, row) ?: "null"
        try {
            // Android tells an app of it only while that has a window.
            PhoneSettings.set("global", row, "0")
            eventually("nothing moves", true) { MotionPolicy.reduces }
            screen.press(R.id.searchClose)
            eventually("closed", false) { screen.isFieldShown }
        } finally {
            // Android keeps the last scale when the row goes: first the usual one, then the row.
            PhoneSettings.putBack {
                set("global", row, "1.0")
                eventually("motion is on again", false) { MotionPolicy.reduces }
                set("global", row, was)
            }
        }
    }

    /** The key as a real keyboard sends it, one half after the other: between them the field must not lose the keys. */
    @Test
    fun escapeClosesTheSearchFromItsField() = searching { screen ->
        eventually("the keyboard is up", true) { screen.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        onMain { assertTrue(screen.isFieldFocused) }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        eventually("closed", false) { screen.isFieldShown }
    }

    @Test
    fun theFirstEscapeEndsTheComposingAndTheNextOneTheSearch() = searching { screen ->
        eventually("the keyboard is up", true) { screen.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        onMain { screen.field.onCreateInputConnection(EditorInfo())!!.setComposingText("ぎ", 1) }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        frames(40)
        onMain {
            assertEquals("nothing is composed", -1, BaseInputConnection.getComposingSpanStart(screen.field.text))
            assertTrue("the search stays, and has the keys", screen.isFieldFocused)
        }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        eventually("closed", false) { screen.isFieldShown }
    }

    private fun all(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> = listOf(node) + (0 until node.childCount).mapNotNull(node::getChild).flatMap(::all)

    /** Android's bar for what is selected, or for Paste, comes in a window of its own. */
    @Test
    fun aLongPressInTheFieldLeavesTheSearchWhereItIs() = searching { screen ->
        eventually("the keyboard is up", true) { screen.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        val clips = screen.context.getSystemService(ClipboardManager::class.java)
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        // A person's phone keeps what they copied.
        val mayCopy = PhoneSettings.isEmulator
        if (mayCopy) clips.setPrimaryClip(ClipData.newPlainText("", "egret"))
        val own = automation.windows.map { it.id }.toSet()
        val far = ArrayList<Float>()
        val ends = eachFrame { far += screen.card.translationY }
        try {
            for ((text, offer) in listOf("heron" to android.R.string.copy, "" to android.R.string.paste)) {
                if (text.isEmpty() && !mayCopy) continue
                val (x, y) = onMain {
                    screen.field.setText(text)
                    screen.field.setSelection(text.length)
                    val at = IntArray(2).also(screen.field::getLocationOnScreen)
                    at[0] + screen.field.paddingLeft + 20 * screen.resources.displayMetrics.density to at[1] + screen.field.height / 2f
                }
                val down = SystemClock.uptimeMillis()
                fun finger(action: Int) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
                    instrumentation.sendPointerSync(event)
                    event.recycle()
                }
                val name = screen.context.getString(offer)
                // Android draws it in a process of its own, and the field has a Copy too.
                fun isOffered() = automation.windows.filter { it.id !in own }.mapNotNull { it.root }.flatMap(::all).any { "${it.text}" == name }
                frames(20)
                assertFalse("the control: no $name yet", isOffered())
                finger(MotionEvent.ACTION_DOWN)
                frames(60)
                finger(MotionEvent.ACTION_UP)
                val end = SystemClock.uptimeMillis() + 5_000
                while (!isOffered()) {
                    assertTrue("Android does not offer $name; selected: ${onMain { screen.field.run { "$selectionStart to $selectionEnd of $text" } }}", SystemClock.uptimeMillis() < end)
                    frames(3)
                }
                frames(20)
                onMain { assertTrue("$name: the search is open, with the keys", screen.isFieldFocused) }
            }
        } finally {
            ends()
            if (mayCopy) clips.clearPrimaryClip()
        }
        assertEquals("and has not moved", setOf(0f), far.map { it + 0f }.toSet())
        screen.finger(onMain { screen.onCard() }, slowly(onMain { screen.travel * 0.4f }))
        eventually("the next finger closes it", false) { screen.isFieldShown }
    }

    @Test
    fun escapeClosesTheSearchFromItsHandle() = searching { screen ->
        instrumentation.setInTouchMode(false)
        try {
            eventually("a keyboard's window, not a finger's", false) { screen.isInTouchMode }
            onMain { assertTrue("the handle has the keys", screen.find(R.id.searchClose).requestFocus()) }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
            eventually("closed", false) { screen.isFieldShown }
        } finally { instrumentation.resetInTouchMode() }
    }

    /** On its way the field takes what lies on its ground, from the first frame, and nothing past it. A button that is not seen yet leaves the finger to the text. */
    @Test
    fun aFieldOnItsWayTakesOnlyWhatIsSeen() = searching { screen ->
        frames(40)
        onMain {
            val field = screen.find(R.id.browserFieldRow) as AddressField
            val button = screen.find(R.id.fieldCopy)
            val at = IntArray(2).also(button::getLocationInWindow)
            val own = IntArray(2).also(field::getLocationInWindow)
            val x = at[0] - own[0] + button.width / 4f
            fun tap(x: Float): Boolean {
                val isTaken = listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).map { action ->
                    val event = MotionEvent.obtain(0, 10, action, x, field.height / 2f, 0)
                    field.dispatchTouchEvent(event).also { event.recycle() }
                }
                return isTaken.first()
            }
            fun narrower(by: Float) = android.graphics.RectF(field.left.toFloat(), field.top.toFloat(), field.right - by, field.bottom.toFloat())
            field.morph(0.2, narrower(8f))
            assertTrue("early, and on it", tap(field.width / 2f))
            assertTrue("where the button will be", tap(x))
            field.morph(0.2, narrower(field.width / 2f))
            assertFalse("past its end", tap(x))
            field.morph(1.0, narrower(0f))
        }
        frames(3)
        assertEquals("a button that nobody sees", emptyList<String>(), asked)
        onMain {
            val field = screen.find(R.id.browserFieldRow)
            val button = screen.find(R.id.fieldCopy)
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val at = IntArray(2).also(button::getLocationInWindow)
                val own = IntArray(2).also(field::getLocationInWindow)
                val event = MotionEvent.obtain(0, 10, action, at[0] - own[0] + button.width / 4f, field.height / 2f, 0)
                field.dispatchTouchEvent(event)
                event.recycle()
            }
        }
        eventually("the control: seen, it copies", listOf("copy https://www.example.com/")) { asked.toList() }
    }

    /** With a lambda each number would be an object of its own. */
    private fun interface Frame { fun show(progress: Double) }

    @Suppress("DEPRECATION")
    @Test
    fun noFrameOfTheSearchMakesAnObject() = searching { screen ->
        frames(40)
        onMain {
            val field = screen.find(R.id.browserFieldRow) as AddressField
            val bar = screen.find(R.id.browserAddress).parent as PhoneBarView
            val rest = android.graphics.RectF(200f, 1800f, 900f, 1900f)
            fun made(frame: Frame): Int {
                // The first round makes what is kept.
                for (at in 1..20) frame.show(at / 21.0)
                android.os.Debug.startAllocCounting()
                val before = android.os.Debug.getThreadAllocCount()
                for (at in 1..20) frame.show(at / 21.0)
                return (android.os.Debug.getThreadAllocCount() - before).also { android.os.Debug.stopAllocCounting() }
            }
            val kept = arrayOfNulls<Any>(1)
            val seen = made { _ -> kept[0] = Any() }
            // A number of the counter itself is in it.
            assertTrue("the control: one a frame: $seen", seen in 20..24)
            val ofBar = made { bar.ride((-100 * it).toFloat(), 1 - it, 1 - it, comesBack = false) }
            val ofField = made { field.morph(it, rest) }
            assertTrue("the bar in 20 frames: $ofBar, the field: $ofField", ofBar < 10 && ofField < 10)
            field.morph(1.0, rest)
            bar.ride(0f, 0.0, 0.0, comesBack = false)
        }
    }

    private fun isIn(view: View, group: View) = generateSequence(view) { it.parent as? View }.any { it === group }

    /** Nor does the screen itself take them: nobody sees that it has them, and Escape would not reach what is open. */
    @Test
    fun whatIsOpenHasTheTabKeyToItself() = inScreen { screen, _ ->
        fun outside(top: View) = screen.stepped().filterNot { isIn(it, top) }.map { it.javaClass.simpleName }.toSet()
        onMain { screen.show(onPage, page, HistoryReach(back = true)) }
        screen.press(R.id.browserMore)
        assertEquals("a sheet", emptySet<String>(), onMain { outside(screen.covers().single()) })
        onMain { assertTrue(screen.back()) }
        eventually("it has gone", 0) { screen.covers().size }
        onMain { screen.find(R.id.browserBack).performLongClick() }
        assertEquals("a menu", emptySet<String>(), onMain { outside(screen.covers().single()) })
        onMain { screen.focusField() }
        onMain {
            val out = screen.stepped().filterNot { isIn(it, screen.find(R.id.browserFieldRow)) }.toSet()
            assertEquals("the field, and the sheet's handle", setOf(screen.find(R.id.searchClose)), out)
        }
    }

    /** Nothing of the page is in it. The mark goes with the search, so the next address goes into the tab on the screen. */
    @Test fun aLaunchsSearchIsEmpty() {
        lateinit var values: WindowValues
        inScreen(isFirstFrameDrawn = false, begins = { values = it; it.address = FieldText("heron", 1, 3) }) { screen, _ ->
            onMain {
                screen.show(onPage, page)
                assertTrue(screen.openFreshSearch(keepsWords = false))
                assertEquals("", "${screen.field.text}")
                assertTrue(values.isFreshSearch)
                assertNull("the words of before are gone", values.address)
                assertTrue(screen.back())
                assertFalse(values.isFreshSearch)
            }
        }
    }

    /** Its view went, and the next one has no field until a person opens it. */
    @Test fun aFieldOpenedByHandIsNoLaunchsSearch() {
        lateinit var values: WindowValues
        inScreen(begins = { values = it; it.isFreshSearch = true }) { screen, _ ->
            onMain {
                screen.show(onPage, page)
                assertTrue(screen.focusField())
                assertFalse(values.isFreshSearch)
            }
        }
    }

    @Test fun aLaunchsSearchWithoutAPageKeepsTheWords() = inScreen(isFirstFrameDrawn = false, begins = { it.address = FieldText("heron", 1, 3) }) { screen, _ ->
        onMain {
            assertTrue(screen.openFreshSearch(keepsWords = true))
            assertEquals(Triple("heron", 1, 3), screen.field.run { Triple("$text", selectionStart, selectionEnd) })
        }
    }

    // --- A new tab's start page ---

    private fun onStart(edge: Edge = Edge(32, 0, 24, 30), test: (BrowserScreen) -> Unit) = inScreen(edge) { screen, _ ->
        onMain {
            screen.show(ChromeState(hasTab = true), PillPage())
            screen.pages.start(StartPage.Content(null, listOf(StartShortcut.PrivateTab)), {}, { asked += "$it" })
            screen.startChanged()
        }
        eventually("the start page", true) { screen.pages.start?.isLaidOut == true }
        test(screen)
    }

    /** The field has the keys at once; only the search is late. */
    @Test
    fun aNewTabsStartPageIsSeenBeforeTheSearch() = onStart { screen ->
        val from = System.nanoTime()
        onMain { assertTrue(screen.focusField(StartMaking.Door.NewTab)) }
        assertTrue("the keys", onMain { screen.field.isFocused })
        assertFalse("not yet", onMain { screen.pages.start!!.isFieldOpen })
        eventually("the search", true) { screen.pages.start!!.isFieldOpen }
        assertTrue("it waited", System.nanoTime() - from >= FixedChoices.newTabSheetDelay.inWholeNanoseconds)
        screen.awaitSearch()
        onMain { assertTrue(screen.back()) }
        eventually("whole again", false to false) { screen.pages.start!!.run { isFieldOpen to isReceded } }
    }

    @Test
    fun everyLetterOfTheWaitIsThereInItsOrder() = onStart { screen ->
        onMain { screen.focusField(StartMaking.Door.NewTab) }
        eventually("the window has the keys", true) { screen.hasWindowFocus() }
        for (key in listOf(KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_N)) instrumentation.sendKeyDownUpSync(key)
        eventually("the word", "heron") { "${screen.field.text}".lowercase() }
        screen.awaitSearch()
        assertEquals("heron", onMain { "${screen.field.text}" }.lowercase())
    }

    /** A keyboard on the screen hands over the whole word again and again, and its connection is from before the search came. */
    @Test
    fun aWordComposedInTheWaitStaysComposed() = onStart { screen ->
        onMain {
            screen.focusField(StartMaking.Door.NewTab)
            val keys = screen.field.onCreateInputConnection(EditorInfo())!!
            for (end in 1.."heron".length) keys.setComposingText("heron".take(end), 1)
            assertTrue(screen.pages.start!!.isFieldOpen)
            assertEquals("heron", "${screen.field.text}")
            assertEquals("still composed", 0 to 5, BaseInputConnection.getComposingSpanStart(screen.field.text) to BaseInputConnection.getComposingSpanEnd(screen.field.text))
            keys.commitText("heron ", 1)
        }
        screen.awaitSearch()
        assertEquals("heron ", onMain { "${screen.field.text}" })
    }

    @Test
    fun aLetterBringsTheSearchAtOnce() = onStart { screen ->
        onMain {
            screen.focusField(StartMaking.Door.NewTab)
            screen.field.append("h")
            assertTrue(screen.pages.start!!.isFieldOpen)
        }
        screen.awaitSearch()
        assertEquals("h", onMain { "${screen.field.text}" })
    }

    /** With nothing typed it leads nowhere, but it asks for the search. */
    @Test
    fun returnInTheWaitBringsTheSearch() = onStart { screen ->
        onMain {
            screen.focusField(StartMaking.Door.NewTab)
            assertFalse(screen.pages.start!!.isFieldOpen)
            screen.field.onEditorAction(EditorInfo.IME_ACTION_GO)
            assertTrue(screen.pages.start!!.isFieldOpen)
        }
        screen.awaitSearch()
    }

    /** A finger on the place of the start page's shortcut, in one turn. */
    private fun BrowserScreen.tapShortcut() {
        val shortcut = find(R.id.startPrivateTab)
        val place = Rect(0, 0, shortcut.width, shortcut.height).also { offsetDescendantRectToMyCoords(shortcut, it) }
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(0, 20L * action, action, place.exactCenterX(), place.exactCenterY(), 0)
            dispatchTouchEvent(event)
            event.recycle()
        }
    }

    /** On the place of a shortcut: that is not pressed, and the search does not close, as it does for a tap beside it. */
    @Test
    fun aTapInTheWaitOnlyBringsTheSearch() = onStart { screen ->
        onMain { screen.focusField(StartMaking.Door.NewTab) }
        // Laid out it takes fingers, though nobody sees it yet.
        frames(2)
        onMain {
            assertFalse("it still waits", screen.pages.start!!.isFieldOpen)
            screen.tapShortcut()
            assertTrue(screen.pages.start!!.isFieldOpen)
        }
        screen.awaitSearch()
        assertEquals(emptyList<String>(), asked)
    }

    /** Back, and a page that comes into the tab, in the middle of the wait. */
    @Test
    fun whatEndsTheWaitLeavesNothingBehind() {
        onStart { screen ->
            onMain {
                screen.focusField(StartMaking.Door.NewTab)
                assertTrue(screen.back())
            }
            val end = System.nanoTime() + 2 * FixedChoices.newTabSheetDelay.inWholeNanoseconds
            while (System.nanoTime() < end) frames(1)
            onMain {
                assertFalse(screen.isFieldFocused)
                assertFalse(screen.pages.start!!.isFieldOpen)
            }
        }
        onStart { screen ->
            onMain {
                screen.focusField(StartMaking.Door.NewTab)
                assertTrue(screen.back())
                screen.tapShortcut()
            }
            eventually("the next finger does what it touches", 1) { asked.size }
        }
        onStart { screen ->
            onMain {
                screen.focusField(StartMaking.Door.NewTab)
                screen.pages.say(null)
                screen.show(onPage, page)
            }
            screen.awaitSearch()
        }
    }

    /** The keyboard covers the page's lower half: its words stay where they were. */
    @Test
    fun theStartPageRestsWhileTheKeyboardComes() {
        val edge = Edge(32, 0, 24, 30)
        onStart(edge) { screen ->
            // Its place in the layout: what steps back under the search is drawn elsewhere.
            fun high() = screen.find(R.id.startSentence).let { words -> Rect(0, 0, words.width, words.height).also { screen.offsetDescendantRectToMyCoords(words, it) }.top }
            val before = onMain(::high)
            assertFalse(onMain { screen.pages.start!!.isReceded })
            onMain {
                screen.focusField(StartMaking.Door.NewTab)
                edge.keyboard = 300
                screen.requestApplyInsets()
            }
            screen.awaitSearch()
            frames(3)
            assertEquals(before, onMain(::high))
            assertTrue("it stepped back, with nothing typed and no rows", onMain { screen.pages.start!!.isReceded })
        }
    }

    /** One light for the window: no edge where the pages end, and the iPhone's colour at the window's foot. */
    @Test
    fun theStartPagesLightGoesOnUnderTheBar() = onStart { screen ->
        frames(3)
        val picture = screen.context.activity().picture()
        fun under(line: Int) = (0 until 3).map { part -> (2..20).flatMap { x -> (line until line + 6).map { y -> picture.getPixel(x, y) ushr 16 - 8 * part and 0xFF } }.average() }
        val end = onMain { IntArray(2).also(screen.pages::getLocationInWindow)[1] + screen.pages.height }
        under(end - 8).zip(under(end + 2)).forEach { (over, below) -> assertEquals("over the edge and under it", over, below, 2.0) }
        under(picture.height - 8).zip(listOf(222.0, 242.0, 225.0)).forEach { (ours, iPhones) -> assertEquals("at the foot", iPhones, ours, 3.0) }
        onMain { screen.pages.say(null) }
        frames(3)
        assertEquals("gone with the page", 255.0, screen.context.activity().picture().let { (it.getPixel(10, it.height - 8) ushr 16 and 0xFF).toDouble() }, 3.0)
    }

    @Test
    fun aSecondTabInARowWaitsForNothing() = onStart { screen ->
        onMain {
            screen.focusField(StartMaking.Door.NewTab)
            assertFalse(screen.pages.start!!.isFieldOpen)
            screen.focusField(StartMaking.Door.NewTab)
            assertTrue("inside the first one's wait", screen.pages.start!!.isFieldOpen)
        }
        screen.awaitSearch()
        onMain { assertTrue(screen.back()) }
        eventually("closed", false) { screen.find(R.id.browserFieldRow).isShown }
        onMain {
            screen.focusField(StartMaking.Door.NewTab)
            assertTrue(screen.pages.start!!.isFieldOpen)
        }
    }

    /** Its card hangs from the top bar and covers the start page from the first frame. */
    @Test
    fun underATopBarTheSearchWaitsForNothing() = onStart { screen ->
        onMain {
            screen.show(ChromeState(hasTab = true, usesTopBar = true), PillPage())
            screen.focusField(StartMaking.Door.NewTab)
            assertTrue(screen.pages.start!!.isFieldOpen)
        }
    }

    @Test
    fun aTapOnThePillWaitsForNothing() = onStart { screen ->
        onMain {
            screen.focusField()
            assertTrue(screen.pages.start!!.isFieldOpen)
        }
    }

    /** The keys are where they were, for a finger opened it. */
    @Test
    fun escapeClosesTheMenuThatAFingerOpened() = inScreen { screen, _ ->
        instrumentation.setInTouchMode(true)
        onMain {
            screen.show(onPage, page, HistoryReach(back = true))
            assertTrue(screen.requestFocus())
            screen.find(R.id.browserBack).performLongClick()
        }
        eventually("the menu", true) { screen.menu().isNotEmpty() }
        assertTrue("the control: the screen has the keys", onMain { screen.isFocused })
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        eventually("Escape closes it", emptyList<String>()) { screen.menu() }
        assertEquals("and does nothing else", emptyList<String>(), asked)
    }

    @Test
    fun talkBacksOlderOfferIsAskedAgain() = inScreen { screen, _ ->
        onMain {
            val pill = screen.find(R.id.browserAddress)
            screen.show(onPage.copy(listCount = 2, others = 1), page)
            val offered = pill.createAccessibilityNodeInfo().actionList.map { it.id }.filter { it in listOf(R.id.pillPreviousTab, R.id.pillNextTab, R.id.pillNewTab) }
            assertTrue("the control: something is offered", offered.isNotEmpty())
            for (action in offered) assertTrue(pill.performAccessibilityAction(action, null))
            assertEquals(offered.size, asked.size)
            asked.clear()
            screen.focusField()
            for (action in offered) assertFalse("the field is open", pill.performAccessibilityAction(action, null))
            assertEquals(emptyList<String>(), asked)
        }
    }

    /** Who finds the bar's buttons: before a sheet, under it, and after. */
    private fun underASheet(found: (BrowserScreen) -> List<View>) = inScreen { screen, _ ->
        val all = setOf(R.id.browserMore, R.id.browserAddress)
        fun reached() = found(screen).map { it.id }.filter { it in all }.toSet()
        onMain { screen.show(onPage, page) }
        assertEquals("the control: before it", all, onMain(::reached))
        screen.press(R.id.browserMore)
        assertEquals("under it", emptySet<Int>(), onMain(::reached))
        onMain { assertTrue(screen.back()) }
        eventually("after it", all, ::reached)
    }

    @Test fun underASheetTalkBackFindsNoButton() = underASheet { screen -> ArrayList<View>().also(screen::addChildrenForAccessibility) }

    @Test
    fun underASheetTheTabKeyFindsNoButton() = underASheet { screen ->
        listOf(View.FOCUS_FORWARD, View.FOCUS_BACKWARD).flatMap { way -> ArrayList<View>().also { screen.addFocusables(it, way, View.FOCUSABLES_ALL) } }
    }

    @Test
    fun talkBackStepsThroughTheTabs() = inScreen { screen, _ ->
        fun offered() = onMain { screen.find(R.id.browserAddress).createAccessibilityNodeInfo().actionList.mapNotNull { it.label?.toString() } }
        onMain { screen.show(onPage.copy(hasPrevious = true, hasNext = false), page) }
        assertEquals(listOf("Search or enter address", "Previous Tab", "New Tab"), offered())
        onMain { screen.find(R.id.browserAddress).performAccessibilityAction(R.id.pillPreviousTab, null) }
        onMain { screen.find(R.id.browserAddress).performAccessibilityAction(R.id.pillNewTab, null) }
        assertEquals(listOf("previous", "new"), asked)
        onMain { screen.show(onPage.copy(hasPrevious = false, hasNext = true), page) }
        assertEquals("a tab follows, and a new one would not stand beside this one", listOf("Search or enter address", "Next Tab"), offered())
        onMain { screen.find(R.id.browserAddress).performAccessibilityAction(R.id.pillNextTab, null) }
        assertEquals(listOf("previous", "new", "next"), asked)
        assertTrue(onMain { "${screen.find(R.id.browserAddress).stateDescription}" }.endsWith("2 tabs"))
    }

    // --- A command from outside ---

    private fun BrowserScreen.covers() = (0 until childCount).map(::getChildAt).filter { (it is PlainMenu || it is PlainSheet) && it.visibility == View.VISIBLE }

    /** Asks for a clear screen, and gives how many covers were left at the answer. */
    private fun BrowserScreen.leftAtTheAnswer(): Int {
        var left: Int? = null
        onMain { clear { left = covers().size } }
        eventually("the answer", true) { left != null }
        return onMain { left!! }
    }

    @Test
    fun aClearScreenAnswersAtOnce() = inScreen { screen, _ ->
        var isClear = false
        onMain {
            screen.show(onPage, page)
            screen.clear { isClear = true }
            assertTrue(isClear)
        }
        assertEquals(emptyList<Boolean>(), covers)
    }

    @Test
    fun theSheetAndAMenuLeaveForACommand() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page, HistoryReach(back = true)) }
        screen.press(R.id.browserMore)
        eventually("the sheet", 1) { screen.covers().size }
        assertEquals("the sheet is gone at the answer", 0, screen.leftAtTheAnswer())
        onMain { screen.find(R.id.browserBack).performLongClick() }
        eventually("the menu", 1) { screen.covers().size }
        assertEquals("the menu is gone at the answer", 0, screen.leftAtTheAnswer())
        assertEquals("nothing was asked of the page", emptyList<String>(), asked)
    }

    @Test
    fun theFieldLeavesForACommandWithWhatWasTyped() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page) }
        screen.press(R.id.browserAddress)
        onMain { (screen.find(R.id.browserField) as EditText).setText("her") }
        assertEquals(0, screen.leftAtTheAnswer())
        onMain {
            assertFalse(screen.find(R.id.browserFieldRow).isShown)
            assertTrue("the bar is back", screen.find(R.id.browserAddress).isShown)
            screen.focusField()
            assertEquals("https://www.example.com/", "${(screen.find(R.id.browserField) as EditText).text}")
        }
    }

    /** A window that comes back for a link: what the one before it had open is not opened again. */
    @Test
    fun whatWaitsForTheFirstFrameDoesNotComeAfterACommand() {
        val before = OpenSheet(BrowserScreen.SHEET, "Medium")
        for (isCleared in listOf(false, true)) inScreen(isFirstFrameDrawn = false, begins = { it.address = FieldText("heron", 1, 3); it.sheet = before }) { screen, frame ->
            onMain {
                if (isCleared) screen.clear { }
                frame.drawn()
            }
            if (isCleared) {
                frames(10)
                onMain {
                    assertEquals(0, screen.covers().size)
                    assertNull(screen.findViewById<View>(R.id.browserField))
                }
            } else {
                eventually("the control: both come back", 1 to "heron") { screen.covers().size to "${screen.findViewById<EditText>(R.id.browserField)?.text}" }
            }
        }
    }

    // --- Nothing typed is lost, and nothing is asked twice ---

    private val BrowserScreen.field get() = find(R.id.browserField) as EditText
    private val BrowserScreen.isFieldShown get() = findViewById<View>(R.id.browserFieldRow)?.isShown == true

    /** A window that the phone had ended comes back for a search: the text of before is there at once, and what is typed meanwhile stays. */
    @Test
    fun theTextOfBeforeNeverComesOverWhatIsTyped() = inScreen(isFirstFrameDrawn = false, begins = { it.address = FieldText("heron", 5, 5) }) { screen, frame ->
        onMain {
            screen.focusField()
            assertEquals("heron", "${screen.field.text}")
            screen.field.setText("egret")
            // The window is left for a moment, and what is kept then is older than what is typed next.
            screen.keep()
            screen.field.setText("ibis")
            frame.drawn()
        }
        frames(10)
        assertEquals("ibis", onMain { "${screen.field.text}" })
    }

    @Test
    fun theTextOfBeforeIsNotLostUnderASheet() = inScreen(isFirstFrameDrawn = false, begins = { it.address = FieldText("heron", 1, 3) }) { screen, frame ->
        onMain { screen.show(onPage, page) }
        // Pressed before the first frame, so it opens as the frame is there, ahead of what comes back.
        screen.press(R.id.browserMore)
        onMain(frame::drawn)
        eventually("the sheet", 1) { screen.covers().size }
        frames(10)
        assertTrue(onMain { screen.back() })
        eventually("the sheet has gone", 0) { screen.covers().size }
        onMain {
            assertTrue("the field is there", screen.isFieldShown)
            assertEquals("heron", "${screen.field.text}")
        }
        eventually("and has the keys", true) { screen.isFieldFocused }
    }

    /** Pressed twice, as one does: the second one has nothing of its own yet. */
    @Test
    fun aSecondBackWhileACoverLeavesReachesNothing() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page, HistoryReach(back = true)) }
        for (open in listOf({ screen.find(R.id.browserMore).performClick() }, { screen.find(R.id.browserBack).performLongClick() })) {
            val _ = onMain(open)
            eventually("a cover", 1) { screen.covers().size }
            frames(20)
            onMain {
                assertTrue(screen.back())
                assertEquals("it is on its way out", 1, screen.covers().size)
                assertTrue("the second is taken too", screen.back())
            }
            eventually("gone", 0) { screen.covers().size }
            assertFalse("the third is the page's", onMain { screen.back() })
        }
    }

    @Test
    fun anOpenMenuGivesWayToTheFieldAndTheSheet() = inScreen { screen, _ ->
        fun openMenu() {
            onMain {
                screen.show(onPage, page, HistoryReach(back = true))
                screen.find(R.id.browserBack).performLongClick()
            }
            eventually("the menu", true) { screen.menu().isNotEmpty() }
        }
        // Made first, the sheet lies below every menu from here on.
        screen.press(R.id.browserMore)
        eventually("the sheet", 1) { screen.covers().size }
        onMain { screen.clear { } }
        eventually("and gone", 0) { screen.covers().size }
        openMenu()
        onMain {
            screen.focusField()
            assertTrue("the field is open", screen.isFieldShown)
            assertEquals("no menu over it, not even one that leaves", 0, screen.covers().size)
        }
        eventually("whoever types now types into the field", true) { screen.isFieldFocused }
        eventually("and has the keyboard", true) { screen.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        assertTrue(onMain { screen.back() })
        openMenu()
        screen.press(R.id.browserMore)
        onMain {
            val sheet = screen.covers().single() as PlainSheet
            assertTrue("the sheet is open, and no menu is beside it", sheet.isOpen)
            assertTrue("it has the keys", sheet.hasFocus())
            assertTrue(screen.back())
            assertFalse("Back is the sheet's at once", sheet.isOpen)
        }
    }

    /** A private word would stay in the window's views, where an assistant reads. */
    @Test
    fun aClosedFieldKeepsNothingOfWhatWasTyped() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page) }
        val ways: List<Pair<String, () -> Unit>> = listOf(
            "Go" to { screen.field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_GO) }, "Back" to { val _ = screen.back() }, "a command" to { screen.clear { } },
        )
        for ((name, way) in ways) {
            screen.press(R.id.browserAddress)
            onMain {
                screen.field.setText("heron")
                way()
                assertFalse(screen.isFieldShown)
                assertEquals("after $name", "", "${screen.field.text}")
            }
        }
        assertEquals(listOf("go heron"), asked)
    }

    private fun BrowserScreen.addPage(): View {
        val view = View(context).apply { isFocusable = true; isFocusableInTouchMode = true }
        pages.add(Proxy.newProxyInstance(javaClass.classLoader, arrayOf(EngineView::class.java)) { _, called, _ -> view.takeIf { called.name == "getView" } } as EngineView, 0, below = false)
        return view
    }

    /** Beside the field a finger only closes it, so nobody who reads or steps through the screen comes to the page either. */
    private fun whileAnAddressIsTyped(isFound: (BrowserScreen, View) -> Boolean) = inScreen { screen, _ ->
        val page = onMain {
            screen.show(onPage, page)
            screen.addPage()
        }
        fun reached() = onMain { isFound(screen, page) }
        assertTrue("the control: before", reached())
        screen.press(R.id.browserAddress)
        assertFalse("beside the field", reached())
        assertTrue(onMain { screen.back() })
        assertTrue("after it", reached())
        screen.press(R.id.browserAddress)
        onMain { screen.clear { } }
        assertTrue("after a command", reached())
    }

    private fun BrowserScreen.read() = ArrayList<View>().also(::addChildrenForAccessibility)
    private fun BrowserScreen.stepped() = listOf(View.FOCUS_FORWARD, View.FOCUS_BACKWARD).flatMap { way -> ArrayList<View>().also { addFocusables(it, way, View.FOCUSABLES_ALL) } }

    @Test fun talkBackFindsNoPageWhileAnAddressIsTyped() = whileAnAddressIsTyped { screen, page -> page in screen.read() }
    @Test fun theTabKeyFindsNoPageWhileAnAddressIsTyped() = whileAnAddressIsTyped { screen, page -> page in screen.stepped() }

    /** The sheet lies over the field and the page. Whichever goes first, the page is there again only when both have gone. */
    @Test
    fun aFieldUnderASheetGivesThePageBackWithTheLastOfThem() {
        for (isFieldFirst in listOf(true, false)) inScreen(isFirstFrameDrawn = false, begins = { it.address = FieldText("heron", 1, 3); it.sheet = OpenSheet(BrowserScreen.SHEET, "Large") }) { screen, frame ->
            val page = onMain { screen.addPage().also { frame.drawn() } }
            eventually("the sheet is back", true) { screen.covers().any { it is PlainSheet && it.isOpen } }
            assertTrue(onMain { screen.isFieldShown })
            if (isFieldFirst) {
                onMain {
                    // The field goes at once, the sheet in its own time.
                    screen.clear { }
                    assertFalse(screen.isFieldShown)
                    assertFalse("under the sheet", page in screen.read() || page in screen.stepped())
                }
            } else {
                assertTrue(onMain { screen.back() })
                eventually("the sheet has gone", 0) { screen.covers().size }
                onMain {
                    assertFalse("beside the field", page in screen.read() || page in screen.stepped())
                    assertTrue(screen.back())
                }
            }
            eventually("and there again", true) { page in screen.read() && page in screen.stepped() }
        }
    }

    /** What a page would do if it could take the keys: they stay the browser's own. */
    @Test
    fun afterGoTheBrowserHasTheKeysAndNotThePage() = inScreen { screen, _ ->
        // After a key Android itself looks for the next one to have them; after a touch nobody would.
        instrumentation.setInTouchMode(true)
        onMain {
            screen.show(onPage, page)
            screen.addPage()
        }
        screen.press(R.id.browserAddress)
        eventually("the field has the keys", true) { screen.isFieldFocused }
        onMain {
            screen.field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_GO)
            assertTrue("at once", screen.findFocus() === screen)
        }
        frames(5)
        assertTrue("and after", onMain { screen.findFocus() === screen })
    }

    // --- The sheet behind More ---

    private fun withMore(isPageThere: Boolean = true, more: FakeMore = FakeMore(), fontScale: Float = 1f, arePlacesReady: Boolean = true, test: (BrowserScreen, FakeMore) -> Unit) = inScreen(fontScale = fontScale, more = more, arePlacesReady = arePlacesReady) { screen, _ ->
        onMain { if (isPageThere) screen.show(onPage, page) else screen.show(ChromeState(hasTab = true), PillPage()) }
        screen.press(R.id.browserMore)
        eventually("the sheet", true) { screen.isSheetOpen }
        frames(30)
        test(screen, more)
    }

    private val BrowserScreen.sheet get() = (0 until childCount).map(::getChildAt).filterIsInstance<PlainSheet>().single()

    @Test
    fun whatLeadsElsewhereWaitsUntilTheSheetHasGone() {
        val ways = mapOf(PageSheetItem.Back to "back", PageSheetItem.Forward to "forward", PageSheetItem.Reload to "reload", PageSheetItem.Stop to "stop", PageSheetItem.Share to "share ${page.address}, Title of ${page.address}")
        for ((item, word) in ways) withMore { screen, more ->
            asked.clear()
            onMain {
                more.actions.chosen(item)
                more.actions.chosen(PageSheetItem.Reload)
                assertFalse("it goes", screen.isSheetOpen)
                assertEquals("not over it", emptyList<String>(), asked)
            }
            eventually("once, and the first alone", listOf(word)) { asked.toList() }
            assertEquals(0, onMain { screen.covers().size })
        }
    }

    @Test
    fun aCopyLeavesTheSheetWhereItIs() = withMore { screen, more ->
        onMain { more.actions.chosen(PageSheetItem.CopyLink) }
        frames(10)
        assertEquals(listOf("copy https://www.example.com/"), asked)
        assertTrue(onMain { screen.isSheetOpen })
    }

    @Test
    fun aCommandDropsWhatWasChosenInTheSheet() = withMore { screen, more ->
        onMain { more.actions.chosen(PageSheetItem.Reload) }
        assertEquals(0, screen.leftAtTheAnswer())
        frames(5)
        assertEquals(emptyList<String>(), asked)
    }

    /** One movement: the field is there with its keys while the sheet still goes, a second tap changes nothing, and the keyboard does not lift what leaves. */
    @Test
    fun theHostOpensTheFieldAsTheSheetBeginsToGo() = withMore { screen, more ->
        val places = ArrayList<Float>()
        val paper = screen.sheet.getChildAt(1)
        onMain {
            more.actions.editAddress()
            more.actions.editAddress()
            assertTrue("at once", screen.isFieldShown)
            assertTrue("the sheet is still seen", screen.sheet.visibility == View.VISIBLE && !screen.isSheetOpen)
            assertTrue("whoever types now types into the field", screen.isFieldFocused)
        }
        eventually("it is gone", true) { places += paper.translationY; screen.sheet.visibility == View.GONE }
        assertEquals("only down: $places", places.sorted(), places)
        assertTrue("it was seen on its way", places.toSet().size > 2)
        onMain {
            assertTrue(screen.isFieldShown)
            assertTrue("the keys stay", screen.isFieldFocused)
            assertEquals("https://www.example.com/", "${screen.field.text}")
        }
        eventually("with the keyboard", true) { screen.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
    }

    /** The finger that drags it away has decided. */
    @Test
    fun aSheetThatGoesAlreadyOpensNoField() = withMore { screen, more ->
        onMain {
            screen.sheet.close()
            more.actions.editAddress()
        }
        eventually("gone", 0) { screen.covers().size }
        frames(5)
        assertFalse(onMain { screen.isFieldShown })
    }

    /** By the shell's own rule: the tabs and the app's places are there without a page too. */
    @Test
    fun moreIsThereWithoutAPage() = withMore(isPageThere = false, more = FakeMore(isThere = null), arePlacesReady = false) { _, more ->
        assertEquals(PageSheetRow.Chips(listOf(PageSheetItem.History, PageSheetItem.ReadingList, PageSheetItem.Favorites, PageSheetItem.Settings).map { PageSheetCell(it, isEnabled = false) }), onMain { more.model.value.rows.last() })
    }

    @Test
    fun thePlacesWakeInAnOpenSheet() = withMore(arePlacesReady = false) { screen, more ->
        fun history() = more.model.value.rows.filterIsInstance<PageSheetRow.Chips>().flatMap { it.cells }.single { it.item == PageSheetItem.History }
        assertFalse(onMain { history().isEnabled })
        onMain { screen.arePlacesReady = true }
        assertTrue(onMain { history().isEnabled })
    }

    private fun FakeMore.chip(item: PageSheetItem) = model.value.rows.flatMap { row -> if (row is PageSheetRow.Chips) row.cells else listOf((row as PageSheetRow.One).cell) }.singleOrNull { it.item == item }
    private fun FakeMore.favorite() = chip(PageSheetItem.Favorite)
    private fun onAPageToKeep(arePlacesReady: Boolean = true, test: (BrowserScreen, FakeMore) -> Unit) {
        val more = FakeMore()
        inScreen(more = more) { screen, _ ->
            onMain {
                screen.arePlacesReady = arePlacesReady
                screen.show(onPage.copy(isRecordable = true), page)
            }
            test(screen, more)
        }
    }

    @Test
    fun theFavoriteChipKeepsThePageAndLetsItGo() = onAPageToKeep { screen, more ->
        for (isOne in listOf(false, true)) {
            answersMarks = { it(PageMarks(isFavorite = isOne, isSaved = false)) }
            screen.press(R.id.browserMore)
            eventually("open", true) { screen.isSheetOpen }
            assertEquals(isOne, onMain { more.favorite()?.isOn })
            onMain { more.actions.chosen(PageSheetItem.Favorite) }
            assertEquals("saved at the tap", "${if (isOne) "drop" else "keep"} ${page.address}, Title of ${page.address}", asked.last())
            eventually("felt once the sheet has gone", "felt") { asked.last() }
        }
    }

    @Test
    fun readLaterSavesThePageAndTakesItOut() = onAPageToKeep { screen, more ->
        for (isOne in listOf(false, true)) {
            answersMarks = { it(PageMarks(isFavorite = !isOne, isSaved = isOne)) }
            screen.press(R.id.browserMore)
            eventually("open", true) { screen.isSheetOpen }
            assertEquals(isOne, onMain { more.chip(PageSheetItem.ReadLater)?.isOn })
            onMain { more.actions.chosen(PageSheetItem.ReadLater) }
            assertEquals("saved at the tap", "${if (isOne) "remove" else "save"} ${page.address}, Title of ${page.address}", asked.last())
            eventually("felt once the sheet has gone", "felt") { asked.last() }
        }
    }

    @Test
    fun theSheetWaitsForTheMarksAndComesOnce() = onAPageToKeep { screen, more ->
        val held = ArrayList<(PageMarks?) -> Unit>()
        answersMarks = { held += it }
        repeat(2) { screen.press(R.id.browserMore) }
        assertFalse(onMain { screen.isSheetOpen })
        onMain { held[0](PageMarks(isFavorite = true, isSaved = false)) }
        assertFalse("the first tap's answer is old", onMain { screen.isSheetOpen })
        onMain { held[1](PageMarks(isFavorite = false, isSaved = false)) }
        eventually("open", true) { screen.isSheetOpen }
        assertEquals(false, onMain { more.favorite()?.isOn })
    }

    /** The marks of the page that has gone say nothing of the one that came. */
    @Test
    fun marksOfAnotherPageAreNotShown() = onAPageToKeep { screen, more ->
        val held = ArrayList<(PageMarks?) -> Unit>()
        answersMarks = { held += it }
        screen.press(R.id.browserMore)
        onMain {
            screen.show(onPage.copy(isRecordable = true), PillPage("https://heron.invalid/"))
            held.single()(PageMarks(isFavorite = true, isSaved = false))
        }
        eventually("open", true) { screen.isSheetOpen }
        assertNull(onMain { more.favorite() })
    }

    private val heron = PillPage("https://heron.invalid/")

    /** The page goes on by itself under the open sheet: nothing in it changes under a finger, and what is tapped is for the page that it names. */
    @Test
    fun theSheetKeepsThePageItWasOpenedFor() {
        val ways = mapOf(PageSheetItem.Favorite to "drop ${page.address}, Title of ${page.address}", PageSheetItem.ReadLater to "save ${page.address}, Title of ${page.address}", PageSheetItem.Share to "share ${page.address}, Title of ${page.address}", PageSheetItem.CopyLink to "copy ${page.address}")
        for ((item, word) in ways) onAPageToKeep { screen, more ->
            asked.clear()
            answersMarks = { it(PageMarks(isFavorite = true, isSaved = false)) }
            screen.press(R.id.browserMore)
            eventually("open", true) { screen.isSheetOpen }
            val before = onMain { more.model.value }
            onMain {
                screen.show(onPage.copy(isRecordable = true), heron)
                // The store says nothing new, and the sheet is made once more all the same.
                screen.arePlacesReady = false
                screen.arePlacesReady = true
            }
            frames(3)
            assertEquals(before, onMain { more.model.value })
            onMain { more.actions.chosen(item) }
            eventually("$item", word) { asked.firstOrNull() }
        }
    }

    /** Android makes the window anew while the sheet leaves. */
    @Test
    fun aFavoriteIsSavedThoughTheWindowGoes() = onAPageToKeep { screen, more ->
        screen.press(R.id.browserMore)
        eventually("open", true) { screen.isSheetOpen }
        onMain {
            more.actions.chosen(PageSheetItem.Favorite)
            screen.keep()
        }
        eventually("gone", 0) { screen.covers().size }
        assertEquals(listOf("keep ${page.address}, Title of ${page.address}"), asked)
    }

    /** What could not be read is not "no favorite": a tap would be a guess. */
    @Test
    fun marksThatCannotBeReadShowNoChip() = onAPageToKeep { screen, more ->
        answersMarks = { it(null) }
        screen.press(R.id.browserMore)
        eventually("open", true) { screen.isSheetOpen }
        assertNull(onMain { more.favorite() })
    }

    @Test
    fun nothingComesLateOverTheField() = onAPageToKeep { screen, _ ->
        val held = ArrayList<(PageMarks?) -> Unit>()
        answersMarks = { held += it }
        screen.press(R.id.browserMore)
        onMain {
            screen.find(R.id.browserAddress).performClick()
            held.single()(PageMarks(isFavorite = false, isSaved = false))
        }
        frames(3)
        assertFalse(onMain { screen.isSheetOpen })
    }

    /** Until the storage is there the sheet comes at once, without the chip. */
    @Test
    fun aSheetBeforeTheStorageWaitsForNothing() = onAPageToKeep(arePlacesReady = false) { screen, more ->
        answersMarks = { error("asked") }
        screen.press(R.id.browserMore)
        eventually("open", true) { screen.isSheetOpen }
        assertNull(onMain { more.favorite() })
    }

    /** What changes on the page while it is open moves no row under a finger. */
    @Test
    fun theSheetKeepsTheModelItOpenedWith() = withMore { screen, more ->
        val first = onMain { more.model.value }
        assertEquals("example.com", first.address?.host)
        onMain { screen.show(onPage.copy(condition = PageCondition.Loading), page) }
        assertEquals(first, onMain { more.model.value })
        assertTrue(onMain { screen.back() })
        eventually("gone", 0) { screen.covers().size }
        screen.press(R.id.browserMore)
        assertEquals(PageSheetItem.Stop, onMain { more.model.value.address?.reload?.item })
    }

    private class Named(override val label: String, private val pressed: () -> Unit) : LargeLabelled {
        override val glyph = null
        override val hasMenu = false
        override val isEnabled = true
        override fun press() = pressed()
    }

    @Test
    fun aRestingFingerShowsACellOfTheSheetLarge() = withMore(more = FakeMore(label = Named("Share") { asked += "pressed" }), fontScale = 2f) { screen, _ ->
        val words = onMain { screen.sheet.withText("sheet")!! }
        touch(MotionEvent.ACTION_DOWN, words)
        eventually("its name, large", true) { screen.label() != null }
        onMain { assertTrue("over the sheet, which stays", screen.isSheetOpen && screen.indexOfChild(screen.label()) > screen.indexOfChild(screen.sheet)) }
        touch(MotionEvent.ACTION_UP, words)
        eventually("the lift presses it", listOf("pressed")) { asked.toList() }
        assertTrue(onMain { screen.isSheetOpen })
    }

    // --- Site Settings ---

    private val onWebPage = onPage.copy(isWebPage = true)
    private val everyRow = FakeMore(builds = SiteSettingsItem.entries.toSet())

    private fun withSite(more: FakeMore = everyRow, site: SiteFacts = SiteFacts(zoom = 1.15), test: (BrowserScreen, FakeMore) -> Unit) = inScreen(more = more) { screen, _ ->
        onMain { screen.show(onWebPage, page, site = site) }
        screen.press(R.id.browserMore)
        eventually("the sheet", true) { screen.isSheetOpen }
        frames(30)
        onMain { more.actions.chosen(PageSheetItem.SiteSettings) }
        eventually("the menu", true) { screen.siteMenu?.isOpen == true }
        frames(30)
        test(screen, more)
    }

    private val BrowserScreen.siteMenu get() = covers().filterIsInstance<PlainMenu>().singleOrNull()
    private fun BrowserScreen.pressRow(id: String) = onMain { assertTrue(id, siteMenu!!.withId(id)!!.performClick()) }
    private fun View.withId(id: String): View? = if (createAccessibilityNodeInfo().viewIdResourceName == id) this else (this as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { group.getChildAt(it).withId(id) } }

    /** Saved at once; the page changes when the sheet has gone. */
    @Test
    fun aChoiceInSiteSettingsIsSavedAtTheTap() = withSite { screen, _ ->
        onMain { assertTrue("over the sheet", screen.isSheetOpen && screen.indexOfChild(screen.siteMenu) > screen.indexOfChild(screen.sheet)) }
        screen.pressRow("menu.desktopSite")
        onMain {
            assertFalse("both go", screen.isSheetOpen || screen.siteMenu?.isOpen == true)
            assertEquals("not seen under it", listOf("Desktop(isOn=true)"), asked)
        }
        eventually("once", listOf("Desktop(isOn=true)", "seen")) { asked.toList() }
        assertEquals("with its site", listOf("https://www.example.com/"), keptFor)
        eventually("and nothing lies over the page", 0) { screen.covers().size }
    }

    @Test
    fun aStepOfTheZoomShowsInTheOpenMenu() = withSite { screen, _ ->
        val row = onMain { screen.siteMenu!!.withId("menu.zoomReset")!! }
        fun said() = onMain { row.createAccessibilityNodeInfo().contentDescription.toString() }
        assertEquals("Zoom, 115%, Actual Size", said())
        screen.pressRow("menu.zoomOut")
        assertEquals(listOf("Zoom(to=1.0)", "seen"), asked)
        onMain { screen.show(onWebPage, page, site = SiteFacts(zoom = 1.0)) }
        frames(3)
        onMain { assertTrue("both stay", screen.isSheetOpen && screen.siteMenu?.isOpen == true && row.isShown) }
        assertEquals("Zoom, 100%", said())
    }

    /** The page went on by itself: what is chosen now was meant for the site before. Some of them have the same name in the sheet, and permissions of their own. */
    @Test
    fun aChoiceCountsForItsOwnSiteAlone() {
        for (other in listOf("https://example.org/", "https://www.example.com:8443/", "https://example.com/", "http://www.example.com/")) theSiteBecomes(PillPage(other))
    }

    private fun theSiteBecomes(other: PillPage) = withSite { screen, _ ->
        val row = onMain { screen.siteMenu!!.withId("menu.zoomReset")!! }
        onMain { screen.show(onWebPage, other, site = SiteFacts(zoom = 2.0)) }
        assertEquals("nor does it say what holds there", "Zoom, 115%, Actual Size", onMain { row.createAccessibilityNodeInfo().contentDescription.toString() })
        screen.pressRow("menu.zoomIn")
        screen.pressRow("menu.blocking")
        eventually("it closes", 0) { screen.covers().size }
        frames(5)
        assertEquals(emptyList<String>(), asked)
    }

    private var chosen: SiteChoice? = null
    private fun BrowserScreen.saysOfReport() = onMain { siteMenu!!.withId("menu.privacyReport")!!.createAccessibilityNodeInfo().run { "$text $contentDescription" } }
    private fun report(site: String, count: Int) = PageReport(site, PageTrackers(List(count) { "t$it.$site" }.associateWith { setOf(it) }), isPrivate = false)

    /** Another page of the site, which has none, and then one of another site. */
    @Test
    fun theReportStaysThatOfThePageTheSheetWasOpenedFor() {
        val its = report("example.com", 2)
        for (other in listOf(page to report("example.com", 1), page to null, PillPage("https://example.org/") to report("example.org", 1))) {
            withSite(site = SiteFacts(report = its)) { screen, _ ->
                chosen = null
                val said = screen.saysOfReport()
                onMain { screen.show(onWebPage, other.first, site = SiteFacts(report = other.second)) }
                frames(3)
                assertEquals(said, screen.saysOfReport())
                screen.pressRow("menu.privacyReport")
                eventually("it opens", listOf("PrivacyReport", "seen")) { asked.toList() }
                assertEquals(SiteChoice.PrivacyReport(its), chosen)
            }
            asked.clear()
        }
    }

    /** Chosen in time, and the page goes on while the sheet leaves. */
    @Test
    fun aChoiceDoesNotGoOnWithThePage() = withSite { screen, _ ->
        screen.pressRow("menu.desktopSite")
        onMain { screen.show(onWebPage, PillPage("https://www.example.com:8443/"), site = SiteFacts()) }
        eventually("it closes", 0) { screen.covers().size }
        frames(5)
        assertEquals("the other page does not load anew for it", listOf("Desktop(isOn=true)"), asked)
        assertEquals(listOf("https://www.example.com/"), keptFor)
    }

    @Test
    fun backTakesTheMenuAndThenTheSheet() = withSite { screen, _ ->
        val state = onMain { screen.backState(BackState()) }
        assertTrue("$state", state.menu != null && state.sheet != null)
        assertTrue(onMain { screen.back() })
        eventually("the menu has gone", null) { screen.siteMenu }
        onMain {
            assertTrue("the sheet stays", screen.isSheetOpen)
            assertTrue(screen.back())
        }
        eventually("and then that", 0) { screen.covers().size }
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun aCommandTakesSiteSettingsAwayToo() = withSite { screen, _ ->
        screen.pressRow("menu.desktopSite")
        assertEquals(0, screen.leftAtTheAnswer())
        frames(5)
        assertEquals("kept, and nothing is seen of it", listOf("Desktop(isOn=true)"), asked)
    }

    /** The bar's menu was made before the sheet. */
    @Test
    fun siteSettingsLiesOverTheSheetAfterAMenuOfTheBar() = inScreen(more = everyRow) { screen, _ ->
        onMain { screen.show(onWebPage, page, HistoryReach(back = true)); screen.find(R.id.browserBack).performLongClick() }
        eventually("the bar's", 1) { screen.covers().size }
        assertTrue(onMain { screen.back() })
        eventually("gone", 0) { screen.covers().size }
        screen.press(R.id.browserMore)
        eventually("the sheet", true) { screen.isSheetOpen }
        onMain {
            everyRow.actions.chosen(PageSheetItem.SiteSettings)
            assertTrue(screen.indexOfChild(screen.siteMenu) > screen.indexOfChild(screen.sheet))
            // As TalkBack and the keys find them.
            fun hidden(view: ViewGroup) = view.importantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS || view.descendantFocusability == ViewGroup.FOCUS_BLOCK_DESCENDANTS
            assertEquals("the menu is there, and the sheet is not", listOf(false, true), listOf(hidden(screen.siteMenu!!), hidden(screen.sheet)))
            assertTrue(screen.back())
        }
        eventually("the menu has gone", null) { screen.siteMenu }
        onMain {
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, screen.sheet.importantForAccessibility)
            assertEquals("the page stays covered", View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, screen.getChildAt(0).importantForAccessibility)
        }
    }

    // --- The sheets of the features ---

    private var closeFeature: ((() -> Unit)?) -> Unit = {}
    private var menuOfFeature: PlainMenu? = null
    private var hasGone = false
    /** What stands in the sheet of a case that needs more than one screen. */
    private var screensOfFeature: ((Context) -> SheetContent)? = null
    /** A list with a search in it. */
    private val features = FeatureSheets { name ->
        if (name != "birds" && name != HISTORY_SHEET || hasGone) null else FeatureSheet(Words.string.s_history_0e769600, Signposts.historyShow) { context, place ->
            closeFeature = place::close
            menuOfFeature = place.menu
            screensOfFeature?.invoke(context) ?: object : SheetContent {
                override val view = EditText(context).apply { setText("birds") }
                override fun setFoot(pixels: Int) = Unit
            }
        }
    }
    /** Back goes one screen in the sheet, with the finger too, and only then the sheet. */
    @Test
    fun backGoesThroughTheScreensOfASheet() {
        lateinit var pages: SheetPages
        class Words(context: Context, words: String) : SheetContent {
            override val view = EditText(context).apply { setText(words) }
            override fun setFoot(pixels: Int) = Unit
        }
        screensOfFeature = { context -> SheetPages(context, Words(context, "birds")).also { pages = it } }
        inScreen { screen, _ ->
            onMain { screen.show(onPage, page); assertTrue(screen.present("birds")) }
            frames(30)
            val sheet = onMain { screen.birds()!! }
            val opened = onMain { screen.backState(BackState()).sheet!! }
            assertEquals(0, opened.page)
            onMain { pages.push(Words(screen.context, "eggs")) }
            frames(60)
            onMain {
                val now = screen.backState(BackState()).sheet!!
                assertEquals(opened.id to 1, now.id to now.page)
                assertTrue("another place for Back", now.moves > opened.moves)
                val rest = sheet.getChildAt(1).translationY
                screen.backHeld(0.5f)
                assertTrue("the screen goes with the finger", pages.getChildAt(1).translationX > 0)
                assertEquals("the sheet does not", rest, sheet.getChildAt(1).translationY, 1f)
                screen.backCancelled()
            }
            frames(60)
            onMain {
                assertEquals(1, pages.depth)
                assertTrue(screen.back())
                assertEquals(0 to true, pages.depth to screen.isSheetOpen)
            }
            frames(60)
            onMain {
                assertTrue(screen.back())
                assertFalse(screen.isSheetOpen)
            }
        }
    }

    private fun BrowserScreen.birds() = covers().filterIsInstance<PlainSheet>().singleOrNull { it.withText("birds") != null }

    @Test
    fun aFeaturesSheetOpensByItsNameAndAloneOverThePage() = inScreen { screen, _ ->
        onMain {
            screen.show(onPage, page)
            assertFalse("a name that nobody knows", screen.present("dinosaurs"))
            assertTrue(screen.present("birds") { asked += "closed" })
            assertFalse("a second one", screen.present("birds") { asked += "never" })
            assertTrue(screen.isSheetOpen && screen.birds() != null)
            assertTrue("Back is told", screen.backState(BackState()).sheet != null)
        }
        frames(30)
        onMain {
            closeFeature(null)
            assertFalse("while the first still leaves", screen.present("birds") { asked += "never" })
        }
        eventually("told once", listOf("closed")) { asked.toList() }
        frames(3)
        onMain {
            assertEquals("nothing of it is left", 0, (0 until screen.childCount).count { screen.getChildAt(it) is PlainSheet })
            assertTrue("and it can come again", screen.present("birds"))
            assertTrue(screen.back())
        }
        eventually("by Back too", 0) { screen.covers().size }
    }

    /** What a row of the page sheet leads to comes as that sheet has gone, and may be a sheet itself. */
    @Test
    fun aFeaturesSheetNeverComesOverThePageSheet() = withMore { screen, _ ->
        onMain {
            assertFalse(screen.present("birds"))
            screen.sheet.closed.let { was -> screen.sheet.closed = { was?.invoke(); asked += "${screen.present("birds")}" } }
            assertTrue(screen.back())
        }
        eventually("in its place", listOf("true")) { asked.toList() }
        assertTrue(onMain { screen.birds()?.isOpen == true })
    }

    @Test
    fun historyComesOnceThePageSheetHasGone() = withMore { screen, more ->
        onMain {
            more.actions.chosen(PageSheetItem.History)
            assertNull("not over it", screen.birds())
        }
        eventually("in its place", true) { screen.birds()?.isOpen == true }
    }

    /** A page that was tapped in it loads once it has gone, and not if something else was opened meanwhile. */
    @Test
    fun whatWasChosenInAFeaturesSheetWaitsUntilItHasGone() {
        for (isCommand in listOf(false, true)) inScreen { screen, _ ->
            asked.clear()
            onMain { screen.show(onPage, page); assertTrue(screen.present("birds") { asked += "closed" }) }
            frames(30)
            onMain {
                closeFeature { asked += "page" }
                closeFeature { asked += "never" }
                assertEquals("not over it", emptyList<String>(), asked)
                if (isCommand) screen.clear { asked += "command" }
            }
            eventually("gone", 0) { screen.covers().size }
            assertEquals(if (isCommand) setOf("closed", "command") else setOf("page", "closed"), onMain { asked.toSet() })
        }
    }

    /** The bar's menu may have been made long before the sheet. Back takes the menu first. */
    @Test
    fun theMenuOfAFeaturesSheetLiesOverIt() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page, HistoryReach(back = true)); screen.find(R.id.browserBack).performLongClick() }
        eventually("the bar's", 1) { screen.covers().size }
        assertTrue(onMain { screen.back() })
        eventually("gone", 0) { screen.covers().size }
        onMain { assertTrue(screen.present("birds")) }
        frames(30)
        val menu = onMain { menuOfFeature!! }
        onMain {
            menu.open(Menu(listOf(MenuSection(listOf(MenuItem.Action("Today") {})))), "Clear") { it.set(10f, 200f, 90f, 260f); true }
            assertTrue("over it", screen.indexOfChild(menu) > screen.indexOfChild(screen.birds()))
            assertNotNull("Back is told", screen.backState(BackState()).menu)
            assertTrue(screen.back())
            assertFalse(menu.isOpen)
            assertTrue("the sheet stays", screen.birds()!!.isOpen)
        }
    }

    /** What ends as a sheet comes may ask for one itself. The place is taken: the later one is told so, whichever sheet it is that comes. */
    @Test
    fun aSheetThatComesLeavesNoRoomForASecondOne() {
        for (isMore in listOf(false, true)) inScreen { screen, _ ->
            asked.clear()
            onMain { screen.show(onPage, page, HistoryReach(back = true)); screen.find(R.id.browserBack).performLongClick() }
            eventually("the bar's menu", 1) { screen.covers().size }
            onMain {
                screen.clear { asked += "second ${screen.present("birds")}" }
                assertEquals("it waits for the menu", emptyList<String>(), asked)
                if (isMore) screen.find(R.id.browserMore).performClick() else assertTrue(screen.present("birds"))
                assertEquals(listOf("second false"), asked)
                assertEquals("one sheet", 1, screen.covers().filterIsInstance<PlainSheet>().size)
                assertEquals(!isMore, screen.birds() != null)
            }
            frames(30)
            assertTrue(onMain { screen.back() })
            eventually("Back takes it, and nothing is left", 0) { screen.covers().size }
        }
    }

    /** What its content keeps, such as a name half typed, is for the window that Android makes anew, and not for the next opening. */
    @Test
    fun aFeaturesSheetComesBackWithWhatWasNotFinished() {
        val values = WindowMemory().values(UUID.randomUUID(), isPrivate = false)
        inScreen(isFirstFrameDrawn = false, values = values, begins = { it.sheet = OpenSheet("birds"); it.keep("birds", mapOf("page" to listOf(2))) }) { screen, frame ->
            onMain(frame::drawn)
            eventually("it is back", true) { screen.birds()?.isOpen == true }
            assertEquals(mapOf("page" to listOf(2)), onMain { values.composed("birds") })
            assertTrue(onMain { screen.back() })
            eventually("and goes", 0) { screen.covers().size }
            onMain { assertTrue(screen.present("birds")) }
            assertNull("the next one begins anew", onMain { values.composed("birds") })
        }
    }

    @Test
    fun aFeaturesSheetComesBackByItsName() {
        val values = WindowMemory().values(UUID.randomUUID(), isPrivate = false)
        inScreen(values = values) { screen, _ ->
            onMain {
                screen.show(onPage, page)
                assertTrue(screen.present("birds") { asked += "closed" })
                screen.keep()
            }
        }
        assertEquals("its name and nothing else", OpenSheet("birds", ""), values.sheet)
        assertEquals("nobody closed it", emptyList<String>(), asked)
        inScreen(isFirstFrameDrawn = false, values = values) { screen, frame ->
            onMain {
                assertFalse("no field under it", screen.focusField())
                frame.drawn()
            }
            eventually("it is back", true) { screen.birds()?.isOpen == true }
            assertTrue(onMain { screen.back() })
            eventually("and goes", 0) { screen.covers().size }
            onMain { screen.keep() }
        }
        assertNull(values.sheet)
    }

    /** It shows what a profile has, and a window whose store is late does not know its own. */
    @Test
    fun aFeaturesSheetWaitsUntilTheWindowIsKnown() = inScreen(isFirstFrameDrawn = false, arePlacesReady = false, begins = { it.sheet = OpenSheet("birds") }) { screen, frame ->
        onMain(frame::drawn)
        frames(10)
        onMain {
            assertNull("nothing of it is made", screen.birds())
            assertFalse("nor by its name", screen.present("birds"))
            screen.keep()
            screen.arePlacesReady = true
            assertNull("not in the same turn: the window may get another screen in it", screen.birds())
        }
        eventually("it comes", true) { screen.birds()?.isOpen == true }
    }

    /** Nor does another sheet come in its place. */
    @Test
    fun aFeaturesSheetWhoseSubjectHasGoneStaysAway() = inScreen(isFirstFrameDrawn = false, arePlacesReady = false, begins = { it.sheet = OpenSheet("birds") }) { screen, frame ->
        onMain(frame::drawn)
        frames(10)
        onMain {
            hasGone = true
            screen.arePlacesReady = true
        }
        frames(10)
        onMain {
            assertEquals(0, screen.covers().size)
            assertTrue("and holds up nothing", screen.focusField())
        }
    }

    /** More leads to the same places. */
    @Test
    fun thePageSheetWaitsUntilTheWindowIsKnown() = inScreen(isFirstFrameDrawn = false, arePlacesReady = false, begins = { it.sheet = OpenSheet(BrowserScreen.SHEET, "Large") }) { screen, frame ->
        onMain(frame::drawn)
        frames(10)
        assertFalse(onMain { screen.isSheetOpen })
        onMain { screen.arePlacesReady = true }
        eventually("it comes", true) { screen.isSheetOpen }
    }

    /** In a window made anew: whole, as it was opened the first time. */
    @Test
    fun thePageSheetComesBackWithItsMarks() {
        val more = FakeMore()
        inScreen(more = more, arePlacesReady = false, begins = { it.sheet = OpenSheet(BrowserScreen.SHEET, "Large") }) { screen, _ -> comesBackWithItsMarks(screen, more) }
    }

    private fun comesBackWithItsMarks(screen: BrowserScreen, more: FakeMore) {
        val held = ArrayList<(PageMarks?) -> Unit>()
        answersMarks = { held += it }
        onMain {
            screen.show(onPage.copy(isRecordable = true), page)
            screen.arePlacesReady = true
        }
        eventually("they are read", 1) { held.size }
        assertFalse(onMain { screen.isSheetOpen })
        onMain { held.single()(PageMarks(isFavorite = true, isSaved = true)) }
        eventually("it comes", true) { screen.isSheetOpen }
        assertEquals(listOf(true, true), onMain { listOf(more.favorite()?.isOn, more.chip(PageSheetItem.ReadLater)?.isOn) })
    }

    @Test
    fun marksThatComeLateOpenNothingOverTheField() = inScreen(arePlacesReady = false, begins = { it.sheet = OpenSheet(BrowserScreen.SHEET, "Large") }) { screen, _ ->
        val held = ArrayList<(PageMarks?) -> Unit>()
        answersMarks = { held += it }
        onMain {
            screen.show(onPage.copy(isRecordable = true), page)
            screen.arePlacesReady = true
        }
        eventually("they are read", 1) { held.size }
        screen.press(R.id.browserAddress)
        eventually("the field", true) { screen.isFieldFocused }
        onMain { held.single()(PageMarks(isFavorite = true, isSaved = true)) }
        frames(3)
        assertFalse(onMain { screen.isSheetOpen })
    }

    @Test
    fun aSheetThatComesBackLateStaysAwayFromAnOpenField() = inScreen(arePlacesReady = false, begins = { it.sheet = OpenSheet("birds") }) { screen, _ ->
        frames(10)
        screen.press(R.id.browserAddress)
        eventually("the field", true) { screen.isFieldFocused }
        onMain { screen.arePlacesReady = true }
        frames(10)
        assertNull(onMain { screen.birds() })
    }

    /** From another version of Plain. */
    @Test
    fun aNameThatNobodyKnowsOpensNothing() = inScreen(isFirstFrameDrawn = false, begins = { it.sheet = OpenSheet("dinosaurs") }) { screen, frame ->
        onMain(frame::drawn)
        frames(10)
        onMain {
            assertEquals(0, screen.covers().size)
            assertTrue("and holds up nothing", screen.focusField())
            screen.keep()
        }
    }

    // --- The large label ---

    private fun BrowserScreen.label() = (0 until childCount).map(::getChildAt).filterIsInstance<com.plainbrowser.ui.designsystem.LargeLabelPopup>().firstOrNull()?.takeIf { it.isShowing }

    /** Forward lists no page here: a button with a menu shows that instead. */
    private fun holdForward(test: (BrowserScreen) -> Unit) = inScreen(fontScale = 2f) { screen, _ ->
        onMain { screen.show(onPage, page) }
        touch(MotionEvent.ACTION_DOWN, screen.find(R.id.browserForward))
        eventually("its name, large", true) { screen.label() != null }
        test(screen)
        touch(MotionEvent.ACTION_UP, screen.find(R.id.browserForward))
        frames(5)
        onMain {
            assertNull("no label", screen.label())
            assertEquals("the lift opens nothing", 0, screen.covers().size)
        }
        assertEquals("nothing was asked", emptyList<String>(), asked)
        assertEquals("and the window's Back is the page's again", false, covers.lastOrNull())
    }

    @Test
    fun backTakesTheLargeLabelFirst() = holdForward { screen ->
        assertEquals("the window's Back is told of it", listOf(true), covers)
        assertTrue(onMain { screen.back() })
        assertNull(onMain { screen.label() })
    }

    @Test
    fun escapeTakesTheLargeLabelAway() = holdForward { screen ->
        onMain { assertTrue(screen.requestFocus()) }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        eventually("no label", true) { screen.label() == null }
    }

    @Test
    fun aCommandTakesTheLargeLabelAway() = holdForward { screen ->
        assertEquals(0, screen.leftAtTheAnswer())
        assertNull(onMain { screen.label() })
    }

    /** Nothing changes its place under the finger that goes from name to name, until it lifts. */
    @Test
    fun theBarStandsStillUnderTheLargeLabelsFinger() = inScreen(fontScale = 2f) { screen, _ ->
        onMain { screen.show(onPage, page) }
        val back = screen.find(R.id.browserBack)
        val forward = screen.find(R.id.browserForward)
        assertTrue("the control: Forward is there", onMain { forward.isClickable })
        touch(MotionEvent.ACTION_DOWN, forward)
        eventually("its name, large", true) { screen.label() != null }
        touch(MotionEvent.ACTION_MOVE, back)
        frames(5)
        onMain { screen.show(onPage.copy(canGoForward = false), page) }
        frames(20)
        assertTrue("it stays while the finger is down", onMain { forward.isClickable })
        touch(MotionEvent.ACTION_UP, back)
        eventually("the lift was that button's", listOf("back")) { asked.toList() }
        // Not by the limit that frees a forgotten bar after seconds.
        frames(20)
        assertFalse("and now it goes", onMain { forward.isClickable })
    }

    /** The field opens under a resting finger: no label comes over it, neither the one that shows nor one that waits. A window for each: the keyboard leaves in its own time. */
    @Test fun theLargeLabelGivesWayToTheField() = theFieldOpensUnderAFinger(shows = true)
    @Test fun aLabelThatWaitsGivesWayToTheField() = theFieldOpensUnderAFinger(shows = false)

    private fun theFieldOpensUnderAFinger(shows: Boolean) = inScreen(fontScale = 2f) { screen, _ ->
        onMain { screen.show(onPage, page) }
        touch(MotionEvent.ACTION_DOWN, screen.find(R.id.browserForward))
        if (shows) eventually("its name, large", true) { screen.label() != null }
        onMain { screen.focusField() }
        // Longer than a hold.
        frames(90)
        onMain {
            assertNull(screen.label())
            assertTrue(screen.isFieldShown)
        }
        // The keyboard may lie over the button by now, and a test touches no window but its own.
        touch(MotionEvent.ACTION_UP, screen.field)
        frames(10)
        assertEquals("the lift opened nothing", 0, onMain { screen.covers().size })
    }

    /** The page behind it loads on, and each change of it reaches the screen. */
    @Test
    fun aFingerInTheFieldGoesOnWhileThePageChanges() = inScreen(fontScale = 2f) { screen, _ ->
        // The large label is there from an earlier hold.
        onMain { screen.show(onPage, page) }
        touch(MotionEvent.ACTION_DOWN, screen.find(R.id.browserForward))
        eventually("its name, large", true) { screen.label() != null }
        onMain { screen.focusField() }
        touch(MotionEvent.ACTION_UP, screen.field)
        screen.awaitSearch()
        val seen = ArrayList<Int>()
        onMain { screen.field.setOnTouchListener { _, event -> seen += event.actionMasked; false } }
        touch(MotionEvent.ACTION_DOWN, screen.field)
        onMain { screen.show(onPage.copy(condition = PageCondition.Loading), page) }
        touch(MotionEvent.ACTION_UP, screen.field)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), onMain { seen.toList() })
    }

    // --- The bar ---

    /** While the field is open nobody sees the bar: it comes back as it is, and moves nothing. */
    @Test
    fun theBarComesBackFromTheFieldInItsNewShape() = inScreen { screen, _ ->
        onMain { screen.show(onPage.copy(canGoForward = false), page) }
        frames(3)
        val before = onMain { screen.find(R.id.browserAddress).left }
        screen.press(R.id.browserAddress)
        screen.awaitSearch()
        val atOnce = onMain {
            screen.show(onPage, page)
            assertTrue(screen.back())
            screen.find(R.id.browserAddress).left
        }
        frames(60)
        val after = onMain { screen.find(R.id.browserAddress).left }
        assertTrue("the control: Forward pushes the pill", after > before)
        assertEquals("no spring", after, atOnce)
        assertEquals(1f, onMain { screen.find(R.id.browserForward).alpha })
    }

    /** From the start screen, where the pill has neither. */
    @Test
    fun reloadStandsInItsPlaceFromItsFirstFrame() = inScreen { screen, _ ->
        frames(3)
        onMain {
            screen.show(onPage, page)
            screen.find(R.id.browserReload).run { assertTrue("$left to $right", width > 0 && height > 0 && right == (parent as View).width) }
        }
    }

    /** The iPhone's rules: a swipe with no tab only bumps, and the New Tab card stands past the last tab alone. */
    @Test
    fun talkBackIsOfferedWhatASwipeWouldDo() = inScreen { screen, _ ->
        fun offered(state: ChromeState) = onMain {
            screen.show(state, page)
            screen.find(R.id.browserAddress).createAccessibilityNodeInfo().actionList.mapNotNull { it.label?.toString() }.drop(1)
        }
        assertEquals("no tab", emptyList<String>(), offered(ChromeState()))
        assertEquals("no tab here, and others in the list", emptyList<String>(), offered(ChromeState(listCount = 2, hasPrevious = true, hasNext = true)))
        assertEquals("the first of two", listOf("Next Tab"), offered(onPage.copy(hasNext = true)))
        assertEquals("the last of two", listOf("Previous Tab", "New Tab"), offered(onPage.copy(hasPrevious = true)))
    }

    /** The queried action may come late. */
    @Test
    fun aLateReloadWithoutCacheDoesNotReachStop() = inScreen { screen, _ ->
        onMain {
            screen.show(onPage, page)
            screen.show(onPage.copy(condition = PageCondition.Loading), page)
            assertFalse(screen.find(R.id.browserReload).performAccessibilityAction(R.id.pillReloadFromOrigin, null))
        }
        assertEquals(emptyList<String>(), asked)
    }

    /** Android gives each view the insets itself since Android 11: a closed sheet, which takes them for its own, keeps them from nobody. */
    @Test
    fun aClosedSheetKeepsTheInsetsFromNobody() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page) }
        screen.press(R.id.browserMore)
        eventually("the sheet", 1) { screen.covers().size }
        assertTrue(onMain { screen.back() })
        eventually("gone", 0) { screen.covers().size }
        var heard = 0
        onMain {
            screen.addView(View(screen.context).apply { setOnApplyWindowInsetsListener { _, insets -> heard += 1; insets } })
            screen.requestApplyInsets()
        }
        eventually("the view after it hears of them", true) { heard > 0 }
    }

    /** The letters of large text, with marks above and below. */
    @Test
    fun theFieldHasRoomForLargeLetters() = inScreen(fontScale = 2f) { screen, _ ->
        onMain { screen.show(onPage, page) }
        screen.press(R.id.browserAddress)
        for (text in listOf("https://www.example.com/", "بحث عن الطيور", "Ấ Ỗ g")) {
            onMain { screen.field.setText(text) }
            frames(3)
            onMain {
                val field = screen.field
                val room = field.height - field.compoundPaddingTop - field.compoundPaddingBottom
                assertTrue("$text: ${field.layout.height} in $room", field.layout.height <= room)
                assertTrue(field.height >= 48 * field.resources.displayMetrics.density)
            }
        }
    }

    @Test
    fun aReplacedScreenAnswersWhoWaits() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page) }
        screen.press(R.id.browserMore)
        eventually("the sheet", 1) { screen.covers().size }
        frames(5)
        onMain {
            var isAnswered = false
            screen.clear { isAnswered = true }
            assertFalse("the sheet is on its way out", isAnswered)
            screen.replaced()
            assertTrue(isAnswered)
        }
    }

    // --- The menus of a long press ---

    private fun View.words(): List<String> = when (this) {
        is TextView -> if (isShown && text.isNotEmpty()) listOf("$text") else emptyList()
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).words() }
        else -> emptyList()
    }

    private fun View.withText(text: String): View? = when (this) {
        is TextView -> takeIf { "${it.text}" == text && it.isShown }
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).withText(text) }
        else -> null
    }

    /** The menu's words in the order they are seen; empty without one. On the main thread, where [eventually] looks. */
    private fun BrowserScreen.menu(): List<String> = (0 until childCount).map(::getChildAt).filterIsInstance<PlainMenu>().firstOrNull()?.takeIf { it.isOpen }?.words().orEmpty()

    private var downAt = 0L

    private fun touch(action: Int, on: View) {
        val (x, y) = onMain { IntArray(2).also(on::getLocationOnScreen).let { it[0] + on.width / 2f to it[1] + on.height / 2f } }
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downAt = now
        val event = MotionEvent.obtain(downAt, now, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        instrumentation.sendPointerSync(event)
        event.recycle()
    }

    @Test
    fun aLongPressOnBackListsItsPagesTheNearestLowest() = inScreen { screen, _ ->
        onMain {
            screen.show(onPage, page, HistoryReach(back = true))
            assertFalse("Forward has no page of its own", screen.find(R.id.browserForward).isLongClickable)
            assertTrue(screen.find(R.id.browserBack).performLongClick())
        }
        eventually("title over site, and a page without a title by its site", listOf("en.example.org", "Second", "example.com")) { screen.menu() }
        assertEquals(listOf(true), covers)
        frames(30)
        onMain {
            val (row, back) = listOf(screen.withText("Second")!!, screen.find(R.id.browserBack)).map { view -> IntArray(2).also(view::getLocationInWindow)[1].let { it..it + view.height } }
            assertTrue("its foot is the button's: $row, Back $back", row.last <= back.last && back.last - row.last < screen.height / 10)
        }
        assertTrue(onMain { screen.back() })
        eventually("Back closes it", emptyList<String>()) { screen.menu() }
        eventually("the window hears of both", listOf(true, false)) { covers.toList() }
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun aLongPressOnMoreOpensTheTabsMenu() = inScreen { screen, _ ->
        for ((title, says) in listOf("Next Tab" to "next", "Show All Tabs" to "all", "New Tab" to "new", "Close Tab" to "close")) {
            onMain {
                screen.show(onPage.copy(listCount = 3, others = 2, hasNext = true), page)
                assertTrue(screen.find(R.id.browserMore).performLongClick())
            }
            eventually("the rows", listOf("New Tab", "Previous Tab", "Next Tab", "Show All Tabs", "Close Tab")) { screen.menu() }
            onMain { screen.withText(title)!!.let { row -> generateSequence<View>(row) { it.parent as? View }.first { it.isClickable }.performClick() } }
            eventually(title, listOf(says)) { asked.toList() }
            eventually("and the menu is gone", emptyList<String>()) { screen.menu() }
            asked.clear()
        }
        // A start screen has More too, and its long press.
        onMain {
            screen.show(ChromeState(), PillPage())
            assertTrue(screen.find(R.id.browserMore).isLongClickable)
        }
    }

    @Test
    fun theFingerThatOpenedTheListLiftsOnAPage() = inScreen { screen, _ ->
        onMain { screen.show(onPage, page, HistoryReach(back = true)) }
        touch(MotionEvent.ACTION_DOWN, screen.find(R.id.browserBack))
        eventually("the list is open", true) { "Second" in screen.menu() }
        frames(30)
        touch(MotionEvent.ACTION_MOVE, onMain { screen.withText("Second")!! })
        touch(MotionEvent.ACTION_UP, onMain { screen.withText("Second")!! })
        eventually("that page, and Back itself was not pressed", listOf("step -1")) { asked.toList() }
    }

    @Test
    fun aListWithoutAPageOpensNothing() = inScreen { screen, _ ->
        behind = emptyList()
        onMain {
            screen.show(onPage, page, HistoryReach(back = true))
            screen.find(R.id.browserBack).performLongClick()
        }
        frames(5)
        assertEquals(emptyList<String>(), onMain { screen.menu() })
        assertEquals(emptyList<Boolean>(), covers)
        // And the bar waits for no menu.
        onMain { screen.show(onPage.copy(canGoForward = false), page) }
        // By itself the bar waits no longer than its limit, which would hide a hold here.
        frames(60)
        assertFalse("Forward leaves at once", onMain { screen.find(R.id.browserForward).isClickable })
    }

    @Test
    fun aNarrowBarWithNowhereBackHasForwardInItsPlace() = inScreen(width = 375) { screen, _ ->
        onMain { screen.show(onPage.copy(canGoBack = false, canGoForward = true), page) }
        eventually("Forward alone", listOf(false, true)) { listOf(R.id.browserBack, R.id.browserForward).map { id -> screen.findViewById<View>(id)?.let { it.visibility == View.VISIBLE } == true } }
    }

    @Test
    fun aNarrowBarsBackHasThePagesForwardToo() = inScreen(width = 360) { screen, _ ->
        onMain {
            screen.show(onPage, page, HistoryReach(back = true, forward = true))
            screen.find(R.id.browserBack).performLongClick()
        }
        eventually("forward above, under its own word", listOf("Forward", "Fourth", "example.com", "en.example.org", "Second", "example.com")) { screen.menu() }
    }

    private val darkened = onPage.copy(isWebPage = true, pageAppearance = PageAppearance.Dark, pageAppearanceIsOwn = true)
    private val ownDark = SiteFacts(appearance = SiteAppearance(PageAppearance.Dark, isOwn = true))

    @Test
    fun pageAppearancesTapOpensItsChoices() = inScreen(more = FakeMore(builds = setOf(SiteSettingsItem.Appearance))) { screen, _ ->
        val glyph = onMain {
            screen.show(darkened, page, site = ownDark)
            screen.find(R.id.browserPageAppearance).also { it.performClick() }
        }
        eventually("its choices under whose it is", listOf("Page Appearance · This Site", "Dark", "Light sites turn dark", "Light", "Dark sites turn light", "Off", "As the site made it", "Use for All Sites")) { screen.menu() }
        frames(30)
        val row = onMain { screen.withText("Light")!! }
        touch(MotionEvent.ACTION_DOWN, row)
        touch(MotionEvent.ACTION_UP, row)
        eventually("asked for this site", listOf("Appearance(pick=Light)")) { asked.toList() }
        eventually("closed", emptyList<String>()) { screen.menu() }
        // Another site by the time of the choice: that one was not meant.
        onMain { glyph.performClick() }
        eventually("open again", true) { screen.menu().isNotEmpty() }
        frames(30)
        val off = onMain {
            screen.show(darkened, PillPage("https://elsewhere.example/"), site = ownDark)
            screen.withText("Off")!!
        }
        touch(MotionEvent.ACTION_DOWN, off)
        touch(MotionEvent.ACTION_UP, off)
        eventually("closed", emptyList<String>()) { screen.menu() }
        assertEquals(listOf("Appearance(pick=Light)"), asked)
        // The same site, but the window has another profile by then.
        onMain { screen.show(darkened, page, site = ownDark); glyph.performClick() }
        eventually("open once more", true) { screen.menu().isNotEmpty() }
        frames(30)
        profile = UUID.randomUUID()
        val last = onMain { screen.withText("Off")!! }
        touch(MotionEvent.ACTION_DOWN, last)
        touch(MotionEvent.ACTION_UP, last)
        eventually("closed", emptyList<String>()) { screen.menu() }
        assertEquals(listOf("Appearance(pick=Light)"), asked)
    }

    @Test
    fun reloadsLongPressIsReloadWithoutCacheAndStopHasNone() = inScreen { screen, _ ->
        val reload = onMain {
            screen.show(onPage, page)
            screen.find(R.id.browserReload).also { assertTrue(it.performLongClick()) }
        }
        eventually("its one choice", listOf("Reload Without Cache", "Fresh from the site")) { screen.menu() }
        frames(30)
        val row = onMain { screen.withText("Reload Without Cache")!! }
        touch(MotionEvent.ACTION_DOWN, row)
        touch(MotionEvent.ACTION_UP, row)
        eventually("asked", listOf("fresh")) { asked.toList() }
        eventually("closed", emptyList<String>()) { screen.menu() }
        onMain {
            assertTrue("TalkBack has it without a long press", reload.createAccessibilityNodeInfo().actionList.any { "${it.label}" == "Reload Without Cache" })
            assertTrue(reload.performAccessibilityAction(R.id.pillReloadFromOrigin, null))
        }
        assertEquals(listOf("fresh", "fresh"), asked)
        onMain { screen.show(onPage.copy(condition = PageCondition.Loading), page) }
        eventually("Stop", "Stop") { "${reload.contentDescription}" }
        onMain { assertFalse(reload.isLongClickable) }
    }

    // --- Find on Page ---

    private fun BrowserScreen.opensFind(more: FakeMore) {
        press(R.id.browserMore)
        eventually("the sheet", true) { isSheetOpen }
        onMain { more.actions.chosen(PageSheetItem.Find) }
        eventually("Find has the keys, and the page's bar is away", listOf<Any?>(true, true, false)) { listOf(isFindOpen, findViewById<View>(R.id.findField)?.isFocused, find(R.id.browserAddress).isShown) }
    }

    private fun onFind(edge: Edge = Edge(32, 0, 24, 30), width: Int? = null, fontScale: Float = 1f, isPrivate: Boolean = false, test: (BrowserScreen, FakeMore) -> Unit) {
        val more = FakeMore()
        inScreen(edge, width = width, fontScale = fontScale, isPrivate = isPrivate, more = more) { screen, _ ->
            onMain { screen.show(onPage, page) }
            screen.opensFind(more)
            test(screen, more)
        }
    }

    private val BrowserScreen.words get() = find(R.id.findField) as EditText
    private val BrowserScreen.matches get() = "${(find(R.id.findCount) as TextView).text}"
    private fun answers(at: Int, of: Int, isFinished: Boolean = true) = onMain { searched.answered(at, of, isFinished) }

    /** All of the page's bar: shown, whole, and a tap opens the search. */
    private fun BrowserScreen.hasItsBar(after: String) {
        eventually("$after: Find is gone, and the page's bar is back", listOf(false, View.GONE, true, 1f)) {
            listOf(isFindOpen, find(R.id.findBar).visibility, find(R.id.browserAddress).isShown, glassIn(find(R.id.browserAddress)).first().ink)
        }
        press(R.id.browserAddress)
        eventually("$after: it takes a tap", true) { isFieldShown }
        onMain { assertTrue(back()) }
        eventually("$after: and closes", true) { find(R.id.browserAddress).isShown && !isFieldShown }
    }

    @Test fun findSeeksAsOneTypesAndGoesOn() = onFind { screen, more ->
        onMain { assertFalse("nothing to go to", screen.find(R.id.findNext).isEnabled || screen.find(R.id.findPrevious).isEnabled) }
        onMain { screen.words.setText("pap") }
        answers(0, 12, isFinished = false)
        assertEquals("a count that is not over", "", onMain { screen.matches })
        answers(0, 12)
        assertEquals("1 of 12", onMain { screen.matches })
        onMain { screen.words.append("er") }
        assertEquals("the count of before stays until the next", "1 of 12", onMain { screen.matches })
        answers(1, 3)
        assertEquals("2 of 3", onMain { screen.matches })
        screen.press(R.id.findNext)
        screen.press(R.id.findPrevious)
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
        assertEquals(listOf("seek pap", "seek paper", "onwards", "backwards", "onwards"), onMain { asked.toList() })
        onMain { assertTrue("the field keeps the keys", screen.words.isFocused); screen.words.setText("papyrus") }
        answers(0, 0)
        assertEquals("a first nothing is asked for again, and not said", "2 of 3", onMain { screen.matches })
        answers(0, 0)
        assertEquals("No matches", onMain { screen.matches })
        onMain { assertFalse(screen.find(R.id.findNext).isEnabled) }
        onMain { screen.words.setText("pulp") }
        assertEquals("that these are not there is not known yet", "", onMain { screen.matches })
        answers(0, 1)
        onMain { screen.words.setText("") }
        answers(0, 3)
        assertEquals("an answer that comes late", "", onMain { screen.matches })
        onMain { screen.words.setText("paper") }
        screen.press(R.id.findClose)
        assertEquals("the marks go at once", "clear", onMain { asked.last() })
        screen.hasItsBar("Close")
        onMain { asked.clear() }
        screen.opensFind(more)
        onMain {
            assertTrue("the cross too", screen.find(R.id.findClear).isShown)
            assertEquals("the words of before, and one goes on at their end", "paper" to (5 to 5), "${screen.words.text}" to (screen.words.selectionStart to screen.words.selectionEnd))
            assertEquals("", screen.matches)
        }
        eventually("they are sought without a keyboard too", listOf("seek paper")) { asked.toList() }
        answers(0, 80)
        assertEquals("1 of 80", onMain { screen.matches })
    }

    @Test fun anotherPageHasNoWordsOfBefore() = onFind { screen, more ->
        onMain { screen.words.setText("paper"); searched.pageHasGone(); screen.show(onPage, PillPage("https://example.org/next")) }
        screen.hasItsBar("another document")
        screen.opensFind(more)
        assertEquals("", onMain { "${screen.words.text}" })
    }

    @Test fun privateForgetsWhatWasSought() = onFind(isPrivate = true) { screen, more ->
        onMain {
            assertTrue("the keyboard learns nothing", screen.words.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
            screen.words.setText("secret")
        }
        screen.press(R.id.findClose)
        screen.hasItsBar("Close")
        assertEquals("nor does the view hold it", "", onMain { "${screen.words.text}" })
        screen.opensFind(more)
        assertEquals("", onMain { "${screen.words.text}" })
    }

    @Test fun everyWayOutBringsThePagesBarBack() = onFind { screen, more ->
        val ways = listOf<Pair<String, (BrowserScreen) -> Unit>>(
            "Back" to { assertTrue(it.back()) }, "another tab" to { it.endFind() }, "another document" to { searched.pageHasGone() },
            "the gallery" to { it.isUnderGallery = true; it.isUnderGallery = false }, "a command from outside" to { it.clear {} },
            "the search" to { assertTrue(it.focusField()); assertTrue(it.back()) },
        )
        for ((name, way) in ways) {
            onMain { way(screen) }
            screen.hasItsBar(name)
            // And before the bar has come.
            screen.press(R.id.browserMore)
            eventually("the sheet", true) { screen.isSheetOpen }
            onMain { more.actions.chosen(PageSheetItem.Find) }
            eventually("it begins to come", true) { screen.isFindOpen }
            onMain { way(screen) }
            screen.hasItsBar("$name in the middle")
            screen.opensFind(more)
        }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        screen.hasItsBar("Escape")
    }

    @Test fun theSameWordsPastedOverThemselvesAreNoOtherSearch() = onFind { screen, _ ->
        onMain { screen.words.setText("papyrus") }
        answers(0, 0)
        answers(0, 0)
        onMain { asked.clear(); screen.words.setText("papyrus") }
        assertEquals("No matches" to emptyList<String>(), onMain { screen.matches to asked.toList() })
    }

    /** The cross is there with the words. It takes them, their count and their marks, and the field keeps the keys. */
    @Test fun theCrossEmptiesTheField() = onFind { screen, _ ->
        fun isThere() = onMain { screen.find(R.id.findClear).isShown }
        assertFalse(isThere())
        onMain { screen.words.setText("paper") }
        answers(0, 12)
        assertTrue(isThere())
        screen.press(R.id.findClear)
        onMain {
            assertEquals("" to "", "${screen.words.text}" to screen.matches)
            assertEquals("the marks go too", "clear", asked.last())
            assertTrue(screen.isFindOpen && screen.words.isFocused)
        }
        assertFalse(isThere())
    }

    @Test fun theCountAndTheCrossGoWithTheKeyboard() {
        val edge = Edge(32, 0, 24, 30)
        onFind(edge) { screen, _ ->
            fun shown() = listOf(R.id.findCount, R.id.findClear).map { screen.find(it).visibility == View.VISIBLE }
            onMain { screen.words.setText("paper") }
            answers(0, 80)
            eventually("with keys of its own a phone has no keyboard", listOf(true, true)) { shown() }
            val narrow = onMain { screen.words.width }
            for ((high, floats) in listOf(300 to false, 0 to true, 0 to false, 300 to false)) {
                edge.keyboard = high
                edge.hasFloatingKeyboard = floats
                onMain { screen.requestApplyInsets() }
                val isThere = high > 0 || floats
                eventually("$high, floating $floats", listOf(isThere, isThere, !isThere)) { shown() + (screen.words.width > narrow) }
            }
            assertEquals("the words stay", "paper", onMain { "${screen.words.text}" })
        }
    }

    /** The system's own bar on the iPhone, measured there: three pieces of glass, in dp from the window's sides. */
    @Test fun findHasTheIPhonesPlaces() = onFind { screen, _ ->
        onMain { screen.words.setText("paper") }
        answers(0, 80)
        frames(3)
        onMain {
            val density = screen.resources.displayMetrics.density
            val bar = screen.find(R.id.findBar)
            val wide = bar.width / density
            val pieces = glassIn(bar).single().shapes.map { listOf(it.left, it.right, it.height()).map { side -> (side / density).roundToInt() } }
            assertEquals(listOf(listOf(16, 64, 48), listOf(72, (wide - 104).roundToInt(), 48), listOf((wide - 96).roundToInt(), (wide - 16).roundToInt(), 48)), pieces)
            assertEquals("the count ends before the cross", wide - 104 - 37, screen.find(R.id.findCount).right / density, 1f)
        }
    }

    @Test fun backKnowsFindAndEachOpeningIsAnother() = onFind { screen, more ->
        val first = onMain { screen.backState(BackState()).find }
        assertNotNull(first)
        onMain { assertTrue(screen.back()); assertNull(screen.backState(BackState()).find) }
        screen.hasItsBar("Back")
        screen.opensFind(more)
        onMain { assertFalse(first == screen.backState(BackState()).find) }
    }

    @Test fun findGoesTheOtherWayRound() = onFind { screen, _ ->
        onMain { screen.layoutDirection = View.LAYOUT_DIRECTION_RTL; screen.words.setText("paper") }
        answers(0, 3)
        frames(3)
        onMain {
            val order = listOf(R.id.findNext, R.id.findPrevious, R.id.findClear, R.id.findField, R.id.findClose).map { screen.find(it).left }
            assertEquals(order.sorted(), order)
            assertTrue("the count ends the field", screen.find(R.id.findCount).run { left > screen.find(R.id.findClear).left && right <= screen.words.left })
        }
    }

    @Test fun findStandsOnTheKeyboardAndThePageEndsOverIt() {
        val edge = Edge(32, 0, 24, 30)
        onFind(edge) { screen, _ ->
            val density = screen.resources.displayMetrics.density
            fun under(view: View) = ((screen.height - view.bottom) / density).roundToInt()
            val rest = onMain { under(screen.find(R.id.findBar)) }
            assertEquals("where the page's bar was", onMain { under(screen.find(R.id.browserAddress).parent as View) }, rest)
            val page = onMain { screen.pages.height }
            edge.keyboard = 300
            onMain { screen.requestApplyInsets() }
            eventually("twelve over the keyboard", 312) { under(screen.find(R.id.findBar)) }
            // The phone's own keyboard may still rise, and the page waits for its end.
            eventually("the page ends over the bar", 8) { ((screen.find(R.id.findBar).top - screen.pages.bottom) / density).roundToInt() }
            assertTrue(onMain { screen.pages.height < page })
            edge.keyboard = 0
            onMain { screen.requestApplyInsets() }
            eventually("down again", rest to page) { under(screen.find(R.id.findBar)) to screen.pages.height }
            edge.keyboard = 300
            onMain { screen.requestApplyInsets() }
            eventually("up", true) { screen.pages.height < page }
            screen.press(R.id.findClose)
            eventually("the page has its room back, whatever the keyboard does", page) { screen.pages.height }
        }
    }

    /** The count gives way before the words do, and every button keeps a finger's room. */
    @Test fun findFitsANarrowWindowWithLargeText() = onFind(width = 320, fontScale = 2f) { screen, _ ->
        onMain { screen.words.setText("paper") }
        answers(1233, 5678)
        frames(3)
        onMain {
            val density = screen.resources.displayMetrics.density
            val bar = screen.find(R.id.findBar)
            val buttons = listOf(R.id.findClose, R.id.findClear, R.id.findPrevious, R.id.findNext).map { screen.find(it) }
            for (button in buttons) assertTrue("$button", button.width >= 48 * density - 1 && button.height >= 48 * density - 1)
            for ((one, other) in buttons.zipWithNext()) assertTrue("no finger takes two", one.right <= other.left)
            assertTrue("$bar", buttons.last().right <= bar.width)
            assertEquals(View.INVISIBLE, screen.find(R.id.findCount).visibility)
            assertEquals("the words end where Clear begins", buttons[1].left, screen.words.right)
            assertTrue("${screen.words.width / density}", screen.words.width >= 72 * density - 1)
        }
    }

    @Test fun theFindBarByDayAndNight() {
        for ((name, isPrivate, scale) in listOf(Triple("day", false, 1f), Triple("private", true, 1f), Triple("large", false, 1.5f))) {
            onFind(isPrivate = isPrivate, fontScale = scale) { screen, _ ->
                onMain { screen.words.setText("paper") }
                answers(2, 12)
                frames(30)
                (screen.context.activity()).picture().keep("find-$name")
            }
        }
    }

    private tailrec fun Context.activity(): ComponentActivity = this as? ComponentActivity ?: (this as ContextWrapper).baseContext.activity()
}
