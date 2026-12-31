package com.plainbrowser.engine.webwebview

import android.app.AlertDialog
import android.net.Uri
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.engine.web.PageLook
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.tell
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The windows that the engine itself opens for a page (docs/plan/02, 2.7, "Engine view context"). A page view is made before it has a window, so they stand on
 * the context that it is given later.
 */
class WebViewPickersTests {
    private val phone = InstrumentationRegistry.getInstrumentation()
    private val fields = mapOf(
        "select" to "<select %s><option>One<option>Two</select>", "date" to "<input type=date %s>", "time" to "<input type=time %s>", "color" to "<input type=color %s>",
        "words" to "<input %s>",
    )
    private val pickers = fields.keys - "words"

    private fun site() = TestSite { path ->
        val name = path.drop(1)
        "<title>$name</title><meta name=viewport content='width=device-width'>$HEARS" + fields[name].orEmpty().format("style='position:fixed;inset:0;width:100%;height:100%'")
    }

    private suspend fun Stage.shows(name: String, site: TestSite): WebViewPage {
        val told = Told()
        val page = page(told)
        page.load("http://localhost:${site.port}/$name")
        until("$name is there") { told.now.run { title == name && !isLoading } }
        until("the window has the keys") { page.view.hasWindowFocus() }
        page.touch()
        until("$name opens its picker") { !page.view.hasWindowFocus() }
        return page
    }

    private suspend fun WebViewPage.field() =
        scripts.evaluate(checkNotNull(scripts.mainFrame), ScriptWorld.PAGE, "(({ value, offsetWidth }) => [value, offsetWidth > 0, document.adoptedStyleSheets.length].join())(document.querySelector('select, input'))", 5.seconds)
            .let { (it as ScriptAnswer.Value).json }

    private suspend fun back() = withContext(Dispatchers.IO) { phone.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK) }

    @Test fun aFieldOpensItsPicker() = onStage {
        site().use { site ->
            for (name in pickers) {
                val page = shows(name, site)
                back()
                until("the picker of $name goes") { page.view.hasWindowFocus() }
                end(page)
            }
        }
    }

    /** What the page notices of its field: the events, and who has the focus. */
    private suspend fun WebViewPage.noticed() =
        scripts.evaluate(checkNotNull(scripts.mainFrame), ScriptWorld.PAGE, "heard.join() + ' focus ' + document.activeElement.tagName", 5.seconds).let { (it as ScriptAnswer.Value).json }

    /** A page checks or saves a field when it loses the focus, so it is told nothing that a person who goes back would not tell it. */
    @Test fun thePageHearsNoMoreThanOfABack() = onStage {
        site().use { site ->
            for (name in pickers) {
                val left = shows(name, site)
                val before = left.noticed()
                left.stand(PageLook.Clear)
                until("the picker of $name goes") { left.view.hasWindowFocus() }
                still()
                val after = left.noticed()
                end(left)
                val gone = shows(name, site)
                assertEquals("$name: the same start", before, gone.noticed())
                back()
                until("the picker of $name goes with Back") { gone.view.hasWindowFocus() }
                still()
                phone.tell("$name: $before, then $after")
                assertEquals("$name: as after Back", gone.noticed(), after)
                assertEquals("$name: it kept the focus, and nothing was lost or changed", before, after)
                end(gone)
            }
        }
    }

    /** An ordinary field, while the keys are Plain's own: in the address field, or in another window. */
    @Test fun aFieldWithoutAPickerIsLeftAlone() = onStage {
        site().use { site ->
            val told = Told()
            val page = page(told)
            page.load("http://localhost:${site.port}/words")
            until("the field is there") { told.now.run { title == "words" && !isLoading } }
            page.touch()
            still()
            val before = page.noticed()
            assertTrue(before, "focus INPUT" in before)
            val dialog = AlertDialog.Builder(ground.activity).setMessage("Plain's own").show()
            until("the window has not the keys") { !page.view.hasWindowFocus() }
            // The engine itself tells the page that its window lost the keys.
            still()
            val meanwhile = page.noticed()
            page.stand(PageLook.Clear)
            still()
            assertEquals("nothing more", meanwhile, page.noticed())
            assertTrue("Plain's own window stays", dialog.isShowing)
            dialog.dismiss()
            end(page)
        }
    }

    /** The pool takes a page out of its window without a word before. */
    @Test fun aPageThatIsTakenOutTakesItsPickerWithIt() = onStage {
        site().use { site ->
            for (name in pickers) {
                val page = shows(name, site)
                ground.remove(page)
                page.hostIn(null)
                until("nothing of $name is left") { ground.activity.hasWindowFocus() }
                page.hostIn(ground)
                ground.add(page, 0, below = false)
                page.touch()
                until("$name opens its picker again") { !page.view.hasWindowFocus() }
                back()
                until("the picker of $name goes") { page.view.hasWindowFocus() }
                end(page)
            }
        }
    }

    /** No script of ours is in the empty page of a window that a page opened. */
    @Test fun aPickerInAWindowThatItsOpenerWrote() = onStage {
        TestSite { "<title>opens</title><meta name=viewport content='width=device-width'><body style='height:100vh' onclick=\"window.w = window.open(''); w.document.write(decodeURIComponent('${Uri.encode(WRITTEN).replace("'", "%27")}'))\">" }.use { site ->
            val from = Told()
            val told = Told()
            lateinit var child: WebViewPage
            from.window = { page(told).also { child = it } }
            val opener = page(from)
            opener.load("http://localhost:${site.port}/")
            until("the opener is there") { from.now.run { title == "opens" && !isLoading } }
            opener.touch()
            until("it wrote the window") { told.now.title == "written" }
            // Its own look, so that no two pages of the ground take the finger.
            ground.remove(opener)
            child.touch()
            until("the picker opens") { !child.view.hasWindowFocus() }
            child.stand(PageLook.Clear)
            until("it goes with its page") { child.view.hasWindowFocus() }
            end(child)
            opener.close()
        }
    }

    /** A link from another app can change the tab while a picker is open. */
    @Test fun aPageThatLeavesTakesItsPickerWithIt() = onStage {
        site().use { site ->
            val stay = mutableListOf<String>()
            for (name in pickers) {
                val page = shows(name, site)
                val before = page.field()
                page.stand(PageLook.Clear)
                still()
                if (!page.view.hasWindowFocus()) {
                    stay += name
                    back()
                }
                until("nothing of $name is left") { page.view.hasWindowFocus() }
                assertEquals("$name: its field is there, and holds what it held", before, page.field())
                page.stand(PageLook.Shown)
                page.touch()
                until("$name opens its picker again") { !page.view.hasWindowFocus() }
                back()
                until("the picker of $name goes") { page.view.hasWindowFocus() }
                end(page)
            }
            assertEquals("pickers that stay without their page", emptyList<String>(), stay)
        }
    }

    private companion object {
        const val HEARS = "<script>const heard = []; for (const kind of ['focusin', 'focusout', 'blur', 'input', 'change', 'cancel']) addEventListener(kind, (e) => { if (e.target !== window) heard.push(kind) }, true)</script>"
        const val WRITTEN = "<title>written</title><meta name=viewport content='width=device-width'><select style='position:fixed;inset:0;width:100%;height:100%'><option>One<option>Two</select>"
    }
}
