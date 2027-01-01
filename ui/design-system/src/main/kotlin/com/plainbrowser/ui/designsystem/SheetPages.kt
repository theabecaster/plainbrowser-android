package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager

/**
 * The screens of a sheet that has more than one (docs/plan/03, 2.6 item 2). A new one comes over the last from the side where a line ends, and goes back
 * there, with the finger while that holds Back. The one below stays as it was, its place in its list included. A fitted sheet is as high as the page on top.
 *
 * System Back is the window's (`BackRules`, SheetPageBack): [backHeld], [backCancelled], [pop].
 */
@SuppressLint("ViewConstructor")
class SheetPages(context: Context, first: SheetContent) : ViewGroup(context), SheetContent {
    private class Page(val content: SheetContent) {
        val view get() = content.view
    }

    private val pages = mutableListOf(Page(first))
    /** The one that slides away, until it is gone. */
    private var leaving: Page? = null
    private var foot = 0
    /** A finger holds Back: the upper page stands aside, and the person has not decided yet. */
    private var isHeld = false
    /** How far the upper page is out of sight: 0 it covers all, 1 it is gone. */
    private val way = SpringDriver(Motion.sidePaneSettle(flicked = false), restDistance = LEAST)

    /** 0 on the first screen. */
    val depth get() = pages.size - 1
    /** Runs as the page on top becomes another. */
    var turned: (() -> Unit)? = null
    override val view: View get() = this

    init {
        clipChildren = true
        addView(first.view)
    }

    fun push(content: SheetContent) {
        settleNow()
        leaveTheField()
        moveOrCrossfade { cover(content) }
        turned?.invoke()
    }

    private fun cover(content: SheetContent) {
        val below = pages.last()
        val page = Page(content)
        // It covers the one below.
        Paper.applyTo(page.view)
        pages += page
        content.setFoot(foot)
        addView(page.view)
        below.view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        way.jump(1.0)
        slide(page, to = 0.0, spring = Motion.sidePaneSettle(flicked = false)) { below.view.visibility = INVISIBLE }
    }

    /** @return false on the first screen: then Back is the sheet's */
    fun pop(): Boolean {
        if (depth == 0) return false
        // One that a finger holds aside, or that is still coming, goes on from where it is.
        if (leaving != null || way.value <= 0) settleNow()
        isHeld = false
        leaveTheField()
        moveOrCrossfade(::uncover)
        turned?.invoke()
        return true
    }

    private fun uncover() {
        val page = pages.removeAt(pages.lastIndex)
        leaving = page
        val below = pages.last().view
        below.visibility = VISIBLE
        below.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        page.view.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        slide(page, to = 1.0, spring = Motion.sidePaneSettle(flicked = false)) { drop(page) }
        requestLayout()
    }

    /** The keyboard belongs to the page that goes, or is covered. */
    private fun leaveTheField() {
        val field = findFocus() ?: return
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        field.clearFocus()
    }

    /** A second tap while a page is on its way would reach the page that goes. */
    override fun onInterceptTouchEvent(event: MotionEvent) = isBetweenPages

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = isBetweenPages

    private val isBetweenPages get() = way.isRunning || isHeld

    /** The finger holds Back, [progress] of the way. */
    fun backHeld(progress: Float) {
        if (depth == 0 || leaving != null) return
        isHeld = true
        pages[depth - 1].view.visibility = VISIBLE
        way.jump(progress.toDouble() * HELD)
        place(pages.last())
    }

    fun backCancelled() {
        isHeld = false
        if (depth == 0 || leaving != null) return
        val below = pages[depth - 1].view
        slide(pages.last(), to = 0.0, spring = Motion.sidePaneSettle(flicked = false)) { below.visibility = INVISIBLE }
    }

    private fun slide(page: Page, to: Double, spring: Spring, done: () -> Unit) {
        val below = pages[pages.lastIndex - if (page === leaving) 0 else 1].view
        place(page)
        way.animate(to, ViewStage(this, page.view, below), spring = spring, completion = { rest(page, below); done() }) { place(page) }
    }

    /** All pages where they belong, before another change: what is under way ends, and a Back that is still held is none any more. */
    private fun settleNow() {
        way.complete()
        if (!isHeld) return
        isHeld = false
        way.jump(0.0)
        val below = pages[depth - 1].view
        rest(pages.last(), below)
        below.visibility = INVISIBLE
    }

    /** The next opening begins on the first screen, as the iPhone's does, whose sheets are made anew each time. */
    override fun gone() {
        settleNow()
        for (page in pages) page.content.gone()
        if (depth == 0) return
        while (depth > 0) removeView(pages.removeAt(pages.lastIndex).view)
        pages.first().view.run {
            visibility = VISIBLE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        turned?.invoke()
    }

    private fun drop(page: Page) {
        // The person is done with it: the next one of its kind begins anew.
        page.content.gone()
        removeView(page.view)
        if (leaving === page) leaving = null
        way.jump(0.0)
    }

    private fun rest(page: Page, below: View) {
        if (page !== leaving) page.view.translationX = 0f
        below.translationX = 0f
    }

    private fun place(page: Page) {
        val at = way.value
        val below = pages[pages.lastIndex - if (page === leaving) 0 else 1].view
        page.view.translationX = towardsEnd(at * width).toFloat()
        below.translationX = towardsEnd((at - 1) * BEHIND * width).toFloat()
    }

    override fun setFoot(pixels: Int) {
        foot = pixels
        for (page in pages) page.content.setFoot(pixels)
        leaving?.content?.setFoot(pixels)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val top = pages.last().view
        top.measure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), top.measuredHeight)
        val high = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
        for (at in 0 until childCount) if (getChildAt(at) !== top) getChildAt(at).measure(widthMeasureSpec, high)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        for (at in 0 until childCount) getChildAt(at).run { layout(0, 0, measuredWidth, measuredHeight) }
        if (way.value > 0) (leaving ?: pages.lastOrNull()?.takeIf { depth > 0 })?.let(::place)
    }

    private companion object {
        /** A half held Back shows half of the page below, a whole one all of it. */
        const val HELD = 1.0
        /** The page below stands this share of the width aside and comes along. */
        const val BEHIND = 0.3
        const val LEAST = 0.0005
    }
}
