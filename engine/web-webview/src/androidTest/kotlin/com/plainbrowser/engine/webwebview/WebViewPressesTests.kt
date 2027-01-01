package com.plainbrowser.engine.webwebview

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.engine.web.scripts.ScriptView
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What lies under a long press (docs/plan/02, WE-040), from a real WebView, and the look at a link. */
class WebViewPressesTests {
    private suspend fun View.press() {
        val began = SystemClock.uptimeMillis()
        fun finger(action: Int) {
            val event = MotionEvent.obtain(began, SystemClock.uptimeMillis(), action, width / 2f, height / 2f, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            dispatchTouchEvent(event)
            event.recycle()
        }
        finger(MotionEvent.ACTION_DOWN)
        // The finger rests on the glass: a long press is the time itself, and nothing reports it.
        delay(900.milliseconds)
        finger(MotionEvent.ACTION_UP)
    }

    private val all = "position:fixed;inset:0;width:100vw;height:100vh;border:0"
    private fun body(path: String, other: Int) = when (path) {
        "/link" -> "<a style='$all' href='/x?utm_source=a'>link</a>"
        "/image" -> "<img style='$all' src='/a.svg'>"
        "/both" -> "<a href='https://b.com/x'><img style='$all' src='/a.svg'></a>"
        "/mail" -> "<a style='$all' href='mailto:a@b.com'>mail</a>"
        "/blob" -> "<img style='$all'><script>fetch('/a.svg').then(r => r.blob()).then(b => { document.querySelector('img').src = URL.createObjectURL(b) })</script>"
        "/frame" -> "<iframe style='$all' src='http://127.0.0.1:$other/both'></iframe>"
        else -> "<p style='font-size:90px'>Some words to mark. Some words to mark. Some words to mark. Some words to mark. Some words to mark."
    }

    private val answer = { path: String -> if (path == "/a.svg") SVG.let { "HTTP/1.1 200 OK\r\nContent-Type: image/svg+xml\r\nContent-Length: ${it.length}\r\nConnection: close\r\n\r\n$it" } else null }

    @Test fun theEngineNamesLinkAndPicture() = TestSite(answer = answer) { "<title>x</title><meta name=viewport content='width=device-width'>" + body(it, 0) }.use { other ->
        TestSite(answer = answer) { "<title>${it.drop(1)}</title><meta name=viewport content='width=device-width'>" + body(it, other.port) }.use { site ->
            onStage {
                val here = "http://localhost:${site.port}"
                for ((path, element) in listOf(
                    "link" to PressedElement("$here/x?utm_source=a", null),
                    "image" to PressedElement(null, "$here/a.svg"),
                    "both" to PressedElement("https://b.com/x", "$here/a.svg"),
                    "mail" to PressedElement("mailto:a@b.com", null),
                    "frame" to PressedElement("https://b.com/x", "http://127.0.0.1:${other.port}/a.svg"),
                    "blob" to null,
                    "words" to null,
                )) {
                    val told = Told()
                    val page = page(told)
                    page.load("$here/$path")
                    until("$path is there: ${told.now}") { told.now.run { title == path && !isLoading } }
                    page.whenDrawn {}
                    still()
                    page.view.press()
                    if (element != null) until("$path: a press") { told.pressed.isNotEmpty() } else still()
                    assertEquals(path, listOfNotNull(element), told.pressed)
                    assertEquals("$path: nothing opened", path, told.now.title)
                    end(page)
                }
            }
        }
    }

    @Test fun aLookAtALinkOpensNothingElse() = TestSite { "<title>look</title><script>alert('a'); open('/window'); setTimeout(() => { location = 'intent://x#Intent;end' }, 100); document.title = 'went on'</script>" }.use { site ->
        onStage {
            val look = factory.auxiliary(ScriptView.PREVIEW, factory.testProfile(), isPrivate = false) {}
            val web = look.view as WebView
            for (address in listOf("mailto:a@b.com", "file:///sdcard/x", "content://x/y", "javascript:1")) {
                look.preview(address)
                still()
                assertNull(address, web.url)
            }
            look.preview("http://localhost:${site.port}/")
            until("the page is there: ${web.title}") { web.title == "went on" }
            still()
            assertEquals("http://localhost:${site.port}/", web.url)
            assertEquals(0, site.count("/window"))
            look.close()
        }
    }

    /** A frame that is refused stays the empty one, which its page can look into. The engine's own error page would be another site's. */
    @Test fun norDoesAFrameInIt() = TestSite { "<title>look</title><iframe></iframe><iframe></iframe><script>const out = frames[0], here = frames[1]; out.location = 'intent://x#Intent;end'; here.location = 'data:text/html,x'; const looks = (f) => { try { return f.document ? 'empty' : '' } catch { return 'gone' } }; setTimeout(() => { document.title = looks(out) + ' ' + looks(here) }, 1500)</script>" }.use { site ->
        onStage {
            val look = factory.auxiliary(ScriptView.PREVIEW, factory.testProfile(), isPrivate = false) {}
            val web = look.view as WebView
            look.preview("http://localhost:${site.port}/")
            until("both frames have had their time: ${web.title}") { web.title?.contains(' ') == true }
            assertEquals("empty gone", web.title)
            look.close()
        }
    }

    private companion object { const val SVG = "<svg xmlns='http://www.w3.org/2000/svg' width='9' height='9'><rect width='9' height='9'/></svg>" }
}
