package com.plainbrowser.ui.tabgallery

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.SystemClock
import android.text.TextPaint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityNodeInfo.CollectionInfo
import android.widget.HorizontalScrollView
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.designsystem.HeldThing
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.crossfade
import com.plainbrowser.ui.tabgallery.CardTouch.Turn
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The gallery's cards and their scroll (TabGalleryViewController.swift). It holds about ten cards, whatever the number of tabs, and works out where each one shows from its place in the list, its motion
 * and the scroll: with translation, scale and height alone. A scroll makes no layout, so nothing here may call `requestLayout`; a card that comes in between is laid out by itself.
 *
 * @param scope of the pictures that are on their way. Its dispatcher begins each of them, so that a gallery that is gone asks for none.
 */
@SuppressLint("ViewConstructor")
internal class CardsView(context: Context, private val pictures: GalleryPictures, private val scope: CoroutineScope) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val stage = ViewStage(this)

    var opened: (TabID) -> Unit = {}
    var closed: (TabID) -> Unit = {}
    /** A long press on a card, which comes to rest in the middle for its menu. */
    var held: (TabID, HeldThing) -> Unit = { _, _ -> }
    /** The cards have their places for this frame. */
    var placed: () -> Unit = {}
    /** A tap or a swipe up beside the cards. */
    var leaves: () -> Unit = {}
    var dragBegan: () -> Unit = {}
    /** The page of the grid that shows, and how many there are. */
    var paged: (page: Int, pages: Int) -> Unit = { _, _ -> }

    private var order: List<GalleryTab> = emptyList()
    private var slots: Map<TabID, Int> = emptyMap()
    private var selected: TabID? = null
    val count get() = order.size
    fun tab(id: TabID): GalleryTab? = slots[id]?.let(order::get)

    private var metrics = TabGalleryMetrics(0.0, 0.0, isCompactWidth = true, titleLineHeight = 0.0)
    private lateinit var title: TextPaint
    private val hasSize get() = metrics.width > 0

    private val cards = HashMap<TabID, TabCardView>()
    private val pool = ArrayList<TabCardView>()
    private val shown = HashSet<TabID>()
    private var warmed = IntRange.EMPTY

    private val motion = CardMotion(::place)
    private val scroll = CardScroll(::place)

    /** The page's look, for the paper of a card without a picture. */
    var pageLook = Look.Day
        set(value) {
            field = value
            dress()
        }
    var mark: Drawable? = null
        set(value) {
            field = value
            dress()
        }

    init {
        id = R.id.tabGallery
        clipChildren = false
        isFocusable = false
        // What two fingers do on two cards is one touch, the first one's.
        isMotionEventSplittingEnabled = false
    }

    private fun dress() {
        for (card in cards.values) card.dress(pageLook, mark)
        for (card in pool) card.dress(pageLook, mark)
    }

    // --- Sizes ---

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = Unit

    private fun counted(metrics: TabGalleryMetrics) = metrics.copy(centeredRow = if (count == 1) 1 else 0, tabCount = count)

    /** The window, the bar or the text has another size. The card in the middle stays there. */
    /** @return whether the cards have other places now */
    fun stand(next: TabGalleryMetrics, title: TextPaint): Boolean {
        val counted = counted(next)
        if (counted == metrics && this::title.isInitialized) return false
        this.title = title
        val focused = if (hasSize) focusedSlot() else slots[opensAt] ?: 0
        apply(counted, focused)
        place()
        readOn()
        return true
    }

    private fun apply(next: TabGalleryMetrics, focused: Int) {
        metrics = next
        warmed = IntRange.EMPTY
        motion.reset()
        dropLifts()
        endScroll()
        scroll.stand(restingOffset(focused))
        if (touch.holdsScroll) takeHold()
        for (card in cards.values) size(card)
        for (card in pool) size(card)
    }

    private fun size(card: TabCardView) =
        card.setSize(px(metrics.cardWidth), px(metrics.cardHeight), px(metrics.headerHeight), title, metrics.siteColumnShare)

    private fun px(dp: Double) = (dp * density).roundToInt()

    private fun restingOffset(slot: Int) = min(metrics.restingOffset(slot), metrics.maxOffset(count))

    private fun focusedSlot(): Int {
        val stop = rounded(scroll.offset / metrics.snapUnit).toInt()
        return (if (metrics.isCascade) stop else stop * metrics.cardsPerPage).coerceIn(0, max(0, count - 1))
    }

    // --- The list ---

    /** The card that is in the middle before there is a size. */
    private var opensAt: TabID? = null
    /** The card in the middle. */
    val focused: TabID? get() = if (hasSize) order.getOrNull(focusedSlot())?.id else opensAt

    /** Everything as if it had been so all the time, with the tab on screen in the middle, or [middle]. */
    fun open(tabs: List<GalleryTab>, selected: TabID?, middle: TabID?, read: TabID?) {
        for (card in cards.values.toList()) recycle(card)
        list(tabs, selected)
        opensAt = middle?.takeIf { it in slots } ?: selected
        reading = read?.let { it.takeIf(slots::containsKey) ?: opensAt?.takeIf(slots::containsKey) ?: order.firstOrNull()?.id ?: it }
        if (!hasSize) return
        apply(counted(metrics), slots[opensAt] ?: 0)
        place()
        readOn()
    }

    private fun list(tabs: List<GalleryTab>, selected: TabID?) {
        order = tabs
        slots = tabs.indices.associateBy { tabs[it].id }
        this.selected = selected
        warmed = IntRange.EMPTY
    }

    /**
     * Another list, or other tabs in it. Cards that moved slide to their new places, new ones grow in, and those of closed tabs fly away.
     *
     * @param done once all of it rests
     */
    fun show(tabs: List<GalleryTab>, selected: TabID?, animated: Boolean, done: (() -> Unit)? = null) {
        val interval = Signposter.begin(Signposts.galleryReload)
        val before = order
        val slotsBefore = slots
        val wasRead = read
        list(tabs, selected)
        if (wasRead != null && wasRead !in slots) reading = before.nextOf(wasRead, slots::containsKey) ?: order.firstOrNull()?.id ?: wasRead
        val ended = {
            Signposter.end(Signposts.galleryReload, interval)
            done?.invoke()
            Unit
        }
        if (!hasSize) return ended()
        val next = counted(metrics)
        val isResized = next.cardWidth != metrics.cardWidth || next.cardHeight != metrics.cardHeight
        val regrids = !metrics.isCascade && (next.centeredRow != metrics.centeredRow || next.isSparse != metrics.isSparse || next.centeredRows != metrics.centeredRows)
        val moves = animated && !MotionPolicy.reduces
        for (card in cards.values.toList()) if (card.id !in slots) throwAway(card, moves)
        // Also those without a view.
        for (id in lifts.keys.toList()) if (id !in slots) endLift(id)

        val changes = {
            if (isResized) apply(next, focusedSlot()) else metrics = next
            val end = metrics.maxOffset(count)
            val over = scroll.offset - end
            if (over > 0) {
                if (!touch.holdsScroll) endScroll()
                scroll.stand(end)
            } else {
                scroll.keepWithin(end, stage)
            }
            // A finger goes on from what shows now.
            if (touch.holdsScroll) takeHold()
            for ((id, card) in cards) slots[id]?.let { configure(card, order[it]) }
            over
        }
        if (animated && (!moves || regrids)) {
            fade(ended) {
                val _ = changes()
                motion.reset()
                place()
            }
            return readOn()
        }
        val over = changes()
        if (moves) {
            // Those that are far off the screen before and after need no motion.
            val near = metrics.candidates(scroll.offset, count).let { it.first - NEAR..it.last + NEAR }
            for ((id, slot) in slots) {
                val old = slotsBefore[id]
                if (old == null) { if (before.isNotEmpty()) motion.grow(id) } else if (slot in near || old in near) motion.displace(id, (old - slot).toDouble())
            }
            if (over > 0) motion.shiftScroll(over)
        } else if (slots != slotsBefore) {
            motion.reset()
        }
        place()
        motion.run(stage, ended)
        readOn()
    }

    private var fades = 0

    /** The old picture lies over the new places until it is gone. Nobody can aim at what is under it, so the cards take no finger meanwhile. */
    private fun fade(done: () -> Unit = {}, changes: () -> Unit) {
        dropTouch()
        fades++
        crossfade(completion = {
            fades--
            done()
        }, changes = changes)
    }

    // --- Each frame ---

    private fun place() {
        if (!hasSize) return
        val offset = scroll.offset + motion.scrollShift
        shown.clear()
        val range = metrics.candidates(offset, count)
        for (slot in range) place(order[slot], slot, offset)
        if (motion.hasMovingCards) motion.forEachMovingCard { id -> slots[id]?.let { place(order[it], it, offset) } }
        if (cards.size > shown.size) for (card in cards.values.toList()) if (card.id !in shown) recycle(card)
        warm(range)
        if (!metrics.isCascade) paged(rounded(scroll.offset / metrics.snapUnit).toInt(), metrics.stopCount(count)) else paged(0, 0)
        reading?.let(cards::get)?.let { next ->
            reading = null
            val _ = next.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
        placed()
    }

    private fun place(tab: GalleryTab, index: Int, offset: Double) {
        if (tab.id in shown) return
        val slot = index + motion.slotOffset(tab.id)
        val at = metrics.placement(slot, offset)
        val appearance = motion.appearance(tab.id)
        val raised = raised?.takeIf { it.id == tab.id }
        val scale = at.scale * (GROWS_FROM + (1 - GROWS_FROM) * appearance)
        val half = metrics.cardWidth * scale / 2
        if (at.center.x + half <= -1 || at.center.x - half >= metrics.width + 1) return
        if (metrics.isCascade && (at.r < CascadeCurve.farthestLeft || at.r > CascadeCurve.farthestRight)) return
        shown += tab.id
        val card = cards[tab.id] ?: take(tab)
        card.translationX = ((at.center.x * density) - card.pivotX).roundToInt().toFloat()
        val lift = lifts[tab.id]?.offset ?: 0.0
        card.translationY = ((at.center.y + lift * scale) * density).toFloat() - card.pivotY
        card.scaleX = scale.toFloat()
        card.scaleY = scale.toFloat()
        card.raise(raised?.across ?: 0f, raised?.down ?: 0f, raised?.scale ?: 1f)
        card.alpha = appearance.toFloat().coerceIn(0f, 1f)
        // Later cards lie on top.
        card.translationZ = if (raised != null) count + 1f else slot.toFloat()
        if (!metrics.isCascade) return card.uncover(1f, card.width.toFloat())
        val left = at.center.x - half
        var right = min(at.center.x + half, metrics.width - metrics.safeRight)
        if (index + 1 < count) {
            val next = metrics.placement(slot + 1, offset)
            right = min(right, next.center.x - metrics.cardWidth * next.scale / 2)
        }
        val visible = max(0.0, right - max(left, metrics.safeLeft))
        card.uncover(CardTitle.alpha(visible / max(1.0, half * 2)).toFloat(), (visible / scale * density).toFloat())
    }

    private fun take(tab: GalleryTab): TabCardView {
        val card = pool.removeLastOrNull() ?: TabCardView(context).also {
            it.dress(pageLook, mark)
            // Without a layout of the window, which a new view would ask for.
            addViewInLayout(it, -1, generateDefaultLayoutParams(), true)
        }
        card.visibility = VISIBLE
        size(card)
        cards[tab.id] = card
        card.opens = { opened(tab.id) }
        card.closes = { closed(tab.id) }
        card.holds = { hold(tab.id) }
        configure(card, tab)
        return card
    }

    private fun recycle(card: TabCardView) {
        forget(card.id ?: return)
        rest(card)
    }

    /** Its view is another tab's from now on, or nobody's. A finger that still waited on it does nothing more. */
    private fun forget(id: TabID) {
        cards -= id
        if (raised?.id == id) raised = null
        if (touch.mayLift(id)) dropTouch()
    }

    private fun rest(card: TabCardView) {
        card.rest()
        card.visibility = INVISIBLE
        pool += card
    }

    private fun configure(card: TabCardView, tab: GalleryTab) {
        card.show(tab, isSelected = tab.id == selected, edge = !metrics.isCascade)
        if (tab.picture == null) {
            card.pictureAsked = null
            return card.showPicture(null)
        }
        if (card.pictureAsked == tab.picture) return
        card.pictureAsked = tab.picture
        pictures.cached(tab.id)?.let { return card.showPicture(it) }
        // The older picture of the same tab stays until the new one is there.
        scope.launch {
            val picture = pictures.picture(tab.id)
            if (card.id == tab.id && card.pictureAsked == tab.picture) card.showPicture(picture)
        }
    }

    /** The pictures of the next few cards on both sides, before they come on the screen. */
    private fun warm(range: IntRange) {
        if (range == warmed || range.isEmpty()) return
        warmed = range
        for (slot in max(0, range.first - AHEAD)..min(count - 1, range.last + AHEAD)) {
            val tab = order[slot]
            if (tab.id in shown || tab.picture == null || pictures.cached(tab.id) != null) continue
            scope.launch { val _ = pictures.picture(tab.id) }
        }
    }

    // --- A card that goes ---

    /**
     * The card of a tab that is being closed goes at once, from where a finger left it and as fast, and the others close the gap once the list has said so. [done] runs when it is off the
     * screen.
     */
    fun throwAway(id: TabID, done: () -> Unit) {
        val card = cards[id]
        if (card == null) {
            endLift(id)
            return done()
        }
        if (card.isRead) reading = id
        throwAway(card, animated = true, done)
    }

    private fun throwAway(card: TabCardView, animated: Boolean, done: () -> Unit = {}) {
        val id = card.id ?: return done()
        forget(id)
        motion.forget(id)
        val thrown = lifts[id]?.speed ?: 0.0
        endLift(id)
        val gone = {
            rest(card)
            done()
        }
        if (!animated) return gone()
        card.takesTouches = false
        card.opens = {}
        card.closes = {}
        card.holds = { false }
        card.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val (from, scale, ink) = Triple(card.translationY, card.scaleX, card.alpha)
        val ended = {
            card.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
            gone()
        }
        if (MotionPolicy.reduces) {
            // Nothing moves: it fades where it is.
            return card.crossfade(completion = ended) { card.alpha = 0f }
        }
        // Until its lower edge is above the window.
        val bottom = from + card.pivotY + (card.height - card.pivotY) * scale
        val way = -(bottom + Spacing.xl * density).toDouble()
        val speed = thrown * scale * density
        SpringDriver(Motion.cardThrow, restDistance = density / 2.0).animate(way, ViewStage(this, card), velocity = speed, completion = ended) {
            val gone = if (way == 0.0) 1.0 else (it / way).coerceIn(0.0, 1.0)
            val small = (1 - (1 - Motion.closeScale) * gone).toFloat()
            card.translationY = from + it.toFloat()
            card.scaleX = scale * small
            card.scaleY = scale * small
            card.alpha = ink * (1 - min(1.0, gone / FADED_AT)).toFloat()
        }
    }

    // --- A card whose menu is open ---

    /** As [TabGalleryView.isOnFold]. */
    var isOnFold: () -> Boolean = { false }

    private var raised: RaisedCard? = null

    private fun hold(id: TabID): Boolean {
        if (isLeaving || fades > 0 || id !in cards) return false
        // What the finger does from here on is nobody's: it neither opens the card nor lifts it.
        if (touch.isDown) touch.finish()
        reveal(id)
        val before = raised
        before?.end()
        val card = (if (before?.id == id) RaisedCard(id, before.across, before.down, before.scale) else RaisedCard(id)).also { raised = it }
        place()
        held(id, card)
        return true
    }

    /** A card of the stack comes to rest in the middle, from where it shows. */
    private fun reveal(id: TabID) {
        if (!metrics.isCascade) return
        val to = restingOffset(slots.getValue(id))
        val from = scroll.offset
        if (abs(to - from) <= 0.5) return
        endScroll()
        scroll.stand(to)
        motion.shiftScroll(from - to)
        motion.run(stage)
    }

    /** Lies over the other cards, and goes out of the menu's way. */
    private inner class RaisedCard(val id: TabID, across: Float = 0f, down: Float = 0f, scale: Float = 1f) : HeldThing {
        override val corner get() = Radius.large * scale * (cards[id]?.scaleX ?: 1f)
        override val isSpacious get() = !metrics.isCascade
        override val hasNarrowMenu get() = isSpacious && !isOnFold()
        var across = across
            private set
        var down = down
            private set
        var scale = scale
            private set
        private var goesAcross = across
        private var goesDown = down
        private var goesTo = scale
        private val way = SpringDriver(Motion.cardReturn, restDistance = 0.002)
        private var isOver = false

        override fun rests(at: RectF) = placeAtRest(id, hasTitle = false, at)

        override fun shows(at: RectF): Boolean {
            val card = cards[id] ?: return false
            card.face.getLocationInWindow(here)
            at.set(here[0].toFloat(), here[1].toFloat(), here[0] + card.face.width * card.scaleX * scale, here[1] + card.face.height * card.scaleY * scale)
            return true
        }

        override fun moves(across: Float, down: Float, scale: Float) {
            if (across == goesAcross && down == goesDown && scale == goesTo) return
            goesAcross = across
            goesDown = down
            goesTo = scale
            val (fromAcross, fromDown, from) = Triple(this.across, this.down, this.scale)
            way.jump(0.0)
            way.animate(1.0, stage, completion = ::rested) {
                this.across = fromAcross + (across - fromAcross) * it.toFloat()
                this.down = fromDown + (down - fromDown) * it.toFloat()
                this.scale = from + (scale - from) * it.toFloat()
                place()
            }
        }

        /** Its menu is gone: among the others again once it is back. */
        fun lowers() {
            isOver = true
            if (!way.isRunning) rested()
        }

        private fun rested() {
            if (!isOver || raised !== this) return
            raised = null
            place()
        }

        fun end() { val _ = way.stop() }

        fun arrives() {
            end()
            across = goesAcross
            down = goesDown
            scale = goesTo
            place()
            rested()
        }
    }

    private val here = IntArray(2)

    /** The window has another size: a way in the old one's pixels leads nowhere. */
    fun arrive() { raised?.arrives() }

    /** Its menu is gone. */
    fun lower(card: HeldThing) { raised?.takeIf { it === card }?.lowers() }

    /** Where a card is once nothing moves, in the window. @param hasTitle with the row over its page */
    fun placeAtRest(id: TabID, hasTitle: Boolean, at: RectF): Boolean {
        val slot = slots[id]?.takeIf { id in cards } ?: return false
        val place = metrics.placement(slot.toDouble(), scroll.offset)
        val wide = metrics.cardWidth * place.scale / 2
        val high = (metrics.cardHeight - metrics.headerHeight) * place.scale / 2
        val title = if (hasTitle) metrics.headerHeight * place.scale else 0.0
        getLocationInWindow(here)
        fun px(dp: Double) = (dp * density).toFloat()
        at.set(here[0] + px(place.center.x - wide), here[1] + px(place.center.y - high - title), here[0] + px(place.center.x + wide), here[1] + px(place.center.y + high))
        return true
    }

    /** What the next card and the window's sides leave of its page there. */
    fun visibleAtRest(id: TabID, at: RectF) {
        if (!placeAtRest(id, hasTitle = false, at)) return
        fun x(dp: Double) = here[0] + (dp * density).toFloat()
        fun y(dp: Double) = here[1] + (dp * density).toFloat()
        var right = metrics.width - metrics.safeRight
        val slot = slots.getValue(id)
        if (metrics.isCascade && slot + 1 < count) metrics.placement(slot + 1.0, scroll.offset).let { right = min(right, it.center.x - metrics.cardWidth * it.scale / 2) }
        at.left = max(at.left, x(metrics.safeLeft))
        at.right = min(at.right, x(right))
        at.top = max(at.top, y(metrics.safeTop))
        at.bottom = min(at.bottom, y(metrics.height - metrics.safeBottom))
    }

    // --- Scrolling ---

    fun scrollTo(id: TabID, animated: Boolean) {
        val slot = slots[id] ?: return
        val to = restingOffset(slot)
        if (!animated || MotionPolicy.reduces) {
            endScroll()
            scroll.stand(to)
            return place()
        }
        if (to != scroll.offset) settle(to, speed = 0.0, room = 0.0)
    }

    private var isScrolling = false
    private var scrolling = Interval.None
    private fun beginScroll() {
        if (isScrolling) return
        isScrolling = true
        scrolling = Signposter.begin(Signposts.galleryScroll)
    }
    private fun endScroll() {
        scroll.stop()
        if (!isScrolling) return
        isScrolling = false
        Signposter.end(Signposts.galleryScroll, scrolling)
    }

    private fun settle(to: Double, speed: Double, room: Double) = scroll.settle(to, speed, room, stage, ::endScroll)

    private val touch = CardTouch(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private var tracker: VelocityTracker? = null
    /** Where the finger wants the scroll, past the ends too. */
    private var wanted = 0.0
    private var dragFrom = 0.0

    /** Cards that a finger has moved out of their places, and those on the way back. */
    private val lifts = HashMap<TabID, CardLift>()
    /** The scale of the card under the finger as it was taken: a finger's way is measured in the card. */
    private var heldScale = 1f
    /** What is left of this touch is nobody's. */
    private var isDropped = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) isDropped = fades > 0
        return isDropped || super.dispatchTouchEvent(event)
    }

    /** The cards under the finger are others now: it opens, closes and lifts none of them. */
    private fun dropTouch() {
        if (!touch.isDown || isDropped) return
        isDropped = true
        if (touch.turn == Turn.Over) return
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        val _ = super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun cardAt(x: Float, y: Float) = cards.values.filter {
        val left = it.x + it.pivotX * (1 - it.scaleX)
        val top = it.y + it.pivotY * (1 - it.scaleY)
        x >= left && x < left + it.width * it.scaleX && y >= top && y < top + it.height * it.scaleY
    }.maxByOrNull { it.translationZ }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> down(event)
            MotionEvent.ACTION_POINTER_DOWN -> touch.secondFinger()
            MotionEvent.ACTION_MOVE -> moved(event)
            MotionEvent.ACTION_POINTER_UP -> pointerUp(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> letGo()
        }
        return touch.turn != Turn.Undecided
    }

    @SuppressLint("ClickableViewAccessibility") // What a tap beside the cards does, TalkBack has as Done and Back.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            // [onInterceptTouchEvent] had it: no card took it, or the finger stopped a scroll.
            MotionEvent.ACTION_DOWN -> touch.isBeside = touch.turn == Turn.Undecided
            MotionEvent.ACTION_POINTER_DOWN -> touch.secondFinger()
            MotionEvent.ACTION_MOVE -> moved(event)
            MotionEvent.ACTION_POINTER_UP -> pointerUp(event)
            MotionEvent.ACTION_UP -> up(event)
            MotionEvent.ACTION_CANCEL -> {
                val (wasHeld, card) = touch.holdsScroll to touch.held
                letGo()
                if (wasHeld) release(speed = 0.0) else card?.let { letGoOfCard(it, speed = 0.0, mayClose = false) }
            }
        }
        return true
    }

    private fun down(event: MotionEvent) {
        // A finger on moving cards takes hold of them, and opens none.
        val holds = scroll.isRunning && hasSize
        touch.begin(event.getPointerId(0), event.x, event.y, cardAt(event.x, event.y)?.id, holds)
        tracker?.recycle()
        tracker = VelocityTracker.obtain().also { it.addMovement(event) }
        if (holds) grab()
    }

    private fun moved(event: MotionEvent) {
        val at = event.findPointerIndex(touch.pointer).takeIf { it >= 0 && hasSize } ?: return
        tracker?.addMovement(event)
        val wasHeld = touch.holdsScroll
        val across = event.getX(at) - touch.x
        val isDecided = touch.move(event.getX(at), event.getY(at))
        when (touch.turn) {
            Turn.Lifts -> if (isDecided) lift(wasHeld) else touch.held?.let { id ->
                lifts[id]?.drag(wayIn())?.let(Haptics::play)
                place()
            }
            Turn.Scrolls -> if (isDecided) {
                grab()
                dragBegan()
            } else {
                wanted -= across / density
                scroll.stand(RubberBand.shown(wanted, metrics.maxOffset(count), metrics.width))
                place()
            }
            else -> Unit
        }
    }

    private fun grab() {
        scroll.stop()
        beginScroll()
        takeHold()
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    private fun takeHold() {
        dragFrom = scroll.offset
        wanted = RubberBand.wanted(scroll.offset, metrics.maxOffset(count), metrics.width)
    }

    /** Steeply up or down: no scroll, and no tap either. */
    private fun lift(wasHeld: Boolean) {
        // The cards it had stopped come to rest.
        if (wasHeld) release(speed = 0.0)
        val id = touch.held ?: return
        heldScale = cards[id]?.scaleX ?: return
        lifts.getOrPut(id) { CardLift(metrics.cardHeight - metrics.headerHeight, ::place) }.begin(wayIn())
        place()
    }

    private fun wayIn() = (touch.way / density / heldScale).toDouble()

    /** @param speed down the window, in dp in a second */
    private fun letGoOfCard(id: TabID, speed: Double, mayClose: Boolean) {
        val lift = lifts[id] ?: return
        val own = speed / heldScale
        // Closing it throws it on from here.
        if (mayClose && lift.letGo(own)) return closed(id)
        Signposter.event(Signposts.galleryCardKept)
        val back = { lift.goBack(own, stage) { if (lifts[id] === lift) lifts -= id }?.let(Haptics::play) }
        if (!MotionPolicy.reduces) back() else fade {
            back()
            place()
        }
    }

    /** The tab is closed: its card stands still, and the finger on it holds nothing. */
    private fun endLift(id: TabID) {
        touch.tabGone(id)
        lifts.remove(id)?.end()
    }

    private fun dropLifts() = lifts.keys.toList().forEach(::endLift)

    private fun pointerUp(event: MotionEvent) {
        if (event.getPointerId(event.actionIndex) != touch.pointer || touch.turn == Turn.Over) return
        val card = touch.held
        if (card != null) {
            // Android took the finger back, the side of a hand for one: nobody let the card go.
            val isTakenBack = event.flags and MotionEvent.FLAG_CANCELED != 0
            val speed = if (isTakenBack) 0.0 else speedDown(event)
            touch.finish()
            return letGoOfCard(card, speed, mayClose = !isTakenBack)
        }
        val next = if (event.actionIndex == 0) 1 else 0
        touch.goOn(event.getPointerId(next), event.getX(next), event.getY(next))
    }

    /** In dp in a second. */
    private fun speedDown(event: MotionEvent): Double {
        tracker?.addMovement(event)
        tracker?.computeCurrentVelocity(1_000)
        return (tracker?.getYVelocity(touch.pointer) ?: 0f) / density.toDouble()
    }

    private fun up(event: MotionEvent) {
        val down = speedDown(event)
        val across = -(tracker?.getXVelocity(touch.pointer) ?: 0f) / density.toDouble()
        val (turn, card, wasBeside) = Triple(touch.turn, touch.held, touch.isBeside)
        letGo()
        when (turn) {
            Turn.Scrolls -> release(across)
            Turn.Holds -> release(speed = 0.0)
            Turn.Lifts -> if (card != null) letGoOfCard(card, down, mayClose = true) else if (wasBeside && (touch.way / density < -LEAVES_AFTER || down < -FixedChoices.galleryFlickSpeed)) leaves()
            Turn.Undecided -> if (wasBeside) leaves()
            Turn.Over -> Unit
        }
    }

    private fun letGo() {
        touch.end()
        tracker?.recycle()
        tracker = null
    }

    private fun release(speed: Double) {
        val rate = if (metrics.isCascade) FixedChoices.galleryCascadeDeceleration else SLOW_DECELERATION
        val end = metrics.maxOffset(count)
        val natural = scroll.offset + speed / 1_000 * rate / (1 - rate)
        val to = metrics.snappedOffset(natural, dragFrom, speed / 1_000, count)
        // Past the first and the last card it shoots over and comes back, as every list does.
        val isPast = natural <= 0 && to == 0.0 || natural >= end && to == end
        settle(to, speed, if (isPast) metrics.width * OVERSHOOT else 0.0)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        motion.reset()
        raised?.end()
        raised = null
        dropLifts()
        endScroll()
        letGo()
    }

    // --- TalkBack: the cards in the order of the tabs, each before its × ---

    /** The card that TalkBack goes on with, as soon as there is a view of it ([place]): in a grid it may come from the next page. */
    private var reading: TabID? = null
    /** The card that is read, or is the next. */
    val read get() = reading ?: cards.values.firstOrNull { it.isRead }?.id

    private fun readOn() { if (hasSize) reading?.let { scrollTo(it, animated = false) } }

    /** Something else is read now. */
    fun readElsewhere() { reading = null }

    /** It is on its way out: it turns no page any more, and the page under it is read. */
    var isLeaving = false
        set(value) {
            field = value
            if (value) readElsewhere()
        }

    override fun addChildrenForAccessibility(children: ArrayList<View>) {
        cards.values.sortedBy { slots[it.id] ?: Int.MAX_VALUE }.forEach(children::add)
    }

    override fun getAccessibilityClassName(): CharSequence = HorizontalScrollView::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.collectionInfo = CollectionInfo(1, count, false)
        if (!hasSize || count == 0) return
        val end = metrics.maxOffset(count)
        info.isScrollable = end > 0
        if (scroll.offset < end - 0.5) info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (scroll.offset > 0.5) info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun onInitializeAccessibilityEvent(event: AccessibilityEvent) {
        super.onInitializeAccessibilityEvent(event)
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return
        event.itemCount = count
        event.fromIndex = focusedSlot()
        event.toIndex = event.fromIndex
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> turn(1)
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> turn(-1)
        else -> super.performAccessibilityAction(action, arguments)
    }

    /** On by what shows: two cards of the cascade, or a page. */
    private fun turn(by: Int): Boolean {
        if (!hasSize || count == 0 || isLeaving) return false
        val step = if (metrics.isCascade) 2 else metrics.cardsPerPage
        val to = restingOffset((focusedSlot() + by * step).coerceIn(0, count - 1))
        if (abs(to - scroll.offset) <= 0.5) return false
        beginScroll()
        scroll.stand(to)
        place()
        endScroll()
        sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED)
        return true
    }

    private companion object {
        /** A new card grows from this share of its size. */
        const val GROWS_FROM = 0.92
        /** A thrown card is clear before it is gone. */
        const val FADED_AT = 0.8
        const val NEAR = 6
        const val AHEAD = 4
        /** A swipe up beside the cards leaves after this way, in dp (`SwitcherSwipe.backTravel`). */
        const val LEAVES_AFTER = 40f
        /** UIScrollView's normal slowing down. */
        const val SLOW_DECELERATION = 0.998
        /** How far a flick goes past an end, as a share of the width. */
        const val OVERSHOOT = 0.1
    }
}
