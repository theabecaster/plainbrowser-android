package com.plainbrowser.app

import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import androidx.lifecycle.Lifecycle
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.engine.web.EngineTab
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Before

/** What the tests of real pages in Plain's own windows share (docs/plan/02, step 7.3). The pages come from here and never from the network. */
abstract class PagesTest(private val hasFieldSheet: Boolean = true) {
    protected lateinit var first: BrowserActivity
        private set
    protected val services get() = (instrumentation.targetContext.applicationContext as PlainApplication).services

    @Before fun begin() { first = launch(hasFieldSheet = hasFieldSheet) }

    @After fun end() = onMain {
        for (window in windows.store.windows) {
            windows.store.closeAllTabs(window.id)
            (windows.live(window.id) as BrowserActivity?)?.finishAndRemoveTask()
        }
    }

    /** Says in its title when its script began, how often its timer has run, how many milliseconds of its sound have played, and how many keys it has got. A tap anywhere starts the sound: two minutes of silence. */
    protected fun page(name: String, sound: String = FILE): String {
        val html = """<!doctype html><meta name=viewport content="width=device-width"><title>$name</title><body style="background:#355"><audio id=a></audio>
            <button style="position:fixed;inset:0;width:100%;height:100%;opacity:.1">play</button><script>
            const born = Date.now() % 1e6, n = 8000 * 120, d = new DataView(new ArrayBuffer(44 + n));
            [...'RIFF'].forEach((c, i) => d.setUint8(i, c.charCodeAt())); d.setUint32(4, 36 + n, true);
            [...'WAVEfmt '].forEach((c, i) => d.setUint8(8 + i, c.charCodeAt())); d.setUint32(16, 16, true); d.setUint16(20, 1, true); d.setUint16(22, 1, true);
            d.setUint32(24, 8000, true); d.setUint32(28, 8000, true); d.setUint16(32, 1, true); d.setUint16(34, 8, true);
            [...'data'].forEach((c, i) => d.setUint8(36 + i, c.charCodeAt())); d.setUint32(40, n, true); new Uint8Array(d.buffer, 44).fill(128);
            a.src = URL.createObjectURL(new Blob([d.buffer], { type: 'audio/wav' })); $sound
            let ticks = 0, keys = 0; onkeydown = () => keys++; setInterval(() => document.title = ['$name', born, ++ticks, played(), keys].join(' '), 100)</script>"""
        return "data:text/html;base64," + Base64.getEncoder().encodeToString(html.toByteArray())
    }

    protected class Said(title: String) {
        private val words = title.split(' ')
        val name = words[0]
        val born = words[1]
        val ticks = words[2].toInt()
        val played = words[3].toInt()
        val keys = words[4].toInt()
    }

    protected fun said(id: TabID): Said? = windows.store.tabs[id]?.title?.takeIf { it.count { c -> c == ' ' } == 4 }?.let(::Said)
    protected fun tab(id: TabID): EngineTab = services.browser().pages.tab(id)!!

    /** The page "heron" of [address] is there whole. By its title: a new tab has its address, and says that nothing loads, before its load begins. */
    protected fun loads(tab: TabID, address: String) { val _ = eventually("the page has loaded", { "${tab(tab).state.value}" }) { true.takeIf { tab(tab).state.value.run { this.address == address && title == "heron" && !isLoading && failure == null } } } }

    protected fun BrowserActivity.open(name: String, sound: String = FILE, isPrivate: Boolean = false): TabID {
        val id = onMain { windows.store.open(url = page(name, sound), window = this.id, isPrivate = isPrivate) }
        eventually("$name speaks") { said(id)?.takeIf { it.name == name } }
        return id
    }

    /** The page that a person sees in the window. */
    protected val BrowserActivity.web: View? get() = pages(this).singleOrNull { it.isShown && it.alpha == 1f }

    /** Goes on for some ticks from now. */
    protected fun ticks(what: String, id: TabID) {
        val now = onMain { said(id)!!.ticks }
        eventually(what) { true.takeIf { said(id)!!.ticks > now + 2 } }
    }

    /** The sound itself goes on, by half a second. */
    protected fun plays(what: String, id: TabID) {
        val now = onMain { said(id)!!.played }
        eventually(what) { true.takeIf { said(id)!!.played > now + 500 } }
    }

    /** The next frame of the window is over. */
    protected fun frame() {
        val isOver = CountDownLatch(1)
        onMain { Choreographer.getInstance().postFrameCallback { first.window.decorView.post(isOver::countDown) } }
        check(isOver.await(5, TimeUnit.SECONDS)) { "no frame" }
    }

    /** What [now] gives once it was the same for [frames] frames. */
    protected fun <T> rests(now: () -> T, frames: Int = 12): T {
        var last = now()
        var same = 0
        val end = SystemClock.uptimeMillis() + 10_000
        while (same < frames) {
            check(SystemClock.uptimeMillis() < end) { "it does not come to rest: $last" }
            frame()
            val next = now()
            same = if (next == last) same + 1 else 0
            last = next
        }
        return last
    }

    protected fun BrowserActivity.leave() {
        onMain { moveTaskToBack(true) }
        eventually("the window is not seen") { true.takeIf { !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
    }

    protected fun BrowserActivity.tapPage() {
        clearForPage()
        // A page has its title before it is drawn, and a finger that falls on its cover is lost.
        eventually("the page is drawn") { true.takeIf { covers(this) == 0 } }
        val at = IntArray(2)
        val web = onMain { web!!.also { it.getLocationOnScreen(at) } }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at[0] + web.width / 2f, at[1] + web.height / 2f, 0)
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
    }

    protected companion object {
        private const val TIME = "const played = () => Math.round(a.currentTime * 1000);"
        const val FILE = "$TIME onclick = () => a.play();"

        /** As a call has it: the sound is a stream with no beginning and no end. A thousandth of full, so nobody hears it. */
        const val STREAM = "$TIME onclick = () => { const c = new AudioContext(), o = c.createOscillator(), g = c.createGain(), to = c.createMediaStreamDestination(); g.gain.value = .001;" +
            " o.connect(g).connect(to); o.start(); a.srcObject = to.stream; a.play(); };"

        /** A film without sound that the page makes itself, and plays again and again. What it says is how many pictures of it have come, a hundred for each. */
        const val FILM = "const v = document.createElement('video'), k = document.createElement('canvas'); let shown = 0; const played = () => shown * 100;" +
            " Object.assign(v, { muted: true, loop: true, playsInline: true }); document.body.append(v); const next = () => { shown++; v.requestVideoFrameCallback(next); }; v.requestVideoFrameCallback(next);" +
            " const c = k.getContext('2d'), paint = setInterval(() => { c.fillStyle = 'hsl(' + performance.now() % 360 + ' 90% 50%)'; c.fillRect(0, 0, 300, 150); }, 40);" +
            " const r = new MediaRecorder(k.captureStream(25)); r.ondataavailable = (e) => { clearInterval(paint); v.src = URL.createObjectURL(e.data); v.play(); }; r.start(); setTimeout(() => r.stop(), 1500);"
    }
}
