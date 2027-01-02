package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.privateTidyLimit
import com.plainbrowser.engine.web.EngineProfile
import com.plainbrowser.engine.web.EngineProfiles
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.MainLater
import com.plainbrowser.engine.web.PageQuestion
import com.plainbrowser.engine.web.ProfileGate
import com.plainbrowser.engine.web.TabShell
import com.plainbrowser.testing.webcontract.ContractActivity
import com.plainbrowser.testing.webcontract.Ground
import com.plainbrowser.testing.webcontract.inWindow
import com.plainbrowser.testing.webcontract.tell
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * What a private session leaves on the disk, and until when (docs/plan/02, 2.5): the pool and the gate over the engine itself. Of a private tab nothing may lie there but the engine's own private profile until it is
 * wiped, and the sealed file of plan 04 (D3), which this module does not write. Each case is a process of its own that ends itself, in the order of a list, with the app's data kept between them, so they run only
 * when they are asked for (`-e probe private`; `-e probe sessions` for the costs). A search that finds nothing counts only because the same one found every word while the tab was open.
 */
@SuppressLint("RequiresFeature")
class WebViewPrivateSessionTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext
    private val asked get() = InstrumentationRegistry.getArguments().getString("probe")

    @Before fun onlyWhenAsked() = assumeTrue(asked == "private" || asked == "sessions")

    private lateinit var site: TestSite
    private val words = WordSite { site }
    private val list get() = app.dataDir.resolve("app_webview/pref_store")

    /** The engine has written its list, with all of these in it. */
    private fun areListed(names: List<String>) = listed()?.run { mapTo(HashSet()) { it.getString("name") }.containsAll(names) } == true
    private fun listed() = (if (list.isFile) runCatching { JSONObject(list.readText()).getJSONObject("profile").getJSONArray("list") }.getOrNull() else null)
        ?.let { all -> (0 until all.length()).map { all.getJSONObject(it) } }

    /** Whose folder each one is, by the engine's own list: a name found in the person's own is no leak. */
    private fun owners() = listed()?.joinToString(prefix = "the engine lists ") { "${it.getString("path")} as ${it.getString("name")}" } ?: "the engine has no list"

    /** Those that a page leaves in a store. The answer to a server's question for a password is in memory alone, and a file is made only where a case asks for it. */
    private val stored = words.words.keys - "password" - "made"

    private inner class Run(val activity: ContractActivity, private val factory: WebViewFactory, scope: CoroutineScope) : CoroutineScope by scope {
        /** What the main thread did for each call, in milliseconds. */
        val makes = mutableListOf<Double>()
        val deletes = mutableListOf<Double>()
        val engine: EngineProfiles = object : EngineProfiles by factory.profiles {
            override fun make(name: String): EngineProfile = timed(makes) { factory.profiles.make(name) }.let { made ->
                object : EngineProfile by made {
                    /** Undispatched: when the engine has been asked for the first deletion this goes on at once, and an answer can only come in a later turn. */
                    override suspend fun wipe() = coroutineScope {
                        val answer = async(start = CoroutineStart.UNDISPATCHED) { made.wipe() }
                        whenAsked(answer.isCompleted)
                        answer.await().also { wipes++ }
                    }
                }
            }
            override fun delete(name: String) = timed(deletes) { factory.profiles.delete(name) }
        }
        var wipes = 0
        var whenAsked: (isAnswered: Boolean) -> Unit = {}
        private fun <T> timed(into: MutableList<Double>, act: () -> T): T {
            val since = System.nanoTime()
            return act().also { into += (System.nanoTime() - since) / 10_000 / 100.0 }
        }

        private val gate = ProfileGate(engine, this, { app.noBackupFilesDir.resolve("Engine") }, mostPrivate = 100)
        /** The person's answer when a server asks who it is. */
        var signIn: () -> PageQuestion.Credentials? = { null }
        val pool = EnginePool(factory, MainLater(), object : TabShell by NoShell {
            @Suppress("UNCHECKED_CAST")
            override fun <A> ask(tab: EngineTab, question: PageQuestion<A>, answer: (A) -> Unit): () -> Unit = {}.also { answer(if (question is PageQuestion.SignIn) signIn() as A else question.unasked) }
        }, gate)
        /** The one that is there now. [shows] takes another for a tab of the other mode. */
        var window = window()
            private set
        private var showsPrivate: Boolean? = null
        private fun window() = pool.window(Ground(activity)).also { it.isSeen = true }

        /** A window has pages of one mode alone, so Plain takes another for the other mode, as its screen does (`BrowserActivity.joinEngine`). */
        fun shows(tab: EngineTab) {
            if (showsPrivate == !tab.isPrivate) {
                window.leave()
                window = window()
            }
            showsPrivate = tab.isPrivate
            window.show(listOf(tab))
        }

        private val began = System.nanoTime()
        val ms get() = (System.nanoTime() - began) / 1_000_000

        suspend fun prepares() {
            val isReady = CompletableDeferred<Unit>()
            pool.prepare { isReady.complete(Unit) }
            isReady.await()
            instrumentation.tell("READY after $ms ms")
        }

        fun names() = engine.names().filter { it.startsWith("private-") }

        suspend fun opens(path: String, isPrivate: Boolean = true): EngineTab {
            // An ordinary tab has another site: its name stays in the person's own profile.
            val tab = pool.makeTab(address = (if (isPrivate) words.origin else "http://ordinary.localhost:${WordSite.PORT}") + path, isPrivate = isPrivate)
            shows(tab)
            until("$path has ended, ${tab.state.value.title}", 40.seconds) { tab.state.value.title.let { it.startsWith("done") || it.startsWith("failed") } }
            assertEquals("done", tab.state.value.title.take(4))
            return tab
        }

        /** The control: with the tab open the search finds all of it. The engine writes cookies after half a minute, and nobody hurries it. */
        suspend fun fills(): EngineTab = opens("/fill").also {
            search("every word is on the disk", 60) { found -> found.keys.containsAll(stored) }.also { instrumentation.tell("CONTROL after $ms ms $it") }
        }

        /** Beside the main thread, which has the tidying to do meanwhile. Each look reads every file of the app and takes its time. */
        suspend fun found() = withContext(Dispatchers.IO) { words.everywhere(app) }

        private suspend fun search(what: String, within: Int, isOver: (Map<String, List<String>>) -> Boolean): Map<String, List<String>> {
            val since = ms
            while (true) {
                val found = found()
                if (isOver(found)) return found
                if (ms - since > within * 1000) throw AssertionError("never: $what, but $found; ${owners()}")
            }
        }

        fun ends(tab: EngineTab) {
            window.show(listOf(null))
            pool.close(tab)
            pool.endPrivateSession()
        }

        /**
         * @param isDeleted the profile has to be deleted as well, and no word may be left anywhere
         */
        suspend fun isGone(within: Int, isDeleted: Boolean = true) {
            val since = ms
            search("nothing of it is left", within) { found -> isDeleted && found.isEmpty() || !isDeleted && isListOfAskers(found) }
            instrumentation.tell("GONE after ${ms - since} ms, deletions held the main thread $deletes ms, engine lists ${engine.names()}")
        }
    }

    /** An old session is gone at the latest this long after a start: when the app stops waiting for a still moment, and then what a busy machine takes for the deletion and for a look at every file. */
    private val tidied = (FixedChoices.privateTidyLimit + 10.seconds).inWholeSeconds.toInt()

    private fun isListOfAskers(found: Map<String, List<String>>) = found.all { (word, files) -> word == "host" && files.all { it.endsWith("/Preferences") } }

    private fun dies() {
        instrumentation.tell("DIES")
        Process.killProcess(Process.myPid())
    }

    private fun case(limit: Int = 150, act: suspend Run.() -> Unit) = instrumentation.inWindow { activity ->
        TestSite(at = WordSite.PORT, answer = { path -> extra(path) ?: words.answer(path) }) { null }.use {
            site = it
            runBlocking {
                withContext(Dispatchers.Main) {
                    withTimeout(limit.seconds) {
                        Run(activity, WebViewFactory(activity.applicationContext, this), this).act()
                        dies()
                    }
                }
            }
        }
    }

    private fun extra(path: String) = when (path.substringBefore('?')) {
        "/moves" -> WordSite.raw("200 OK", "<style>@keyframes a { to { transform: translateX(200px) } } div { animation: a 1s infinite alternate; width: 50px; height: 50px; background: red }</style><div></div><title>done</title>")
        "/made" -> WordSite.raw("200 OK", """<title>begun</title><script>(async () => {
            for (let i = 0; i < 12; i++) {
                const bytes = new Uint8Array(4 << 20), a = document.createElement('a');
                for (let at = 0; at < bytes.length; at += 65536) crypto.getRandomValues(bytes.subarray(at, at + 65536));
                bytes.set(new TextEncoder().encode('${words.word("made")}'));
                a.download = i + '.bin';
                a.href = URL.createObjectURL(new Blob([bytes]));
                a.click();
                URL.revokeObjectURL(a.href);
                await new Promise((next) => setTimeout(next, 100));
            }
            document.title = 'done';
        })().catch((e) => { document.title = 'failed: ' + e; })</script>""", "Cache-Control: no-store")
        "/small" -> WordSite.raw("200 OK", "<title>begun</title><script>document.cookie = 'a=1; max-age=9999'; localStorage.a = 'b'.repeat(1000); document.title = 'done'</script><p>A page.")
        "/large" -> WordSite.raw("200 OK", "<title>begun</title><script>(async () => { for (let i = 0; i < 400; i += 8) await Promise.all([...Array(8).keys()].map(async (k) => (await fetch('/part?' + (i + k))).text())); document.title = 'done'; })()</script>")
        "/part" -> WordSite.raw("200 OK", path.padEnd(25_000, 'x'), "Cache-Control: max-age=99999")
        else -> null
    }

    // --- The ordinary end ---

    @Test fun a1AnOrdinaryEnd() = case {
        assertEquals("nothing before", emptyMap<String, List<String>>(), found())
        prepares()
        val tab = fills()
        ends(tab)
        isGone(within = 10, isDeleted = false)
        // And nothing of it comes back later.
        val _ = opens("/moves", isPrivate = false)
        val since = ms
        until("35 s are over", 40.seconds) { ms - since > 35_000 }
        found().let { assertTrue("later: $it", isListOfAskers(it)) }
    }

    @Test fun a2TheStartAfterIt() = case {
        prepares()
        until("its folder is gone", 20.seconds) { names().isEmpty() }
        assertEquals(owners(), emptyMap<String, List<String>>(), found())
    }

    /** The engine puts on the disk what it has no memory for. The page has let go of all of them, so what is found there is what the app's script holds. */
    @Test fun i1WhatAPageMadeGoesWithIt() = case {
        prepares()
        val tab = opens("/made")
        val since = ms
        fun isLate() = ms - since > 40_000
        while ("made" !in found()) assertFalse("never: the app holds what the page let go of", isLate())
        window.show(listOf(null))
        pool.close(tab)
        while ("made" in found()) assertFalse("never: nothing of them is left without the page", isLate())
        pool.endPrivateSession()
        isGone(within = 10, isDeleted = false)
    }

    // --- Killed ---

    private fun filledAndKilled() = case {
        prepares()
        val _ = fills()
        until("the engine lists it", 20.seconds) { areListed(names()) }
    }

    @Test fun b1Killed() = filledAndKilled()
    private var frames = 0
    @Test fun b2ThenAPageThatMoves() = case {
        assertEquals("it is there until then", stored, found().keys)
        activity.window.decorView.viewTreeObserver.addOnDrawListener { frames++; window.draws() }
        prepares()
        val _ = opens("/moves", isPrivate = false)
        val before = frames
        isGone(within = tidied)
        assertTrue("the page moved meanwhile, ${frames - before} frames", frames - before > 60)
    }

    @Test fun c1Killed() = filledAndKilled()
    @Test fun c2ThenTheStartPage() = case {
        prepares()
        window.show(listOf(pool.makeTab()))
        isGone(within = tidied)
    }

    @Test fun d1Killed() = filledAndKilled()
    @Test fun d2ThenNobodyLooks() = case {
        window.isSeen = false
        prepares()
        isGone(within = tidied)
    }

    // --- Killed on the way ---

    @Test fun e1KilledInTheWipe() = case {
        prepares()
        val tab = fills()
        until("the engine lists it", 20.seconds) { areListed(names()) }
        whenAsked = { isAnswered ->
            check(!isAnswered)
            dies()
        }
        ends(tab)
        until("the wipe has begun, and this process ends", 5.seconds) { false }
    }

    @Test fun e2TheStartAfterIt() = case {
        found().keys.let { instrumentation.tell("LEFT $it"); assertTrue("the wipe was cut off", (it - "host").isNotEmpty()) }
        prepares()
        isGone(within = tidied)
        until("its folder is gone", 5.seconds) { names().isEmpty() }
    }

    /** Killed before the session is listed. The next one comes first, before anything was tidied, and must see nothing of it. */
    @Test fun f1KilledRightAfterItsPage() = case {
        prepares()
        val _ = opens("/fill")
        assertFalse("the engine has not written its list", areListed(names()))
        reused.writeText("${newestFolder()}")
    }
    private val reused get() = app.filesDir.resolve("folder-of-f1")

    /** The one that was made last: it has the highest number. */
    private fun newestFolder() = list.parentFile!!.list().orEmpty().mapNotNull { it.substringAfter("Profile ", "").toIntOrNull() }.max()

    @Test fun f2TheNextSessionSeesNothing() = case {
        found().keys.let { instrumentation.tell("LEFT $it"); assertTrue("something was stored", (it - "host").isNotEmpty()) }
        prepares()
        val tab = opens("/peek?next")
        assertEquals("the folder of the one before", reused.readText().toInt(), newestFolder())
        assertEquals("nothing of the one before", emptyList<String>(), tab.state.value.title.split(' ').filter { it.endsWith("=true") })
        assertEquals("", site.header("/peek?next", "Cookie"))
    }

    @Test fun g1KilledAgain() = filledAndKilled()
    @Test fun g2TheListIsLost() {
        assertEquals("damaged", true, list.delete())
        case {
            assertEquals("it is there until then", stored, found().keys)
            prepares()
            // The names of sites too, whether the profiles are listed by then or not.
            isGone(within = tidied)
            instrumentation.tell("LISTED ${areListed(engine.names().toList())}")
        }
    }

    @Test fun g3TheStartAfterIt() = case {
        prepares()
        until("the names of before are gone", 20.seconds) { names().isEmpty() }
        assertEquals(owners(), emptyMap<String, List<String>>(), found())
    }

    // --- The last that looks at pages ---

    /** The engine keeps the answer to a server's question in memory. The next session of the same run is asked again, and so is an ordinary tab: at the same site, whose name is then rightly in the person's own profile, so no case that searches the disk may come after this one. */
    @Test fun j1TheNextSessionIsAskedAgain() = case {
        prepares()
        var isAsked = 0
        signIn = { PageQuestion.Credentials("ann", words.word("password")).also { isAsked++ } }
        suspend fun visits(isPrivate: Boolean): EngineTab {
            val tab = pool.makeTab(address = "${words.origin}/secret?$ms", isPrivate = isPrivate)
            shows(tab)
            until("the server has answered, private: $isPrivate, asked before: $isAsked", 20.seconds) { tab.state.value.run { title.isNotEmpty() && !isLoading } }
            assertEquals("let in", tab.state.value.title)
            return tab
        }
        val first = visits(isPrivate = true)
        val _ = visits(isPrivate = true)
        assertEquals("once for the session", 1, isAsked)
        pool.close(first)
        window.show(listOf(null))
        pool.endPrivateSession()
        val _ = visits(isPrivate = true)
        assertEquals("the next session", 2, isAsked)
        val _ = visits(isPrivate = false)
        assertEquals("an ordinary tab", 3, isAsked)
    }

    // --- Costs ---

    /** All that this app and the engine's processes for its pages have, in KB, by the phone's own count. */
    private suspend fun memory(sessions: Int) = withContext(Dispatchers.IO) {
        Runtime.getRuntime().gc()
        val lines = com.plainbrowser.testing.phone.PhoneShell.ask(instrumentation.uiAutomation, "dumpsys meminfo").substringAfter("Total PSS by process").substringBefore("Total PSS by OOM").lines()
        val ours = lines.filter { app.packageName in it || "sandboxed_process" in it }.map { it.trim() }
        val limits = File("/proc/self/limits").readLines().filter { it.startsWith("Max open files") || it.startsWith("Max processes") }.map { it.replace(Regex(" +"), " ") }
        instrumentation.tell("HANDLES after $sessions: ${File("/proc/self/fd").list()?.size} open files, ${File("/proc/self/task").list()?.size} threads, $limits")
        instrumentation.tell("MEMORY after $sessions: ${ours.sumOf { it.substringBefore('K').replace(",", "").trim().toLong() }} KB, $ours")
    }

    @Test fun m1SixtySessions() = case(limit = 400) {
        prepares()
        val _ = opens("/small", isPrivate = false)
        memory(0)
        val ways = mutableListOf<Long>()
        repeat(60) { round ->
            val since = System.nanoTime()
            val tab = opens("/small?$round")
            ways += (System.nanoTime() - since) / 1_000_000
            val before = wipes
            ends(tab)
            until("wiped", 20.seconds) { wipes > before }
            if (round + 1 in listOf(1, 10, 20, 40, 60)) memory(round + 1)
        }
        instrumentation.tell("MAKES held the main thread $makes ms")
        instrumentation.tell("WAYS from the tap to the page $ways ms")
        until("the engine lists them all", 20.seconds) { areListed(names()) }
    }

    @Test fun m2TheStartAfterSixty() = case(limit = 400) {
        instrumentation.tell("FOLDERS ${app.dataDir.resolve("app_webview").list()?.count { it.startsWith("Profile ") }}")
        prepares()
        val since = ms
        until("all are gone", 300.seconds) { names().isEmpty() }
        instrumentation.tell("DELETED ${deletes.size} in ${ms - since} ms, each held the main thread $deletes ms")
    }

    @Test fun m3LargeAndKilled() = case {
        prepares()
        val _ = opens("/large")
        until("the engine lists it", 20.seconds) { areListed(names()) }
    }

    @Test fun m4TheStartAfterIt() = case {
        fun files() = app.dataDir.walkTopDown().count { it.isFile }
        instrumentation.tell("FILES ${files()}, ${app.dataDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1024} KB")
        prepares()
        until("it is gone", 20.seconds) { names().isEmpty() }
        assertNotNull(deletes.singleOrNull())
        instrumentation.tell("DELETED a large one, the main thread held $deletes ms, FILES ${files()}")
    }
}
