package com.plainbrowser.ui.tabgallery

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewStructure
import android.view.WindowInsets
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.plainbrowser.core.browsercore.CloseAllWording
import com.plainbrowser.core.browsercore.CloseOthersWording
import com.plainbrowser.core.browsercore.GalleryRules
import com.plainbrowser.core.browsercore.GalleryState
import com.plainbrowser.core.browsercore.LayoutRect
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.platform.strings.localizedString
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.designsystem.HeldThing
import com.plainbrowser.ui.designsystem.LargeLabelPopup
import com.plainbrowser.ui.designsystem.PaperToastView
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.Toast
import com.plainbrowser.ui.designsystem.atTheBottom
import com.plainbrowser.ui.designsystem.closeQuestion
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.withPrivateLook
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job

/**
 * The tab gallery: every open tab of one list as a card (TabGalleryViewController.swift). It lies over the whole window and is always dark; a private list stands on Coal. It owns
 * no tab: [source] does.
 *
 * It is made for one list. Whoever shows the other one makes another gallery.
 *
 * @param scope of the window. What the gallery waits for ends when it leaves the window, and then it does not come back.
 */
@SuppressLint("ViewConstructor")
class TabGalleryView(context: Context, private val source: TabGallerySource, scope: CoroutineScope) : ViewGroup(context) {
    private val own = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
    private val density = resources.displayMetrics.density
    private val isPrivate = source.isPrivate
    private val inside = context.dark().withPrivateLook(isPrivate)
    private val ground = GalleryGround(inside, isPrivate, source, own)
    private val cards = CardsView(inside, source, own)
    private val dots = PageDots(inside)
    private val bar = GalleryBar(inside)
    private val empty = EmptyGallery(inside, isPrivate)
    private val toast = PaperToastView(inside)
    private val largeLabel = LargeLabelPopup(inside)
    /** In the window's own look and at its text size: only what lies on the gallery's ground is always dark. */
    private val menu = PlainMenu(context.withPrivateLook(isPrivate))
    private var isLeavingEmpty = false

    /** On its way out the finger and TalkBack are the page's again: it is no more than a picture, and nothing in it acts. */
    var isLeaving = false
        set(value) {
            field = value
            cards.isLeaving = value
            if (value) menu.close()
            importantForAccessibility = if (value) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }

    /** The plain mark, for an empty tab and an empty list. */
    var mark: Drawable? = null
        set(value) {
            field = value
            cards.mark = value
            empty.mark = value
        }

    /** The window lies on a screen that folds: open it has a tablet's grid, and a phone's menus. */
    var isOnFold by cards::isOnFold
    /** [isOnFold] may say something else now. */
    fun foldsChanged() = menu.requestLayout()

    init {
        clipChildren = false
        // One touch does one thing, however many fingers it has.
        isMotionEventSplittingEnabled = false
        // A finger beside everything is no page's.
        isClickable = true
        // The keys come here while nothing in it has them, for Escape.
        isFocusableInTouchMode = true
        accessibilityPaneTitle = inside.getString(if (isPrivate) Words.string.s_gallery_private_44ecd75e else Words.string.s_tabs_8e5ea509)
        for (view in listOf(ground, cards, dots, empty, bar, toast, largeLabel, menu)) addView(view)
        cards.opened = ::open
        cards.closed = ::close
        cards.leaves = { if (cards.count > 0) leave() }
        cards.dragBegan = { toast.hide(animated = true) }
        cards.paged = dots::show
        cards.held = ::openCardMenu
        cards.placed = { cardsMenu?.moves() }
        bar.menu.setOnClickListener { openMenu() }
        bar.newTab.setOnClickListener { newTab() }
        empty.button.setOnClickListener { newTab() }
        bar.done.setOnClickListener { done() }
        ground.fades = { alpha == 1f }
        followLook {
            cards.pageLook = it
            ground.pageLook = it
        }
    }

    // --- The list ---

    /**
     * As it opens: the tab on screen in the middle, nothing on its way.
     *
     * @param middle another card for the middle
     * @param read the card that TalkBack stood on in the gallery before this one
     */
    fun prepareToShow(middle: TabID? = null, read: TabID? = null) {
        toast.hide(animated = false)
        isLeavingEmpty = false
        cards.open(source.tabs, source.selected, middle, read)
        chrome(mayMove = false)
    }

