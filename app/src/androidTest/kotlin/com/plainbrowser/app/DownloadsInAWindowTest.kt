package com.plainbrowser.app

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.engine.web.Download
import com.plainbrowser.ui.designsystem.PaperToastView
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** From a page's link to the list: the toast leads there, and so does More. In a process of its own (`scripts/pages-phone.sh`), so that it is the first download since the start. */
@RunWith(AndroidJUnit4::class)
class DownloadsInAWindowTest : PagesTest(hasFieldSheet = false) {
    private fun downloads() = services.browser().downloads.list.value

    private fun toast(words: String) = waitFor {
        automation.clearCache()
        automation.rootInActiveWindow?.all()?.firstOrNull { "${it.text}" == words || "${it.contentDescription}" == words }
    }

    private val html = "<!doctype html><meta name=viewport content='width=device-width'><title>heron</title><body style='margin:0'><a download=heron.txt href='data:text/plain,heron' style='position:fixed;inset:0'>Save</a>"

    /** The page comes from a server: the engine says a link's name to a document of a site only, and to none that stands in its own address. */
    @Test fun aFileOfAPageIsToldAndListed() = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { server ->
        thread(isDaemon = true) {
            while (true) runCatching {
                server.accept().use {
                    val lines = it.getInputStream().bufferedReader()
                    while (!lines.readLine().isNullOrEmpty()) Unit
                    it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${html.length}\r\nConnection: close\r\n\r\n$html".toByteArray())
                }
            }.getOrElse { break }
        }
        val id = onMain { windows.store.open(url = "http://127.0.0.1:${server.localPort}/", window = first.id) }
        eventually("the page is there") { true.takeIf { windows.store.tabs[id]?.title == "heron" && !tab(id).state.value.isLoading } }
        first.clearForPage()
        eventually("the page is drawn") { true.takeIf { first.web != null && covers(first) == 0 } }
        first.tapPage()
        val file = eventually("the file is there", { downloads() }) { downloads().singleOrNull()?.takeIf { it.state == Download.State.Finished } }
        assertEquals("the page's own name for it", "heron.txt", file.name)
        val said = { first.screen.run { List(childCount, ::getChildAt) }.filterIsInstance<PaperToastView>().firstOrNull() }
        eventually("the toast", { "${said()?.message} ${said()?.isShown}" }) { true.takeIf { said()?.message == "heron.txt downloaded" && said()?.isShown == true } }
        check(generateSequence(checkNotNull(toast("Show"))) { it.parent }.first { it.isClickable }.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Show" }
        eventually("the list") { true.takeIf { first.sheet()?.isOpen == true } }
        pressInSheet("sheetDone")
        eventually("the sheet has gone") { true.takeIf { first.sheet()?.isOpen != true } }
        first.clearForPage()
        first.openSheet()
        pressInSheet("menu.downloads")
        pressInSheet("downloads.clear")
        eventually("the rows are gone") { true.takeIf { downloads().isEmpty() } }
        assertEquals(1, onMain { windows.store.windows.size })
    }
}
