package com.plainbrowser.app

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.plainbrowser.core.browsercore.GalleryAfterLastCard
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.WindowID
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.engine.web.TabPictures
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Cover
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.Toast
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.shell.PageArea
import com.plainbrowser.ui.tabgallery.TabGallerySource
import com.plainbrowser.ui.tabgallery.TabGalleryView
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the gallery asks of its window. */
internal interface GalleryHost {
    /** As [TabGalleryView.isOnFold]. */
    val isOnFold: Boolean
    val store: TabStore
    val closing: TabClosing
    /** The mode of the screen under the gallery. */
    val showsPrivate: Boolean
    /** The store has another tab for the window: its screen shows it now, not with the next turn. */
    fun followStore()
    /** As [followStore], also in the windows that the tabs came back to. */
    fun reopened(ids: List<TabID>)
    /** @param isPrivate the list's: the screen under the gallery may have the other mode */
    fun copyLink(address: String, isPrivate: Boolean)
    fun share(address: String)
    /** Opens the field of the screen. */
    fun search()
    /** On the page, where the gallery has gone with its last card. */
    fun offerReopen(batch: UUID)
    val pictures: TabPictures<Bitmap>
    /** Of the pages on the screen: their cards are about to show them. */
    fun takePictures()
    /** The gallery came or went, or shows the other list: Back, the system's bars and what other apps may see go by it. */
    fun galleryChanged()
}

/**
 * The tab gallery of one window (BrowserViewController+Gallery.swift): on which list it opens, and where each way out of it leads. It lies over the window's screen, and stays when that is made anew
 * for the other mode. It comes and goes with a fade.
 */
internal class WindowGallery(private val activity: ComponentActivity, private val window: WindowID, private val host: GalleryHost) {
    private var view: TabGalleryView? = null
    private var tabs: GalleryTabs? = null
    private var cover: Cover? = null
    private val fade = SpringDriver(Motion.quick, restDistance = 0.01)
    private var showing = Interval.None
    private var stop: (() -> Unit)? = null
    /** The gallery itself changes the store, and reads it after that. */
    private var acts = false

    /** Of this opening, for Back; null while it is not there or on its way out. */
    var opening: UUID? = null
        private set
    val isOpen get() = opening != null
    /** Also while it leaves. */
    val isThere get() = view != null
    /** Its cards can still be seen while it leaves. */
    val showsPrivateTabs get() = view != null && tabs?.isPrivate == true

    fun open() {
        if (isOpen) return
        val isPrivate = GalleryTabs.listToOpen(host.store, window) ?: return
        Signposter.event(Signposts.galleryOpen)
        showing = Signposter.begin(Signposts.galleryShow)
        val first = Signposter.begin(Signposts.galleryShowFirstFrame)
        opening = UUID.randomUUID()
        // Before anything lies over the pages.
        host.takePictures()
        val gallery = put(isPrivate)
        gallery.alpha = 0f
        host.galleryChanged()
        Signposter.end(Signposts.galleryShowFirstFrame, first)
        fade.animate(1.0, ViewStage(gallery), fromFirstFrame = true, completion = ::shown) { gallery.alpha = it.toFloat().coerceIn(0f, 1f) }
    }

    private fun shown() {
        Signposter.end(Signposts.galleryShow, showing)
        showing = Interval.None
    }