    /** For a gallery that takes this one's place: its card in the middle, the one that TalkBack stands on, and until when Reopen Tab is offered. */
    val middle get() = cards.focused
    val read get() = cards.read
    val offerEnds get() = toast.ends

    /** The tabs changed elsewhere. */
    fun reload(animated: Boolean) = reload(animated, done = null)

    private fun reload(animated: Boolean, done: (() -> Unit)?) {
        cards.show(source.tabs, source.selected, animated, done)
        chrome()
    }

    private val isSelectedInList get() = source.selected.let { selected -> selected != null && cards.tab(selected) != null }

    private fun state() = GalleryState(listCount = cards.count, closableCount = source.closable.size, hasClosed = source.canReopen, isPrivateList = isPrivate, selectionInList = isSelectedInList)

    /** A finger is on it. */
    private var isTouched = false

    private fun chrome(mayMove: Boolean = true) {
        ground.show(source.selected?.let(cards::tab))
        val isEmpty = cards.count == 0
        empty.visibility = if (isEmpty && !isLeavingEmpty) VISIBLE else GONE
        if (empty.visibility == VISIBLE && cards.read != null) {
            val _ = empty.button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
            cards.readElsewhere()
        }
        // Its New Tab is the empty list's own.
        bar.visibility = if (isEmpty) INVISIBLE else VISIBLE
        val rules = GalleryRules(state())
        bar.setShown(menu = rules.more, newTab = rules.newTabButton, done = rules.done) { mayMove && !isTouched }
        if (isEmpty) toast.hide(animated = false)
        requestLayout()
    }

    // --- What a person does ---

    private fun open(id: TabID) {
        if (isLeaving) return
        toast.hide(animated = true)
        source.open(id)
    }

    private fun leave() {
        Signposter.event(Signposts.galleryBack)
        done()
    }

    /** Closes its menu, and without one leaves. */
    fun back() { if (menu.isOpen) menu.close() else done() }

    /** Back to the tab on screen, without a choice: Done and the space beside the cards. */
    fun done() {
        if (isLeaving) return
        toast.hide(animated = true)
        source.returnToPage()
    }

    private fun newTab() {
        if (isLeaving) return
        Signposter.event(Signposts.galleryNewTab)
        toast.hide(animated = false)
        source.newTab()
    }

    private fun close(id: TabID) {
        if (isLeaving) return
        val interval = Signposter.begin(Signposts.galleryCardClose)
        // It is over once the card has gone and the gap is closed.
        var parts = 2
        val ended = { if (--parts == 0) Signposter.end(Signposts.galleryCardClose, interval) }
        Haptics.play(HapticKind.Close)
        val offersReopen = GalleryRules(state()).reopenToastAfterClose(cardHasPage = cards.tab(id)?.url != null)
        cards.throwAway(id, ended)
        source.close(id)
        if (source.tabs.isEmpty()) {
            isLeavingEmpty = true
            reload(animated = false, ended)
            return source.lastClosed(offersReopen)
        }
        reload(animated = true, ended)
        if (offersReopen) offerReopen() else toast.hide(animated = true)
    }

    private fun openMenu() {
        if (isLeaving) return
        Signposter.event(Signposts.galleryMenu)
        val rules = GalleryRules(state())
        // Another window took back the last closed tab.
        if (!rules.more) return chrome()
        val asked = source.closable
        val question = closeQuestion(CloseAllWording.title(asked.size, isPrivate).read(context::localizedString), "confirm.closeAllTabs") { closeAll(asked) }
        menu.open(galleryMenu(rules, inside::getString, { reopen(source::reopenLast) }) {
            bar.isAside = true
            menu.open(question, bar.menu) { bar.isAside = false }
        }, bar.menu)
    }

    /** At a card: it goes along with it. */
    private var cardsMenu: PlainMenu.Opening? = null

