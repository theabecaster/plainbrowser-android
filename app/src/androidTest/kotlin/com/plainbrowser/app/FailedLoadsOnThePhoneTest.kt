package com.plainbrowser.app

import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.SearchSheetGeometry
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.Haptics
import com.plainbrowser.ui.shell.R as Shell
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.Base64
import java.util.Collections
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What stands in the place of a page that did not load, in a real window over the real engine. */
@RunWith(AndroidJUnit4::class)
class FailedLoadsOnThePhoneTest : PagesTest() {
    private val refused get() = first.getString(LoadFailure.Refused.words)
    private val sentence get() = first.findViewById<TextView>(Shell.id.pageStateMessage)?.text?.toString()

    /** Nobody listens here until a test does. */
    private val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
    private val address = "http://127.0.0.1:$port/"

    private fun says(what: String, words: String?) = eventually(what, { "$sentence" }) { true.takeIf { sentence == words } }
    private fun tryAgain() = onMain { assertTrue(first.findViewById<View>(Shell.id.pageStateButton).performClick()) }

    private fun fails(id: TabID) {
        onMain { tab(id).load(address) }
        says("why there is no page", refused)
    }

    @Test fun triedAgainItFailsAndThenItLoads() {
        val id = first.open("heron")
        // The first window of a process opens with its field, and the bar hears of nothing meanwhile.
        first.leaveField()
        val heard = ArrayList<HapticKind>()
        val stop = onMain { Haptics.observe { heard += it } }
        try {
            fails(id)
            onMain {
                val bar = "${first.findViewById<View>(Shell.id.browserAddress).stateDescription}"
                assertTrue("the address that was tried: the bar says $bar, field ${first.typed}", address in bar)
                assertEquals("the first one is told without a warning", emptyList<HapticKind>(), heard.toList())
            }
            val before = onMain { tab(id).state.value.failure!!.number }
            tryAgain()
            eventually("it failed again") { true.takeIf { tab(id).state.value.run { !isLoading && failure != null && failure!!.number != before } } }
            says("the sentence is there again", refused)
            assertEquals("once", listOf(HapticKind.Failed), onMain { heard.toList() })
            HapticsOnThePhoneTest.Site(Base64.getDecoder().decode(page("ibis").substringAfter("base64,")).decodeToString(), port).use {
                tryAgain()
                eventually("ibis speaks") { said(id)?.takeIf { it.name == "ibis" } }
                says("nothing stands over it", null)
                assertEquals("a load that comes warns nobody", listOf(HapticKind.Failed), onMain { heard.toList() })
            }
        } finally {
            onMain(stop)
        }
    }

