package com.plainbrowser.app

import android.content.Intent
import android.os.SystemClock
import android.os.VibrationEffect.Composition
import android.os.VibratorManager
import android.view.MotionEvent
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.HapticCue
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.ui.designsystem.Haptics
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What Android's own list of vibrations says of Plain's: that they reached the motor, as what, and that a page's never do. */
@RunWith(AndroidJUnit4::class)
class HapticsOnThePhoneTest {
    private lateinit var window: BrowserActivity

    @Before fun begin() {
        window = start("TestEntry", Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK, listOf(TestIsolation.IN_MEMORY, "-PlainHapticLog"))
    }

    @After fun end() {
        onMain { windows.store.closeAllTabs(window.id) }
        window.end()
    }

    /** The lines of [work]'s vibrations, a second after it. The list is that of all apps, oldest first within each part of it. */
    private fun vibrations(work: () -> Unit): List<String> {
        val mine = instrumentation.targetContext.packageName
        fun all() = shell("dumpsys vibrator_manager").lines().map(String::trim).filter { "| $mine (" in it && "usage: " in it }.toSet()
        val before = all()
        work()
        // Nothing reports that no other one will come.
        Thread.sleep(1_000)
        return (all() - before).sorted()
    }

    private val motor = instrumentation.targetContext.getSystemService(VibratorManager::class.java).defaultVibrator
    /** Asked here and not of Plain, so that a fault of Plain's own answer is one. */
    private val hasPrimitives = motor.hasAmplitudeControl() && motor.areAllPrimitivesSupported(Composition.PRIMITIVE_TICK, Composition.PRIMITIVE_LOW_TICK, Composition.PRIMITIVE_CLICK)
    /** An emulator says 100 ms, and then the crackle, whose grains stand 12 ms apart, is left out as it should be. */
    private val tick = if (hasPrimitives) motor.getPrimitiveDurations(Composition.PRIMITIVE_TICK).single() else 0
    /** Slow enough for every motor that has primitives. */
    private val row = HapticCue(HapticCue.Name.IntroSheet, List(7) { HapticCue.Tap((it * 200).milliseconds, 0.5, 0.5) })
    /** With touch vibration off, or in battery saver, Android writes down that it left it out. */
    private val end = if (listOf("system haptic_feedback_enabled" to "0", "system vibrate_on" to "0", "global low_power" to "1").any { (name, off) -> shell("settings get $name").trim() == off }) "ignored_" else "finished"

    /** [count] vibrations, each as an answer to a touch, and each came to the end that this phone's settings give it. */
    private fun assertFelt(count: Int, felt: List<String>, what: String) {
        assertEquals("$what: $felt", if (motor.hasVibrator()) count else 0, felt.size)
        for (line in felt) assertTrue("$what: $line", "usage: TOUCH |" in line && Regex("\\| +$end").containsMatchIn(line))
    }

    private fun count() = Probes.value("plainHapticLog")!!.substringBefore(' ').toInt()

    @Test fun everyKindReachesTheMotorOnceAsAnAnswerToATouch() {
        for (kind in HapticKind.entries) {
            val felt = vibrations { onMain { Haptics.play(kind) } }
            note("$kind: ${felt.map { it.substringAfter("played: ") }}")
            assertFelt(1, felt, "$kind")
        }
    }

    /** What the UI tests read, as on the iPhone: how many, and the last eight. */
    @Test fun theLogTellsWhatPassedTheGate() = onMain {
        val before = count()
        Haptics.play(HapticKind.NothingThere)
        Haptics.play(HapticKind.Tap)
        val (count, last) = Probes.value("plainHapticLog")!!.split(' ')
        assertEquals("the second came inside the gap", before + 1, count.toInt())
        assertTrue(last, last.endsWith("nothingThere"))
    }

