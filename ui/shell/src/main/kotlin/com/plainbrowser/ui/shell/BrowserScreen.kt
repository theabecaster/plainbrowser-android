package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewStructure
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.BackPages
import com.plainbrowser.core.browsercore.BackState
import com.plainbrowser.core.browsercore.BarButtonKind
import com.plainbrowser.core.browsercore.BottomInset
import com.plainbrowser.core.browsercore.ChromeGeometry
import com.plainbrowser.core.browsercore.ChromeRest
import com.plainbrowser.core.browsercore.ChromeRevealReason
import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.ControlRules
import com.plainbrowser.core.browsercore.ControlVisibility
import com.plainbrowser.core.browsercore.DuoLayout
import com.plainbrowser.core.browsercore.FieldText
import com.plainbrowser.core.browsercore.FirstFrame
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.HeldPage
import com.plainbrowser.core.browsercore.HeldSearch
import com.plainbrowser.core.browsercore.HistoryMenus
import com.plainbrowser.core.browsercore.HistoryReach
import com.plainbrowser.core.browsercore.HistoryRow
import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.core.browsercore.InlineCompletion
import com.plainbrowser.core.browsercore.KeyHandOff
import com.plainbrowser.core.browsercore.LaunchKeyboardHolds
import com.plainbrowser.core.browsercore.LayoutFold
import com.plainbrowser.core.browsercore.OpenSheet
import com.plainbrowser.core.browsercore.OwedKeyboard
import com.plainbrowser.core.browsercore.PageCondition
import com.plainbrowser.core.browsercore.PageFoot
import com.plainbrowser.core.browsercore.PageGround
import com.plainbrowser.core.browsercore.PageMarks
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.PageSheetActions
import com.plainbrowser.core.browsercore.PageSheetFacts
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.PageSheetModel
import com.plainbrowser.core.browsercore.PillPage
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.SearchSheetGeometry
import com.plainbrowser.core.browsercore.SiteChoice
import com.plainbrowser.core.browsercore.SiteFacts
import com.plainbrowser.core.browsercore.StartMaking
import com.plainbrowser.core.browsercore.StatusSigns
import com.plainbrowser.core.browsercore.WindowFacts
import com.plainbrowser.core.browsercore.WindowValues
import com.plainbrowser.core.browsercore.messagesButton
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.OpenIntervals
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.Found
import com.plainbrowser.engine.web.PageFind
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.BarButton
import com.plainbrowser.ui.designsystem.Cover
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.designsystem.LargeLabelPopup
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Paper
import com.plainbrowser.ui.designsystem.PaperToastView
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetForm
import com.plainbrowser.ui.designsystem.SheetPages
import com.plainbrowser.ui.designsystem.SheetStop
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.Toast
import com.plainbrowser.ui.designsystem.ToastQueue
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.atTheBottom
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.followPhonesLook
import com.plainbrowser.ui.designsystem.isPrivateLook
import com.plainbrowser.ui.designsystem.moveOrCrossfade
import com.plainbrowser.ui.designsystem.opensMenusIn
import com.plainbrowser.ui.designsystem.setTextStyle
import java.util.EnumSet
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlinx.coroutines.flow.MutableStateFlow

/** What the person asks for in the bar. The window does it. */
interface BrowserActions {
    /** False: it is neither an address nor words to search for, and the field stays as it is. */
    fun goTo(text: String): Boolean
    fun back()
    fun forward()
    fun reload()
    fun reloadFromOrigin()
    fun stop()
    fun previousTab()
    fun nextTab()
    /** With its field open. */
    fun newTab()
    fun showAllTabs()
    fun reopenClosedTab()
    /** A closed tab can come back now: another window may have taken the last one since the bar was drawn. */
    val canReopen: Boolean
    /** What the tabs menu can close, as it opens. Null: there is no tab. */
    fun closes(): TabCloses?

    /** The page's address, for others: without what follows a person from site to site. */
    fun copy(address: String)

    /** Something was chosen in Site Settings. It is kept for [of], and never for the page that is on screen by the time it is written. @return what it does to that page, for when the sheet has gone */
    fun site(choice: SiteChoice, of: PageOrigin): (() -> Unit)?

    /** Takes hold of the page on screen, which has this [address]. */
    fun held(address: String): HeldPage

    /** Whose window it is. */
    val profile: ProfileID? get() = null

    /** To another app. */
    fun share(page: HeldPage)

    /** What the storage says of [page], to [then] on the main thread. Null: that is not known, and nobody may act on a guess. */
    fun marks(page: HeldPage, then: (PageMarks?) -> Unit)

    /** Saves it at once. @return what the person feels of it, for when the sheet has gone */
    fun setFavorite(page: HeldPage, isOne: Boolean): () -> Unit
    /** The same for the reading list. */
    fun setSaved(page: HeldPage, isOne: Boolean): () -> Unit

    /** The pages that the one on screen can go back or forward to, nearest first. It may be fewer than there are, or none. */
    fun history(forward: Boolean): List<PageStep>

    /** Begins Find on Page in the page on screen, as [com.plainbrowser.engine.web.EngineTab.find]. Null: nothing there can be searched. */
    fun find(found: (Found?) -> Unit, ended: () -> Unit): PageFind? = null
}

/**
 * What closes from the tab on screen. A tab that comes after this was made stays.
 *
 * @property others how many [theOthers] closes
 */
class TabCloses(val others: Int, val everyOne: Int, val tab: () -> Unit, val theOthers: () -> Unit, val all: () -> Unit)

/**
 * A page of the history, as a long press on Back or Forward lists it.
 *
 * @param open goes there. It may open nothing, where the history has changed since; the bar says nothing of that.
 */
class PageStep(val title: String, val address: String, val offset: Int, val open: () -> Unit)

/**
 * What a browser window shows (docs/plan/03, 2.1): the page, over it the phone's bar, and what opens from that. It is made anew when the window changes its mode.
 * [keep] writes what it shows into [values], and a new one begins with that.
 *
 * Until its step a wide window has the same bar (P3-25), and its search is the phone's.
 *
 * Android saves nothing of it: a view with an id would hand its text over without asking Plain (docs/plan/01, 2.3).
 *
 * @param context has the look of the window's mode
 * @param folds what was last known of the window's folds; [folds] tells what changes
 * @param more the sheet behind More
 * @param features the sheets that [present] opens
 */
