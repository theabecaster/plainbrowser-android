package com.plainbrowser.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.inputmethod.EditorInfo
import android.view.inspector.WindowInspector
import android.widget.Space
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.tabPicturePixelsPerDp
import com.plainbrowser.engine.web.EngineView
import com.plainbrowser.engine.web.Later
import com.plainbrowser.engine.web.WindowCamera
import com.plainbrowser.ui.designsystem.R as Design
import com.plainbrowser.ui.shell.PageArea
import com.plainbrowser.ui.shell.R as Shell
import com.plainbrowser.ui.tabgallery.R as Gallery
import com.plainbrowser.ui.tabgallery.TabGalleryView
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The pictures of tabs as the real window and engine give them. The rules of their keeping are [com.plainbrowser.engine.web.TabPictures]' own cases. */
@RunWith(AndroidJUnit4::class)
class TabPicturesOnThePhoneTest : PagesTest() {
    private val pictures get() = services.browser().pictures
    private val folder get() = TestIsolation.folder("TabPictures")!!
    private fun file(id: TabID) = File(folder, "${id.iosText}.jpg")

    /** The main thread reads no file. */
    private fun written(id: TabID) = assertTrue("its file", waitFor { true.takeIf { file(id).length() > 0 } } == true)

    /** The upper half red and the lower one blue, up to the page's edges. */
    private fun html(height: Int = 0, script: String = "") =
        """<!doctype html><meta name=viewport content="width=device-width"><title>two</title><body style="margin:0;height:${height}px;background:linear-gradient(#f00 50%,#00f 50%) fixed"><script>$script</script>"""

    private fun opens(isPrivate: Boolean = false, height: Int = 0, address: String = "data:text/html;base64," + Base64.getEncoder().encodeToString(html(height).toByteArray())): TabID {
        val id = onMain { windows.store.open(url = address, window = first.id, isPrivate = isPrivate) }
        eventually("the page is there") { true.takeIf { windows.store.tabs[id]?.title == "two" && tab(id).state.value.run { !isLoading } } }
        // The new tab's field has the keys when Plain starts with no tab, and its sheet lies over the page.
        first.clearForPage()
        // Nothing covers it any more: it has been drawn.
        eventually("the page is drawn") { true.takeIf { first.web != null && covers(first) == 0 } }
        // The field takes its time to leave, and a page under it is drawn once more instead of copied.
        eventually("nothing lies over the page", seen = { over(first.web!!) }) { true.takeIf { over(first.web!!).isEmpty() } }
        // The thumb at the edge fades by itself, and is none of the colours. The window keeps the one that it has until the page is drawn again.
        onMain { first.web!!.run { isVerticalScrollBarEnabled = false; invalidate() } }
        frames()
        return id
    }

    /** What is drawn after [page] in the window and meets it, but a [Space], such as the values that a test reads. */
    private fun over(page: View): List<String> {
        fun place(view: View) = IntArray(2).also(view::getLocationInWindow).let { (x, y) -> Rect(x, y, x + view.width, y + view.height) }
        return generateSequence(page) { it.parent as? View }.flatMap { one ->
            val around = one.parent as? ViewGroup ?: return@flatMap emptyList<View>()
            (around.indexOfChild(one) + 1 until around.childCount).map(around::getChildAt)
        }.filter { it.javaClass != Space::class.java && it.visibility == View.VISIBLE && it.alpha > 0f && Rect.intersects(place(it), place(page)) }.map { "${it.javaClass.simpleName} ${place(it)}" }.toList()
    }

    /** Red above and blue below, from edge to edge: nothing of Plain's own is on it. */
    private fun check(picture: Bitmap, web: Pair<Int, Int>) {
        assertEquals(Bitmap.Config.HARDWARE, picture.config)
        val density = first.resources.displayMetrics.density
        val width = minOf(web.first, (FixedChoices.thumbnailWidth * minOf(FixedChoices.tabPicturePixelsPerDp, density.toDouble())).toInt())
        assertTrue("${picture.width} of $width", abs(picture.width - width) <= 1)
        // Each side is rounded by itself: half a pixel of the width is more of the height.
        val shape = web.second.toDouble() / web.first
        assertTrue("its own shape: ${picture.width} x ${picture.height} of $web", abs(picture.height - picture.width * shape) <= 0.5 + shape / 2)
        isTwoColours(picture)
    }