    private fun openCardMenu(id: TabID, card: HeldThing) {
        val tab = cards.tab(id)
        if (isLeaving || tab == null) return cards.lower(card)
        Signposter.event(Signposts.galleryMenu)
        val others = source.others(id)
        val name = others.size.takeIf { it > 0 }?.let { CloseOthersWording.title(it, isPrivate).read(context::localizedString) }
        val acts = CardActs(
            copyLink = {
                Signposter.event(Signposts.galleryCopyLink)
                tab.url?.let(source::copyLink)
                Haptics.play(HapticKind.Success)
            },
            share = {
                Signposter.event(Signposts.galleryShare)
                tab.url?.let(source::share)
            },
            close = { close(id) },
            closeOthers = { if (CloseOthersWording.asks(others.size)) askToCloseOthers(name!!, id, others) else closeOthers(id, others) },
        )
        cardsMenu = menu.open(cardMenu(tab.url != null, name, inside::getString, acts), tab.name ?: inside.getString(Words.string.s_new_tab_b2f8fd63), card) { cards.lower(card) }
        if (cardsMenu?.isOpen != true) cards.lower(card)
    }

    private fun askToCloseOthers(name: String, keeping: TabID, others: List<TabID>) {
        bar.isAside = true
        cardsMenu = menu.open(closeQuestion(name, "confirm.closeOtherTabs") { closeOthers(keeping, others) }, name, closed = { bar.isAside = false }, inside = { cards.visibleAtRest(keeping, it) }) { cards.placeAtRest(keeping, hasTitle = true, it) }
    }

    private fun closeOthers(keeping: TabID, confirmed: List<TabID>) {
        if (isLeaving) return
        Haptics.play(HapticKind.Close)
        val count = source.closeOthers(keeping, confirmed)
        reload(animated = true)
        if (count > 0) offerReopen(count = count) else toast.hide(animated = true)
    }

    private fun closeAll(confirmed: List<TabID>) {
        if (isLeaving) return
        Signposter.event(Signposts.galleryCloseAll)
        Haptics.play(HapticKind.Close)
        val offersReopen = source.closeAll(confirmed)
        isLeavingEmpty = source.tabs.isEmpty()
        reload(animated = false)
        if (isLeavingEmpty) return source.lastClosed(offersReopen)
        if (offersReopen) offerReopen() else toast.hide(animated = true)
    }

    /** Also for the last tab of the other list. */
    fun offerReopen(stay: Toast.Stay = Toast.Stay.Timed(), count: Int = 1) {
        offered = count
        toast.show(reopenToast(context, stay, count) { reopen(source::reopen) })
    }

    /** How many tabs the last offer names. */
    var offered = 1
        private set

    private fun reopen(bringBack: () -> TabID?) {
        if (isLeaving) return
        Signposter.event(Signposts.galleryReopen)
        toast.hide(animated = true)
        val id = bringBack() ?: return
        reload(animated = true)
        Haptics.play(HapticKind.Tap)
        cards.scrollTo(id, animated = true)
    }

    // --- Layout ---

    private var top = 0
    private var left = 0
    private var bottom = 0
    private var right = 0
    private var cameras = emptyList<LayoutRect>()