@SuppressLint("ViewConstructor")
class BrowserScreen(
    context: Context, private val values: WindowValues, private val firstFrame: FirstFrame, private val keys: KeyHandOff, private val actions: BrowserActions,
    folds: List<LayoutFold> = emptyList(), private val more: MoreSheet, private val features: FeatureSheets = FeatureSheets { null },
) : FrameLayout(context), ClearableScreen {
    private val density = resources.displayMetrics.density
    private val bar = PhoneBarView(context)
    private val reader = WindowReader(density, folds, ::requestLayout)
    private var room = Room(WindowFacts(), density)
    private var insets = Edges()
    /** What the keyboard takes of the window's end, in pixels. */
    private var keyboard = 0
    /** Also where it floats, and takes no room. */
    private var hasKeyboard = false
    /** What the search's rows end over. */
    private var underRows = 0

    /** Where the engine puts the page. */
    val pages = PageArea(context)

    /** The page's ground beside and under the bar: a page knows nothing of a bar, so it ends above it (docs/plan/02, 2.6). */
    private val foot = View(context).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    private val arrow = PullArrow(context)
    private val puller: PagePuller = PagePuller(pages, arrow, object : PagePuller.Room {
        override val mayReload get() = rules.pullToRefresh
        override val ground get() = stripColor ?: Paper.flat(look)
        override fun reload() { followed?.reloadAtTop() }
    })

    private val travel: BarTravel = BarTravel(bar, pages, object : BarTravel.Room {
        override fun size(rest: ChromeRest) {
            // The window's own pass gives the page its place right after.
            if (isMeasuring) return
            if (!isDrawing) return sizePages()
            val _ = post {
                sizePages()
                // A bar that still moves says it at its rest.
                if (travel.isAtRest) pages.standsAnew()
            }
        }
        override fun moved() {
            pages.barMoves()
            if (!travel.isWhole) hideSuggestion()
        }
        override fun stands() = pages.standsAnew()
        override fun askFoot(covered: Int, then: (PageFoot) -> Unit) { followed?.askFoot(covered) { if (!hasCover) then(it) } }
    }, puller)

    /** For tests. */
    internal val barTravel get() = travel

    private val edge: BarEdge = BarEdge(context, object : BarEdge.Target {
        override fun at(x: Float, y: Float): (() -> Unit)? = when {
            travel.progress <= 0 || hasCover -> null
            // On its way off the screen too, as long as it is seen there.
            bar.isPillAt(x - bar.left, y - bar.top) -> ::tapPill
            travel.rest == ChromeRest.Hidden && y >= travel.geometry.hiddenTop * density -> ({ travel.reveal(ChromeRevealReason.EdgeTap) })
            else -> null
        }
    })

    /** A question comes up over the page: the bar says whose it is. */
    internal fun isAsked() = travel.reveal(ChromeRevealReason.Alert)

    /** A bar that is small comes back first, and the next tap edits. One that is on its way back takes the tap for that one. */
    private fun tapPill() {
        if (!travel.isWhole) return travel.reveal(ChromeRevealReason.EdgeTap)
        firstFrame.after {
            // A sheet that comes back late would lie over what they type now.
            waiting = null
            openField()
        }
    }

    /**
     * The tab whose page is on the screen. Another one comes with the whole bar.
     *
     * @param isLocked the page is gone for the locked screen only: the bar stays as it is, and the same page finds it so unless a load began meanwhile
     */
    fun follow(tab: EngineTab?, isLocked: Boolean = false) {
        leavesPage()
        val before = lockedOver
        lockedOver = if (isLocked) before ?: followed?.let { it to it.loadsBegun } else null
        followed = tab
        tab?.scrolls = travel
        when {
            isLocked -> travel.left(isSeen = false)
            tab != null && before == tab to tab.loadsBegun -> travel.returns()
            else -> travel.follows()
        }
    }
    private var followed: EngineTab? = null
    private var lockedOver: Pair<EngineTab, Int>? = null

    /** Another window may have the tab by now, and hears its page itself. */
    private fun leavesPage() { followed?.run { if (scrolls === travel) scrolls = null } }

    private var isMeasuring = false
    private var isDrawing = false
    override fun dispatchDraw(canvas: Canvas) {
        isDrawing = true
        super.dispatchDraw(canvas)
        isDrawing = false
    }

    /** In this frame, and of the page alone: a layout of the window would measure all of it in the middle of a scroll. */
    private fun sizePages() {
        val whole = height
        if (whole == 0) return
        val high = pagesHeight
        (pages.layoutParams as LayoutParams).setMargins(insets.left, insets.top, insets.right, whole - insets.top - high)
        pages.belowPages = belowPages(whole)
        pages.covered = covered
        pages.measure(MeasureSpec.makeMeasureSpec(pages.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY))
        pages.layout(pages.left, pages.top, pages.right, pages.top + high)
        redrawLight()
    }

    /** It ends where the pages begin, and they have a new place. */
    private fun redrawLight() { if (startLight.visibility == VISIBLE) startLight.invalidate() }

    /** What the signs of the status bar stand on: it belongs to the page, which begins under it. */
    private val strip = View(context).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val startLight = StartLightAround(context, pages)
    private var look = Look.of(context)
    private var phonesLook = Look.ofPhone(context)

    private var state = ChromeState(isPrivate = context.isPrivateLook)
    private var page = PillPage(isPrivate = context.isPrivateLook)
    private var reach = HistoryReach()
    private var site = SiteFacts()

    private data class Edges(val top: Int = 0, val left: Int = 0, val right: Int = 0, val bottom: BottomInset = BottomInset(0.0, 0.0, 0.0, 0.0))

    private var isPageDark = false

    private val signs = StatusSigns()
    /** The signs of the status bar have something dark behind them, or no more. Whoever sets it hears at once how it is. */
    var signsChanged
        get() = signs.changed
        set(value) { signs.changed = value }

    private val footSigns = StatusSigns()
    /** The same for the phone's buttons, or its line, at the lower edge. */
    var footSignsChanged
        get() = footSigns.changed
        set(value) { footSigns.changed = value }

    /** The strip's colour. Null: the window's own ground is seen. */
    private var stripColor: Int? = null

    private fun showSigns() {
        signs.over(stripColor ?: Paper.flat(look), Palette.sheetDim[phonesLook], Palette.sheetScrim[look])
        // A sheet and the search have their own paper down there.
        Paper.flat(look).let { footSigns.over(stripColor ?: it, sheetVeil = it, fieldVeil = it) }
        signsVeiled()
    }

    /** In each frame that a sheet, the field or a held row's menu moves. */
    private fun signsVeiled() {
        val sheet = sheetNow?.dimming ?: 0f
        val field = search?.dimming ?: 0f
        signs.veiled(sheet, field, menu = if (lazyMenu.isInitialized()) lazyMenu.value.dimming else 0f)
        footSigns.veiled(sheet, field)
    }

    /**
     * The page's own ground, from which the bar's glass takes its light (docs/plan/03, SH-163), and the strip under the status bar its colour.
     *
     * @param color null: it is not told yet, and the glass stays as it is
     * @param isOfPageBefore the strip stays too: the next page of the same tab is on its way
     */
    fun ground(color: Int?, isOfPageBefore: Boolean = true) {
        if (color != null || !isOfPageBefore) {
            stripColor = color
            strip.background = color?.let(::ColorDrawable)
            foot.background = color?.let(::ColorDrawable)
            showSigns()
        }
        val isDark = PageGround.isDark(color ?: return)
        if (isDark == isPageDark) return
        isPageDark = isDark
        apply()
    }

    /** How much of the page is there, from 0 to 1. */
    fun progress(value: Double) = bar.pill.progress(value)

    /** Runs as the sheet, a menu, the large label or the field opens and once it is gone: the window's Back changes with it ([backState]). */
    var coverChanged: ((isCovered: Boolean) -> Unit)? = null

    private val lazySheet = lazy {
        val isFitted = more.stops == listOf(SheetStop.Fitted)
        PlainSheet(
            context, more.content(context, SHEET, pageSheet, SheetTaps()), more.stops, context.getString(Words.string.s_more_d47d7cb0), if (isFitted) SheetForm.Floating else SheetForm.Edge,
        ).also {
            // A sheet with stops of its own is a card there.
            if (isFitted) it.anchor = ::placeOfMore
            join(it) {
                val act = afterSheet
                afterSheet = null
                act?.invoke()
            }
        }
    }
    private val sheet by lazySheet

    /** A feature's sheet, from [present] until it is gone. */
    private class Feature(val name: String, val sheet: PlainSheet, private val pages: SheetPages?) {
        /** The screens over its first one, while there are any. */
        val deeper get() = pages?.takeIf { it.depth > 0 }
        /** Goes up with every other screen on top. */
        var moves = 0L
        /** What was chosen in it, which it leaves for. */
        var then: (() -> Unit)? = null
    }
    private var feature: Feature? = null

    /** The sheet that lies over the page, if one does: there is never a second one. */
    private val sheetNow get() = feature?.sheet ?: if (lazySheet.isInitialized()) sheet else null

    private fun join(sheet: PlainSheet, closed: () -> Unit) {
        sheet.changed = { coversChanged() }
        sheet.dimmed = ::signsVeiled
        sheet.closed = {
            // Not at once: the window may be going, and with it one child after the other.
            if (feature?.sheet === sheet) {
                feature = null
                post { removeView(sheet) }
            }
            keys.passOn(::takeKeys)
            gone()
            nextToast()
            closed()
        }
        sheet.clearPart = room.clear
        addView(sheet, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private val lazyMenu = lazy(LazyThreadSafetyMode.NONE) {
        PlainMenu(context).also {
            it.changed = {
                if (it.isOpen) menuOpening = nextOpening()
                coversChanged()
            }
            it.dims = ::signsVeiled
            it.clearPart = room.clear
            addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }

    /** Made at the first tap: a text field with its background is a good part of a frame. */
    private var field: AddressField? = null
    /** What the field stands on, made with it. */
    private var search: SearchSheet? = null
    private val lazyLabel = lazy(LazyThreadSafetyMode.NONE) {
        LargeLabelPopup(context).also {
            it.changed = {
                if (it.isShowing) labelOpening = nextOpening()
                isLabelOfSheet = it.isShowing && isSheetOpen
                if (it.isShowing && !isBarHeld) {
                    isBarHeld = true
                    bar.gate.menuOpened()
                }
                coversChanged()
            }
            addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }
    private val largeLabel by lazyLabel
    /** It shows what the sheet has under the finger, and not the bar. */
    private var isLabelOfSheet = false

    /** A sheet that was open and waits for the first frame. */
    private var waiting: OpenSheet? = values.sheet?.takeIf { it.id == SHEET || features.of(it.id) != null }

    private val assistive = context.getSystemService(AccessibilityManager::class.java)
    private val assistiveChanged = AccessibilityManager.TouchExplorationStateChangeListener { apply() }

    init {
        isSaveFromParentEnabled = false
        clipChildren = false
        if (context.isPrivateLook) {
            importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            // Else Android tells the phone's content capture what its views say, and goes on holding the last one with its text.
            importantForContentCapture = IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        // It holds the keys while nothing in it does, as the iPhone's browser.
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        Paper.applyTo(this)
        addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, 0))
        addView(foot, LayoutParams(LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
        addView(startLight, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        pages.stateChanged = { startLight.visibility = if (pages.start == null) GONE else VISIBLE }
        addView(pages, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        pages.finger = ::fingerOnPage
        addView(arrow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        addView(edge, LayoutParams(LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
        followLook { look = it; showSigns() }
        followPhonesLook { phonesLook = it; showSigns() }
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        bar.pressed = ::pressed
        bar.placed = ::placeSuggestion
        bar.pill.setOnClickListener { tapPill() }
        bar.pill.onReload = { firstFrame.after(actions::reload) }
        bar.pill.onStop = { firstFrame.after(actions::stop) }
        bar.pill.onReloadFromOrigin = { firstFrame.after(actions::reloadFromOrigin) }
        bar.pill.onReloadMenu = { button -> firstFrame.after { openMenu(reloadMenu(), button) } }
        bar.opensMenu = { kind, button -> firstFrame.after { if (kind == BarButtonKind.More) openTabsMenu(button) else openHistory(kind, button) } }
        bar.pill.onAppearanceMenu = { button -> firstFrame.after { openAppearance(button) } }
        bar.pill.accessibilityDelegate = PillActions()
        // Closed on its way out: what its content remembered then is no longer wanted.
        if (waiting?.id != SHEET) values.forget(SHEET)
    }

    // --- What it shows ---

    /**
     * @param page what the pill says; its mode is the screen's own
     * @param reach what the page has in its own history
     * @param site what its site has in Site Settings
     */
    fun show(state: ChromeState, page: PillPage, reach: HistoryReach = HistoryReach(), site: SiteFacts = SiteFacts()) {
        val loads = state.condition == PageCondition.Loading && this.state.condition != PageCondition.Loading
        this.state = state
        this.reach = reach
        this.site = site
        this.page = page.copy(isPrivate = context.isPrivateLook)
        apply()
        if (loads) travel.pageArrives()
        if (!isSameSite()) return
        // Another page of the site has trackers of its own, and the row goes on saying what it opens.
        siteShown = site.copy(report = siteShown.report)
        if (siteOpening?.isOpen == true) lazyMenu.value.change(siteMenu())
    }

    /** The rules are asked here, once for each change, and nowhere else. */
    private fun apply() {
        val now = state.copy(
            isPrivate = context.isPrivateLook,
            // Under a finger the bar comes back below the search, in the shape that it has by now.
            isEditing = isFieldOpen && !isHeld,
            isFindOpen = find.isOpen,
            isNarrowWindow = width > 0 && (room.clear?.width() ?: width) / density < FixedChoices.phoneBarForwardMinWidth,
            usesAssistiveTech = assistive.isTouchExplorationEnabled,
        )
        val rules = ControlRules(now)
        this.rules = rules
        // Its start page has gone: nothing is left to be seen before the search.
        if (!rules.isStart) bringSearch()
        tellStart()
        travel.rules(rules.chromeMayHide, assists = now.usesAssistiveTech, mayMove = !now.isFindOpen)
        find.bar?.isOverDark = isPageDark
        val tabs = now.others + (if (rules.standsForNoTab) 0 else 1)
        if (!rules.barShown) {
            // It rides up with the pill first, as it was, or fades for Find.
            if (way.value == 1.0 || find.isAlone) bar.visibility = INVISIBLE
            dropLabel()
            return
        }
        bar.show(
            PhoneBarModel(
                back = rules.back,
                forward = if (rules.forwardInPhoneBar) rules.forward else ControlVisibility.Hidden,
                messages = rules.messagesButton,
                more = if (more.isThere(sheetModel())) rules.more else ControlVisibility.Hidden,
                isBesidePill = rules.barBesidePill,
                pill = PillModel(
                    page = page, reload = rules.pillReload,
                    // With the swipe up (P3-22): until then it would promise what a swipe does not do.
                    hasGrabber = false,
                    isLoading = now.condition == PageCondition.Loading,
                    tabs = if (tabs == 0) null else resources.getQuantityString(Words.plurals.s_tabs_806d939b, tabs, tabs),
                    appearance = rules.pageAppearanceIndicator, isAppearanceOwn = now.pageAppearanceIsOwn,
                ),
                history = HistoryMenus.of(reach, rules),
                moreHoldsTabs = rules.tabsSlotIsGrabber,
                isOverDark = isPageDark,
            ),
        )
        // Only now: what changed while nobody saw it is in its place, and nothing springs there.
        bar.visibility = VISIBLE
    }

    private var rules = ControlRules(state)

    private fun pressed(kind: BarButtonKind) = firstFrame.after {
        when (kind) {
            BarButtonKind.Back -> actions.back()
            BarButtonKind.Forward -> actions.forward()
            BarButtonKind.Messages -> Unit
            BarButtonKind.More -> openWithMarks()
        }
    }

    // --- The menus of a long press ---

    /** Built as it opens, from the page on screen then. The bar is under its menus, so the nearest page is the lowest row, next to the finger. */
    private fun openHistory(kind: BarButtonKind, button: BarButton) {
        val menus = HistoryMenus.of(reach, rules)
        val lists = if (kind == BarButtonKind.Back && menus.forwardInBack) HistoryLists.BackAndForward else if (kind == BarButtonKind.Back) HistoryLists.Back else HistoryLists.Forward
        Signposter.event(Signposts.historyMenu, lists)
        val near = MenuSection(actions.history(forward = kind == BarButtonKind.Forward).map { row(it) }.asReversed())
        val ahead = if (lists != HistoryLists.BackAndForward) null else {
            MenuSection(actions.history(forward = true).map { row(it, Glyph.Disclosure) }.asReversed(), context.getString(Words.string.s_forward_f1c65e14))
        }
        openMenu(Menu(listOfNotNull(ahead, near).filter { it.items.isNotEmpty() }, startsAtFoot = true), button)
    }

    private enum class HistoryLists { Back, Forward, BackAndForward }

    private fun row(step: PageStep, glyph: Glyph? = null): MenuItem {
        val row = HistoryRow.of(step.title, step.address)
        return MenuItem.Action(row.title, row.site, glyph, "history.${step.offset}") {
            Signposter.event(Signposts.historyJump)
            step.open()
        }
    }

    private fun reloadMenu() = Menu(
        listOf(
            MenuSection(
                listOf(
                    MenuItem.Action(
                        context.getString(Words.string.s_reload_without_cache_82a443c1), context.getString(Words.string.s_fresh_from_the_site_0a0d2f19), Glyph.Retry, "pill.reloadFromOrigin",
                        action = actions::reloadFromOrigin,
                    ),
                ),
            ),
        ),
    )

    private fun openTabsMenu(button: BarButton) = openMenu(tabsMenu(MenuWords.Of(context), ControlRules(rules.state.copy(hasClosed = actions.canReopen)), actions) { question ->
        // It takes the menu's place at once.
        lazyMenu.value.end()
        openMenu(question, button)
    }, button)

    /** A menu of the bar. While it is open nothing in the bar changes its place. Without a row there is nothing to open. */
    private fun openMenu(menu: Menu, button: BarButton) {
        if (menu.sections.isEmpty() || isCovered) return
        val plain = lazyMenu.value
        button.handTo(plain::follow)
        bar.gate.menuOpened()
        val opening = plain.open(menu, button, isOverPage = true) {
            bar.gate.menuClosed()
            gone()
        }
        if (!opening.isOpen) bar.gate.menuClosed()
    }

    /** The tabs without a swipe, for TalkBack and Switch Access. */
    private inner class PillActions : AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            fun offer(id: Int, name: Int) = info.addAction(AccessibilityNodeInfo.AccessibilityAction(id, context.getString(name)))
            offer(AccessibilityNodeInfo.ACTION_CLICK, Words.string.s_search_or_enter_address_2384f43d)
            if (offers(R.id.pillPreviousTab)) offer(R.id.pillPreviousTab, Words.string.s_previous_tab_80f06bdc)
            if (offers(R.id.pillNextTab)) offer(R.id.pillNextTab, Words.string.s_next_tab_a9426fb3)
            if (offers(R.id.pillNewTab)) offer(R.id.pillNewTab, Words.string.s_new_tab_b2f8fd63)
        }

        /** What the swipe along the bar would do, and no more (`updatePillAccessibilityActions`). Asked again when it is wanted: TalkBack may hold an older offer. */
        private fun offers(action: Int) = rules.acceptsBarGestures && rules.barSwipeSwitchesTabs && when (action) {
            R.id.pillPreviousTab -> rules.menuPreviousTab.isEnabled
            R.id.pillNextTab -> rules.menuNextTab.isEnabled
            else -> rules.offersNewTabCard
        }

        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            val asked = when (action) {
                R.id.pillPreviousTab -> actions::previousTab
                R.id.pillNextTab -> actions::nextTab
                R.id.pillNewTab -> actions::newTab
                else -> return super.performAccessibilityAction(host, action, args)
            }
            return offers(action).also { if (it) firstFrame.after(asked) }
        }
    }

    // --- Its place ---

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        reader.insets(insets)
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val hadKeyboard = keyboard > 0
        keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
        // On its way out it keeps its room, or the rows would move under the eye.
        underRows = maxOf(keyboard, insets.getInsets(WindowInsets.Type.navigationBars()).bottom)
        if (isFieldOpen) search?.underRows = underRows
        if (keyboard > 0) {
            intervals.arrived(Signposts.urlBarKeyboardStart, rising)
            hideSuggestion()
            // Find's own is not the page's.
            if (!isFieldOpen && !find.isOpen && !hadKeyboard) travel.reveal(ChromeRevealReason.Keyboard)
        }
        placeToast()
        val was = this.insets
        this.insets = Edges(
            bars.top, bars.left, bars.right,
            insets.atTheBottom(density),
        )
        hasKeyboard = insets.isVisible(WindowInsets.Type.ime())
        find.told(keyboard, hasKeyboard)
        // The keyboard tells of itself here too, and nothing may be laid out while the search moves. Find's bar stands on the keyboard.
        if (this.insets != was || find.bar?.visibility == VISIBLE) requestLayout()
        // The sheet asks for itself.
        return super.onApplyWindowInsets(insets)
    }

    /** A finger on the page. The small pill's letters are made ready under it, before the page scrolls. */
    private fun fingerOnPage(event: MotionEvent): MotionEvent {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) bar.fitSmall()
        travel.finger(event)
        return puller.told(event)
    }

    private val pagesHeight get() = maxOf(0, minOf((travel.height(travel.size) * density).roundToInt(), overFind((travel.geometry.viewHeight * density).roundToInt())))
    private val covered get() = maxOf(0, insets.top + pagesHeight - (travel.geometry.hiddenTop * density).roundToInt())
    private fun belowPages(height: Int) = maxOf(0, height - insets.top - pagesHeight - (insets.bottom.safeBottom * density).roundToInt())

    private val barHeight get() = (ChromeGeometry.barHeight * density).roundToInt()
    private fun barBottom(height: Int) = (ChromeGeometry(height / density.toDouble(), insets.bottom.safeBottom, hasButtonBar = false).restBottom * density).roundToInt()

    /** An assistant may read a window's words on its own way, also those under the locked screen: it gets none of a private window. */
    override fun dispatchProvideStructure(structure: ViewStructure) = if (context.isPrivateLook) onProvideStructure(structure) else super.dispatchProvideStructure(structure)

    /**
     * The pages and the bar have their places before any child is laid out: a menu looks for its button in the same layout, and while the bar stood at the top for a
     * moment the menu went there.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec)
        stand(reader.facts(MeasureSpec.getSize(widthMeasureSpec), height))
        isMeasuring = true
        travel.stand(ChromeGeometry(height / density.toDouble(), insets.bottom.safeBottom, hasButtonBar = false, systemButtons = insets.bottom.tappable), insets.top / density.toDouble(), room.width, room.clear)
        isMeasuring = false
        // From where a page of the least height ends.
        (foot.layoutParams as LayoutParams).run {
            this.height = maxOf(0, height - insets.top - minOf((travel.height(ChromeRest.Expanded) * density).toInt(), overFind(height)))
            setMargins(insets.left, 0, insets.right, 0)
        }
        (arrow.layoutParams as LayoutParams).topMargin = insets.top + (Spacing.s * density).roundToInt()
        (edge.layoutParams as LayoutParams).height = maxOf(0, height - (travel.geometry.expandedTop * density).toInt())
        (strip.layoutParams as LayoutParams).run {
            this.height = insets.top
            setMargins(insets.left, 0, insets.right, 0)
        }
        (pages.layoutParams as LayoutParams).setMargins(insets.left, insets.top, insets.right, height - insets.top - pagesHeight)
        pages.belowPages = belowPages(height)
        pages.covered = covered
        pages.window = -insets.top..height - insets.top
        pages.clearPart = room.clear?.let { Rect(it).apply { offset(-insets.left, -insets.top) } }
        (bar.layoutParams as LayoutParams).run {
            gravity = Gravity.BOTTOM
            bottomMargin = height - barBottom(height)
        }
        (find.bar?.layoutParams as LayoutParams?)?.run {
            gravity = Gravity.BOTTOM or Gravity.LEFT
            this.width = room.width - room.left - room.right
            leftMargin = room.left
            bottomMargin = height - overKeyboard(height, keyboard)
        }
        (field?.layoutParams as LayoutParams?)?.run {
            val side = (Spacing.m * density).roundToInt()
            setMargins(searchLeft + side, searchTop(height) + (SearchSheetGeometry.FIELD_INSET * density).roundToInt(), room.width - searchRight + side, 0)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        redrawLight()
        field?.let { search?.place(searchTop(height), it.bottom, searchLeft, searchRight) }
        show(way.value)
        placeToast()
        placeSuggestion()
    }

    /** The search keeps to the half beside a fold, as a sheet does. */
    private val searchLeft get() = maxOf(insets.left, room.clear?.left ?: 0)
    private val searchRight get() = minOf(room.width - insets.right, room.clear?.right ?: room.width)
    private fun searchTop(height: Int): Int {
        val from = room.clear?.top ?: 0
        return from + (SearchSheetGeometry.sheetTop((height - from) / density.toDouble(), maxOf(0, insets.top - from) / density.toDouble()) * density).roundToInt()
    }

    /** Where the bar and what opens from it stand in a window, in pixels. */
    private class Room(val facts: WindowFacts, density: Float) {
        private val layout = DuoLayout(facts.input())
        val width = facts.size.width.pixels(density)
        /** What the bar and a toast leave free at the window's sides: the system's bars, a cutout and the other half beside a fold. */
        val left = layout.chromeLane.start.pixels(density)
        val right = width - layout.chromeLane.endInclusive.pixels(density)
        /** The half that a sheet stands in. Null: no fold divides the window. */
        val clear = facts.clearPart(layout)?.let { Rect(it.minX.pixels(density), it.minY.pixels(density), it.maxX.pixels(density), it.maxY.pixels(density)) }

        private fun Double.pixels(density: Float) = (this * density).roundToInt()
    }

    /** The half beside a fold that is clear, for what stands over the screen in a window of its own. Null: no fold divides the window. */
    internal val clearPart get() = room.clear
    /** The card of a page's question follows it: there is one at a time. */
    internal var clearPartChanged: (() -> Unit)? = null

    private fun stand(facts: WindowFacts) {
        if (facts == room.facts) return
        val was = room.clear
        room = Room(facts, density)
        if (room.clear != was) {
            if (lazySheet.isInitialized()) sheet.clearPart = room.clear
            feature?.sheet?.clearPart = room.clear
            if (lazyMenu.isInitialized()) lazyMenu.value.clearPart = room.clear
            clearPartChanged?.invoke()
            // Forward's place hangs on the half's width. Before the bar's sides, which put everything at rest.
            apply()
        }
        bar.setSides(room.left, room.right)
    }

    /** The window's folds as the system tells them. What stands beside one goes to its place at once, and nothing glides. */
    fun folds(folds: List<LayoutFold>) = reader.folds(folds)

    /** Where the bar of the page or Find's ends. */
    private fun overKeyboard(height: Int, keyboard: Int) = if (keyboard == 0) barBottom(height) else minOf(barBottom(height), height - keyboard - (Spacing.m * density).roundToInt())

    /** What Find leaves of the pages over the keyboard. */
    private fun overFind(height: Int) = if (find.keyboard == 0) Int.MAX_VALUE else overKeyboard(height, find.keyboard) - barHeight - (Spacing.s * density).roundToInt() - insets.top

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Forward's place hangs on the window's width.
        if (w != oldw) apply()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        assistive.addTouchExplorationStateChangeListener(assistiveChanged)
        firstFrame.after { post(::reopen) }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        leavesPage()
        puller.ends()
        leftAlone(animates = false)
        find.finish()
        // Another screen of the window took its place, and asks anew.
        if (isFieldOpen) source?.closed()
        // The window knows its open covers, and would hold this screen with them.
        val _ = fieldCover?.lift()
        fieldCover = null
        // Whoever still holds a private field holds no words. What comes back over a turn was kept before.
        if (context.isPrivateLook) {
            field?.clear()
            search?.rows?.clear()
        }
        assistive.removeTouchExplorationStateChangeListener(assistiveChanged)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) leftAlone()
    }

    /** A window beside another one may go without ever having had the focus. */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) travel.returns() else leftAlone(animates = false)
    }

    // --- The large label over a button that a finger rests on ---

    /** The bar's own touch ends as the label takes the finger, and yet it still rests there: like a menu, the label holds the bar as it is until the lift. */
    private var isBarHeld = false
    private var isLabelHeld = false
    /** Something came while it rested, and took its label away or kept it from coming: its lift presses nothing. */
    private var isFingerSpent = false
    private var isScrolling = false
    private var downX = 0f
    private var downY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    /** The finger came down on a button that has a name to show. */
    private var isFingerOnName = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (pull.intercepts(event)) return true
        // At usual sizes nothing is shown large, and no finger pays for it.
        if (resources.configuration.fontScale <= 1f) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            isFingerSpent = false
            isFingerOnName = nameAt(event.x, event.y) != null
            isScrolling = false
            downX = event.x
            downY = event.y
        }
        // What is under a finger that scrolls the sheet goes with it: it is no hold.
        if (isSheetOpen && !isScrolling && !isLabelShown && hypot(event.x - downX, event.y - downY) > slop) {
            isScrolling = true
            largeLabel.cancel()
        }
        isLabelHeld = isFingerSpent || !isScrolling && labels(event)
        return isLabelHeld
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = pull.isOn.also { if (it) pull.handles(event) } || isLabelHeld.also { if (it && !isFingerSpent) labels(event) } || super.onTouchEvent(event)

    private fun labels(event: MotionEvent) = (isSheetOpen || isBarFree || isFindFree) && largeLabel.touch(event, ::nameAt)

    private val isBarFree get() = bar.visibility == VISIBLE && !hasCover
    private val isFindFree get() = find.isOpen && !hasCover
    private fun nameAt(x: Float, y: Float) = when {
        isMenuOpen -> null
        isSheetOpen -> sheetNow?.labelled(x, y)
        isFindFree -> find.bar?.let { it.labelledAt(x - it.x, y - it.y) }
        isBarFree -> bar.labelled(x - bar.left, y - bar.top)
        else -> null
    }

    /** What shows goes, and the rest of the finger's way is nobody's. What waits for the end of a hold never comes. */
    private fun dropLabel() {
        if (!lazyLabel.isInitialized()) return
        // Until the next touch. A finger in the field or a sheet goes on.
        if (isFingerOnName) isFingerSpent = true
        largeLabel.cancel()
    }

    // --- The field ---

    private inner class FieldActions : AddressFieldActions {
        override fun typed(text: String) {
            bringSearch()
            find(text)
        }

        override fun entered(text: String) {
            bringSearch()
            dictation?.stop()
            if (actions.goTo(text)) closeField()
        }

        override fun completed(completion: InlineCompletion) = pick(SearchRow.Suggested(AddressBarSuggestion.Page(completion.url, null, isFavorite = false)), completion.typed)
        override fun copied(address: String) = actions.copy(address)
        override fun closed() = dismiss(SearchSheet.Dismissal.Escape)
        override fun dictate() {
            val dictation = dictation ?: return
            val listened = dictation.isListening
            Signposter.event(Signposts.fieldOption, if (listened) Option.MicStop else Option.Mic)
            dictation.tap()
            if (listened) sayDictationStopped()
        }
        override fun changedByHand() { dictation?.stop() }
    }

    // --- Dictation ---

    private enum class Option { Mic, MicStop, MicNudge, MicEnd }

    /** Null: this window has none. It is made with [dictationWindow]. */
    var dictation: FieldDictation? = null

    /** @param tells says why a tap brings no listening, in words */
    fun dictationWindow(tells: (DictationNotice) -> Unit) = object : DictationWindow {
        override fun changed() {
            if (dictation?.isListening == true) source?.listens()
            followDictation()
        }
        override val showsStop get() = isFieldOpen && !isSheetOpen && !isMenuOpen && !isUnderGallery && veils.isEmpty() && field?.showsStop == true
        override fun heard(text: String) { if (isFieldOpen) field?.heard(text) }
        override fun tell(notice: DictationNotice) { if (isFieldOpen) tells(notice) }
        override fun nudge() {
            Signposter.event(Signposts.fieldOption, Option.MicNudge)
            field?.options?.nudgeMicrophone()
            Haptics.play(HapticKind.Tap)
        }
        override fun endedByItself() {
            Signposter.event(Signposts.fieldOption, Option.MicEnd)
            Haptics.play(HapticKind.Close)
            sayDictationStopped()
        }
        override fun allowed() {
            // As the tap found it: without the page's address.
            if (!isFieldOpen && waiting == null && !isSheetOpen) {
                values.address = null
                openField(FieldText("", 0, 0))
            }
            if (!isFieldOpen) return dictation?.stop() ?: Unit
            changed()
            field?.run {
                val _ = text.requestFocus()
                windowInsetsController?.show(WindowInsets.Type.ime())
            }
        }
    }

    /** What lies over all of this screen, and is none of its own views. */
    enum class Veil { PrivateCover, Question }

    private val veils = EnumSet.noneOf(Veil::class.java)

    fun veil(by: Veil, isUp: Boolean) {
        val _ = if (isUp) veils.add(by) else veils.remove(by)
        dictation?.lookAtStop()
    }

    /** The microphone that TalkBack stood on may be gone. */
    private fun sayDictationStopped() = announce(context.getString(Words.string.s_dictation_stopped_271fedb2))

    /** One that only comes waits until the field is at rest: nothing new moves in a field that moves. */
    private fun followDictation() {
        val field = field?.takeIf { isFieldOpen } ?: return
        val next = dictation?.sign ?: Microphone.None
        if (next == Microphone.Resting && field.microphone == Microphone.None && !isSearchWhole) return
        field.show(next, dictation?.isLanguageComing == true)
    }

    // --- The rows under it ---

    /** Null: the field finds nothing, and a completion is only an address. */
    var source: SearchSource? = null
    private var finding = Interval.None

    private val intervals = OpenIntervals { delay, act -> postDelayed(act, delay.inWholeMilliseconds) }
    /** Until the keyboard begins to rise. When it rests only a listener for its motion would know, and with one Android moves it on the main thread. */
    private var rising = Interval.None

    /** The page's own address, untouched, is nothing that was typed. */
    private fun typed(text: String) = text.takeIf { it.isNotBlank() && (page.query != null || it != page.address) }

    private fun find(text: String) {
        if (!isFieldOpen) return
        Signposter.end(Signposts.suggestionsShown, finding, Finding.Cancelled)
        finding = Interval.None
        if (typed(text) == null) {
            field?.text?.completions?.reset()
            source?.stop()
            showUntyped()
            return
        }
        finding = Signposter.begin(Signposts.suggestionsShown)
        search?.rows?.typing()
        source?.find(text)
    }

    /** The answer to [SearchSource.find]. One for a text that is no longer there says nothing. */
    fun found(found: FoundRows) {
        val field = field?.takeIf { isFieldOpen && it.text.written == found.typed } ?: return
        search?.rows?.show(found.rows(field.text.completions, state.isPrivate))
        Signposter.end(Signposts.suggestionsShown, finding)
        finding = Interval.None
    }

    /** [SearchSource.untyped] is another one. It is shown unless something is typed. */
    fun untypedChanged() {
        if (!isFieldOpen || typed(field?.text?.written.orEmpty()) != null) return
        // The first ones may come while the search is on its way: they wait until it stands.
        if (isSearchWhole || search?.rows?.isEmpty != true) showUntyped()
    }

    private fun showUntyped() {
        search?.rows?.show(source?.untyped.orEmpty(), source?.favorites.orEmpty())
    }

    // --- The start page under it ---

    /** A new tab's start page is seen first, then the search comes over it. The field has the keys from the beginning. */
    private val heldSearch = HeldSearch()
    private var lastMade: Duration? = null
    private fun now() = System.nanoTime().nanoseconds
    /** The finger that asked for the search does nothing else. */
    private var isFingerForSearch = false

    /** The pages have another start page, or none. */
    fun startChanged() = tellStart(animated = false)

    private fun tellStart(animated: Boolean = true) {
        val start = pages.start ?: return
        val isSearched = isFieldOpen && !heldSearch.isWaiting(now())
        start.isFieldOpen = isSearched
        // Before typing the search has rows too, or the line that says where they will be.
        start.setReceded(isSearched && ControlRules(state.copy(isEditing = true, showsFocusRows = true)).startScreenRecedes, animated)
    }

    private fun makesStart(door: StartMaking.Door, pours: Boolean): Boolean {
        // One that still leaves comes back at once.
        val canPlay = firstFrame.isDrawn && pages.start != null && !isFieldOpen && field?.visibility != VISIBLE && !isSheetShown && !isUnderGallery && !assistive.isTouchExplorationEnabled && MotionPolicy.playsPaper(context)
        val making = StartMaking.decide(door, canPlay, searchCoversIt = state.usesTopBar, pours, lastMade?.let { now() - it })
        if (making != StartMaking.Plain) lastMade = now()
        return making == StartMaking.MadeThenSearch
    }

    /** @return whether it still waited */
    private fun bringSearch(): Boolean {
        if (!heldSearch.bring(now())) return false
        way.release()
        tellStart()
        return true
    }

    /** Edit Favorites, for the strip that was held. */
    private fun openFavoritesMenu(strip: View) {
        if (!isFieldOpen || isCoveredButForField) return
        Signposter.event(Signposts.favoritesMenu)
        val edit = MenuItem.Action(context.getString(Words.string.s_edit_favorites_ab2990b0), glyph = Glyph.Edit, id = "menu.editFavorites") { source?.editFavorites() }
        val _ = lazyMenu.value.open(Menu(listOf(MenuSection(listOf(edit)))), strip, context.getString(Words.string.s_favorites_7a1f2a83), isBeside = true, closed = ::gone)
    }

    private val isCoveredButForField get() = isSheetShown || isMenuShown

    /** Whether the reminder's row is before the eyes of whoever uses this window: in a search that is open all the way, with nothing over it. */
    val showsReminder get() = isSearchWhole && isFieldOpen && !isSheetShown && !isMenuShown && !isUnderGallery && search?.rows?.showsReminder == true
    /** Runs when [showsReminder] has turned. */
    var reminderSightChanged: (() -> Unit)? = null
    private var didShowReminder = false

    private fun lookAtReminder() {
        val shows = showsReminder
        if (shows == didShowReminder) return
        didShowReminder = shows
        reminderSightChanged?.invoke()
    }

    /** Read aloud while the field is open. */
    fun announce(words: String) { if (isFieldOpen) field?.say(words) }

    private enum class Finding { Cancelled }

    private fun close(row: SearchRow) {
        search?.rows?.closesGap()
        source?.dismiss(row)
    }

    private fun pick(row: SearchRow, typed: String? = field?.text?.written?.let(::typed)) {
        dictation?.stop()
        val source = source
        if (isFieldOpen && if (source == null) row.address?.let(actions::goTo) == true else source.pick(row, typed)) closeField()
    }

    /** From the tap to the moment it is asked to close: on its way out it is seen, and no longer there. */
    private var isFieldOpen = false

    /** It is open, and neither a finger nor the spring moves it. */
    private var isSearchWhole = false

    /** How far the search is open: 0 the resting pill, 1 the sheet. */
    private val way = SpringDriver(Motion.searchSheet, restDistance = 0.001)
    private val stage by lazy(LazyThreadSafetyMode.NONE) { ViewStage(this, bar, field!!, search!!.card) }
    private var morph = Interval.None
    private val rest = RectF()

    /** A field on its way out is drawn under the bar, which has the site's name. They are neighbours. */
    override fun getChildDrawingOrder(childCount: Int, drawingPosition: Int): Int {
        val bar = indexOfChild(bar)
        return when (drawingPosition) {
            bar -> bar + 1
            bar + 1 -> bar
            else -> drawingPosition
        }
    }

    private enum class Morph { Open, Close, Turned, Grabbed }

    /** Places everything for [progress]. The pill is read anew each time: its place changes when a button of the bar comes or goes meanwhile. */
    private fun show(progress: Double) {
        val field = field ?: return
        if (field.visibility != VISIBLE) return
        val pill = bar.pill
        rest.set(pill.left.toFloat(), bar.top + pill.top.toFloat(), pill.right.toFloat(), bar.top + pill.bottom.toFloat())
        val travel = maxOf(0f, rest.top - field.top)
        search?.setProgress(progress, travel)
        signsVeiled()
        bar.ride(-travel * progress.toFloat().coerceIn(0f, 1f), SearchSheetGeometry.barAlpha(progress), SearchSheetGeometry.hostAlpha(progress), comesBack = field.isLeaving)
        field.morph(progress, rest, isMoving = way.isRunning)
    }

    /** @param speed of the finger that let go, in ways a second, and [since] when it last moved ([SpringDriver.animate]) */
    private fun go(to: Morph, animates: Boolean = true, speed: Double = Double.NaN, since: Long = Long.MIN_VALUE, waits: Boolean = false) {
        endMorph(Morph.Turned)
        val field = field ?: return
        if (to == Morph.Open) field.rim.comes() else field.rim.leaves(way.value)
        bar.takesTouches = to == Morph.Close
        val end = if (to == Morph.Open) 1.0 else 0.0
        if (!animates) {
            way.jump(end)
            show(end)
            return arrived(to)
        }
        morph = Signposter.begin(Signposts.searchSheetMorph)
        moveOrCrossfade {
            way.animate(end, stage, velocity = speed, since = since, fromFirstFrame = !waits && !way.isRunning && speed.isNaN(), held = waits, completion = { arrived(to) }) {
                show(it)
                // The first frame that shows the start page.
                if (heldSearch.made(now()) != null) way.release(FixedChoices.newTabSheetDelay.inWholeNanoseconds)
                if (waits && it > 0 && pages.start?.isFieldOpen == false) tellStart()
            }
        }
    }

    private fun arrived(at: Morph) {
        endMorph(at)
        if (at == Morph.Open) {
            // One that could not move never waited.
            if (heldSearch.bring(now())) tellStart()
            isSearchWhole = true
            followDictation()
            untypedChanged()
        }
        if (at == Morph.Close) {
            field?.visibility = GONE
            search?.visibility = GONE
            isChildrenDrawingOrderEnabled = false
            // The view stays for the next time.
            field?.clear()
            search?.rows?.clear()
        }
        apply()
        lookAtReminder()
        if (at == Morph.Close) nextToast()
    }

    private fun endMorph(with: Morph) {
        Signposter.end(Signposts.searchSheetMorph, morph, with)
        morph = Interval.None
    }

    // --- The search in a hand ---

    /** A finger has it, or a Back that is held: what moves it is not the spring. */
    private var isHeld = false
    private var heldFrom = 1.0
    private var drag = Interval.None

    private enum class Drag { Collapsed, Kept, Closed }

    private fun take() {
        if (isHeld) return
        val _ = heldSearch.bring(now())
        endMorph(Morph.Grabbed)
        heldFrom = way.stop()
        field?.rim?.leaves(heldFrom, isHeld = true)
        isHeld = true
        isSearchWhole = false
        stage.began()
        apply()
        lookAtReminder()
    }

    private fun letGo(how: Drag) {
        if (!isHeld) return
        isHeld = false
        stage.ended()
        Signposter.end(Signposts.searchSheetDrag, drag, how)
        drag = Interval.None
    }

    private fun move(to: Double) {
        // The stop button begins to go.
        if (SearchSheetGeometry.fieldAlpha(to) < 1) dictation?.stop()
        way.jump(to)
        show(to)
    }

    /** From the resting pill to the open field, in pixels. */
    private fun travel() = field?.let { maxOf(0f, bar.top + bar.pill.top.toFloat() - it.top) } ?: 0f

    /** The end of the finger's way, or of the held Back, may never be told from here on. */
    private fun leftAlone(animates: Boolean = true) {
        pull.drop()
        travel.left(isSeen = animates)
        if (isHeld) stay(animates = animates)
    }

    /** The opening that the last finger came down on. */
    private var pulled: UUID? = null

    private val pull = SearchPull(context, object : SearchPullActions {
        override fun isOnSearch(x: Float, y: Float) = (canPull && search?.run { holds(x, y) && !isOnScrolledRows(x, y) } == true).also { pulled = fieldOpening }
        override fun mayBegin() = canPull && pulled == fieldOpening
        private val canPull get() = isFieldOpen && !isHeld && !isSheetShown && !isMenuShown

        override fun began() {
            take()
            drag = Signposter.begin(Signposts.searchSheetDrag)
        }

        override fun moved(way: Float) = move(SearchSheetGeometry.progress(heldFrom, way.toDouble(), travel().toDouble()))

        override fun ended(speed: Float, at: Long) {
            val travel = travel()
            val own = if (travel > 0) -speed / travel.toDouble() else 0.0
            if (travel > 0 && SearchSheetGeometry.collapses(way.value, speed / density.toDouble())) {
                letGo(Drag.Collapsed)
                return dismiss(SearchSheet.Dismissal.Swipe, own, at)
            }
            stay(own, at)
        }

        override fun cancelled() = stay()
    })

    private fun stay(speed: Double = Double.NaN, since: Long = Long.MIN_VALUE, animates: Boolean = true) {
        letGo(Drag.Kept)
        go(Morph.Open, animates, speed, since)
    }

    /** The search is asked to close without going anywhere. */
    private fun dismiss(how: SearchSheet.Dismissal, speed: Double = Double.NaN, since: Long = Long.MIN_VALUE) {
        if (!isFieldOpen) return
        Signposter.event(Signposts.searchSheetDismiss, how)
        closeField(speed = speed, since = since)
    }

    /** Asked for by the person or a launch: a menu gives way to it, a sheet does not. */
    private fun openField(isHandedOver: Boolean = false, waits: Boolean = false) {
        if (isSheetOpen) return
        // What waits to come back is what they had typed: it would come over what they type now.
        val before = values.address
        values.address = null
        // A launch's search whose view went and never came back is over.
        if (!isFieldOpen && before == null) values.isFreshSearch = false
        val own = page.query ?: page.address.orEmpty()
        openField(before ?: FieldText(own, 0, own.length), isHandedOver, comesBack = before != null, waits = waits && before == null)
    }

    /** Under an open sheet too: it lies over the field, and has the keys until it goes. */
    private fun openField(with: FieldText, isHandedOver: Boolean = false, comesBack: Boolean = false, isFresh: Boolean = false, waits: Boolean = false) {
        find.finish()
        // What still leaves would lie over the field, and Android gives the keys to no view under it.
        if (lazyMenu.isInitialized()) lazyMenu.value.end()
        if (!isSheetOpen && !isHandedOver) sheetNow?.end()
        if (!isFieldOpen) fieldOpening = nextOpening()
        // It rides up from the whole bar.
        travel.stand()
        dropLabel()
        val field = field ?: AddressField(context, barHeight, FieldActions()).also {
            field = it
            it.text.setOnFocusChangeListener { _, _ -> fieldFocusChanged?.invoke() }
            // The card is under the bar that rides up on it, and the field over both.
            search = SearchSheet(context, ::dismiss, ::close, ::openFavoritesMenu) { row -> pick(row) }.also { sheet ->
                sheet.rows.moved = ::lookAtReminder
                addView(sheet, indexOfChild(bar), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            addView(it, indexOfChild(bar) + 1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        val opens = !isFieldOpen
        // First: the start page asks about it as soon as the field is open.
        if (opens && waits) heldSearch.hold()
        isFieldOpen = true
        if (opens && keyboard == 0) rising = intervals.begin(Signposts.urlBarKeyboardStart)
        field.isLeaving = false
        isChildrenDrawingOrderEnabled = false
        field.visibility = VISIBLE
        search?.run {
            // One that still leaves keeps its own.
            if (dimming == 0f) isOverLight = stripColor?.let { !PageGround.isDark(it) } == true
            takesTouches = true
            visibility = VISIBLE
        }
        if (opens) {
            source?.opened(comesBack)
            // What is known by now is there from the first frame on.
            field.show(dictation?.sign ?: Microphone.None, dictation?.isLanguageComing == true, animates = false)
            dictation?.look()
        }
        field.open(with, page.address.takeIf { page.query == null && !isFresh }, bar.pill.takeTouched())
        search?.underRows = underRows
        find(with.text)
        // They belong into the first frame of the motion.
        search?.rows?.showNow()
        val _ = fieldCover?.lift()
        fieldCover = search?.let(::Cover)?.also { it.lay() }
        apply()
        coversChanged()
        // It would lie over the rows. One that stays comes back at the close.
        if (opens && lazyToast.isInitialized()) toast.hide(animated = true)
        // Under a sheet nobody sees the way, and a launch shows no page on it.
        if (opens) go(Morph.Open, animates = !isSheetOpen && !isFresh, waits = waits)
        if (isSheetOpen) return
        field.text.requestFocus()
        owed.ask()
        field.text.post(::giveKeyboard)
    }

    /** What keeps the keyboard of a launch down; the field has the focus meanwhile. */
    var keyboardHolds = LaunchKeyboardHolds()
    private val owed = OwedKeyboard()

    /** The keyboard comes now if it was asked for meanwhile and nothing else holds it. */
    fun release(hold: LaunchKeyboardHolds.Hold) { if (keyboardHolds.release(hold, isFieldFocused)) giveKeyboard() }

    /** What is about to close the field needs no keyboard. */
    fun keepsKeyboardDown() = owed.drop()

    /** The window has the keys again. Android first tells the field, in this same turn. */
    fun windowFocused() { field?.text?.post(::giveKeyboard) }

    private fun giveKeyboard() {
        if (owed.give(isFieldOpen && !isSheetOpen, keyboardHolds.isHeld, hasWindowFocus())) field?.windowInsetsController?.show(WindowInsets.Type.ime())
    }

    /** What the search lies over, though one sees it: a finger there only closes the search, so neither TalkBack nor the Tab key comes to the page. */
    private var fieldCover: Cover? = null

    private fun closeField(animates: Boolean = true, speed: Double = Double.NaN, since: Long = Long.MIN_VALUE) {
        values.isFreshSearch = false
        val field = field?.takeIf { isFieldOpen } ?: return
        // While the field is there to show it.
        dictation?.closes()
        // A finger that has not moved yet has nothing any more either.
        pull.drop()
        letGo(Drag.Closed)
        field.windowInsetsController?.hide(WindowInsets.Type.ime())
        // The keys come here and not to whatever stands first in the window: the page would answer to them.
        if (field.hasFocus()) requestFocus()
        isFieldOpen = false
        isSearchWhole = false
        val _ = heldSearch.bring(now())
        field.isLeaving = true
        isChildrenDrawingOrderEnabled = true
        search?.takesTouches = false
        Signposter.end(Signposts.suggestionsShown, finding, Finding.Cancelled)
        finding = Interval.None
        source?.closed()
        dictation?.look()
        val _ = fieldCover?.lift()
        fieldCover = null
        // Nor what was kept of it when the window was left with it open.
        values.address = null
        apply()
        coversChanged()
        go(Morph.Close, animates, speed, since)
        keys.passOn(::takeKeys)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) isFingerForSearch = bringSearch()
        if (isFingerForSearch) return true
        val isTaken = super.dispatchTouchEvent(event)
        // After the label has pressed what the finger lifted from.
        if (isBarHeld && (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)) {
            isBarHeld = false
            bar.gate.menuClosed()
        }
        return isTaken
    }

    // --- The toast ---

    private val lazyToast = lazy(LazyThreadSafetyMode.NONE) {
        PaperToastView(context).also {
            it.didLeave = ::nextToast
            it.placementChanged = ::placeToast
            it.willShow = ::hideSuggestion
            it.opensMenusIn { lazyMenu.value }
            addView(it, indexOfChild(field ?: bar) + 1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }
    private val toast by lazyToast
    private val toasts by lazy(LazyThreadSafetyMode.NONE) { ToastQueue(toast) }

    /** The tab gallery lies over it: the toast that shows goes, and those that come wait until the gallery leaves. A suggestion for the page goes too. */
    var isUnderGallery = false
        set(value) {
            if (field == value) return
            field = value
            lookAtReminder()
            if (value) bringSearch()
            dictation?.lookAtStop()
            if (!value) return nextToast()
            find.finish()
            if (lazyToast.isInitialized()) toast.hide(animated = false)
            hideSuggestion()
        }

    private val isToastCovered get() = isSheetOpen || isUnderGallery

    /**
     * Over the page and over the search; under a sheet it waits.
     *
     * @param isStill asked as it is shown: whether it still speaks of what is on the screen
     */
    fun say(toast: Toast, isFailure: Boolean = false, isStill: () -> Boolean = { true }) = toasts.show(isToastCovered, toast.id, isFailure) { if (isStill()) this.toast.show(toast) else { val _ = post(::nextToast) } }

    /** What [id] tells is over, shown or waiting. */
    fun unsay(id: String) { if (lazyToast.isInitialized()) toasts.remove(id) }

    /** Nothing of Plain's lies over the page. */
    val isPageBare get() = !hasCover

    private fun nextToast() { if (lazyToast.isInitialized()) toasts.goOn(isToastCovered, isSearchOpen = field?.visibility == VISIBLE) }

    /** Over the place where the pill rests, and with the search open over the keyboard too: it speaks of the field, which nobody leaves to read it. */
    private fun placeToast() {
        if (!lazyToast.isInitialized() || height == 0) return
        val side = (Spacing.m * density).roundToInt()
        val pill = bar.top + bar.pill.top
        toast.setRoom(room.left + side, width - room.right - side, if (find.isOpen) find.bar!!.top else if (field?.visibility == VISIBLE) minOf(pill, height - keyboard) else pill)
    }

    // --- Find on Page ---

    private val find: FindOnPage = FindOnPage(this, object : FindHost {
        override fun begin(found: (Found?) -> Unit, ended: () -> Unit): PageFind? = actions.find(found, ended)
        override val address get() = page.address
        // Under what may lie over the pages: a toast, a sheet.
        override fun add(bar: FindBar) = addView(bar, indexOfChild(field ?: this@BrowserScreen.bar) + 1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        override fun changed() {
            bar.takesTouches = !isFindOpen
            apply()
            coversChanged()
            requestLayout()
        }
        override fun fadeBars(share: Float) = bar.ride(0f, share.toDouble(), share.toDouble(), comesBack = false)
        override fun arrived() = apply()
        override fun layOut() = requestLayout()
        override fun passKeysOn() = keys.passOn(::takeKeys)
    })

    val isFindOpen get() = find.isOpen

    /** Another tab is there, or something else took the page's place. */
    fun endFind() = find.close()

    // --- The suggestion of a page appearance ---

    private val lazySuggestion = lazy(LazyThreadSafetyMode.NONE) {
        PageAppearanceCard(context).also { addView(it, indexOfChild(bar) + 1, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)) }
    }
    private val suggestion by lazySuggestion

    /** The look of the pages changes under it. */
    val pageFade: PageFade<*> = PageFade(PicturesOfPages(pages)).also { fade ->
        pages.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) fade.drop()
        }
    }

    /** Nothing of Plain's stands where the suggestion would, and its page is there to be seen. */
    val hasRoomForSuggestion get() = isPageBare && !isUnderGallery && bar.visibility == VISIBLE && travel.isWhole && keyboard == 0 && !(lazyToast.isInitialized() && toast.isOnScreen)

    /** @return false: one is up already, or all of it has no room above the pill. Then nothing was seen. */
    fun suggest(offer: PageAppearanceOffer): Boolean {
        if (!hasRoomForSuggestion || suggestion.isShowing) return false
        suggestion.say(offer.theme)
        if (!measureSuggestion() || !suggestion.show(offer)) return false
        requestLayout()
        return true
    }

    /** Without an answer: its page left the screen, or something else came. */
    fun hideSuggestion() { if (lazySuggestion.isInitialized()) suggestion.hide() }

    private val suggestionBottom get() = bar.top + bar.pill.top - (Spacing.s * density).roundToInt()
    private val suggestionLane get() = width - room.left - room.right

    /** As wide as the pill, within limits; at the largest texts as the window less its margins, or its words would break. @return whether all of it fits above the pill */
    private fun measureSuggestion(): Boolean {
        val widest = (PageAppearanceCard.WIDEST * density).roundToInt()
        val wide = minOf(widest, if (PageAppearanceCard.isLarge(context)) suggestionLane - 2 * (Spacing.l * density).roundToInt() else bar.pill.width)
        suggestion.measure(MeasureSpec.makeMeasureSpec(maxOf(0, wide), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        return suggestion.measuredHeight <= suggestionBottom - insets.top
    }

    private fun placeSuggestion() {
        if (!lazySuggestion.isInitialized() || suggestion.visibility == GONE) return
        // The window became too low for it. Not in the middle of a layout.
        if (!measureSuggestion() && suggestion.isShowing) post(::leaveWithoutRoom)
        val pill = bar.pill
        val middle = if (PageAppearanceCard.isLarge(context)) room.left + suggestionLane / 2 else bar.left + pill.left + pill.width / 2
        val left = middle - suggestion.measuredWidth / 2
        val bottom = suggestionBottom
        suggestion.layout(left, bottom - suggestion.measuredHeight, left + suggestion.measuredWidth, bottom)
    }

    private fun leaveWithoutRoom() { if (suggestion.isShowing && !measureSuggestion()) hideSuggestion() }

    // --- The launch ---

    /** Runs when the address field gets the keys and when it loses them. */
    var fieldFocusChanged: (() -> Unit)? = null
    val isFieldFocused get() = isFieldOpen && field?.text?.isFocused == true

    /**
     * Opens the field as a tap on the pill does. Not over a sheet of theirs that waits to come back: the field would stand under it, asked for by nobody.
     *
     * @param door how the start page came that is now under it. A new tab's is seen first
     * @param pours the window changes its mode meanwhile
     * @return whether the field is open
     */
    fun focusField(door: StartMaking.Door = StartMaking.Door.Other, pours: Boolean = false): Boolean {
        // Tabs opened in a row do not wait for each other's search.
        bringSearch()
        if (!isFieldOpen && waiting == null) openField(waits = makesStart(door, pours))
        return isFieldOpen
    }

    /**
     * The search of a launch, there at once. What is entered in it gets a tab of its own ([WindowValues.isFreshSearch]).
     *
     * @param keepsWords what was typed when the window was left comes back
     * @return whether the field is open
     */
    fun openFreshSearch(keepsWords: Boolean): Boolean {
        if (!isFieldOpen && waiting == null) {
            val words = values.address?.takeIf { keepsWords }
            values.address = null
            values.isFreshSearch = true
            openField(words ?: FieldText("", 0, 0), isFresh = true)
        }
        return isFieldOpen
    }

    private val picture = LaunchPicture(pages)

    /** The page as it was when the window was left, over the pages until the live one is there. */
    fun showPicture(picture: Bitmap, fades: Boolean) = this.picture.show(picture, fades)

    fun hidePicture() = picture.hide()

    // --- The sheet ---

    val isSheetOpen get() = sheetNow?.isOpen == true
    /** Also on its way out. */
    private val isSheetShown get() = sheetNow?.visibility == VISIBLE
    private val isMenuShown get() = lazyMenu.isInitialized() && lazyMenu.value.visibility == VISIBLE
    val isMenuOpen get() = lazyMenu.isInitialized() && lazyMenu.value.isOpen
    private val isLabelShown get() = lazyLabel.isInitialized() && largeLabel.isShowing
    /** What lies over the bar. */
    private val hasCover: Boolean get() = isSheetOpen || isFieldOpen || isMenuOpen
    private val isCovered get() = hasCover || isLabelShown
    private fun coversChanged() {
        dictation?.lookAtStop()
        if (isLabelShown && (isMenuOpen || isFieldOpen && !isLabelOfSheet || isSheetOpen != isLabelOfSheet)) return dropLabel()
        if (isCovered) hideSuggestion()
        coverChanged?.invoke(isCovered)
        showSigns()
        lookAtReminder()
    }

    // Each opening is another thing to Back, which never closes the next one of its kind.
    private var sheetOpening: UUID? = null
    private var menuOpening: UUID? = null
    private var labelOpening: UUID? = null
    private var fieldOpening: UUID? = null
    private fun nextOpening() = UUID(0, ++openings)

    /** The first frame has come. */
    private var mayReopen = false

    private fun reopen() {
        if (!isAttachedToWindow) return
        mayReopen = true
        // The field first: the sheet lies over it, and takes the keys from it.
        values.address?.let {
            values.address = null
            // A field that is open has newer words.
            if (!isFieldOpen) openField(it, comesBack = true)
        }
        // Every sheet: each shows or leads to what the window's profile has, and nobody knows that before.
        if (!arePlacesReady) return
        val was = waiting ?: return
        val feature = features.of(was.id)
        if (feature != null) return open(was.id, feature)
        // What it was about has gone.
        if (was.id != SHEET) { waiting = null; return }
        // The field that came back may lie under it.
        openWithMarks(SheetStop.entries.firstOrNull { it.name == was.stop } ?: more.stops.first()) { waiting === was }
    }

    /** A sheet is on its way in. What ends for it may ask for another one, which does not come. */
    private var isPlaceTaken = false

    private inline fun takingThePlace(comes: () -> Unit) {
        isPlaceTaken = true
        try { comes() } finally { isPlaceTaken = false }
    }

    /** What the page sheet was opened for. All that it says and does is of this page until it closes: nothing in it changes under a finger when another page comes. */
    private class Shown(val page: HeldPage?, val marks: PageMarks?, val rules: ControlRules, val facts: PageSheetFacts)
    private var shown: Shown? = null
    private var reading: Any? = null

    /** The sheet opens complete: whether the page is kept is read first, which is one row by its index. */
    private fun openWithMarks(stop: SheetStop = more.stops.first(), isWanted: () -> Boolean = { !hasCover }) {
        reading = null
        val held = page.address?.let(actions::held)
        if (held == null || !(rules.favorite || rules.readLater) || !arePlacesReady) return open(stop)
        val asks = Any()
        reading = asks
        actions.marks(held) { found ->
            // A second tap, or something that lies over the page by now: no sheet comes late over that.
            if (reading !== asks) return@marks
            reading = null
            if (!isAttachedToWindow || !isWanted()) return@marks
            // Another page came meanwhile: the answer is not its.
            if (page.address == held.address) open(stop, held, found) else open(stop)
        }
    }

    private fun open(stop: SheetStop, held: HeldPage? = page.address?.let(actions::held), marks: PageMarks? = null) {
        if (isPlaceTaken) return
        waiting = null
        val model = sheetModel(marks)
        if (!more.isThere(model)) return
        pageSheet.value = model
        shown = Shown(held, marks, rules, facts(marks))
        siteOf = PageOrigin.of(page.address.orEmpty())
        siteShown = site
        takingThePlace {
            // One that still leaves.
            feature?.sheet?.end()
            rise(sheet)
        }
        sheet.moveTo(stop)
    }

    /** The one way in for every sheet. */
    private fun rise(sheet: PlainSheet) {
        dictation?.stop()
        // Else it would lie over the sheet.
        if (lazyMenu.isInitialized()) lazyMenu.value.end()
        dropLabel()
        find.close()
        if (!sheet.isOpen) sheetOpening = nextOpening()
        sheet.open()
        // Made before the sheet, it would lie under it.
        if (lazyLabel.isInitialized()) Cover.bringToFront(largeLabel)
    }

    // --- The sheets of the features ---

    /**
     * Opens the feature's sheet [name] over all of the screen, a card where the window is wide. Under another sheet, also one that still leaves, it does not come: what a sheet leads to is asked for
     * once that has gone. Nor before the window's store is read: until then nobody knows whose history it would show.
     *
     * @param closed runs once it is gone, whatever closed it; not in a window that Android has made anew meanwhile
     * @return whether it opens
     */
    fun present(name: String, closed: () -> Unit = {}): Boolean {
        val feature = features.of(name) ?: return false
        if (!arePlacesReady || isPlaceTaken || isSheetShown || this.feature != null || !isAttachedToWindow) return false
        Signposter.event(feature.signpost)
        open(name, feature, closed)
        return true
    }

    private fun open(name: String, feature: FeatureSheet, closed: () -> Unit = {}) = takingThePlace {
        // On its first page, whatever an opening before remembered. One that comes back has what the person had not finished in it.
        if (waiting?.id != name) values.forget(name)
        waiting = null
        lateinit var opened: Feature
        val menu = lazyMenu.value
        val content = feature.content(context, SheetPlace(name, menu) { then ->
            if (opened.sheet.isOpen) {
                opened.then = then
                opened.sheet.close()
            }
        })
        val sheet = PlainSheet(context, content, listOf(SheetStop.Large), context.getString(feature.title))
        val pages = content as? SheetPages
        opened = Feature(name, sheet, pages)
        pages?.turned = {
            opened.moves++
            coversChanged()
        }
        this.feature = opened
        // As a window goes, its sheet's content has left it before the sheet, and nobody closed anything.
        join(sheet) {
            if (content.view.isAttachedToWindow) {
                opened.then?.invoke()
                closed()
            }
        }
        rise(sheet)
        // Made before the sheet, it would lie under it.
        Cover.bringToFront(menu)
    }

    private val inWindow = IntArray(2)

    /** Where a wide window's sheet hangs from. False while the bar has no More. */
    private fun placeOfMore(into: RectF): Boolean {
        val more = bar.findViewById<View>(R.id.browserMore)?.takeIf { it.isShown && it.width > 0 } ?: return false
        more.getLocationInWindow(inWindow)
        into.set(inWindow[0].toFloat(), inWindow[1].toFloat(), inWindow[0] + more.width.toFloat(), inWindow[1] + more.height.toFloat())
        return true
    }

    // --- The page sheet ---

    private val pageSheet = MutableStateFlow(PageSheetModel())
    /** What was chosen in the sheet, which goes first. */
    private var afterSheet: (() -> Unit)? = null

    /** The app's places dim until the window's store has been read. */
    var arePlacesReady = false
        set(value) {
            if (field == value) return
            field = value
            // A place that waits under a finger comes alive where it stands.
            if (isSheetOpen && feature == null) shown?.let { pageSheet.value = sheetModel(it.rules, it.facts.copy(arePlacesReady = value)) }
            // Not at once: whoever tells it may put another screen here in the same turn.
            if (value && mayReopen) post(::reopen)
        }

    /** Its row in the sheet says so as the sheet opens. */
    var runningDownloads = 0

    /** Without all of its facts yet: profiles and the site's choices come with their steps. */
    private fun facts(marks: PageMarks?) =
        page.address?.let { PageSheetFacts(HostDisplay.host(it)?.removePrefix("www.") ?: it, page.notSecure, marks = marks, site = site) }.let { it ?: PageSheetFacts() }.copy(arePlacesReady = arePlacesReady, runningDownloads = runningDownloads)
    private fun sheetModel(marks: PageMarks? = null) = sheetModel(rules, facts(marks))
    private fun sheetModel(rules: ControlRules, facts: PageSheetFacts) = PageSheetModel.of(rules, facts, isBuiltForSite = more::has)

    private inner class SheetTaps : PageSheetActions {
        /** What leads elsewhere waits until the sheet has gone. */
        override fun chosen(item: PageSheetItem) {
            if (!sheet.isOpen) return
            when (item) {
                PageSheetItem.SiteSettings -> openSiteMenu()
                PageSheetItem.CopyLink -> shown?.page?.let { actions.copy(it.address) }
                PageSheetItem.Back -> close(actions::back)
                PageSheetItem.Forward -> close(actions::forward)
                PageSheetItem.Reload -> close(actions::reload)
                PageSheetItem.Stop -> close(actions::stop)
                PageSheetItem.Find -> close { find.open(nextOpening(), keyboard, hasKeyboard) }
                PageSheetItem.Share -> shown?.page.let { held -> close { held?.let(actions::share) } }
                PageSheetItem.NewTab -> close(actions::newTab)
                PageSheetItem.AllTabs -> close(actions::showAllTabs)
                // Saved at the tap: a window that Android makes anew while the sheet leaves forgets what waits for that.
                PageSheetItem.Favorite -> shown?.run { if (page != null && marks != null) close(actions.setFavorite(page, isOne = !marks.isFavorite)) }
                PageSheetItem.ReadLater -> shown?.run { if (page != null && marks != null) close(actions.setSaved(page, isOne = !marks.isSaved)) }
                PageSheetItem.History -> close { val _ = present(HISTORY_SHEET) }
                PageSheetItem.Downloads -> close { val _ = present(DOWNLOADS_SHEET) }
                PageSheetItem.ReadingList -> close { val _ = present(READING_LIST_SHEET) }
                PageSheetItem.Favorites -> close { val _ = present(FAVORITES_SHEET) }
                PageSheetItem.Settings -> close { val _ = present(SETTINGS_SHEET) }
                else -> error("${item.name} waits for ${item.waitsFor}")
            }
        }

        /** The field starts as the sheet begins to go, so the two pass in one motion. */
        override fun editAddress() { if (sheet.handOver()) openField(isHandedOver = true) }
    }

    private fun close(then: () -> Unit) {
        if (!sheet.isOpen) return
        afterSheet = then
        sheet.close()
    }

    // --- Site Settings ---

    private var siteOpening: PlainMenu.Opening? = null
    /** What the sheet was opened for, and what holds there. A page may go to another origin by itself while the menu is open or leaves: that one was not meant. */
    private var siteOf = PageOrigin.unknown
    private var siteShown = SiteFacts()
    private val siteRows by lazy(LazyThreadSafetyMode.NONE) { SiteSettingsMenu(MenuWords.Of(context), ::siteChosen) }

    /** Its rows are those of the sheet's opening, and none moves under a finger; what they say is what holds now. */
    private fun siteMenu() = siteRows.of(pageSheet.value.siteSettings, rules, siteShown)

    /** From its row, over the sheet, which stays under it. */
    private fun openSiteMenu() {
        val menu = lazyMenu.value
        // Made before the sheet, it would lie under it.
        Cover.bringToFront(menu)
        siteOpening = menu.open(siteMenu(), null, closed = ::gone) { sheet.place(PageSheetItem.SiteSettings.id, it) }
    }

    private fun isSameSite(with: PageOrigin = siteOf) = with.address == PageOrigin.of(page.address.orEmpty()).address

    /** The menu of the pill's glyph. A choice counts for the site that it was opened on, from any of its tabs, while the window has the same profile. One that turned private has another screen. */
    private fun openAppearance(button: BarButton) {
        val of = PageOrigin.of(page.address.orEmpty())
        val profile = actions.profile
        val rows = SiteSettingsMenu(MenuWords.Of(context)) { choice ->
            if (isSameSite(of) && isAttachedToWindow && actions.profile == profile) {
                choice.haptic?.let(Haptics::play)
                actions.site(choice, of)
            }
        }
        openMenu(rows.ofPageAppearance(rules, site), button)
    }

    /** A step of the zoom shows in the open menu. Any other choice is saved at once as well, and seen and felt when the sheet has gone. */
    private fun siteChosen(choice: SiteChoice) {
        // A report says itself whose it is.
        fun isMeant() = choice is SiteChoice.PrivacyReport || isSameSite()
        val then = if (isMeant()) actions.site(choice, siteOf) else null
        fun act() {
            if (!isMeant()) return
            choice.haptic?.let(Haptics::play)
            then?.invoke()
        }
        if (choice is SiteChoice.Zoom) act() else close(::act)
    }

    /** Before Android saves the window, and before this goes. */
    fun keep() {
        // Its page may be another one by the time the sheet has gone.
        afterSheet = null
        feature?.then = null
        val text = field?.text?.takeIf { isFieldOpen }
        // Without a field of ours, one that waits for the first frame is still wanted.
        if (field != null) values.address = text?.let { FieldText("${it.text}", maxOf(it.selectionStart, 0), maxOf(it.selectionEnd, 0)) }
        values.sheet = waiting ?: if (!isSheetOpen) null else feature?.let { OpenSheet(it.name) } ?: OpenSheet(SHEET, sheet.stop.name)
    }

    // --- A command from outside ---

    private val whenClear = WhenClear()

    /** Something else is opened: what the person had typed is thrown away, as on the iPhone, and what waits to come back with the first frame too. */
    private fun leaveField() {
        values.address = null
        closeField(animates = false)
        // One that was on its way out already.
        if (field?.visibility == VISIBLE) go(Morph.Close, animates = false)
    }

    /** The private tabs are locked: nothing is typed under that, and what waits for a sheet to go, to share the page for one, does not open over it. */
    fun endTyping() {
        afterSheet = null
        feature?.then = null
        leaveField()
        find.finish()
    }

    override fun clear(then: () -> Unit) {
        waiting = null
        afterSheet = null
        feature?.then = null
        dropLabel()
        leaveField()
        find.finish()
        if (!isSheetShown && !isMenuShown) return then()
        whenClear.add(then)
        if (isMenuShown) lazyMenu.value.close()
        if (isSheetShown) sheetNow?.close()
    }

    override fun replaced() = whenClear.answer()

    /** A sheet or a menu has gone. Who waits is answered by the last of them. */
    private fun gone() {
        if (!isSheetShown && !isMenuShown) whenClear.answer()
    }

    // --- Back ---

    /** [page] with what this screen has over it, also while that is leaving. */
    fun backState(page: BackState) = page.copy(
        menu = if (isLabelShown) labelOpening else menuOpening.takeIf { isMenuShown },
        sheet = sheetOpening?.takeIf { isSheetShown }?.let { BackPages(it, feature?.deeper?.depth ?: 0, feature?.moves ?: 0) },
        search = fieldOpening.takeIf { isFieldOpen },
        find = find.opening,
    )

    /** The finger holds Back, [progress] of the way. */
    fun backHeld(progress: Float) {
        if (isMenuOpen) return
        if (isSheetOpen) {
            feature?.deeper?.let { return it.backHeld(progress) }
            sheetNow?.let { return it.backHeld(progress) }
        }
        if (!isFieldOpen || pull.isOn || isSheetShown) return
        take()
        move(heldFrom * (1 - SearchSheet.BACK * progress))
    }

    fun backCancelled() {
        if (isSheetOpen) {
            feature?.deeper?.let { return it.backCancelled() }
            sheetNow?.let { return it.backCancelled() }
        }
        if (isFieldOpen && isHeld && !pull.isOn) stay()
    }

    /** @return whether something of the screen took it */
    fun back(): Boolean = when {
        isLabelShown -> true.also { dropLabel() }
        isMenuOpen -> true.also { lazyMenu.value.close() }
        // On its way out the sheet still holds the keys, and nobody types into it any more.
        isSheetOpen && feature?.deeper?.pop() == true -> true
        isSheetOpen -> true.also { if (sheetNow?.askToClose() == true) keys.passOn(::takeKeys) }
        // One is on its way out, and was meant.
        isMenuShown || isSheetShown -> true
        isFieldOpen -> true.also { dismiss(SearchSheet.Dismissal.Back) }
        find.isOpen -> true.also { find.close() }
        else -> false
    }

    // --- The keys ---

    /** Unless something that shows has them by now. */
    private fun takeKeys() {
        if (!isAttachedToWindow || isSheetOpen || isMenuOpen) return
        if (isFieldOpen) {
            val _ = field?.text?.requestFocus()
            return
        }
        if (find.isOpen) return find.takeKeys()
        val holder = findFocus()
        if (holder == null || !holder.isShown || sheetNow?.let { isIn(holder, it) } == true) requestFocus()
    }

    private fun isIn(view: View, group: View) = generateSequence(view) { it.parent as? View }.any { it === group }

    /** The first key after a finger only chooses a place for the keys, and that may be in a bar that is away. */
    override fun requestChildFocus(child: View?, focused: View?) {
        super.requestChildFocus(child, focused)
        if (child === bar) travel.reveal(ChromeRevealReason.State)
    }

    /** The Tab key leaves the page for a bar that is not there: it comes back first, and can take the keys at once. */
    override fun focusSearch(focused: View?, direction: Int): View? {
        travel.reveal(ChromeRevealReason.State)
        return super.focusSearch(focused, direction)
    }

    /** What lies over the screen has the keys to itself. This view would take them from it, and nobody sees that. */
    override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
        val had = views.size
        super.addFocusables(views, direction, focusableMode)
        if (isSheetShown || isMenuShown || isFieldOpen) views.subList(had, views.size).remove(this)
    }

    /** A finger opened the label or the menu, so the keys are still where they were. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_ESCAPE) return super.dispatchKeyEvent(event)
        val isUp = event.action == KeyEvent.ACTION_UP && !event.isCanceled
        if (isLabelShown || isMenuOpen) {
            if (isUp) back()
            return true
        }
        if (super.dispatchKeyEvent(event)) return true
        // The fields answer for themselves; the search's handle, and the page under Find, have nobody else.
        if (isSheetOpen || !isFieldOpen && !find.isOpen) return false
        if (isUp) if (isFieldOpen) dismiss(SearchSheet.Dismissal.Escape) else find.close()
        return true
    }

    /** Before the keyboard on the screen sees a key: it would write it into the field that has left. */
    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean {
        keys.settle()
        return super.dispatchKeyEventPreIme(event)
    }

    companion object {
        /** The sheet behind More. The features' have names of their own ([FeatureSheets]). */
        const val SHEET = "more"

        /** Of all screens: the window's next one opens a sheet too, and a finger that holds Back since this one must not close that. Main thread. */
        private var openings = 0L
    }
}