    private fun isTwoColours(picture: Bitmap) = other(picture.copy(Bitmap.Config.ARGB_8888, false)).let { assertNull(it, it) }

    /** A place of the picture that is neither as red nor as blue as it must be. */
    private fun other(soft: Bitmap): String? {
        fun isNear(x: Int, y: Int, colour: Int) = soft.getPixel(x, y).let { abs(Color.red(it) - Color.red(colour)) < 24 && Color.green(it) < 24 && abs(Color.blue(it) - Color.blue(colour)) < 24 }
        for (x in listOf(2, soft.width / 2, soft.width - 3)) for ((y, colour) in listOf(2 to Color.RED, soft.height * 2 / 5 to Color.RED, soft.height * 3 / 5 to Color.BLUE, soft.height - 3 to Color.BLUE))
            if (!isNear(x, y, colour)) return "$x, $y of ${soft.width} x ${soft.height}: ${Integer.toHexString(soft.getPixel(x, y))}"
        return null
    }

    @Test fun aPageThatLeavesIsInItsPictureAndInItsFile() {
        val id = opens()
        val web = onMain { first.web!!.run { width to height } }
        val picture = copying { val _ = onMain { windows.store.open(url = page("ibis"), window = first.id) }; eventually("its picture") { pictures.cached(id) } }
        check(picture, web)
        assertEquals(1, onMain { windows.store.tabs[id]!!.thumbnail!!.revision })
        written(id)
        // As after a start of the process: from the file.
        onMain { pictures.giveBackMemory(); assertNull(pictures.cached(id)) }
        check(loaded(id)!!, web)
    }

    /** The window may answer after everybody has stopped waiting, and the picture is somebody else's memory by then. */
    @Test fun aCopyThatComesTooLateIsNone() {
        val _ = opens()
        val isThere = object : Later {
            override fun after(wait: Duration, act: () -> Unit) = Later.Cancel {}
            override fun afterFrame(act: () -> Unit) = Later.Cancel {}
            override fun whenIdle(act: () -> Unit) = Later.Cancel {}
        }
        val isOver = object : Later by isThere {
            override fun after(wait: Duration, act: () -> Unit): Later.Cancel {
                act()
                return Later.Cancel {}
            }
        }
        val (late, good) = onMain { WindowCamera(pictures, isOver) to WindowCamera(pictures, isThere) }
        val (page, area) = onMain {
            val web = first.web!!
            (Proxy.newProxyInstance(EngineView::class.java.classLoader, arrayOf(EngineView::class.java)) { _, called, _ -> web.takeIf { called.name == "getView" } } as EngineView) to web.parent as PageArea
        }
        runBlocking(Dispatchers.Main) {
            assertNull(late.capture(page, area, 200))
            // Asked for later, so the one before has had its answer too.
            assertNotNull(good.capture(page, area, 200))
            assertEquals("copies: too late, in time", 0 to 1, late.copied to good.copied)
        }
    }

    private val drawn get() = services.browser().camera.drawn
    private val copied get() = services.browser().camera.copied

    /** What [take] gives is a copy of the window. Without that a case about copies has shown nothing. */
    private fun <T> copying(take: () -> T): T = counting(copies = 1, drawings = 0, take)

    private fun <T> counting(copies: Int, drawings: Int, take: () -> T): T {
        val before = onMain { copied to drawn }
        val taken = take()
        assertEquals("proved nothing: copies, and pages that drew themselves", copies to drawings, onMain { copied - before.first to drawn - before.second })
        return taken
    }

    private fun loaded(id: TabID): Bitmap? = runBlocking(Dispatchers.Main) { pictures.picture(id) }

    /** Something of ours lies over the page: the picture is of the page alone. */
    @Test fun whatLiesOverThePageIsNotInItsPicture() {
        val id = opens()
        val (web, over) = onMain {
            val over = View(first).apply { setBackgroundColor(Color.GREEN) }
            first.screen.addView(over, LayoutParams(LayoutParams.MATCH_PARENT, 600))
            first.web!!.run { width to height } to over
        }
        eventually("it lies there") { true.takeIf { over.height == 600 } }
        val before = onMain { drawn }
        onMain { services.browser().pool.takePicture(tab(id)) }
        check(eventually("its picture") { pictures.cached(id) }, web)
        assertEquals(before + 1, onMain { drawn })
        onMain { first.screen.removeView(over) }
    }

