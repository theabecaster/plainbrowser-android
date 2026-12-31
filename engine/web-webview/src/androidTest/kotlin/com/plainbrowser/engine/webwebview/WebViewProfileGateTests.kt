package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import android.os.Process
import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.CookieManagerCompat
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.profileSearchMost
import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.EngineProfiles
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.MainLater
import com.plainbrowser.engine.web.ProfileGate
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.testing.webcontract.ContractActivity
import com.plainbrowser.testing.webcontract.Ground
import com.plainbrowser.testing.webcontract.inWindow
import com.plainbrowser.testing.webcontract.tell
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * [ProfileGate] over the engine itself: a person's profile is found again by its mark, also without the list or Plain's note, and after a kill (docs/plan/02,
 * 2.5). Each case is a process of its own, in the order of a list, with the app's data kept between them, so they run only when they are asked for (`-e probe gate`). Each ends
 * its own process, so that nothing is written on the way out.
 */
@SuppressLint("RequiresFeature")
class WebViewProfileGateTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext
    private val me = Profile.defaultID

    @Before fun onlyWhenAsked() = assumeTrue(InstrumentationRegistry.getArguments().getString("probe") == "gate")

    /** The engine's own file. This test alone writes there: Plain only reads it. */
    private val list get() = app.dataDir.resolve("app_webview/pref_store")
    private val folder get() = app.noBackupFilesDir.resolve("Engine")
    private val note get() = folder.resolve("engine-profiles")

    /** What one case leaves for the next one to compare. */
    private val memory get() = app.noBackupFilesDir.resolve("of-the-case-before")

    private fun listed(): Set<String> {
        val profiles = (if (list.isFile) runCatching { JSONObject(list.readText()) }.getOrNull() else null)?.optJSONObject("profile")?.optJSONArray("list") ?: JSONArray()
        return (0 until profiles.length()).mapTo(HashSet()) { profiles.getJSONObject(it).getString("name") }
    }

    private inner class Start(val activity: ContractActivity, val factory: WebViewFactory, val site: TestSite, scope: CoroutineScope) : CoroutineScope by scope {
        val gate = ProfileGate(factory.profiles, this, { folder })

        suspend fun settles(): String {
            val names = suspendCancellableCoroutine { on -> gate.settle(listOf(me)) { on.resume(it) } }
            return checkNotNull(names) { "the profile cannot be used" }.getValue(me).also { instrumentation.tell("Personal is $it, note ${note.readText().replace('\n', ' ')}") }
        }

        /** The latest. */
        suspend fun markOf(name: String) = factory.profiles.make(name).marks().maxByOrNull { it.substringAfterLast('.').toInt() }

        /** A page in this profile, at a site that signs in with [path] and reads what it has at any other. */
        suspend fun <T> page(name: String, path: String, act: suspend (WebViewPage, Told) -> T): T {
            val ground = Ground(activity)
            val told = Told()
            val page = factory.view(told, name).also {
                it.hostIn(ground)
                ground.add(it, 0, below = false)
            }
            page.load("http://sign-in.localhost:${site.port}$path")
            until("$path is there", 20.seconds) { told.now.run { title.isNotEmpty() && !isLoading } }
            return act(page, told).also {
                (page.view.parent as? android.view.ViewGroup)?.removeView(page.view)
                page.hostIn(null)
                page.close()
            }
        }

        suspend fun signIn(name: String, login: String) = page(name, "/in?$login") { page, told ->
            assertEquals("login=$login", told.now.title)
            // A person's login is on the disk after half a minute.
            val cookies = WebViewCompat.getProfile(page.view as WebView).cookieManager
            withContext(Dispatchers.IO) { cookies.flush() }
        }

        private var reads = 0

        /** What the site gets, and what the page's script sees. Each time at an address of its own: a second visit to one is answered by the engine's cache, and the site hears nothing. */
        suspend fun reads(name: String): String = "/?${++reads}".let { path ->
            page(name, path) { _, told ->
                assertEquals("the site was asked", 1, site.count(path))
                assertEquals(site.header(path, "Cookie").ifEmpty { "nobody" }, told.now.title)
                told.now.title
            }
        }

        suspend fun isListed(name: String) = until("the engine writes $name into its list", 20.seconds) { name in listed() }
    }

    private fun dies() {
        instrumentation.tell("DIES")
        Process.killProcess(Process.myPid())
    }

    private fun case(damage: () -> Unit = {}, act: suspend Start.() -> Unit) {
        damage()
        instrumentation.inWindow { activity ->
            TestSite { path ->
                val signsIn = if (path.startsWith("/in?")) "document.cookie = 'login=${path.substringAfter('?')}; max-age=9999999; path=/';" else ""
                val moves = if (path == "/moves") "<style>@keyframes a { to { transform: translateX(200px) } } div { animation: a 1s infinite alternate; width: 50px; height: 50px; background: red }</style><div></div>" else ""
                "$moves<script>$signsIn document.title = document.cookie || 'nobody'</script><p>A page."
            }.use { site ->
                runBlocking {
                    withContext(Dispatchers.Main) {
                        withTimeout(50.seconds) {
                            val factory = WebViewFactory(activity.applicationContext, this)
                            assertNull(suspendCancellableCoroutine { on -> factory.prepare { on.resume(it) } })
                            Start(activity, factory, site, this).act()
                            dies()
                        }
                    }
                }
            }
        }
    }

    // --- From day to day ---

    @Test fun a1TheFirstStart() = case({ check(!note.exists() && listed().isEmpty()) }) {
        val name = settles()
        assertEquals("nobody", reads(name))
        signIn(name, "one")
        assertEquals("the mark goes to no site and to no page", "login=one", reads(name))
        assertEquals(name, markOf(name))
        isListed(name)
        memory.writeText(name)
    }

    @Test fun a2AnOrdinaryStart() = case {
        val before = factory.profiles.names()
        val name = settles()
        assertEquals(memory.readText(), name)
        assertEquals("nothing is made", before, factory.profiles.names())
        assertEquals("login=one", reads(name))
        while (gate.deleteNext()) { /* what the first start made to look */ }
        assertEquals(setOf(name), factory.profiles.names())
        until("the engine's list has it alone", 20.seconds) { listed() == setOf(name) }
    }

    /** The mark is taken away by hand, while the list and the note are whole. */
    @Test fun a3TheMarkIsLost() = case {
        val name = settles()
        val cookies = ProfileStore.getInstance().getOrCreateProfile(name).cookieManager
        for (place in WebViewProfiles.NAMES) suspendCancellableCoroutine { on -> cookies.setCookie(WebViewProfiles.PLACE, "$place=; Path=/; Secure; HttpOnly; Max-Age=0") { on.resume(it) } }
        withContext(Dispatchers.IO) { cookies.flush() }
        assertEquals(null, markOf(name))
    }

    @Test fun a4TheStartWithoutIt() = case {
        val name = settles()
        assertEquals(memory.readText(), name)
        assertEquals("login=one", reads(name))
        assertEquals("nothing gave it back before", null, markOf(name))
        gate.renewMarks().join()
        assertEquals(name, markOf(name))
    }

    /** What the engine tells of a cookie's end is read right, and an ordinary start leaves the mark as it is. */
    @Test fun a5OnlyAnOldMarkIsWrittenAgain() = case {
        val name = settles()
        val profile = factory.profiles.make(name)
        val cookies = ProfileStore.getInstance().getOrCreateProfile(name).cookieManager
        suspend fun all() = withContext(Dispatchers.IO) { CookieManagerCompat.getCookieInfo(cookies, WebViewProfiles.PLACE).sorted() }
        val before = all()
        val age = System.currentTimeMillis() - profile.markSince(name).max()
        assertTrue("written a moment ago: $age", age in 0..120_000)
        gate.renewMarks().join()
        assertEquals(before, all())
        // As if it had been written ten days ago: it ends in 390.
        for (place in WebViewProfiles.NAMES) suspendCancellableCoroutine { on -> cookies.setCookie(WebViewProfiles.PLACE, "$place=$name; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=${390 * 86_400}") { on.resume(it) } }
        assertTrue(System.currentTimeMillis() - profile.markSince(name).max() > 9 * 86_400_000L)
        gate.renewMarks().join()
        assertTrue(System.currentTimeMillis() - profile.markSince(name).max() in 0..20_000)
        assertEquals("one of the three is new", 2, all().groupBy { it.substringAfter("expires=").substringBefore(';') }.values.maxOf { it.size })
    }

    // --- Without the list ---

    private fun lost(damage: () -> Unit) = case(damage) {
        assertEquals("the engine knows nobody", emptySet<String>(), factory.profiles.names())
        val name = settles()
        assertNotEquals(memory.readText(), name)
        assertEquals("login=one", reads(name))
        isListed(name)
    }

    @Test fun b1TheListIsCutInHalf() = lost { list.writeText(list.readText().run { take(length / 2) }) }
    @Test fun b2TheListIsMissing() = lost { check(list.delete()) }
    @Test fun b3TheListIsEmpty() = lost { list.writeText("") }

    /** A list of another shape counts as none, at every start that meets it. */
    private fun otherShape(damage: () -> Unit = {}) = case(damage) {
        assertEquals("login=one", reads(settles()))
        assertEquals("[]", list.readText())
    }

    @Test fun b4TheListHasAnotherShape() = otherShape { list.writeText("[]") }
    @Test fun b5TheStartAfterIt() = otherShape()
    @Test fun b6AListAgain() = lost { check(list.delete()) }

    // --- Plain's note ---

    private fun damageNote() = note.writeText(note.readText().dropLast(3))

    @Test fun c1TheNoteIsDamaged() = case(::damageNote) { assertEquals("login=one", reads(settles())) }

    @Test fun c2TheNoteIsDamagedAndTheListGone() = case({ damageNote(); check(list.delete()) }) {
        val name = settles()
        assertEquals("login=one", reads(name))
        isListed(name)
    }

    /** Every store of cookies that the engine has, before it opens them. */
    private fun cookies(act: (SQLiteDatabase) -> Unit) {
        val files = app.dataDir.resolve("app_webview").walk().filter { it.name == "Cookies" && it.isFile }.toList()
        check(files.isNotEmpty())
        for (file in files) SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use(act)
    }

    /** What the cookies of this name hold, in all the stores. */
    private fun stored(name: String) = buildList { cookies { store -> store.rawQuery("SELECT value FROM cookies WHERE name = ?", arrayOf(name)).use { while (it.moveToNext()) add(it.getString(0)) } } }

    /**
     * A mark that cannot be written, and the place for it is empty: the one in another place has to be enough. Here a mark that is newer than now is refused as a second login.
     * It must be this error: others may count as a broken store.
     */
    @Test fun c3TheSecondMarkCannotBeWritten() = case({
        damageNote()
        // The engine's clock: microseconds since 1601.
        val now = (System.currentTimeMillis() + 11_644_473_600_000) * 1000
        cookies { it.execSQL("CREATE UNIQUE INDEX full ON cookies(CASE WHEN name = 'login' OR host_key = 'profile.invalid' AND last_update_utc > $now THEN 1 END)") }
        check(stored("login").size == 1)
    }) {
        val name = settles()
        assertEquals("login=one", reads(name))
        memory.writeText(checkNotNull(markOf(name)))
    }

    /** The note is whole, and knows the profile by a mark that is on the disk. */
    @Test fun c4TheListIsGoneAfterIt() = case({
        instrumentation.tell("On the disk: ${WebViewProfiles.NAMES.associateWith(::stored)}")
        check(stored("login").size == 1) { "the engine has emptied the store" }
        // The profiles that the search made since have none.
        cookies { it.execSQL("DROP INDEX IF EXISTS full") }
        check(list.delete())
    }) {
        val name = settles()
        assertEquals("login=one", reads(name))
        assertNotEquals("the second one never got there", memory.readText(), markOf(name))
        isListed(name)
        memory.writeText(name)
    }

    // --- A clear ---

    @Test fun d1ClearedSignedInAndKilled() = case {
        val old = settles()
        val name = checkNotNull(gate.turn(me))
        assertNotEquals(old, name)
        // This page stays until the end, so that the process ends before the new profile is listed.
        page(name, "/in?two") { page, told ->
            assertEquals("nobody", site.header("/in?two", "Cookie").ifEmpty { "nobody" })
            assertEquals("login=two", told.now.title)
            val cookies = WebViewCompat.getProfile(page.view as WebView).cookieManager
            withContext(Dispatchers.IO) { cookies.flush() }
            assertFalse("the engine has not written it down", name in listed())
            memory.writeText(name)
            dies()
        }
    }

    @Test fun d2TheStartAfterIt() = case {
        val name = settles()
        assertNotEquals("the engine did not know it, and the search found it", memory.readText(), name)
        assertEquals("login=two", reads(name))
        while (gate.deleteNext()) { /* the cleared one goes */ }
        until("only those of this start are left", 20.seconds) { listed() == factory.profiles.names() && name in listed() }
    }

    /** The mark is on the disk when the turn is over, whatever else is. */
    @Test fun d3KilledRightAfterTheTurn() = case {
        val _ = settles()
        memory.writeText(checkNotNull(gate.turn(me)))
    }

    @Test fun d4TheStartAfterIt() = case {
        val name = settles()
        assertEquals("found again by its mark, and not made anew", memory.readText(), markOf(name))
        assertEquals("nobody", reads(name))
        signIn(name, "three")
        instrumentation.tell("in the list right after its page has gone: ${name in listed()}")
        isListed(name)
    }

    /** The mark must not keep the wipe from being whole. */
    @Test fun d5AWipeTakesTheMarkToo() = case {
        val old = settles()
        assertEquals("login=three", reads(old))
        val _ = checkNotNull(gate.turn(me))
        assertTrue(factory.profiles.make(old).wipe())
        assertEquals(null, markOf(old))
        assertFalse(ProfileStore.getInstance().getOrCreateProfile(old).cookieManager.hasCookies())
        assertEquals("nobody", reads(old))
    }

    // --- Who may know of a mark ---

    /** What a page can try: its own cookies, and a call to the mark's address. It hears the same with a mark and without one. */
    @Test fun e1NoPageCanTell() = case {
        val regular = settles()
        val other = "private-${UUID.randomUUID()}"
        val _ = factory.profiles.make(other)
        assertEquals(null, markOf(other))
        val heard = listOf(regular, other).map { name ->
            page(name, "/") { page, told ->
                val _ = page.scripts.evaluate(
                    checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE,
                    "fetch('${WebViewProfiles.PLACE}', {credentials: 'include', mode: 'no-cors'}).then(() => 'came', it => it.name + it.message).then(it => { document.title = 'heard ' + it + document.cookie }); 0", 5.seconds,
                )
                until("the page has heard", 20.seconds) { told.now.title.startsWith("heard") }
                told.now.title
            }
        }
        assertEquals(heard[0], heard[1])
        assertTrue(heard[1], "TypeError" in heard[1])
        val profile = ProfileStore.getInstance().getOrCreateProfile(regular)
        val places = CompletableDeferred<Set<String>>().also { all -> profile.geolocationPermissions.getOrigins { all.complete(it.orEmpty()) } }.await() +
            CompletableDeferred<Set<Any?>>().also { all -> profile.webStorage.getOrigins { all.complete(it.orEmpty().keys) } }.await()
        assertEquals("no list of sites has its place", emptySet<Any?>(), places.toSet())
    }

    // --- What did not come to its end ---

    @Test fun e2SignedInAgain() = case {
        val name = settles()
        signIn(name, "four")
        isListed(name)
        memory.writeText(checkNotNull(markOf(name)))
    }

    /** The note can be read and not written, as on a full disk, and the process lives on. Nothing may be deleted then: one of the names of the search may be the person's. */
    @Test fun e3TheSearchCannotBeWritten() = case({ check(list.delete()) }) {
        var isRead = false
        val full = ProfileGate(factory.profiles, this, { if (isRead) throw IOException("full") else folder.also { isRead = true } })
        assertNull(suspendCancellableCoroutine { on -> full.settle(listOf(me)) { on.resume(it) } })
        assertFalse("nothing is deleted then", full.deleteNext())
        // The first write is that of the count, before any name is made: so the names are made by hand here, as a search that found the profile leaves them. Its number depends on how far the searches
        // before came in their time.
        val found = (1..FixedChoices.profileSearchMost).map { "regular-search.7.$it" }.first { memory.readText() in factory.profiles.make(it).marks() }
        instrumentation.tell("The folder came with $found")
        isListed(found)
    }

    @Test fun e4TheStartAfterIt() = case {
        val name = settles()
        assertTrue(name, name.startsWith("regular-search.7."))
        assertEquals("login=four", reads(name))
    }

    /** One wrong character in the name: it would be a profile that nobody knows. */
    @Test fun e5OneCharacterOfTheNoteIsWrong() = case({
        val text = note.readText()
        note.writeText(text.replaceFirst("regular-search.7.", "regular-search.8."))
        check(note.readText() != text)
    }) {
        assertEquals("login=four", reads(settles()))
    }

    /** The one who asked leaves just as the note is being written. */
    @Test fun e6TheCallerOfATurnLeaves() = case {
        val _ = settles()
        var calls = 0
        lateinit var job: Job
        // Read, the count, the new entry.
        val own = ProfileGate(factory.profiles, this, { folder.also { if (++calls == 3) job.cancel() } })
        assertNotNull(suspendCancellableCoroutine { on -> own.settle(listOf(me)) { on.resume(it) } })
        job = launch(start = CoroutineStart.LAZY) { val _ = own.turn(me) }
        job.join()
        val turned = note.readText()
        val next = checkNotNull(own.turn(me))
        assertFalse("a name that was made before: $next", next in turned)
    }

    /** The run of a test beside a person's data: its engine has another folder, and nothing of this one is read or changed. */
    @Test fun e7AnIsolatedRunHasAnotherFolder() {
        val before = list.readText()
        TestIsolation.start(listOf(TestIsolation.IN_MEMORY), app.cacheDir, restored = false)
        TestIsolation.prepare()
        case {
            assertEquals(emptySet<String>(), factory.profiles.names())
            val name = checkNotNull(suspendCancellableCoroutine<Map<UUID, String>?> { on -> factory.gate { File(checkNotNull(TestIsolation.directory), "Engine") }.settle(listOf(me)) { on.resume(it) } }).getValue(me)
            assertEquals("nobody", reads(name))
            val own = app.dataDir.resolve("app_webview_${TestIsolation.storeName}/pref_store")
            until("its own list", 20.seconds) { own.isFile && name in own.readText() }
            assertEquals(before, list.readText())
        }
    }

    // --- What it costs ---

    /** How long the main thread is held by the end of a profile that a person used for long: 50 MB in its cache. */
    @Test fun f1AnOldProfileThatHoldsMuch() = case {
        val old = settles()
        page(old, "/") { page, told ->
            val _ = page.scripts.evaluate(
                checkNotNull(page.scripts.mainFrame), ScriptWorld.PAGE,
                "(async () => { const all = await caches.open('much'); for (let i = 0; i < 50; i++) { const some = new Uint8Array(1 << 20); for (let at = 0; at < some.length; at += 65536) crypto.getRandomValues(some.subarray(at, at + 65536)); await all.put('/much/' + i, new Response(some)) } document.title = 'full' })().catch(it => { document.title = 'not full ' + it }); 0", 5.seconds,
            )
            until("the cache is full", 30.seconds) { "full" in told.now.title }
            assertEquals("full", told.now.title)
        }
        val name = checkNotNull(gate.turn(me))
        isListed(name)
        // Another one that nobody used, for the comparison.
        val _ = factory.profiles.make("regular-search.1000.1")
        isListed("regular-search.1000.1")
    }

    private fun size() = app.dataDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() } / 1_000_000

    @Test fun f2ItsEnd() = case {
        val _ = settles()
        val times = mutableListOf<String>()
        do {
            val before = withContext(Dispatchers.IO) { size() }
            val names = factory.profiles.names()
            val since = System.nanoTime()
            val isMore = gate.deleteNext()
            val ms = (System.nanoTime() - since) / 100_000 / 10.0
            val after = withContext(Dispatchers.IO) { size() }
            if (isMore) times += "${names - factory.profiles.names()}: $ms ms, $before MB before and $after after"
        } while (isMore)
        instrumentation.tell("the main thread was held: $times")
        assertTrue("$times", times.size >= 2)
    }

    /** The profile is listed before the starts are timed: an ordinary start does not search. */
    @Test fun g0AWholeList() = case { isListed(settles()) }

    /** From the engine's start to the first view, in a process of its own: with the gate, and with a name that is known. By turns, and the first round counts for nothing. */
    private fun firstView(isWithGate: Boolean) = runBlocking {
        withContext(Dispatchers.Main) {
            val factory = WebViewFactory(app.applicationContext, this)
            val name = memory.takeIf { it.isFile }?.readText()
            val since = System.nanoTime()
            fun ms() = (System.nanoTime() - since) / 10_000 / 100.0
            val steps = java.util.Collections.synchronizedList(mutableListOf<String>())
            fun gate(): ProfileGate {
                val profiles = object : EngineProfiles by factory.profiles {
                    override fun names(): Set<String> {
                        steps += "note is read ${ms()}"
                        val _ = ProfileStore.getInstance()
                        steps += "store is there ${ms()}"
                        return factory.profiles.names().also { steps += "${it.size} names ${ms()}" }
                    }
                    override fun make(name: String) = factory.profiles.make(name).also { steps += "makes $name ${ms()}" }
                }
                return ProfileGate(profiles, this, { folder.also { steps += "disk thread ${ms()}" } })
            }
            suspend fun ProfileGate.settles(): String {
                steps += "asked ${ms()}"
                return suspendCancellableCoroutine { on -> settle(listOf(me)) { on.resume(it!!.getValue(me)) } }.also { steps += "settled ${ms()}" }
            }
            assertNull(suspendCancellableCoroutine { on -> factory.prepare { on.resume(it) } })
            val started = ms()
            val own = if (isWithGate || name == null) gate().settles() else name
            val settled = ms()
            if (isWithGate) {
                // The same again: what is left of it is the work, and not the loading of code.
                val _ = gate().settles()
                instrumentation.tell("STEPS $steps")
            }
            val made = ms()
            val view = factory.view(Told(), own)
            val _ = view.view
            instrumentation.tell("COST ${if (isWithGate) "with" else "without"}: engine $started, gate ${"%.2f".format(settled - started)}, view ${"%.2f".format(ms() - made)}, all ${"%.2f".format(ms() - made + settled)}")
            memory.writeText(own)
            instrumentation.tell("DIES")
            Process.killProcess(Process.myPid())
        }
    }

    @Test fun g1With() { firstView(isWithGate = true) }
    @Test fun g2Without() { firstView(isWithGate = false) }

    // --- The view that is made ahead ---

    /** The pool as the app has it, with a page that never stands still. When each view is made, and what a new tab waits for its own. [tellsFrames]: as the app does; else as if nothing moved. */
    private fun ahead(tellsFrames: Boolean) = case {
        val made = mutableListOf<Double>()
        val since = System.nanoTime()
        fun ms() = (System.nanoTime() - since) / 100_000 / 10.0
        val engine = object : EngineFactory by factory {
            override fun view(events: EngineViewEvents, profile: String, isPrivate: Boolean) = factory.view(events, profile, isPrivate).also { made += ms() }
        }
        val pool = EnginePool(engine, MainLater(), NoShell, factory.testGate())
        val window = pool.window(Ground(activity)).also { it.isSeen = true }
        if (tellsFrames) activity.window.decorView.viewTreeObserver.addOnDrawListener { window.draws() }
        suspend fun newTab(): Pair<Double, EngineTab> {
            val tab = pool.makeTab(address = "http://sign-in.localhost:${site.port}/moves")
            val began = ms()
            window.show(listOf(tab))
            val held = ms() - began
            until("the page", 20.seconds) { tab.state.value.run { !isLoading && address != null } }
            return held to tab
        }
        pool.prepare { Looper.myQueue().addIdleHandler { false.also { pool.warmUp() } } }
        val first = newTab()
        val page = ms()
        until("the first view ahead", 20.seconds) { made.size == 2 }
        // The first new tab takes it; the next one comes in the gap, and one more when the next view is there.
        val second = newTab()
        val taken = ms()
        val inTheGap = newTab()
        val before = made.size
        until("the next view ahead", 20.seconds) { made.size > before }
        val last = newTab()
        instrumentation.tell(
            "AHEAD ${if (tellsFrames) "frames told" else "not told"}: first page $page, views made $made, first new tab done $taken; a tab's view held the main thread " +
                "first ${first.first}, with one ahead ${second.first}, in the gap ${inTheGap.first}, with the next ${last.first}",
        )
    }

    @Test fun h1AheadWithFrames() = ahead(tellsFrames = true)
    @Test fun h2AheadWithout() = ahead(tellsFrames = false)
}