    @Test fun aCueIsOneVibrationAndEndsWhenItIsTold() {
        val gaps = listOf(0, 45, 40, 36, 32, 29, 26, 23, 20, 17, 15, 13, 12)
        val grains = HapticCue(HapticCue.Name.SplashPress, gaps.runningReduce(Int::plus).map { HapticCue.Tap(it.milliseconds, 0.5, 1.0) }, isWhole = true)
        fun begin() = onMain { Haptics.play(grains, System.nanoTime().nanoseconds + 40.milliseconds) }
        val whole = vibrations(::begin)
        note("primitives=$hasPrimitives, a tick has $tick ms, vibrations are $end: $whole")
        assertFelt(if (hasPrimitives && tick <= 60) 1 else 0, whole, "the crackle")
        if (hasPrimitives && tick <= 12 && end == "finished") {
            assertEquals("$whole", 13, Regex("Primitive=").findAll(whole.single().substringAfter("played: ").substringBefore("| original")).count())
        }
        if (!hasPrimitives || end != "finished") return
        val cut = vibrations {
            onMain { Haptics.play(row, System.nanoTime().nanoseconds + 40.milliseconds) }
            // Into the middle of the cue: Android tells its list only afterwards.
            Thread.sleep(150)
            onMain { Haptics.stopCues(); Haptics.play(HapticKind.Tap) }
        }
        assertEquals("$cut", 2, cut.size)
        assertTrue("the cue is ended first, and the tap is felt: $cut", "cancelled" in cut[0] && "finished" in cut[1])
    }

    /** Another app's question lies over it: its window is paused and still seen, and what it says is not for this hand, as on the iPhone. */
    @Test fun aWindowThatIsOnlySeenIsSilent() {
        fun state() = window.lifecycle.currentState
        val before = onMain { count() }
        val felt = vibrations {
            onMain { Haptics.play(row, System.nanoTime().nanoseconds + 40.milliseconds) }
            // The window may pause sooner than the row begins, and then nothing of it is felt.
            Thread.sleep(150)
            onMain {
                window.startActivityForResult(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Plain"), null), 77)
            }
            eventually("the question is there") { Unit.takeIf { state() != Lifecycle.State.RESUMED } }
            // The whole row would be over by then.
            Thread.sleep(1_300)
            assertEquals("still seen", Lifecycle.State.STARTED, onMain { state() })
            onMain { Haptics.play(HapticKind.Tap) }
        }
        onMain { window.finishActivity(77) }
        assertEquals("nothing passed the gate", before, onMain { count() })
        note("paused: $felt")
        assertEquals("$felt", if (hasPrimitives) 1 else 0, felt.size)
        if (hasPrimitives && end == "finished") assertTrue("the row ends with the window: $felt", "cancelled" in felt.single())
        eventually("in front again") { Unit.takeIf { state() == Lifecycle.State.RESUMED } }
        assertFelt(1, vibrations { onMain { Haptics.play(HapticKind.Tap) } }, "in front again")
    }

    // --- Pages ---

    /**
     * WebKit knows no `navigator.vibrate`, and no page of Plain has one. A frame that a page has just made runs no script of ours yet and lends its own: that
     * one must find a motor that is not there (`PlainApplication.checkCallingOrSelfPermission`).
     */
    @Test fun noPageMovesThePhone() {
        // Without a page a phone that keeps still would prove nothing about the lock.
        assumePagesOpen()
        Site(PAGE).use(::askInEveryWay)
    }

    private fun askInEveryWay(site: Site) {
        val id = onMain { windows.store.open(url = "http://127.0.0.1:${site.port}/", window = window.id) }
        fun title() = windows.store.tabs[id]?.title.orEmpty()
        val places = eventually("all frames have spoken", { "the page says '${title()}'" }) { title().takeIf { it.startsWith("ready ") } }.removePrefix("ready ").split(' ').associate { it.substringBefore('=') to it.substringAfter('=') }
        note("vibrate is there: $places")
        eventually("the page is on the screen") { pages(window).singleOrNull { it.isShown && it.alpha == 1f } }
        val shook = vibrations {
            tap()
            val tapped = eventually("the page has asked") { title().takeIf { it.startsWith("asked ") } }
            note(tapped)
            assertTrue("no frame lends its vibrate any more, so this test proves nothing: $tapped", "true" in tapped)
        }
        assertEquals("a page has moved the phone", emptyList<String>(), shook)
        assertEquals("where a page finds it", emptySet<String>(), places.filterValues { it == "true" }.keys - EMPTY)
        val own = vibrations { onMain { Haptics.play(HapticKind.Tap) } }
        assertFelt(1, own, "and Plain itself still does")
    }

    private fun tap() {
        window.clearForPage()
        val at = IntArray(2)
        val web = onMain { pages(window).single { it.isShown && it.alpha == 1f }.also { it.getLocationOnScreen(at) } }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at[0] + web.width / 2f, at[1] + web.height / 2f, 0)
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
    }