    /** A page that can only draw itself is left alone as its window pauses: that is work of the main thread. */
    @Test fun aPauseDrawsNoPage() {
        val id = opens()
        val over = onMain { View(first).also { first.screen.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, 600)) } }
        eventually("it lies there") { true.takeIf { over.height == 600 } }
        frames()
        counting(copies = 0, drawings = 0) { onMain { first.engines!!.pauses() } }
        assertNull(onMain { pictures.cached(id) })
        counting(copies = 0, drawings = 1) { onMain { first.engines!!.leaves() } }
        onMain { first.screen.removeView(over) }
        frames()
        onMain { first.screen.pages.touched!!(0) }
        val before = onMain { copied }
        onMain { first.engines!!.pauses(); first.engines!!.pauses() }
        eventually("its copy") { true.takeIf { copied > before } }
        frames()
        assertEquals("one for one change", before + 1, onMain { copied })
    }

    /** Far down a long page. Nothing lies over it, so its pixels are copied and it is not drawn once more. */
    @Test fun aScrolledPageIsCopied() {
        val id = opens(height = 9000)
        val web = onMain { first.web!!.also { it.scrollTo(0, 1500) }.run { width to height } }
        eventually("it is scrolled") { true.takeIf { first.web!!.scrollY == 1500 } }
        frames()
        check(copying { taken(id) }, web)
    }

    private fun taken(id: TabID): Bitmap {
        onMain { pictures.remove(id); services.browser().pool.takePicture(tab(id)) }
        return eventually("its picture") { pictures.cached(id) }
    }

    /** What may show something keeps the window's pixels out of the picture, whether or not it shows any. A [Space] never does. */
    @Test fun onlyASpaceMayLieOverACopiedPage() {
        val id = opens()
        val web = onMain { first.web!!.run { width to height } }
        check(copying { taken(id) }, web)
        fun under(name: String, view: View, take: () -> Bitmap) {
            onMain { first.screen.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, 600)) }
            eventually("$name lies there") { true.takeIf { view.height == 600 } }
            frames()
            check(take(), web)
            onMain { first.screen.removeView(view) }
            frames()
        }
        under("a space", onMain { Space(first).apply { visibility = View.VISIBLE } }) { copying { taken(id) } }
        val others = onMain { listOf("an empty view" to View(first).apply { setWillNotDraw(true) }, "a surface" to SurfaceView(first), "a foreground" to View(first).apply { foreground = ColorDrawable(Color.GREEN) }) }
        for ((name, view) in others) under(name, view) {
            val (copies, drawings) = onMain { copied to drawn }
            taken(id).also { assertEquals(name, 0 to 1, onMain { copied - copies to drawn - drawings }) }
        }
        check(copying { taken(id) }, web)
    }

    /** The same document under another address, and then the engine's own error page in its place. */
    @Test fun aPictureIsOfTheDocumentThatTheTabShows() = serving(html(9000, "onscroll = () => { location.hash = 'next' }")) { site ->
        val id = opens(address = "$site/")
        onMain { services.browser().pool.takePicture(tab(id)) }
        val picture = eventually("its picture") { pictures.cached(id) }
        onMain { first.web!!.scrollTo(0, 1500) }
        eventually("it has another address") { true.takeIf { windows.store.tabs[id]!!.url!!.endsWith("#next") } }
        assertTrue("the picture stays", onMain { pictures.cached(id) === picture && windows.store.tabs[id]!!.thumbnail!!.revision == 1 })
        onMain { tab(id).load("http://nowhere.invalid/") }
        eventually("the failure") { tab(id).state.value.failure }
        onMain {
            services.browser().pool.takePicture(tab(id))
            assertNull(pictures.cached(id))
        }
        assertTrue("its file goes", waitFor { true.takeIf { !file(id).exists() } } == true)
    }

    private class Cover(val name: String, val comes: () -> Unit, val goes: () -> Unit)

    private fun field() = onMain { val _ = first.field }
    private fun back() = onMain { first.onBackPressedDispatcher.onBackPressed() }

    /** What lay over the page has gone, in its own way, and has told nobody. The next picture is a copy again, and the one after a question, which has a window of its own. */
    @Test fun whateverHasGoneFromThePageLeavesItToBeCopied() = serving(html()) { site ->
        val id = opens(address = "$site/")
        var view: View? = null
        val covers = listOf(
            Cover("the field, by Go", ::field) { onMain { first.field.run { setText("$site/go"); onEditorAction(EditorInfo.IME_ACTION_GO) } } },
            Cover("the field, by Escape", ::field) { checkOursInFront(); instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE) },
            Cover("the field, by Back", ::field, ::back),
            Cover("the field, by whoever needs the screen", ::field) { onMain { first.screen.clear {} } },
            Cover("the sheet", { first.openSheet() }, ::back),
            Cover("the menu", { onMain { check(first.findViewById<View>(Shell.id.browserMore).performLongClick()) }; val _ = eventually("the menu") { true.takeIf { first.menu()?.isOpen == true } } }, ::back),
            Cover("anything that is taken away", { onMain { first.screen.addView(View(first).also { view = it }, LayoutParams(LayoutParams.MATCH_PARENT, 600)) } }) { onMain { first.screen.removeView(view) } },
            Cover("anything that hides", { onMain { first.screen.addView(View(first).also { view = it }, LayoutParams(LayoutParams.MATCH_PARENT, 600)) } }) { onMain { view!!.visibility = View.GONE } },
        )
        for (cover in covers) {
            cover.comes()
            eventually("${cover.name}: it lies there") { true.takeIf { over(first.web!!).isNotEmpty() } }
            frames()
            cover.goes()
            isCopied(cover.name, id)
        }
        onMain { first.prompts.leavesPlain({}) {} }
        // A dialog's window has the name of its question, so the look that goes before every key does not know it for ours.
        eventually("the question") { true.takeIf { !first.hasWindowFocus() && WindowInspector.getGlobalWindowViews().any(View::hasWindowFocus) } }
        check(copying { taken(id) }, onMain { first.web!!.run { width to height } })
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        eventually("no question") { true.takeIf { first.hasWindowFocus() } }
        isCopied("the question", id)
    }

    /** Without a layout nobody hears that it has gone: the page draws itself once, and is copied from then on. */
    @Test fun whatSlidesOffThePageCostsNoPicture() = serving(html()) { site ->
        val id = opens(address = "$site/")
        var view: View? = null
        onMain { first.screen.addView(View(first).also { view = it }, LayoutParams(LayoutParams.MATCH_PARENT, 600)) }
        eventually("it lies there") { true.takeIf { over(first.web!!).isNotEmpty() } }
        frames()
        onMain { view!!.translationY = -5000f }
        frames()
        val web = onMain { first.web!!.run { isVerticalScrollBarEnabled = false; invalidate(); width to height } }
        check(counting(copies = 0, drawings = 1) { taken(id) }, web)
        isCopied("what slid away", id)
    }

    /** The field is open as another tab comes. The page under it draws itself, and the next one is copied. */
    @Test fun aTabThatComesWhileTheFieldIsOpenIsCopied() = serving(html()) { site ->
        val id = opens(address = "$site/")
        val web = onMain { first.web!!.run { width to height } }
        field()
        eventually("the field lies there") { true.takeIf { over(first.web!!).isNotEmpty() } }
        frames()
        var next: TabID? = null
        onMain { first.screen.clear { next = windows.store.open(url = "$site/next", window = first.id) } }
        check(eventually("the picture of the page that left") { pictures.cached(id) }, web)
        isCopied("another tab", eventually("the other tab") { next })
    }

    /** Asked once: the asking itself would bring the frames that a change had missed. */
    private fun isCopied(name: String, id: TabID) {
        eventually("$name: the page is there alone", seen = { first.web?.let(::over) ?: "no page" }) {
            true.takeIf { tab(id).state.value.run { !isLoading && !isOnItsWay && title == "two" } && first.web?.let(::over)?.isEmpty() == true && covers(first) == 0 }
        }
        onMain { first.web!!.run { isVerticalScrollBarEnabled = false; invalidate() } }
        SystemClock.sleep(500)
        frames()
        try { check(copying { taken(id) }, onMain { first.web!!.run { width to height } }) } catch (fault: Throwable) { throw AssertionError("$name: ${fault.message}", fault) }
    }

    /** [page] at every address of a server on this phone. */
    private fun serving(page: String, work: (site: String) -> Unit) = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
        thread(isDaemon = true) {
            while (true) runCatching {
                server.accept().use {
                    val lines = it.getInputStream().bufferedReader()
                    while (!lines.readLine().isNullOrEmpty()) Unit
                    it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${page.length}\r\nConnection: close\r\n\r\n$page".toByteArray())
                }
            }.getOrElse { break }
        }
        work("http://127.0.0.1:${server.localPort}")
    }

    /** Some frames, so that the window shows what stands in it. */
    private fun frames() = repeat(3) {
        val shown = CountDownLatch(1)
        onMain { first.window.decorView.run { viewTreeObserver.registerFrameCommitCallback(shown::countDown); invalidate() } }
        assertTrue("a frame", shown.await(5, TimeUnit.SECONDS))
    }

    /** A private page, all green. */
    private val green = "data:text/html;base64," + Base64.getEncoder().encodeToString("<!doctype html><title>private</title><body style='background:#0f0'>".toByteArray())

    private fun isPrivateDrawn(private: TabID) {
        eventually("the private page is drawn") { true.takeIf { first.showsPrivate && tab(private).state.value.run { title == "private" && !isLoading } && first.web != null && covers(first) == 0 } }
        frames()
    }

    /**
     * A private page fills the screen, all green. The window goes over to a regular tab, whose picture is asked for in every turn from then on: the window's last frame is the private page
     * for a while. First for somebody else, and then for its card and its file. Afterwards the window is never copied for a regular tab again, and what that costs goes into the report.
     */
    @Test fun aPrivatePageIsInNoRegularTabsPicture() {
        val id = opens(height = 9000)
        val width = onMain { first.web!!.width }
        // A page of this very window is copied. Else that none is copied later would show nothing.
        val private = copying { onMain { windows.store.open(url = green, window = first.id, isPrivate = true) }.also { val _ = eventually("its picture") { pictures.cached(id) } } }
        isPrivateDrawn(private)
        isTwoColours(onMain { checkNotNull(pictures.cached(id)) { "it left with the screen, and has its picture" } })

        val before = onMain { drawn }
        var open = 0
        var count = 0
        val wrong = ArrayList<String>()
        val until = SystemClock.uptimeMillis() + 1500
        val main = CoroutineScope(Dispatchers.Main)
        onMain { windows.store.select(id) }
        while (SystemClock.uptimeMillis() < until) onMain {
            if (open < 2) {
                open++
                val _ = main.launch(start = CoroutineStart.UNDISPATCHED) {
                    services.browser().pool.capture(tab(id), width)?.let { picture ->
                        count++
                        other(picture)?.let(wrong::add)
                        picture.recycle()
                    }
                    open--
                }
            }
        }
        eventually("the regular window, and every answer") { true.takeIf { !first.showsPrivate && covers(first) == 0 && open == 0 } }
        onMain {
            assertEquals(emptyList<String>(), wrong)
            assertTrue("pictures", count > 0)
            assertTrue("each page has drawn itself: ${drawn - before} of $count", drawn - before >= count)
        }

        onMain { windows.store.select(private) }
        isPrivateDrawn(private)
        onMain { pictures.remove(id) }
        assertTrue("its file goes", waitFor { true.takeIf { !file(id).exists() } } == true)
        val last = onMain { drawn.also { windows.store.select(id) } }
        // Before its first frame it is one flat colour, which is kept for no tab.
        isTwoColours(eventually("its picture") { pictures.cached(id).also { if (it == null) services.browser().pool.takePicture(tab(id)) } })
        assertTrue("it draws itself for its card", onMain { drawn } > last)
        written(id)
        onMain { pictures.giveBackMemory() }
        isTwoColours(loaded(id)!!)

        onMain { first.web!!.scrollTo(0, 1500) }
        frames()
        val times = List(20) {
            onMain {
                val began = SystemClock.elapsedRealtimeNanos()
                services.browser().pool.takePicture(tab(id))
                (SystemClock.elapsedRealtimeNanos() - began) / 1000
            }
        }.sorted()
        note("a page that draws itself for its card holds the main thread: ${times[10]} us in the middle, ${times.last()} us at most, of ${times.size}")
    }

    /** The window goes away in the same turn. The picture is as wide as the window, and the tab has one of its own, as it always has when its window is left. */
    @Test fun aWindowThatIsLeftStillGivesItsPicture() {
        for (at in listOf(Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP)) {
            val id = opens()
            val web = onMain { first.web!!.run { width to height } }
            val (got, copies, drawings) = leaving(at, id, web.first)
            note("$at: $copies copied, $drawings drawn")
            // Android may have taken the surface before it says that the window has stopped.
            assertTrue("$at: for whoever asked, and for the tab: ${copies + drawings}", copies + drawings in 1..2)
            if (at == Lifecycle.Event.ON_PAUSE) assertTrue("$at, proved nothing: copies", copies >= 1)
            val picture = checkNotNull(got) { "$at: a picture" }
            assertEquals("$at", web, picture.width to picture.height)
            assertEquals("$at", Color.RED to Color.BLUE, picture.getPixel(web.first / 2, 2) to picture.getPixel(web.first / 2, web.second - 3))
            check(eventually("$at: its own") { pictures.cached(id) }, web)
            comeToFront(first)
        }
    }

    /** Android may end Plain unseen: the file shows the page as it was left, and not as it was at the last look at all tabs. */
    @Test fun theFileHasThePageAsItWasLeft() = serving(html(9000, "onscroll = () => document.body.style.background = 'linear-gradient(#0f0 50%,#00f 50%) fixed'")) { site ->
        val id = opens(address = "$site/")
        check(copying { taken(id) }, onMain { first.web!!.run { width to height } })
        written(id)
        val (began, revision) = onMain { (copied to drawn) to windows.store.tabs[id]!!.thumbnail!!.revision }
        onMain { first.web!!.scrollTo(0, 1500) }
        eventually("it is green") { true.takeIf { first.web!!.scrollY == 1500 } }
        frames()
        // As by a finger that scrolled it.
        onMain { first.screen.pages.touched!!(0) }
        first.leave()
        eventually("another picture") { true.takeIf { windows.store.tabs[id]!!.thumbnail!!.revision == revision + 1 } }
        assertEquals("as it pauses it still has its surface: copied, drawn", 1 to 0, onMain { copied - began.first to drawn - began.second })
        fun isGreen(picture: Bitmap?) = picture?.copy(Bitmap.Config.ARGB_8888, false)?.run { getPixel(width / 2, height / 5) }?.let { Color.green(it) > 200 && Color.red(it) < 40 } == true
        assertTrue(isGreen(onMain { pictures.cached(id) }))
        onMain { pictures.forget(id) }
        assertTrue("its file", isGreen(loaded(id)))
        comeToFront(first)
    }

    private val gallery get() = first.findViewById<ViewGroup>(android.R.id.content).let { root -> List(root.childCount, root::getChildAt).firstNotNullOfOrNull { it as? TabGalleryView } }
    private fun View.all(): Sequence<View> = sequence { yield(this@all); (this@all as? ViewGroup)?.let { group -> for (at in 0 until group.childCount) yieldAll(group.getChildAt(at).all()) } }
    /** The one of the tab on the screen. */
    private fun card() = gallery?.all().orEmpty().singleOrNull { it.id == Gallery.id.tabCard && it.visibility == View.VISIBLE && it.isSelected }

    /** The page on the screen is taken as the gallery opens, and that of a tab behind it was there before. */
    @Test fun theGalleryShowsThePagesOnTheirCards() {
        val before = opens()
        val id = opens()
        copying {
            onMain { first.gallery.open() }
            val _ = eventually("its picture") { pictures.cached(id) }
        }
        assertEquals(1 to 1, onMain { windows.store.tabs[before]!!.thumbnail!!.revision to windows.store.tabs[id]!!.thumbnail!!.revision })
        eventually("the card is red like the page") {
            val (x, y) = card()?.takeIf { gallery?.alpha == 1f }?.let { card ->
                val at = IntArray(2).also(card::getLocationOnScreen)
                at[0] + card.width * card.scaleX / 2 to at[1] + card.height * card.scaleY * 0.3f
            } ?: return@eventually null
            val colour = automation.takeScreenshot().getPixel(x.toInt(), y.toInt())
            true.takeIf { Color.red(colour) > 200 && Color.green(colour) < 40 && Color.blue(colour) < 40 }
        }
    }

    /** No private page has filled this window, and its cards show some: with no tab on the screen the gallery opens on the list that has one. */
    @Test fun aWindowWithPrivateCardsIsNotCopied() {
        val id = opens()
        onMain {
            val _ = windows.store.open(url = green, window = first.id, inBackground = true, isPrivate = true)
            windows.store.close(id)
        }
        eventually("no tab") { true.takeIf { windows.store.selectedTabID(first.id) == null && first.web == null } }
        assertFalse(onMain { first.screen.pages.mayHoldPrivate })
        onMain { first.gallery.open() }
        eventually("the private list") { true.takeIf { first.gallery.showsPrivateTabs } }
        assertEquals("over a regular screen", false to true, onMain { first.showsPrivate to first.screen.pages.mayHoldPrivate })
    }

    /** What [id] gives [at] the moment when the window goes away: its picture, how many were copied, and how many pages drew themselves. */
    private fun leaving(at: Lifecycle.Event, id: TabID, width: Int): Triple<Bitmap?, Int, Int> {
        var got: Bitmap? = null
        var isOver = false
        val before = onMain { copied to drawn }
        onMain {
            first.lifecycle.addObserver(object : LifecycleEventObserver {
                override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                    if (event != at) return
                    first.lifecycle.removeObserver(this)
                    val _ = CoroutineScope(Dispatchers.Main).launch(start = CoroutineStart.UNDISPATCHED) {
                        got = services.browser().pool.capture(tab(id), width)
                        isOver = true
                    }
                }
            })
        }
        first.leave()
        eventually("$at: an answer") { true.takeIf { isOver } }
        return onMain { Triple(got, copied - before.first, drawn - before.second) }
    }

    /** A page that draws itself draws nothing else: not the private page that fills the window as it goes, nor the one that stood there just before. */
    @Test fun aWindowThatIsLeftGivesNoPrivatePageForARegularTab() {
        val id = opens()
        val width = onMain { first.web!!.width }
        val private = onMain { windows.store.open(url = green, window = first.id, isPrivate = true) }
        for (at in listOf(Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP)) for (isPrivateOn in listOf(true, false)) {
            onMain { windows.store.select(private) }
            isPrivateDrawn(private)
            if (!isPrivateOn) {
                onMain { windows.store.select(id) }
                eventually("the regular page") { true.takeIf { !first.showsPrivate && first.web != null && covers(first) == 0 } }
                frames()
            }
            val what = "$at, ${if (isPrivateOn) "the private page fills the window" else "it stood there before"}"
            val (got, copies, drawings) = leaving(at, id, width)
            note("$what: ${if (got == null) "no picture" else "a picture"}, $copies copied, $drawings drawn")
            if (isPrivateOn) got?.let(::isTwoColours) else isTwoColours(checkNotNull(got) { "$what: a picture" })
            comeToFront(first)
        }
    }

    /**
     * A copy of the window has all that a page is made of. A page that draws itself lacks what the graphics chip draws, so it never takes the place of a copy. Both stills go to `pictures` among
     * the app's own files.
     */
    @Test fun aCopyHasEveryPartAndStaysForItsPage() {
        val font = Base64.getEncoder().encodeToString(instrumentation.targetContext.resources.openRawResource(Design.font.plain_serif).use { it.readBytes() })
        val parts = """<!doctype html><meta name=viewport content="width=device-width"><title>wait</title><style>@font-face { font-family: own; src: url(data:font/ttf;base64,$font) }
            body { margin: 0; height: 5000px; background: #fff } canvas, video, p { position: absolute; left: 0; width: 100%; height: 12vh; margin: 0 } p { font: 9vh own; top: 64vh } div { position: fixed; bottom: 0; width: 100%; height: 12vh; background: #0f0 }</style>
            <canvas id=flat style="top: 4vh"></canvas><canvas id=deep style="top: 20vh"></canvas><video id=film style="top: 36vh; object-fit: fill" muted loop playsinline></video><p>Heron &amp; ibis</p><div></div><script>
            const paint = (c, colour) => { const d = c.getContext('2d'); d.fillStyle = colour; d.fillRect(0, 0, c.width, c.height); };
            paint(flat, '#ff0'); const g = deep.getContext('webgl', { preserveDrawingBuffer: true }); if (g) { g.clearColor(1, 0, 1, 1); g.clear(g.COLOR_BUFFER_BIT); }
            const k = document.createElement('canvas'), again = setInterval(() => paint(k, '#0ff'), 40), r = new MediaRecorder(k.captureStream(25));
            r.ondataavailable = async (e) => { clearInterval(again); film.src = URL.createObjectURL(e.data); await film.play(); await document.fonts.load('20px own');
                film.requestVideoFrameCallback(() => document.title = 'two'); };
            r.start(); setTimeout(() => r.stop(), 1500);</script>"""
        serving(parts) { site ->
            val id = opens(address = "$site/")
            val web = onMain { first.web!!.run { width to height } }
            val lacks = ArrayList<String>()
            fun look(name: String, picture: Bitmap) {
                File(checkNotNull(first.getExternalFilesDir(null)), "pictures").apply { mkdirs() }.resolve("$name.png").outputStream().use { check(picture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                fun colourAt(share: Double) = picture.getPixel(picture.width / 2, (picture.height * share).toInt())
                for ((part, share, colour) in listOf(Triple("canvas", 0.10, Color.YELLOW), Triple("webgl", 0.26, Color.MAGENTA), Triple("video", 0.42, Color.CYAN), Triple("fixed bar", 0.94, Color.GREEN))) {
                    val got = colourAt(share)
                    // A video's colours are another space's.
                    if (listOf(Color::red, Color::green, Color::blue).any { abs(it(got) - it(colour)) > 80 }) lacks += "$name: $part is ${Integer.toHexString(got)}"
                }
            }
            fun full() = runBlocking(Dispatchers.Main) { checkNotNull(services.browser().pool.capture(tab(id), web.first)) { "a picture" } }
            look("copied", copying(::full))
            assertEquals(emptyList<String>(), lacks)
            val copy = copying { taken(id) }
            onMain { PageArea.showsPrivate(first.window) }
            look("drawn", counting(copies = 0, drawings = 1, ::full))
            note("a page that draws itself: ${lacks.ifEmpty { "has every part" }}")
            assertFalse("the bar at its edge is there", lacks.any { "fixed bar" in it })

            counting(copies = 0, drawings = 0) { onMain { services.browser().pool.takePicture(tab(id)) } }
            frames()
            assertSame("its copy stays", copy, onMain { pictures.cached(id) })
            val _ = counting(copies = 0, drawings = 1) { taken(id) }
        }
    }

    /** A map or a game alone on its page: without it there is nothing to see, and the card shows the site. */
    @Test fun aPageOfOneCanvasThatDrawsItselfHasNoPicture() {
        val map = "<!doctype html><meta name=viewport content='width=device-width'><title>wait</title><body style='margin:0;background:#fff'><canvas id=c style='display:block;width:100%;height:100vh'></canvas><script>" +
            "const g = c.getContext('webgl', { preserveDrawingBuffer: true }); g.enable(g.SCISSOR_TEST); g.clearColor(1, 0, 1, 1); g.clear(g.COLOR_BUFFER_BIT); g.scissor(0, 0, c.width / 2, c.height); g.clearColor(0, 0, 1, 1); g.clear(g.COLOR_BUFFER_BIT); document.title = 'two'</script>"
        serving(map) { site ->
            val id = opens(address = "$site/")
            val _ = copying { taken(id) }
            onMain {
                PageArea.showsPrivate(first.window)
                pictures.remove(id)
            }
            val revision = onMain { windows.store.tabs[id]!!.thumbnail?.revision }
            counting(copies = 0, drawings = 1) { onMain { services.browser().pool.takePicture(tab(id)) } }
            eventually("it is looked at") { true.takeIf { windows.store.tabs[id]!!.thumbnail?.revision != revision } }
            assertNull(onMain { pictures.cached(id) })
        }
    }

    /** In memory, in no file, and gone with the last private tab. */
    @Test fun aPrivatePictureIsInNoFile() {
        val id = opens(isPrivate = true)
        onMain { services.browser().pool.takePicture(tab(id)) }
        eventually("its picture") { pictures.cached(id) }
        val other = opens()
        onMain { services.browser().pool.takePicture(tab(other)) }
        // Work on files goes in its order, so whatever the private one had written would be there by now.
        written(other)
        assertEquals(listOf(file(other).name), folder.list()!!.toList())
        onMain { windows.store.close(id) }
        assertNull(onMain { pictures.cached(id) })
        assertNull(loaded(id))
        assertFalse(file(id).exists())
    }
}
