package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Process
import android.view.ViewGroup
import android.webkit.HttpAuthHandler
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import com.plainbrowser.testing.webcontract.ContractActivity
import com.plainbrowser.testing.webcontract.inWindow
import com.plainbrowser.testing.webcontract.tell
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * What the gate's wipe takes out of a profile (docs/plan/02, 2.5). Each case is a process of its own, in the order of a list, with the app's data kept between them, so they run only when they are asked for
 * (`-e probe wipe`). What a wipe took counts only when the same reading found it before, and also in a new process without a wipe.
 */
@SuppressLint("RequiresFeature", "SetJavaScriptEnabled")
class WebViewWipeTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext

    @Before fun onlyWhenAsked() = assumeTrue(InstrumentationRegistry.getArguments().getString("probe") == "wipe")

    private val words = WordSite { site }
    private fun word(store: String) = words.word(store)
    private val origin get() = words.origin
    private lateinit var site: TestSite

    private suspend fun ContractActivity.visit(name: String, address: String, signsIn: Boolean = false, isOver: (String) -> Boolean = { it.startsWith("done") }): String {
        val web = WebView(this)
        WebViewCompat.setProfile(web, name)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        var isFinished = false
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, icon: Bitmap?) { isFinished = false }
            override fun onPageFinished(view: WebView, url: String) { isFinished = true }
            override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) { if (signsIn) handler.proceed("ann", word("password")) else handler.cancel() }
        }
        ground.addView(web)
        web.loadUrl(address)
        until("$address is over, ${web.title}", 40.seconds) { isFinished && web.title.orEmpty().let { isOver(it) || it.startsWith("failed") } }
        return web.title.orEmpty().also {
            (web.parent as ViewGroup).removeView(web)
            web.destroy()
        }
    }

    private suspend fun ContractActivity.fill(name: String) {
        assertEquals("done", visit(name, "$origin/fill"))
        assertEquals("let in", visit(name, "$origin/secret?in", signsIn = true) { it == "let in" })
        suspendCancellableCoroutine<Unit> { on -> ProfileStore.getInstance().getOrCreateProfile(name).run { cookieManager.setCookie("https://other.example/", "o=1; Max-Age=99999") { on.resume(Unit) } } }
    }

    private var peeks = 0

    /** Which of all that is still there, for a page of the same site and for its server. It leaves nothing itself: what it asks for is answered by the cache alone, or is not kept. */
    private suspend fun ContractActivity.left(name: String): Map<String, String> {
        val mine = "${Process.myPid()}.${++peeks}"
        val said = visit(name, "$origin/peek?$mine").removePrefix("done ").split(' ').associate { it.substringBefore('=') to it.substringAfter('=') }
        val entry = visit(name, "$origin/secret?$mine") { it == "let in" || it == "kept out" }
        val profile = ProfileStore.getInstance().getOrCreateProfile(name)
        return linkedMapOf(
            "cookie sent" to site.header("/peek?$mine", "Cookie").contains(word("cookie")).toString(),
            "cookie of another site" to (profile.cookieManager.getCookie("https://other.example/") != null).toString(),
        ) + said + mapOf(
            "sign-in sent" to (entry == "let in").toString(),
            "device hint sent" to site.header("/peek?$mine", "Sec-CH-UA-Model").isNotEmpty().toString(),
        )
    }

    private suspend fun folder(name: String, whenIsIt: String) = withContext(Dispatchers.IO) {
        val disk = words.disk(app, name)
        instrumentation.tell("DISK $whenIsIt, ${disk.folder}: ${disk.words}")
        instrumentation.tell("FILES $whenIsIt: ${disk.files}")
    }

    private fun case(act: suspend ContractActivity.(WebViewFactory) -> Unit) = instrumentation.inWindow { activity ->
        words.open().use {
            site = it
            runBlocking {
                withContext(Dispatchers.Main) {
                    withTimeout(100.seconds) {
                        val factory = WebViewFactory(activity.applicationContext, this)
                        assertNull(suspendCancellableCoroutine { on -> factory.prepare { trouble -> on.resume(trouble) } })
                        activity.act(factory)
                        instrumentation.tell("DIES")
                        Process.killProcess(Process.myPid())
                    }
                }
            }
        }
    }

    private suspend fun ContractActivity.tells(whenIsIt: String, name: String) = left(name).also { instrumentation.tell("LEFT $whenIsIt: $it") }

    /** Two profiles, filled alike. One is wiped in this process, as a clear does it; the other in the next. */
    @Test fun a1Filled() = case { factory ->
        for (name in listOf(SAME, NEXT)) {
            fill(name)
            val _ = tells("before, $name", name)
        }
        folder(SAME, "before the wipe")
        assertTrue(factory.profiles.make(SAME).wipe())
        val _ = tells("wiped in the process that filled it", SAME)
        folder(SAME, "wiped in the process that filled it")
        val cookies = ProfileStore.getInstance().getOrCreateProfile(NEXT).cookieManager
        withContext(Dispatchers.IO) { cookies.flush() }
        until("the other one is on the disk", 40.seconds) { words.disk(app, NEXT).run { folder != null && words.keys.containsAll(listOf("cookie", "local", "indexed", "caches", "worker", "http")) && words["host"].orEmpty().any { it.endsWith("/Preferences") } } }
        folder(NEXT, "before the end of the process")
    }

    /** The control: what a new process finds without a wipe. */
    @Test fun a2AnotherStartWithoutAWipe() = case {
        val _ = tells("another start without a wipe", NEXT)
        val _ = tells("another start after the wipe in the process before", SAME)
        folder(SAME, "another start after the wipe in the process before")
        folder(NEXT, "another start without a wipe")
    }

    /** As the gate begins a profile: loaded, wiped, marked, and only then a page. */
    @Test fun a3WipedByAStart() = case { factory ->
        val profile = factory.profiles.make(NEXT)
        assertTrue(profile.wipe() && profile.putMark(NEXT))
        folder(NEXT, "wiped by a start, no page yet")
        val _ = tells("wiped by a start", NEXT)
    }

    @Test fun a4TheStartAfterThat() = case {
        folder(NEXT, "the start after that, no page yet")
        val _ = tells("the start after that", NEXT)
    }

    /** A server that is to be asked over https alone. First without a wipe, then after one: whether a plain address goes there as a secure one. */
    @Test fun b1OnlySecure() = instrumentation.inWindow { activity ->
        TestSite(isSecure = true, at = WordSite.PORT + 1, answer = { WordSite.raw("200 OK", "<title>secure</title>", "Strict-Transport-Security: max-age=99999", "Cache-Control: no-store") }) { null }.use { secure ->
            runBlocking {
                withContext(Dispatchers.Main) {
                    withTimeout(100.seconds) {
                        val factory = WebViewFactory(activity.applicationContext, this)
                        assertNull(suspendCancellableCoroutine { on -> factory.prepare { trouble -> on.resume(trouble) } })
                        suspend fun goesSecure(path: String): Boolean {
                            val _ = activity.visit(SAME, "http://localhost:${WordSite.PORT + 1}$path") { true }
                            return secure.count(path) > 0
                        }
                        val before = goesSecure("/never")
                        assertEquals("secure", activity.visit(SAME, "https://localhost:${WordSite.PORT + 1}/first") { it == "secure" })
                        val known = goesSecure("/known")
                        assertTrue(factory.profiles.make(SAME).wipe())
                        instrumentation.tell("ONLY SECURE before it was told $before, once told $known, after the wipe ${goesSecure("/wiped")}")
                        instrumentation.tell("DIES")
                        Process.killProcess(Process.myPid())
                    }
                }
            }
        }
    }

    private companion object {
        const val SAME = "regular.wipe.1"
        const val NEXT = "regular.wipe.2"
    }
}