    /** Answers `/` with [page] and everything else with a frame that says what it finds. The same port under another name is another site. */
    /**
     * @param path where its page is
     * @param key what a browser has to send as its authorization
     */
    internal class Site(private val page: String, at: Int = 0, private val path: String = "/", private val key: String? = null, host: String = "127.0.0.1") : AutoCloseable {
        private val socket = ServerSocket(at, 50, InetAddress.getByName(host))
        val port = socket.localPort

        /** So often was its page asked for. */
        val asked = AtomicInteger()

        init {
            thread(isDaemon = true) {
                while (true) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) {
                        runCatching {
                            client.use {
                                val lines = it.getInputStream().bufferedReader()
                                val path = lines.readLine()?.split(' ')?.getOrNull(1) ?: return@use
                                val sent = generateSequence { lines.readLine()?.ifEmpty { null } }.toList()
                                if (key != null && sent.none { it.equals("Authorization: $key", ignoreCase = true) }) {
                                    val refusal = "<title>refused</title>"
                                    it.getOutputStream().write("HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic realm=\"x\"\r\nContent-Type: text/html\r\nContent-Length: ${refusal.length}\r\nConnection: close\r\n\r\n$refusal".toByteArray())
                                    return@use
                                }
                                if (path == this@Site.path) { val _ = asked.incrementAndGet() }
                                val text = (if (path == this@Site.path) page.replace("PORT", "$port") else "<script>parent.postMessage([location.hash.slice(1), 'vibrate' in navigator], '*')</script>").toByteArray()
                                it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${text.size}\r\nConnection: close\r\n\r\n".toByteArray() + text)
                            }
                        }
                    }
                }
            }
        }

        override fun close() = socket.close()
    }

    private companion object {
        /** The frames of the page that no script of ours reaches, or not yet. */
        val EMPTY = setOf("empty", "blank", "written", "later")

        val PAGE = """<!doctype html><meta name=viewport content="width=device-width"><style>iframe { position: fixed; left: 0; bottom: 0; width: 1px; height: 1px }</style><body style="background:#355"><script>
            const found = {}, names = ['page', 'empty', 'blank', 'written', 'srcdoc', 'data', 'sandboxed', 'other'];
            const tell = "<script>parent.postMessage([NAME, 'vibrate' in navigator], '*')<\/script>";
            const say = (name, is) => { found[name] = is; document.title = 'heard ' + Object.keys(found).join(' '); if (names.every((n) => n in found)) setTimeout(() => { document.title = 'ready ' + names.map((n) => n + '=' + found[n]).join(' ') }, 300); };
            onmessage = (event) => say(...event.data);
            const frame = (about) => document.body.appendChild(Object.assign(document.createElement('iframe'), about));
            say('page', 'vibrate' in navigator);
            const empty = frame({}).contentWindow;
            const kept = empty.navigator.vibrate, proto = empty.Navigator.prototype.vibrate;
            say('empty', 'vibrate' in empty.navigator);
            const blank = frame({ src: 'about:blank', onload() { setTimeout(() => say('blank', 'vibrate' in this.contentWindow.navigator), 300); } });
            const written = frame({}).contentWindow;
            written.document.open(); written.document.write(tell.replace('NAME', "'written'")); written.document.close();
            frame({ srcdoc: tell.replace('NAME', "'srcdoc'") });
            frame({ src: 'data:text/html,' + encodeURIComponent(tell.replace('NAME', "'data'")) });
            frame({ sandbox: 'allow-scripts', src: '/frame#sandboxed' });
            frame({ src: 'http://localhost:PORT/frame#other' });
            onclick = () => {
                const asked = [], ways = [
                    () => kept?.call(empty.navigator, 61), () => proto?.call(navigator, 62), () => blank.contentWindow.navigator.vibrate?.(63), () => written.navigator.vibrate?.(64),
                    () => { const w = frame({}).contentWindow; return w.navigator.vibrate?.(65); }, () => frame({}).contentWindow.Navigator.prototype.vibrate?.call(navigator, 66),
                    () => navigator.vibrate?.(67),
                ];
                ways.forEach((way, n) => setTimeout(() => {
                    try { asked.push(String(way())); } catch (error) { asked.push(error.name); }
                    if (asked.length === ways.length) document.title = 'asked ' + asked.join(' ');
                }, n * 100));
            };
            </script>"""
    }
}