    /** It comes into a window that stands already, and Android tells such a view of no insets by itself. */
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
    }

    /** TalkBack stands on something in it now, and goes nowhere by itself. */
    override fun onRequestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) cards.readElsewhere()
        return super.onRequestSendAccessibilityEvent(child, event)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        own.cancel()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        left = safe.left
        top = safe.top
        right = safe.right
        bottom = px(insets.atTheBottom(density).safeBottom.toFloat())
        cameras = insets.displayCutout?.boundingRects.orEmpty().map { LayoutRect(dp(it.left), dp(it.top), dp(it.width()), dp(it.height())) }
        requestLayout()
        return insets
    }

    /** An assistant may read a window's words on its own way, also those under the locked screen: it gets none of a private window. */
    override fun dispatchProvideStructure(structure: ViewStructure) = if (isPrivate) onProvideStructure(structure) else super.dispatchProvideStructure(structure)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))

    private val titles = listOf(true, false).associateWith { titlePaint(inside, isCompact = it) }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val (wide, high) = r - l to b - t
        if (wide == 0 || high == 0) return
        for (view in listOf(ground, cards, toast, largeLabel)) place(view, 0, 0, wide, high)
        ground.stand(left, top, right)
        val middle = (left + wide - right) / 2
        bar.measure(MeasureSpec.makeMeasureSpec(wide - left - right - px(Spacing.m) * 2, MeasureSpec.AT_MOST), 0)
        val barBottom = high - max(bottom, px(Spacing.l))
        bar.layout(middle - bar.measuredWidth / 2, barBottom - bar.measuredHeight, middle - bar.measuredWidth / 2 + bar.measuredWidth, barBottom)
        // In the middle of the margin between the cards and the bar.
        val dot = px(PageDots.SIDE)
        val dotsTop = bar.top - (px(TabGalleryMetrics.margin.toFloat()) + dot) / 2
        place(dots, left, dotsTop, wide - right, dotsTop + dot)
        empty.measure(MeasureSpec.makeMeasureSpec(min(wide - px(Spacing.xl) * 2, px(EMPTY_WIDTH)), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val emptyTop = (high - empty.measuredHeight) / 2
        empty.layout(middle - empty.measuredWidth / 2, emptyTop, middle + empty.measuredWidth / 2, emptyTop + empty.measuredHeight)
        toast.setRoom(left + px(Spacing.l), wide - right - px(Spacing.l), bar.top)
        val isCompact = TabGalleryMetrics.isCompact(dp(wide), dp(high))
        val title = titles.getValue(isCompact)
        val isNew = cards.stand(
            TabGalleryMetrics(
                width = dp(wide), height = dp(high), safeTop = dp(top), safeLeft = dp(left), safeBottom = dp(bottom), safeRight = dp(right),
                isCompactWidth = isCompact, titleLineHeight = dp(title.lineHeight.roundToInt()), bottomChrome = max(0.0, dp(high - bottom - bar.top)),
                pageTopInset = if (isCompact) TabGalleryMetrics.cascadeTopInset(dp(wide), dp(high), dp(top)) else 0.0,
                occludedTop = TabGalleryMetrics.occludedTop(cameras, dp(left), dp(wide - right), dp(high)),
            ),
            title,
        )
        // After the cards, whose places it asks for.
        place(menu, 0, 0, wide, high)
        if (isNew) cards.arrive()
    }

    private fun place(view: View, l: Int, t: Int, r: Int, b: Int) {
        view.measure(MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(b - t, MeasureSpec.EXACTLY))
        view.layout(l, t, r, b)
    }

    private fun px(dp: Float) = (dp * density).roundToInt()
    private fun dp(px: Int) = px / density.toDouble()

    // --- The name of a control, large ---

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (isLeaving) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> isTouched = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> isTouched = false
        }
        if (largeLabel.touch(event) { x, y -> if (bar.visibility == VISIBLE && !menu.isOpen) bar.labelledAt(x - bar.left, y - bar.top) else null }) {
            val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (super.dispatchKeyEvent(event)) return true
        if (event.keyCode != KeyEvent.KEYCODE_ESCAPE) return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) back()
        return true
    }

    companion object {
        private const val EMPTY_WIDTH = 360f

        /** For the page too, where the gallery has gone with its last card. */
        fun reopenToast(context: Context, stay: Toast.Stay, count: Int = 1, action: () -> Unit) = Toast(
            "", button = Toast.Button(CloseOthersWording.reopen(count).read(context::localizedString), Glyph.ReopenTab, identifier = "reopenTab"),
            stay = stay, announcement = context.getString(if (count == 1) Words.string.s_tab_closed_1d881d84 else Words.string.s_tabs_closed_c37acf49), action = action,
        )

        /** The night's look whatever the phone's is, and text up to the size that the cards' rows hold. */
        private fun Context.dark(): Context {
            val own = Configuration(resources.configuration)
            own.uiMode = own.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or Configuration.UI_MODE_NIGHT_YES
            own.fontScale = min(own.fontScale, MOST_TEXT)
            return object : ContextThemeWrapper(this, 0) {}.apply { applyOverrideConfiguration(own) }
        }

        /** The iPhone's largest usual size over its normal one. */
        private const val MOST_TEXT = 1.35f
    }
}
