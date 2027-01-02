package com.plainbrowser.core.browsercore

/**
 * When the page gets the size of a bar that comes back, on an engine that has to lay out for it (Android System WebView; docs/plan/02, 2.6).
 *
 * The iPhone's rule is [PageInsetState]: the inset follows as the snap starts, because its page stays as tall as the screen and shows under the bar on its way. A
 * WebView that gets shorter leaves an empty strip there. So the same change waits until the bar is about to arrive ([arrives]): the engine needs two frames for
 * it, and the footer is there together with the bar. Everything else is the iPhone's: a caught bar, a page pulled past its edge, the rise at the page's end.
 *
 * A bar that goes away is not this class's: the view grows in the first frame that uncovers something, to the next rest: to the pill's size, and on the way to gone
 * a second time in the first frame below the pill. The same holds for a snap that turned round. [rest] follows at the bar's rest, as on the iPhone.
 */
class PageSizeMoment {
    /** Where the page is: its scroll [offset], its smallest and largest one, and whether a finger is on it. Pulled past an edge, [offset] lies outside. */
    data class Page(val offset: Double, val top: Double, val bottom: Double, val isTracking: Boolean = false)

    enum class Step {
        None,

        /** The page takes the size for [rest], once. */
        Size,

        /** The same, and the page was at its end: it scrolls on to its new end if that lies further, so that its last lines do not stay under the bar. Without animations it jumps. */
        SizeAndRise,
    }

    private val inset = PageInsetState()

    /** Where a bar on its way goes, until it is about to arrive. One that goes away changes nothing then: [PageInsetState.barHeading] waits for its rest. */
    private var coming: ChromeRest? = null
    private var riseFrom: Double? = null

    /** The rest that the page is made for. */
    val rest: ChromeRest get() = inset.rest

    /** A change waits for the page to be back within its range: [pageMoved] has to be told. */
    val waits: Boolean get() = inset.pending != null

    /** A snap starts toward [to], or a running one turns round. */
    fun barHeading(to: ChromeRest) {
        inset.barMoved()
        coming = to
    }

    /** The bar is about to arrive ([arrives]). It may be told in every frame from then on. */
    fun barArrives(page: Page): Step {
        coming?.let(inset::barHeading)
        coming = null
        return apply(page)
    }

    /** The bar rests at [at]. */
    fun barRested(at: ChromeRest, page: Page): Step {
        coming = null
        inset.barRested(at)
        return apply(page)
    }

    /** A finger took the bar on its way. A size that the page already has stays: only a rest elsewhere changes it. */
    fun barCaught() {
        coming = null
        inset.barMoved()
    }

    /** The page scrolled, or came back from being pulled past its edge. */
    fun pageMoved(page: Page): Step = apply(page)

    /** A new finger on the page: it has its own way now. */
    fun fingerCame() {
        riseFrom = null
    }

    /** The finger left the page at [offset]. True: the page was at its end when the bar came back, still is, and rises now. */
    fun fingerLeft(offset: Double): Boolean {
        val from = riseFrom ?: return false
        riseFrom = null
        return offset >= from - 1
    }

    private fun apply(page: Page): Step {
        if (!inset.applyIfSettled(page.offset, page.top, page.bottom)) return Step.None
        if (inset.rest != ChromeRest.Expanded || page.offset < page.bottom - 1) return Step.Size
        if (!page.isTracking) return Step.SizeAndRise
        riseFrom = page.bottom
        return Step.Size
    }

    companion object {
        /** Frames from a new size to the first picture with it, on WebView (measured: docs/research/engine-bars-2026-12-28.md, section 18). */
        const val FRAMES = 2

        /** Whether a bar is about to arrive, on a display with [frame] seconds for each picture. [left]: seconds until it is within 3 pixels of its end for good. Without animations that is 0. */
        fun arrives(left: Double, frame: Double): Boolean = left <= FRAMES * frame
    }
}
