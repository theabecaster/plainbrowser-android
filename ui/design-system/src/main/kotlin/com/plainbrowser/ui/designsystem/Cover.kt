package com.plainbrowser.ui.designsystem

import android.view.View
import android.view.ViewGroup

/**
 * While something lies over the rest of its window and takes all touches, TalkBack and the keyboard's focus leave the rest alone too. Android knows
 * this only of a window of its own, so the views beside [top] are taken out and given back as they were, by the rules of [Covers].
 *
 * The host of [top] is Plain's own overlay, and its one hierarchy listener is the covers': a view that comes under an open layer is covered as it comes.
 */
class Cover(private val top: View) {
    private var host: ViewGroup? = null
    private var layers: Layers? = null

    /**
     * A screen may go with a layer still open. The window outlives it, also when Android makes its Activity anew, and its [Layers] would hold the old screen
     * with all that was typed there.
     */
    private val leaves = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) { val _ = lift() }
    }

    /** @param takes gives the focus to something in [top], where it is to have it */
    fun lay(takes: (() -> Unit)? = null) {
        lift()
        val around = top.parent as? ViewGroup ?: return
        val focused = top.rootView.findFocus()
        takes?.invoke()
        host = around
        layers = of(top.rootView).also {
            it.covers.lay(top, under(around), focused)
            it.open += this
        }
        around.setOnHierarchyChangeListener(layers)
        top.addOnAttachStateChangeListener(leaves)
    }

    /** What lies above it is not covered by it. */
    private fun under(around: ViewGroup) = (0 until around.childCount).map(around::getChildAt).takeWhile { it !== top }

    /**
     * The end of an opening, the same for each layer that has one. First it is over: [top] is out of sight and what it covered is as it was. Only then
     * comes what is not the layer's own, in this order: the focus goes back to where it was, if that is still there and nobody else has it by now, and
     * [closed] and [changed] are told. Each of these may open the layer again, so whoever calls this has put all of the old opening away before.
     *
     * No keyboard comes with the focus: that needs a tap.
     *
     * @param isOpen whether it is open again
     * @param gone the last of its own things
     */
    fun end(isOpen: () -> Boolean, gone: () -> Unit = {}, closed: (() -> Unit)?, changed: (() -> Unit)?) {
        // While the page is covered: Android looks for another view for the focus of one that goes, and finds none there.
        top.visibility = View.GONE
        val back = if (isOpen()) null else lift()
        gone()
        if (back != null && !isOpen() && back.isAttachedToWindow && back.isShown) {
            val focused = top.rootView.findFocus()
            if (focused == null || focused.isIn(top)) back.requestFocus()
        }
        closed?.invoke()
        changed?.invoke()
    }

    /** What it covered is as it was. The focus stays where it is; [end] gives it back as well.
     *
     * @return what had the focus before */
    fun lift(): View? {
        val layers = layers ?: return null
        val host = host
        top.removeOnAttachStateChangeListener(leaves)
        this.layers = null
        this.host = null
        layers.open -= this
        if (layers.open.none { it.host === host }) host?.setOnHierarchyChangeListener(null)
        // Without touch mode Android gives the focus to the first view that can have it again while nobody has it. It asks up through the host, which says no:
        // the focus goes to where it was, and no other view hears of it.
        val descendants = host?.descendantFocusability
        host?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        val back = layers.covers.lift(top)
        descendants?.let { host?.descendantFocusability = it }
        return back
    }

    /** Another layer lies over [top]: keys and Back are that one's. */
    val isUnderAnother get() = layers?.covers?.isHidden(top) == true

    /** All open layers of a window. */
    private class Layers : ViewGroup.OnHierarchyChangeListener {
        val covers = Covers<View, Flags>(::hide, { view, before -> before.giveTo(view) }) { view, top -> view.isIn(top) }
        val open = mutableListOf<Cover>()

        override fun onChildViewAdded(parent: View, child: View) = look(parent)
        override fun onChildViewRemoved(parent: View, child: View) = look(parent)

        fun look(host: View) {
            for (cover in open) if (cover.host === host && cover.top.parent === host) covers.changed(cover.top, cover.under(host as ViewGroup))
        }
    }

    class Flags(view: View) {
        private val importance = view.importantForAccessibility
        private val focusable = view.focusable
        private val inTouchMode = view.isFocusableInTouchMode
        private val descendants = (view as? ViewGroup)?.descendantFocusability

        fun giveTo(view: View) {
            view.importantForAccessibility = importance
            descendants?.let { (view as ViewGroup).descendantFocusability = it }
            // In this order: focusable in touch mode makes a view focusable, whatever it was.
            if (inTouchMode) view.isFocusableInTouchMode = true
            view.focusable = focusable
        }
    }

    companion object {
        /** [view] over all that its host has. What an open layer covers goes by the order of the views, and Android tells nobody that this changed. */
        fun bringToFront(view: View) {
            view.bringToFront()
            (view.parent as? View)?.let { of(view.rootView).look(it) }
        }

        /** All layers of a window share one. */
        private fun of(root: View) = root.getTag(R.id.plain_covers) as Layers? ?: Layers().also { root.setTag(R.id.plain_covers, it) }

        private fun hide(view: View) = Flags(view).also {
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            // What has the focus keeps it, so an open keyboard stays under a menu; a key finds no other.
            (view as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            if (!view.isFocused) view.isFocusable = false
        }

        private fun View.isIn(top: View) = generateSequence(this) { it.parent as? View }.any { it === top }
    }
}

/**
 * What the layers of one window lie over, a sheet and a menu over it for one. A view is hidden with the first layer over it and comes back with the last,
 * as it was before any, in whatever order they go.
 *
 * @param isIn whether a view is in a layer
 */
internal class Covers<V : Any, Flags>(private val hide: (V) -> Flags, private val give: (V, Flags) -> Unit, private val isIn: (view: V, top: V) -> Boolean) {
    private class Layer<V>(val top: V, var under: List<V>, var focus: V?)

    private val layers = mutableListOf<Layer<V>>()
    private val before = LinkedHashMap<V, Flags>()

    /** @param focus what had the focus before [top] came */
    fun lay(top: V, under: List<V>, focus: V?) {
        lift(top)
        layers += Layer(top, under, focus)
        cover(under)
    }

    /** Views came or went under [top]: it lies over these now. */
    fun changed(top: V, under: List<V>) {
        val layer = layers.firstOrNull { it.top == top } ?: return
        val old = layer.under
        layer.under = under
        cover(under)
        uncover(old)
    }

    private fun cover(under: List<V>) { for (view in under) if (view !in before) before[view] = hide(view) }
    private fun uncover(views: List<V>) { for (view in views) if (layers.none { view in it.under }) before.remove(view)?.let { give(view, it) } }

    fun isHidden(view: V) = view in before

    /** @return what the focus goes back to */
    fun lift(top: V): V? {
        val layer = layers.firstOrNull { it.top == top } ?: return null
        layers -= layer
        uncover(layer.under)
        // One above would give it back to something in this layer, which is gone.
        for (above in layers) if (above.focus?.let { isIn(it, top) } == true) above.focus = layer.focus
        return layer.focus
    }
}