    /** Takes each request down, and ends the connection without a word until [answers]. */
    private inner class SilentSite : AutoCloseable {
        private val socket = ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))
        val asked: MutableList<String> = Collections.synchronizedList(ArrayList<String>())
        @Volatile var answers = false

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val connection = try { socket.accept() } catch (_: IOException) { break }
                    // The engine may open one that it says nothing on.
                    thread(isDaemon = true) { try { connection.use(::hears) } catch (_: IOException) { /* it went away */ } }
                }
            }
        }

        private fun hears(connection: Socket) {
            val lines = connection.getInputStream().bufferedReader()
            val line = lines.readLine() ?: return
            while (!lines.readLine().isNullOrEmpty()) Unit
            if (line.split(' ')[1] == "/") asked += line.substringBefore(' ')
            if (!answers) return
            val body = Base64.getDecoder().decode(page("ibis").substringAfter("base64,"))
            connection.getOutputStream().run {
                write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(body)
                flush()
            }
        }

        override fun close() = socket.close()
    }

    /** There is no answer to it that could come again: its address is asked for, without the form. */
    @Test fun aFormThatGotNoAnswerIsNotSentAgain() = SilentSite().use { site ->
        val sends = "const played = () => 0; onclick = () => { const f = document.createElement('form'); f.method = 'post'; f.action = '$address'; document.body.append(f); f.submit(); };"
        val id = first.open("heron", sends)
        first.tapPage()
        eventually("it has failed", { "$sentence ${site.asked}" }) { true.takeIf { sentence != null && !tab(id).state.value.isLoading } }
        assertEquals("the person sent it", listOf("POST"), site.asked.toList())
        site.answers = true
        tryAgain()
        eventually("ibis speaks", { "$sentence ${site.asked}" }) { said(id)?.takeIf { it.name == "ibis" } }
        says("nothing stands over it", null)
        ticks("it goes on", id)
        assertEquals("once more, without the form", listOf("POST", "GET"), site.asked.toList())
    }

    // --- A page that did not come from the field, in a window that may have it open ---

    private fun BrowserActivity.says() = "${findViewById<TextView>(Shell.id.pageStateMessage)?.text}"
    private fun BrowserActivity.tellsWhatFailed(what: String) {
        eventually("$what: the sentence", { says() }) { true.takeIf { says() == refused } }
        onMain {
            assertEquals("$what: no field stands over it", null, typed)
            val bar = findViewById<View>(Shell.id.browserAddress)
            assertTrue("$what: the bar says ${bar.stateDescription}, shown ${bar.isShown}", bar.isShown && address in "${bar.stateDescription}")
        }
    }

    /** A link from another app, by the door that it takes. */
    private fun link() = onMain {
        instrumentation.targetContext.run { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address), this, RouterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** As with a tab from before, whose page loads while Plain opens to search. */
    @Test fun aPageThatFailsUnderTheOpenField() {
        onMain { val _ = first.field }
        val _ = onMain { windows.store.open(url = address, window = first.id) }
        eventually("the sentence, under the field", { first.says() }) { true.takeIf { first.says() == refused } }
        assertEquals("the field is still there", true, onMain { first.typed != null })
        first.leaveField()
        first.tellsWhatFailed("once the field has gone")
    }

    @Test fun aLinkThatFailsClosesTheField() {
        onMain { val _ = first.field }
        assertEquals("the field is there", true, onMain { first.typed != null })
        link()
        first.tellsWhatFailed("a link into the open field")
    }

    /** Plain has no window: the one that comes for the link opens without its field. */
    @Test fun aLinkThatFailsInAWindowOfItsOwn() {
        val old = first.id
        first.end()
        eventually("no window") { true.takeIf { windows.live(old) == null } }
        link()
        val next = eventually("its window") { windows.store.windows.firstNotNullOfOrNull { windows.live(it.id) as BrowserActivity? }?.takeIf { it.id != old && it.firstFrame.isDrawn } }
        next.tellsWhatFailed("a link without a window")
    }

    /** It has an entry of its own, so Back is the engine's. */
    @Test fun backLeavesASiteThatIsNotFound() = backLeaves("http://nowhere.invalid/", LoadFailure.NotFound, isOverPage = false)

    /** The page of before is still there under it, and Back only takes the sentence away. */
    @Test fun backLeavesABadCertificate() = BadSite().use { backLeaves(it.address, LoadFailure.NotPrivate, isOverPage = true) }

    private fun backLeaves(address: String, reason: LoadFailure, isOverPage: Boolean) {
        val id = first.open("heron")
        // The first window of a process opens with its field, and Back is the field's as long as it is there.
        first.leaveField()
        fun stands() = "sentence $sentence, field ${first.typed}, keyboard ${first.hasKeyboard}, bar ${first.findViewById<View>(Shell.id.browserAddress).stateDescription}, " +
            "title ${windows.store.tabs[id]?.title}, ${tab(id).state.value.run { "at ${this.address?.take(40)}, $failure, loads $isLoading, back $canGoBack" }}"
        fun fails(way: String) {
            onMain { tab(id).load(address) }
            eventually("$way: why there is no page", ::stands) { true.takeIf { sentence == first.getString(reason.words) } }
            assertEquals("$way: over the page of before", isOverPage, onMain { tab(id).state.value.failure!!.isOverPage })
        }
        fun heron(way: String) {
            eventually("$way: heron again", ::stands) { true.takeIf { said(id)?.name == "heron" && sentence == null && tab(id).state.value.run { failure == null && !isLoading } } }
            ticks("$way: heron goes on", id)
        }

        fails("Back")
        back()
        heron("Back")

        fails("the bar")
        onMain {
            val button = first.findViewById<View>(Shell.id.browserBack)
            assertTrue("the bar: ${stands()}", button.isShown && button.isEnabled && button.performClick())
        }
        heron("the bar")

        val keyboard = onMain { KeyboardSlide(first) }
        fun opens(way: String) {
            fails(way)
            onMain { assertTrue(first.findViewById<View>(Shell.id.browserAddress).performClick()) }
            eventually("$way: the keyboard", ::stands) { true.takeIf { first.typed != null && first.hasKeyboard && !keyboard.isMoving } }
        }
        fun closes(way: String) {
            // While the keyboard slides out it still takes Back (docs/decisions.md, "A Back while the keyboard slides out").
            eventually("$way: the field closes and the keyboard has gone", ::stands) { true.takeIf { first.typed == null && !first.hasKeyboard && !keyboard.isMoving } }
            assertEquals("$way: that was the field's: ${onMain { stands() }}", first.getString(reason.words), onMain { sentence })
            back()
            heron(way)
        }
        repeat(3) { run ->
            val way = "the open field, run $run"
            opens(way)
            back()
            eventually("$way: the keyboard goes", ::stands) { true.takeIf { !first.hasKeyboard && !keyboard.isMoving } }
            // Android gives the first Back to the keyboard, and the field stays open for the next one.
            if (onMain { first.typed } != null) back()
            closes(way)
        }
        repeat(3) { run ->
            val way = "a touch beside the field, run $run"
            opens(way)
            touchBesideTheField()
            closes(way)
        }
    }

    /**
     * Two Backs as fast as they can be sent, while the address is typed over a failed page. The keyboard may swallow one of them (docs/decisions.md, "A Back while the
     * keyboard slides out"), and how many it takes is the phone's: it is told. What is left leads the same way: the field closes, then the page of before, and never out of Plain.
     */
    @Test fun twoBacksInARow() {
        val id = first.open("heron")
        first.leaveField()
        val keyboard = onMain { KeyboardSlide(first) }
        fun stands() = "sentence $sentence, field ${first.typed != null}, keyboard ${first.hasKeyboard}, ${tab(id).state.value.run { "loads $isLoading, back $canGoBack" }}"
        /** What stands there once nothing has changed for a second. */
        fun rests(): String {
            var last = ""
            var since = 0L
            return eventually("it comes to rest", { if (first.window.decorView.isAttachedToWindow) stands() else "" }) {
                assertTrue("Plain was left", !first.isFinishing && first.window.decorView.isAttachedToWindow)
                val now = SystemClock.uptimeMillis()
                val seen = "${stands()}, moves ${keyboard.isMoving}"
                if (seen != last) { last = seen; since = now }
                stands().takeIf { !keyboard.isMoving && now - since >= 1000 }
            }
        }
        repeat(8) { run ->
            fails(id)
            onMain { assertTrue(first.findViewById<View>(Shell.id.browserAddress).performClick()) }
            eventually("$run: the keyboard", ::stands) { true.takeIf { first.typed != null && first.hasKeyboard && !keyboard.isMoving } }
            val one = backAtOnce()
            val two = backAtOnce()
            var more = 0
            var after = rests()
            note("two Backs, run $run: ${two - one} ms apart: $after")
            while (onMain { sentence } != null) {
                assertTrue("run $run: $more more, and still $after", more++ < 2)
                backAtOnce()
                after = rests()
            }
            onMain {
                assertEquals("run $run: the page is there without a field over it: $after", null, first.typed)
                assertFalse("run $run: Plain is left", first.isFinishing)
            }
            assertEquals("run $run", "heron", onMain { said(id)?.name })
            ticks("run $run: heron goes on", id)
            checkOursInFront()
        }
    }

    /** Back by way of the system, without a program to start for it. When it was sent. */
    private fun backAtOnce(): Long {
        checkOursInFront()
        val down = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val key = KeyEvent(down, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_BACK, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
            assertTrue("Android takes the key", automation.injectInputEvent(key, true))
        }
        return down
    }

    /** On the page over the search's card. */
    private fun touchBesideTheField() {
        val (x, y) = onMain {
            val row = first.findViewById<View>(Shell.id.browserFieldRow)
            val at = IntArray(2).also(row::getLocationInWindow)
            val card = SearchSheetGeometry.FIELD_INSET * row.resources.displayMetrics.density
            first.window.decorView.width / 2f to (at[1] - card - 4 * row.resources.displayMetrics.density).toFloat()
        }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
    }

    /** Android's own word on whether the keyboard is on its way in or out. Main thread. */
    private class KeyboardSlide(window: BrowserActivity) : WindowInsetsAnimation.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
        private val under = HashSet<WindowInsetsAnimation>()
        val isMoving get() = under.isNotEmpty()

        init { window.window.decorView.setWindowInsetsAnimationCallback(this) }

        override fun onPrepare(animation: WindowInsetsAnimation) {
            if (animation.typeMask and WindowInsets.Type.ime() != 0) under += animation
        }
        override fun onProgress(insets: WindowInsets, runningAnimations: List<WindowInsetsAnimation>) = insets
        override fun onEnd(animation: WindowInsetsAnimation) { under -= animation }
    }

    /** Android's own key, by way of the system. */
    private fun back() {
        checkOursInFront()
        shell("input keyevent KEYCODE_BACK")
    }

    /** A secure site that nobody trusts, for its certificate is signed by itself. */
    internal class BadSite : AutoCloseable {
        private val keys = KeyStore.getInstance(STORE).apply { load(null) }
        private val socket: ServerSocket
        val address get() = "https://localhost:${socket.localPort}/"

        init {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).run {
                // TLS makes its digests itself.
                initialize(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_SIGN).setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256).build())
                generateKeyPair()
            }
            val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, null) }.keyManagers
            socket = SSLContext.getInstance("TLS").apply { init(managers, null, null) }.serverSocketFactory.createServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            thread(isDaemon = true) {
                while (true) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    // It ends when the engine turns the certificate down.
                    thread(isDaemon = true) { runCatching { client.use { it.getInputStream().read() } } }
                }
            }
        }

        override fun close() {
            socket.close()
            keys.deleteEntry(NAME)
        }

        private companion object {
            const val STORE = "AndroidKeyStore"
            const val NAME = "a site that nobody trusts"
        }
    }

    @Test fun aNetworkThatIsClosedToPlain() {
        val manager = instrumentation.targetContext.getSystemService(ConnectivityManager::class.java)
        val isMobile = manager.getNetworkCapabilities(manager.activeNetwork)!!.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val closed = first.getString(if (isMobile) Words.string.s_cellular_data_is_off_for_plain_e998f50b else Words.string.s_wi_fi_is_off_for_plain_eb84e631)
        val id = first.open("heron")
        try {
            PhoneSettings.setNetworkClosed(first.packageName, isClosed = true)
            eventually("Android closes it") { true.takeIf { manager.activeNetwork == null } }
            onMain { tab(id).load("http://nowhere.invalid/") }
            says("which network it is", closed)
            onMain {
                assertEquals(first.getString(Words.string.s_open_settings_3f940108), first.findViewById<TextView>(Shell.id.pageStateButton).text)
                assertTrue(first.findViewById<View>(Shell.id.pageStateSecond).isShown)
            }
            PhoneSettings.setNetworkClosed(first.packageName, isClosed = false)
            // By itself: nobody touches a button.
            says("the load goes out again", first.getString(LoadFailure.NotFound.words))
            assertFalse(onMain { first.findViewById<View>(Shell.id.pageStateSecond).isShown })
        } finally {
            PhoneSettings.putBack { setNetworkClosed(first.packageName, isClosed = false) }
        }
    }

    /** The sentence belongs to its tab. */
    @Test fun anotherTabHasNoneOfIt() {
        val id = first.open("heron")
        fails(id)
        val other = first.open("ibis")
        says("the other tab", null)
        onMain { windows.store.select(id) }
        says("its own again", refused)
        onMain { windows.store.select(other) }
        says("and none", null)
    }
}