    /** A new view for one list, in the place of the one that is there. */
    private fun put(isPrivate: Boolean, offered: UUID? = null, middle: TabID? = null): TabGalleryView {
        val read = view?.read
        remove()
        val list = GalleryTabs(window, isPrivate, host.closing, host::store).also { it.offer(offered) }
        tabs = list
        val gallery = TabGalleryView(activity, Source(list), activity.lifecycleScope)
        view = gallery
        // Its cards show private pages, also over a regular one.
        if (isPrivate) PageArea.showsPrivate(activity.window)
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        root.addView(gallery, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        gallery.prepareToShow(middle, read)
        gallery.mark = mark
        gallery.isOnFold = host::isOnFold
        if (mark == null) readMark()
        cover = Cover(gallery).also { it.lay { gallery.requestFocus() } }
        follow()
        return gallery
    }

    private fun readMark() {
        activity.lifecycleScope.launch {
            mark = withContext(Dispatchers.IO) { activity.getDrawable(R.mipmap.ic_launcher_foreground) }
            view?.mark = mark
        }
    }

    private var mark: Drawable? = null

    fun foldsChanged() { view?.foldsChanged() }

    /** The window's store is another one now, or the gallery begins to watch it. */
    fun follow() {
        stop?.invoke()
        stop = null
        val gallery = view ?: return
        stop = host.store.observe { _, change -> if (!acts && (change.tabs.isNotEmpty() || change.windows.any { it.id == window })) gallery.reload(animated = true) }
        gallery.reload(animated = false)
    }

    /** Its words or sizes of text are others: it is made anew where it stands, with what it still offers. */
    fun remake() {
        val old = view ?: return
        fade.stop()
        // On its way out: the window hears that its cards are gone, for the lock and for Recents.
        if (!isOpen) return gone()
        shown()
        val ends = old.offerEnds
        val gallery = put(tabs!!.isPrivate, tabs!!.closed.takeIf { ends != null }, old.middle)
        ends?.let { gallery.offerReopen(Toast.Stay.Until(it), old.offered) }
    }

    /** From the private cards to the others, where it stands. */
    fun showRegular() {
        if (!isOpen) return
        val _ = put(isPrivate = false)
        host.galleryChanged()
    }

    /** Its menu goes first. */
    fun back() = view?.back()

    /** Out of it, to what the window shows. */
    fun leave() {
        val gallery = view?.takeIf { isOpen } ?: return
        opening = null
        shown()
        // Before the page has TalkBack's ear again.
        gallery.isLeaving = true
        stop?.invoke()
        stop = null
        val focused = cover?.lift()
        cover = null
        // Before the view goes: Android would give the keys to whatever stands first.
        if (focused?.isAttachedToWindow == true && focused.isShown) focused.requestFocus() else gallery.clearFocus()
        host.galleryChanged()
        fade.animate(0.0, ViewStage(gallery), completion = { if (view === gallery && !isOpen) gone() }) { gallery.alpha = it.toFloat().coerceIn(0f, 1f) }
    }

    private fun gone() {
        remove()
        host.galleryChanged()
    }

    private fun remove() {
        val gallery = view ?: return
        stop?.invoke()
        stop = null
        val _ = cover?.lift()
        cover = null
        view = null
        tabs = null
        (gallery.parent as ViewGroup).removeView(gallery)
    }

    /** The window goes. */
    fun end() {
        fade.stop()
        shown()
        opening = null
        remove()
    }

    /** Who ends it while the window stays says so. */
    fun changed() = host.galleryChanged()

    private fun <T> change(act: () -> T): T {
        acts = true
        try { return act() } finally { acts = false }
    }

    private inner class Source(private val list: GalleryTabs) : TabGallerySource {
        override val tabs get() = list.tabs
        override val selected get() = list.selected
        override val isPrivate get() = list.isPrivate

        override fun open(id: TabID) {
            change { host.store.select(id) }
            host.followStore()
            leave()
        }

        override fun returnToPage() = leave()

        override fun newTab() {
            change(list::new)
            host.followStore()
            leave()
            host.search()
        }

        override fun close(id: TabID) = change { list.close(id) }

        override fun others(id: TabID) = list.others(id)
        override fun closeOthers(keeping: TabID, confirmed: List<TabID>) = change { list.closeOthers(keeping, confirmed) }
        override fun copyLink(address: String) = host.copyLink(address, isPrivate)
        override fun share(address: String) = host.share(address)

        override val closable get() = list.closable
        override val canReopen get() = list.canReopen

        override fun closeAll(confirmed: List<TabID>): Boolean {
            change { list.closeAll(confirmed) }
            return list.closed != null
        }

        override fun reopen() = reopened(list::reopen)
        override fun reopenLast() = reopened(list::reopenLast)

        private fun reopened(reopen: () -> List<TabID>): TabID? {
            val ids = change(reopen)
            if (ids.isEmpty()) Haptics.play(HapticKind.NothingThere) else host.reopened(ids)
            return ids.firstOrNull { host.store.windowID(it) == window } ?: ids.firstOrNull()
        }

        override fun lastClosed(offersReopen: Boolean) {
            val batch = list.closed.takeIf { offersReopen }
            val next = list.afterLastCard(host.showsPrivate)
            host.followStore()
            if (next == GalleryAfterLastCard.SwitchList) {
                val gallery = put(!isPrivate, batch)
                host.galleryChanged()
                if (batch != null) gallery.offerReopen()
                return
            }
            leave()
            if (next == GalleryAfterLastCard.Search) host.search()
            if (batch != null) host.offerReopen(batch)
        }

        override fun cached(id: TabID) = host.pictures.cached(id)
        override suspend fun picture(id: TabID) = host.pictures.picture(id)
    }
}
