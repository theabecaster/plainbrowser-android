package com.plainbrowser.app

import com.plainbrowser.app.TabEvent.Asks
import com.plainbrowser.app.TabEvent.AsksAgain
import com.plainbrowser.app.TabEvent.Back
import com.plainbrowser.app.TabEvent.Comes
import com.plainbrowser.app.TabEvent.DiesWithTheKey
import com.plainbrowser.app.TabEvent.Ends
import com.plainbrowser.app.TabEvent.Fails
import com.plainbrowser.app.TabEvent.FailsElsewhere
import com.plainbrowser.app.TabEvent.Form
import com.plainbrowser.app.TabEvent.FormHere
import com.plainbrowser.app.TabEvent.Forward
import com.plainbrowser.app.TabEvent.Link
import com.plainbrowser.app.TabEvent.LosesTheNumber
import com.plainbrowser.app.TabEvent.ReadEnds
import com.plainbrowser.app.TabEvent.Reload
import com.plainbrowser.app.TabEvent.Script
import com.plainbrowser.app.TabEvent.Stop
import com.plainbrowser.app.TabEvent.StorageTurns
import com.plainbrowser.app.TabEvent.WaitIsOver
import com.plainbrowser.core.browsercore.DiskStep
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HttpsFirst
import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.UnflushedFolders
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.browsercore.tabStateReadLimit
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.SealedFiles
import com.plainbrowser.core.storage.TabStateFiles
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.HttpsTry
import com.plainbrowser.engine.web.PageFailures
import com.plainbrowser.engine.web.PageHistory
import com.plainbrowser.engine.web.PageLoads
import com.plainbrowser.engine.web.PageState
import com.plainbrowser.engine.web.TabFile
import java.io.File
import java.io.IOException
import java.util.IdentityHashMap
import kotlin.io.path.createTempDirectory
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every order of what can happen to a tab that comes back from its file, each beside the [TabFileModel]. */
abstract class TabFileOrders : TabPagesCase() {
    /** From a start with a load under way. Four take minutes: for a change of these rules, with `-Pplain.tabOrders=4`. */
    private val most = Integer.getInteger("plain.tabOrders", 3)

    /** Tens of thousands of files, and each would wait for the drive. That it is asked, and when, is looked at here; that it then does it, in `DurableFileTests`. */
    private val folders = UnflushedFolders()
    private val onTheDrive = HashSet<String>()
    private val isMoved = HashSet<String>()
    private val tooEarly = HashSet<String>()

    init {
        diskWatch = { step, file ->
            when (step) {
                DiskStep.Sync -> onTheDrive += file.path
                DiskStep.Move -> {
                    if (!onTheDrive.remove("${file.path}.new")) tooEarly += file.name
                    isMoved += file.parent!!
                }
                DiskStep.SyncFolder -> isMoved -= file.path
                else -> Unit
            }
        }
    }

    @After fun flushesAgain() {
        diskWatch = null
        folders.close()
    }

    /** A tab that comes back, over and over: its process, its view and its file, with the word of each given by the test alone. */
    private inner class Life(at: Int, saved: String, openAt: Char?, private val isInTheClear: Boolean, private val place: File) {
        private fun addressOf(page: Char): String = if (page.isDigit()) "${addressOf('a')}#$page" else "${if (isInTheClear) "http" else "https"}://${page.lowercase()}.example/"
        private val first = saved.map { TabFileModel.Entry(addressOf(it), isForm = it.isUpperCase()) }
        private val opensAt = openAt?.let(::addressOf) ?: first[at].name
        val model = TabFileModel(TabFileModel.Pages(first, at), opensAt)
        private val store = TabStore()
        private val window = store.windows[0].id
        private val id = store.open(url = opensAt, window = window)
        private val keys = TestKeys()
        private var works = true
        private var hasNumber = true
        private var isReading = false
        private var names = 0

        private inner class Run {
            var isDead = false
            val job = Job()
            val reads = mutableListOf<CompletableJob>()
            var limits = mutableListOf<CompletableJob>()
            var rests = mutableListOf<CompletableJob>()
            private val scope = CoroutineScope(Dispatchers.Unconfined + job)
            private fun folder() = if (works && !isDead) place else throw IOException("none")
            val generation = ClearGeneration(on = Dispatchers.Unconfined) { if (hasNumber) folder() else throw IOException("no number") }
            val files = TabStateFiles(SealedFiles("tab-state", keys, KeyLosses { folder() }, on = Dispatchers.Unconfined) { folder().resolve("TabState") }, generation, Dispatchers.Unconfined)
            val states = TabStates(scope, generation, files, wait = { time -> Job().also { (if (time == FixedChoices.tabStateReadLimit) limits else rests) += it }.join() }) {
                if (!isReading) Job().also { gate -> reads += gate }.join()
                files.read(it)
            }
            val pages = TabPages(pool, scope, visits, links, states) { _, _ -> false }.also { it.follow(store) }
            fun does(what: suspend () -> Unit) { scope.launch { what() } }
        }

        private fun MutableList<CompletableJob>.all() = toList().also { clear() }.forEach { it.complete() }
        private fun written() = runBlocking { TabStateFiles(SealedFiles("tab-state", keys, KeyLosses { place }, on = Dispatchers.Unconfined) { place.resolve("TabState") }, ClearGeneration(on = Dispatchers.Unconfined) { place }, Dispatchers.Unconfined).read(id) }
        private fun TabRestorationState.pages() = TabFileModel.Pages(entries.map { TabFileModel.Entry(it.address, it.kind == PageEntry.Kind.Form) }, current)

        init {
            val files = Run()
            files.isDead = false
            files.files.save(id, false, TabRestorationState(first[at].name, null, entries = first.map { PageEntry(it.name, null, if (it.isForm) PageEntry.Kind.Form else PageEntry.Kind.Page) }, current = at), 0)
            files.end()
        }
        private fun Run.end() {
            isDead = true
            job.cancel()
            pages.follow(TabStore())
        }

        private var run = Run()
        private fun show() = shown.show(run.pages.shownIn(store.window(window)))
        private val tab get() = run.pages.tab(id)!!

        // --- The view: the app's own classes say what comes of it, and here stands only what the engine does ---

        /**
         * @property to a step to that place of the engine's list, or the same one loaded again
         * @property isInPlace it takes the place of the engine's error page
         */
        private inner class Load(var address: String, val isByPlain: Boolean, val isForm: Boolean = false, val isReload: Boolean = false, val to: Int? = null, val isInPlace: Boolean = false) {
            var isOver = false
            var isSentOn = false
            var isInside = false

            /** The view asks for the address by itself, as it is told to load its error page again. */
            var isOfView = false

            /** The error page is what came of it. */
            var isSettled = false

            /** Its end was told. */
            var isTold = false
            val isAsked get() = isByPlain && to == null
        }

        /** What is known of one view. */
        private inner class Ground(val page: Page) {
            val loads = PageLoads<Load, Any>()
            val failures = PageFailures<Load>()

            /** On their way. The engine has room for two. */
            val underWay = mutableListOf<Load>()

            /** What the app asked for last, and the engine has not begun with. */
            private var next: Load? = null

            /** So many have not come to an end. */
            val count get() = underWay.count { (!it.isInside || it.isAsked) && !it.isSettled } + if (next?.let { (it.to == null || it.isInPlace) && !it.isOfView } == true) 1 else 0

            /** So many pages have come. */
            private var arrival = 0L
            private var isOnErrorPage = false

            /** The page that is there lies behind the cover of the rules. */
            private var isCovered = false
            private val hasNoPage get() = isOnErrorPage || isCovered

            /** Nobody has heard of it, since another one is to take its place. */
            var isUntold = false
                private set

            /** That one, once it has begun. */
            private var replacing: Load? = null
            private var ending: Load? = null
            val tries: HttpsTry<Load> = HttpsTry(HttpsFirst::of, Never, object : HttpsTry.Page {
                override fun stopLoading() = error("nobody waits that long here")
                override fun nothingCame() = error("the page goes on")
                override fun fallBack(address: String, way: HttpsTry.Way, isByApp: Boolean) {
                    val load = ending!!
                    told(load)
                    if (!page.events.goesOn(load)) return goesNowhere()
                    loads.goesOn(load)
                    goesOn(address, way)
                }
                private fun goesOn(address: String, way: HttpsTry.Way) = when (way) {
                    HttpsTry.Way.Load -> {
                        loads.asked(address)
                        setsOut(Load(address, isByPlain = true))
                    }
                    HttpsTry.Way.Link -> setsOut(Load(address, isByPlain = false))
                    HttpsTry.Way.InPlace -> {
                        isOnErrorPage = true
                        isUntold = true
                        loads.asked(address)
                        isTold(Load(address, isByPlain = false, isInPlace = true))
                    }
                }
            })
            val here get() = page.list.getOrNull(page.at)

            /** Nobody asks for that address again. */
            private fun goesNowhere() {
                tries.over()
                loads.stopped()
                tells()
            }

            private fun told(load: Load) {
                assertFalse("one load has two ends", load.isTold)
                load.isTold = true
            }

            /** Every one that is over has told its end. */
            fun checks(said: String) = assertTrue("a load has no end $said", begun.all { !it.isOver || it.isTold })
            private val begun = mutableListOf<Load>()

            /** Which document each entry of the engine is of. */
            private val documents = IdentityHashMap<PageHistory.Entry, Any>()

            fun tells() {
                val failure = if (tries.isReplacing) null else failures.shown
                val ahead = loads.address?.takeIf { loads.isOnItsWay }
                page.events.changed(PageState(ahead ?: failure?.address ?: loads.address, isLoading = loads.isLoading, isOnItsWay = ahead != null, arrival = arrival, failure = failure))
            }

            /** The one that set out last. */
            fun last(): Load {
                begins()
                return underWay.last()
            }

            fun begins() {
                val load = next ?: return
                next = null
                setsOut(load)
            }

            private fun isTold(load: Load) {
                next = load
                tells()
            }

            /** What the app does is the newest from now on. */
            private fun command() {
                errorStays()
                tries.over()
                failures.command()
            }

            /** To a page of its own list. What was asked for before, and has not begun, is off. */
            private fun moves() {
                command()
                if (loads.calledOff()) tells()
            }

            fun setsOut(load: Load) {
                if (underWay.size == 2) ends(underWay[0])
                begun += load
                if (isInPage(load) || isToAPlaceInside(load)) {
                    load.isInside = true
                    page.events.begins(isByPage = false, isInside = true, isStep = load.to != null, navigation = load)
                    loads.started(load, isByApp = load.isAsked, isInside = true)
                    underWay += load
                    return tells()
                }
                val isAgain = tries.isOn(load.address)
                val isCommand = load.isByPlain && (load.to == null || load.isReload)
                val isByApp = tries.started(load, load.address, isCommand) || isCommand
                if (load.isInPlace) replacing = load
                page.events.begins(isByPage = !load.isByPlain && !isByApp, isReload = load.isReload, isStep = load.to != null && !load.isReload, isAgain = isAgain, navigation = load)
                loads.started(load, isByApp)
                underWay += load
                failures.started(load)
                tells()
            }

            private fun isInPage(load: Load) = load.to != null && !load.isReload && !isOnErrorPage && documents[here] != null && documents[here] === documents[page.list[load.to]]

            /** The engine goes there without a load. */
            private fun isToAPlaceInside(load: Load) = load.isAsked && !isOnErrorPage && '#' in load.address &&
                here?.address.let { it != null && it != load.address && it.substringBefore('#') == load.address.substringBefore('#') }

            private fun isOver(load: Load) {
                assertFalse("it ended before", load.isOver)
                load.isOver = true
                underWay -= load
            }

            /** It leads to no page. @param isRefused for its certificate */
            fun ends(load: Load, isRefused: Boolean = false) {
                isOver(load)
                if (isRefused) tries.failed(load.address)
                if (isRefused) failures.certificate(load.address)
                ending = load
                val isTriedAgain = tries.ended(load, didCommit = false)
                if (!isTriedAgain && !load.isInside && failures.ended(load, load.address, status = if (isRefused) 0 else 204, didCommit = false, isErrorPage = false)) page.events.failed(load)
                if (isTriedAgain) return
                if (underWay.isEmpty() && !loads.isAwaited && isUntold) {
                    tries.over()
                    errorStays()
                }
                if (loads.isNews(load)) {
                    told(load)
                    page.events.cameToNothing(load)
                }
                loads.ended(load)
                tells()
            }

            /** Nothing comes in the place of the engine's error page any more: it is the page that came. */
            private fun errorStays() {
                if (!isUntold) return
                isUntold = false
                arrival++
                failures.standsForEntry()
                page.events.listed(page.list, page.at, isAnother = true, isAsked = false, isForm = false, hasFailed = true, navigation = replacing)
                replacing?.let {
                    told(it)
                    loads.settled(it)
                    it.isSettled = true
                }
                replacing = null
            }

            fun comes(load: Load, hasFailed: Boolean = false) {
                // What it takes the place of ends before.
                while (underWay[0] !== load) ends(underWay[0])
                if (load.isInside) {
                    isOver(load)
                    if (load.to != null) page.at = load.to else entersInside(load.address, isNew = true)
                    told(load)
                    page.events.listed(page.list, page.at, isAsked = loads.isAsked(load), navigation = load)
                    loads.moved(load, page.list[page.at].address)
                    return tells()
                }
                isOver(load)
                if (hasFailed) failures.error(load.address, LoadFailure.TimedOut)
                if (hasFailed) tries.failed(load.address)
                page.run {
                    val entry = PageHistory.Entry("", load.address)
                    documents[entry] = load.to?.let { documents[list[it]] } ?: Any()
                    when {
                        load.to != null -> {
                            at = load.to
                            list = list.take(at) + entry + list.drop(at + 1)
                        }
                        load.isInPlace || load.address == here?.address -> list = list.take(at) + entry + list.drop(at + 1)
                        else -> {
                            list = list.take(at + 1) + entry
                            at++
                        }
                    }
                    keepsList = next != null || underWay.any { it.isByPlain }
                }
                ending = load
                val isTriedAgain = tries.ended(load, didCommit = true)
                failures.ended(load, load.address, status = 0, didCommit = true, isErrorPage = hasFailed)
                if (isTriedAgain) return
                isOnErrorPage = hasFailed
                isCovered = false
                isUntold = false
                replacing = null
                arrival++
                val isForm = if (load.to != null) null else load.isForm && !load.isSentOn
                assertTrue("it has ended already", loads.isNews(load))
                told(load)
                page.events.listed(page.list, page.at, isAnother = true, loads.isAsked(load), isForm, hasFailed, navigation = load)
                loads.committed(load, load.address, null)
                tells()
                page.keepsList = false
            }

            /** Its server sends the load on. What a form holds does not go there, and the answer is none of the form. */
            fun isSentOn(load: Load, address: String) = load.also {
                tries.answered(address, isSameLoad = true)
                it.address = address
                it.isSentOn = true
            }

            /** The page goes to another entry inside itself, or writes another address over its own. */
            fun writes(address: String, isNew: Boolean) = page.run {
                val inside = Load(address, isByPlain = false)
                events.begins(isByPage = true, isInside = true, navigation = inside)
                loads.started(inside, isByApp = false, isInside = true)
                entersInside(address, isNew)
                events.listed(list, at, navigation = inside)
                loads.moved(inside, address)
                tells()
            }

            private fun entersInside(address: String, isNew: Boolean) = page.run {
                val entry = PageHistory.Entry("", address)
                documents[entry] = documents.getValue(list[at])
                list = (if (isNew) list.take(at + 1) else list.take(at)) + entry + if (isNew) emptyList() else list.drop(at + 1)
                if (isNew) at++
            }

            fun asks(address: String, isOfView: Boolean = false) {
                command()
                failures.leave()
                loads.asked(address)
                asked++
                isTold(Load(tries.load(address), isByPlain = true).also { it.isOfView = isOfView })
            }

            fun stops() {
                command()
                next = null
                loads.stopped()
                underWay.toList().forEach(::ends)
                errorStays()
                tells()
            }

            /** The rules do not let a page be there. @param isThere it is there */
            fun isRefused(address: String, isThere: Boolean, by: Any? = null) {
                loads.stopped()
                if (!isThere) tries.over()
                if (isThere) isCovered = true
                failures.refused(address, isThere || hasNoPage)
                page.events.refused(address, isThere, by)
                tells()
            }

            /** What the app asked for. */
            fun nextIsRefused() {
                val load = checkNotNull(next)
                next = null
                underWay.toList().forEach(::ends)
                isRefused(load.address, isThere = false, EngineViewEvents.ASKED)
            }

            fun pageIsRefused() = isRefused(here!!.address, isThere = true)
            fun breaksOff() {
                if (!failures.error(here!!.address, LoadFailure.TimedOut)) return
                if (underWay.isEmpty()) loads.stopped()
                tells()
            }

            fun leavesFailure() = (loads.address != null && failures.leave()).also { if (it) tells() }

            fun reloads() {
                failures.shown?.takeIf { it.isOverPage || hasNoPage && it.address != here?.address }?.let {
                    page.address = it.address
                    return asks(it.address, isOfView = true)
                }
                moves()
                if (here == null) return
                isTold(Load(here!!.address, isByPlain = true, isReload = true, to = page.at))
            }

            fun steps(by: Int) {
                moves()
                if (by < 0 && leavesFailure()) return
                val to = page.at + by
                isTold(Load(page.list[to].address, isByPlain = true, to = to))
            }

            /** A tapped link that is asked for over https: the engine has begun with it in the clear. */
            fun follows(address: String) {
                page.events.tapped()
                failures.leave()
                val inTheClear = Load(address, isByPlain = false)
                page.events.begins(isByPage = true, navigation = inTheClear)
                assertFalse(page.events.appTakes(address, hasGesture = true, isRedirect = false, isSameLoad = false))
                page.events.followsLink(inTheClear)
                assertNotNull(tries.link(address, from = null))
                // That is its end. The engine's own word of it is no news.
                page.events.triesLink(inTheClear)
            }
        }

        private var asked = 0
        private var view: Ground? = null
        private fun viewOf(page: Page) = view?.takeIf { it.page === page } ?: Ground(page).also { view = it }
        private val page get() = Engine.pages.last()
        private val now get() = viewOf(page)

        init {
            Never.frames.clear()
            Engine.toldToLoad = { viewOf(it).asks(it.address!!) }
            Engine.toldToStop = { viewOf(it).stops() }
            Engine.toldToReload = { viewOf(it).reloads() }
            Engine.toldToTellList = { viewOf(it).run { if (!isUntold && it.list.isNotEmpty()) it.events.listed(it.list, it.at) } }
            Engine.toldToSettle = { viewOf(it).run { if (isUntold) stops() } }
            Engine.toldToGoBack = { viewOf(it).steps(-1) }
            Engine.toldToGoForward = { viewOf(it).steps(1) }
            Engine.toldToLeaveFailure = { viewOf(it).leavesFailure() }
            show()
        }

        fun does(event: TabEvent): Boolean {
            if (!model.can(event)) return false
            val name = "https://n${names++}.example/"
            val inTheClear = name.replace("https:", "http:")
            when (event) {
                TabEvent.ReadEnds -> {
                    isReading = true
                    run.reads.all()
                    isReading = false
                }
                TabEvent.WaitIsOver -> run.limits.all()
                TabEvent.StorageTurns -> {
                    works = !works
                    if (works) run.does { run.states.prepare() }
                }
                TabEvent.Rests -> run.rests.all()
                TabEvent.Link -> {
                    page.follows()
                    now.setsOut(Load(name, isByPlain = false))
                }
                TabEvent.LinkOverHttps -> {
                    now.follows(inTheClear)
                    now.setsOut(Load(name, isByPlain = false))
                }
                TabEvent.LinkSentOn -> {
                    now.follows("http://from.example/")
                    now.tries.answered(name, isSameLoad = true)
                    now.setsOut(Load(name, isByPlain = false))
                }
                TabEvent.LinkAfterRewrite -> {
                    page.events.tapped()
                    now.writes("$name#", isNew = false)
                    assertFalse(page.events.appTakes(name, hasGesture = true, isRedirect = false, isSameLoad = false))
                    page.events.followsLink()
                    now.setsOut(Load(name, isByPlain = false))
                }
                TabEvent.Form -> {
                    page.events.tapped()
                    now.setsOut(Load(name, isByPlain = false, isForm = true))
                }
                TabEvent.FormHere -> {
                    page.events.tapped()
                    now.setsOut(Load(now.here!!.address, isByPlain = false, isForm = true))
                }
                TabEvent.Script -> now.setsOut(Load(name, isByPlain = false))
                TabEvent.Taps -> page.events.tapped()
                TabEvent.TimePasses -> clock += 2.seconds
                TabEvent.Asks -> tab.load(name)
                TabEvent.AsksInTheClear -> tab.load(inTheClear)
                TabEvent.AsksAgain -> tab.load(model.address)
                TabEvent.AsksInside -> tab.load("${now.here!!.address.substringBefore('#')}#${names - 1}")
                TabEvent.Back -> tab.goBack()
                TabEvent.Forward -> tab.goForward()
                TabEvent.Begins -> now.begins()
                TabEvent.Reload -> tab.reload()
                TabEvent.Stop -> tab.stop()
                TabEvent.Comes -> now.comes(now.last())
                TabEvent.EarlierComes -> now.comes(now.underWay.first())
                TabEvent.Ends -> now.ends(now.last())
                TabEvent.Fails -> now.ends(now.last(), isRefused = true)
                TabEvent.ComesElsewhere -> now.comes(now.isSentOn(now.last(), name))
                TabEvent.FailsElsewhere -> now.ends(now.isSentOn(now.last(), name), isRefused = true)
                TabEvent.IsRefused -> now.nextIsRefused()
                TabEvent.LinkIsRefused -> {
                    page.events.tapped()
                    assertFalse(page.events.appTakes(name, hasGesture = true, isRedirect = false, isSameLoad = false))
                    page.events.followsLink()
                    now.isRefused(name, isThere = false, EngineViewEvents.LINK)
                }
                TabEvent.PageIsRefused -> now.pageIsRefused()
                TabEvent.Allows -> {
                    tab.owesReload(PageOrigin.of(tab.state.value.address!!))
                    tab.reloadOwed()
                }
                TabEvent.BreaksOff -> now.breaksOff()
                TabEvent.FailsWithPage -> now.comes(now.last(), hasFailed = true)
                TabEvent.TapInside -> {
                    page.events.tapped()
                    now.writes(name, isNew = true)
                }
                TabEvent.Rewrites -> now.writes(name, isNew = false)
                TabEvent.IsDiscarded -> {
                    shown.show(emptyList())
                    pool.giveBackMemory()
                }
                TabEvent.PageDies -> page.events.died()
                TabEvent.Reopens -> {
                    store.close(id)
                    store.reopenLastClosed(window = window)
                }
                TabEvent.Dies, TabEvent.DiesWithTheKey -> {
                    run.end()
                    works = true
                    hasNumber = true
                    if (event == TabEvent.DiesWithTheKey) keys.names().forEach(keys::delete)
                    run = Run()
                }
                TabEvent.LosesTheNumber -> hasNumber = false
            }
            model.does(event, name, store.tabs.getValue(id).url.orEmpty())
            show()
            Never.frames.toList().also { Never.frames.clear() }.forEach { it() }
            return true
        }

        fun check(said: () -> String) {
            val now = tab.restoration()?.pages()
            assertEquals("the list after ${said()}", model.pages, now)
            assertEquals("may be written after ${said()}", model.mayWrite, tab.file.mayWrite)
            assertEquals("the file after ${said()}", model.disk, (written() as? TabStateFiles.Read.Found)?.state?.pages())
            // It may still look whether there is anything to write, and after that it says so.
            if (model.isOwed || run.rests.isEmpty() && run.reads.isEmpty()) assertEquals("something is not written after ${said()}", model.isOwed, !run.states.isAllWritten)
            assertEquals("loads that have not ended after ${said()}", view?.takeIf { it.page === page && !page.isClosed }?.count ?: 0, tab.file.underWay)
            view?.takeIf { it.page === page }?.checks("after ${said()}")
            model.loads?.let { assertEquals("what loads after ${said()}", it, page.address) }
            assertEquals("expired after ${said()}", model.isExpired, tab.state.value.isExpired)
            // What the engine had begun before may still be under way, and nobody waits for it.
            if (model.isQuiet && view?.underWay.isNullOrEmpty()) assertFalse("it still loads after ${said()}", tab.state.value.isLoading)
            assertEquals("pages that were asked for after ${said()}", model.asked, asked)
        }

        fun leaves() {
            run.end()
            shown.show(emptyList())
        }
    }

    private fun lives(events: List<TabEvent>, start: Start, place: File): Boolean {
        Engine.pages.clear()
        val life = Life(start.at, start.saved, start.openAt, start.isInTheClear, place)
        // What lies before the last one has been looked at by itself.
        try {
            val canBe = events.all(life::does)
            if (canBe) life.check { "${start.saved} ${start.at}: $events" }
            assertEquals("moved before it was on the drive: $events", emptySet<String>(), tooEarly)
            assertEquals("moved, and the drive was not asked to keep that: $events", emptySet<String>(), isMoved)
            return canBe
        } finally { life.leaves() }
    }

    /**
     * @property at the page of the file on which the tab stands
     * @property saved the pages of the file. A capital letter is a form, and a digit a place inside the page a
     * @property openAt the address that the tab is stored with, where that is another one
     * @property isInTheClear these pages came over http, and are tried over https first
     */
    internal class Start(val at: Int, vararg val events: TabEvent, val isLong: Boolean = false, val saved: String = "aFcd", val openAt: Char? = null, val isInTheClear: Boolean = false)

    /** These alone, each with its name. */
    internal fun playsOne(what: String, start: Start): String? {
        val place = folder.newFolder()
        return try { if (lives(start.events.toList(), start, place)) null else "$what: it cannot be" } catch (fault: AssertionError) { "$what: ${fault.message}" }
    }

    /** Each start with each order of up to three events behind it, and of up to [most] where it is a long one. */
    internal fun plays(vararg starts: Start) {
        // In memory where there is such a folder: each order writes files, and waits for the disk.
        val root = File("/dev/shm").takeIf { it.canWrite() }?.let { createTempDirectory(it.toPath(), "orders").toFile() } ?: folder.newFolder()
        var count = 0
        val faults = mutableListOf<String>()
        fun plays(events: List<TabEvent>, start: Start, longest: Int) {
            val place = root.resolve("one").also { it.mkdirs() }
            // One that is wrong is wrong also with more behind it.
            val isOne = try { lives(events, start, place) } catch (fault: Throwable) { faults += "${fault.message} ${if (fault is AssertionError) "" else "$fault $events ${fault.stackTrace.take(6)}"}"; false }
            assertTrue(place.deleteRecursively())
            if (isOne) count++
            if (isOne && events.size < longest) for (next in TabEvent.entries) plays(events + next, start, longest)
        }
        try { for (start in starts) plays(start.events.toList(), start, start.events.size + if (start.isLong) most else 3) } finally { root.deleteRecursively() }
        println("$count orders of up to $most events from ${starts.size} starts")
        // The shortest of each kind: what is wrong, and after which event.
        val kinds = faults.groupBy { it.substringBefore(" after") + it.substringBefore("]").substringAfterLast(", ") }.values
        assertTrue(kinds.joinToString("\n", "${faults.size} wrong:\n") { "${it.size} x ${it.minBy(String::length)}" }, faults.isEmpty())
    }
}


/** The file is read before anything else, or as it comes. */
class TabFileOrdersTests : TabFileOrders() {
    @Test fun everyOrderOfATabThatComesBack() = plays(Start(1), Start(2), Start(3), Start(2, openAt = 'x'))

    /** What the person asked for is taken back before it went out. */
    @Test fun everyOrderAfterAWishThatWasTakenBack() = plays(Start(1, AsksAgain, Stop), Start(2, AsksAgain, Stop))

    /** What they ask for next, while the page that stands in is still on its way. */
    @Test fun everyOrderOfTwoLoads() = plays(Start(2, ReadEnds, Asks))

    /** The engine has the answer of a form, and the person has gone on from there. */
    @Test fun everyOrderAfterAForm() = plays(Start(2, ReadEnds, Comes, Form, Comes, Link, Comes))
}

/** Something is on its way, and the next things happen before it is there. */
class TabLoadOrdersTests : TabFileOrders() {
    /** The one before is a page that only the file has, and so is the one after. */
    @Test fun everyOrderWhileAPageLoads() = plays(Start(3, ReadEnds, Comes, Asks, isLong = true))
}

/** As [TabLoadOrdersTests], with a page ahead. */
class TabLoadAheadOrdersTests : TabFileOrders() {
    @Test fun everyOrderWhileAPageLoads() = plays(Start(2, ReadEnds, Comes, Asks, isLong = true))
}

/** As [TabLoadOrdersTests]. Classes of their own run side by side. */
class TabStepOrdersTests : TabFileOrders() {
    @Test fun everyOrderWhileAStepIsOnItsWay() = plays(Start(3, ReadEnds, Comes, Back, isLong = true), Start(2, ReadEnds, Comes, Forward, isLong = true))
}

class TabFormOrdersTests : TabFileOrders() {
    @Test fun everyOrderWhileAFormIsSent() = plays(Start(3, ReadEnds, Comes, Form, isLong = true))

    /** Two pages of the list have one address, and the step leads to the one that is farther away. */
    @Test fun everyOrderOfAStepPastItsLike() = plays(Start(3, ReadEnds, Comes, Back, Back, Back, saved = "acad"))
}

/** The tab has not waited for its file. */
class TabLateFileOrdersTests : TabFileOrders() {
    @Test fun everyOrderOfATabWhoseFileIsLate() = plays(Start(1, WaitIsOver), Start(2, WaitIsOver))

    /** Its server sends on what stands in, and that fails. */
    @Test fun everyOrderAfterAFailureElsewhere() = plays(Start(2, WaitIsOver, FailsElsewhere), Start(2, StorageTurns, ReadEnds, FailsElsewhere))

    /** A form is sent from the page that stands in, to its own address. */
    @Test fun everyOrderOfAFormInPlace() = plays(Start(1, WaitIsOver, Comes, FormHere))

    /** What stands in is loaded again, and the file may say that it is a form. */
    @Test fun everyOrderOfAPageThatIsLoadedAgain() = plays(Start(1, WaitIsOver, Comes, Reload))
}

/** The file opens in the middle of something: what was under way was known by its address alone. */
class TabOpeningOrdersTests : TabFileOrders() {
    /** Two pages of the file have the address of the one that stands in. */
    @Test fun everyOrderWhileOneOfTwoAlikeStandsIn() = plays(Start(2, WaitIsOver, TabEvent.Begins, saved = "aca"), Start(1, WaitIsOver, TabEvent.Begins, saved = "aada"))

    /** It is tried over https, and the file may say that it is a form. */
    @Test fun everyOrderWhileOneInTheClearStandsIn() = plays(Start(2, WaitIsOver, TabEvent.Begins, saved = "acFd", isInTheClear = true), Start(1, WaitIsOver, TabEvent.Begins, saved = "acd", isInTheClear = true))

    /** It was asked for twice, and the first one comes. */
    @Test fun everyOrderAfterAStandInThatWasAskedForTwice() =
        plays(Start(2, WaitIsOver, TabEvent.Begins, Reload, TabEvent.EarlierComes, saved = "acFd"), Start(2, WaitIsOver, TabEvent.Begins, Reload, TabEvent.EarlierComes, saved = "aca"))
}

/** A place inside the page that is there, and pages that are tried over https. */
class TabInsideOrdersTests : TabFileOrders() {
    /** The engine's error page is there, and nobody has heard of it, since the same address in the clear is to take its place. */
    @Test fun everyOrderOverAnErrorPageThatIsToGo() = plays(
        Start(1, ReadEnds, Comes, TabEvent.AsksInTheClear, TabEvent.FailsWithPage, saved = "abcd"),
        Start(3, ReadEnds, Comes, Form, TabEvent.FailsWithPage, TabEvent.AsksInTheClear, TabEvent.FailsWithPage),
    )
    @Test fun everyOrderAfterAPlaceInsideThePage() = plays(Start(2, ReadEnds, Comes, TabEvent.AsksInside), Start(0, ReadEnds, Comes, saved = "a1cd"), Start(1, ReadEnds, Comes, saved = "a1cd"))
    @Test fun everyOrderOfPagesInTheClear() = plays(Start(3, ReadEnds, isInTheClear = true), Start(3, ReadEnds, TabEvent.FailsWithPage, isInTheClear = true), Start(3, ReadEnds, Comes, Asks, isInTheClear = true))
}

/** The file does not open, now or for good. */
class TabShutFileOrdersTests : TabFileOrders() {
    @Test fun everyOrderOfATabWhoseFileDoesNotOpen() = plays(Start(1, StorageTurns, ReadEnds), Start(2, StorageTurns, ReadEnds))

    /** Each of two loads comes to an end of its own, and one of them is the person's. */
    @Test fun everyOrderOfAScriptBesideALink() = plays(Start(2, StorageTurns, ReadEnds, Comes, Script, Link, Ends), Start(2, StorageTurns, ReadEnds, Comes, Link, Script, Ends))
    @Test fun everyOrderAfterAScriptThatFailed() = plays(Start(2, StorageTurns, ReadEnds, Comes, Script, Fails))

    /** A finger in the page may be the person's going on, and may not. */
    @Test fun everyOrderAfterATap() = plays(Start(2, StorageTurns, ReadEnds, Comes, TabEvent.Taps), Start(2, StorageTurns, ReadEnds, Comes, TabEvent.TapInside))

    /** What the person went on with could not be written. */
    @Test fun everyOrderAfterAWriteThatFailed() = plays(Start(2, DiesWithTheKey, LosesTheNumber, ReadEnds, Comes, Link, Comes, StorageTurns))
}

/** Two things on their way at once, and a word that comes after its time. Each of these went wrong once. */
class TabCrossingOrdersTests : TabFileOrders() {
    @Test fun eachGoesToThePageThatItWasFor() {
        val faults = listOfNotNull(
            playsOne("an address comes as Back is on its way to a page that the view does not have", Start(3, ReadEnds, Comes, Asks, TabEvent.Begins, Back, TabEvent.EarlierComes)),
            playsOne("a form's answer comes then", Start(3, ReadEnds, Comes, Form, Back, TabEvent.EarlierComes)),
            playsOne("the same page fails as it is loaded again, and its file says that it is a form's", Start(1, WaitIsOver, Comes, Reload, Fails, ReadEnds, Reload)),
            playsOne("Back inside a page that came while another address was asked for", Start(2, ReadEnds, TabEvent.Begins, Asks, TabEvent.EarlierComes, TabEvent.TapInside, Back, Comes)),
            playsOne("the first of two alike fails", Start(3, ReadEnds, Comes, Back, Back, Back, Fails, Reload, TabEvent.ComesElsewhere, saved = "acad")),
            playsOne("a failure that was left, and the page breaks off", Start(2, StorageTurns, ReadEnds, Comes, Script, Fails, Back, TabEvent.BreaksOff, Reload)),
            playsOne("a link that goes on over https", Start(2, ReadEnds, Comes, TabEvent.LinkOverHttps)),
            playsOne("an address that was stopped over one that failed elsewhere", Start(2, WaitIsOver, FailsElsewhere, Asks, Stop, Reload)),
            playsOne("Forward once more, after Reload called the first one off and a link came to nothing", Start(2, ReadEnds, Comes, Forward, TabEvent.Begins, Reload, TabEvent.LinkSentOn, Forward)),
            playsOne("an address over the expired page leads to no page, over https nor in the clear", Start(3, ReadEnds, Comes, Back, Back, TabEvent.AsksInTheClear, Fails, Ends)),
            playsOne("its error page stays there", Start(3, ReadEnds, Comes, Back, Back, TabEvent.AsksInTheClear, TabEvent.FailsWithPage, Ends)),
            playsOne("the file opens at the second of two alike, Back is asked, and what stood in comes", Start(2, WaitIsOver, TabEvent.Begins, ReadEnds, Back, TabEvent.EarlierComes, saved = "aba")),
            playsOne("and Back leads to nothing, and a link goes on", Start(2, WaitIsOver, TabEvent.Begins, ReadEnds, Back, TabEvent.EarlierComes, Ends, Link, Comes, saved = "aba")),
            playsOne("https fails for what stands in, and the file says that it is a form", Start(2, WaitIsOver, TabEvent.Begins, ReadEnds, Fails, saved = "abF", isInTheClear = true)),
            playsOne("the engine has an error page for it", Start(2, WaitIsOver, TabEvent.Begins, ReadEnds, TabEvent.FailsWithPage, saved = "abF", isInTheClear = true)),
            playsOne("a script goes on a while after a tap", Start(2, StorageTurns, ReadEnds, Comes, TabEvent.Taps, TabEvent.TimePasses, Script, Comes)),
            playsOne("the page before was tapped, and the next one goes on by itself", Start(2, StorageTurns, ReadEnds, Comes, Script, TabEvent.Taps, Comes, Script, Comes)),
            playsOne("what was to take the place of an error page ends after that stays", Start(3, ReadEnds, Comes, TabEvent.AsksInTheClear, TabEvent.FailsWithPage, TabEvent.Begins, Ends)),
            playsOne("a page is loaded again, and Back's still comes before it", Start(3, ReadEnds, Comes, Back, TabEvent.Begins, Reload, TabEvent.EarlierComes, Comes)),
            playsOne("and its server sends it on", Start(2, ReadEnds, Comes, Forward, TabEvent.Begins, Reload, TabEvent.EarlierComes, TabEvent.ComesElsewhere)),
            playsOne("an error page that was to go is loaded again", Start(3, ReadEnds, Comes, TabEvent.AsksInTheClear, TabEvent.FailsWithPage, Reload, Comes)),
            playsOne("the same over a form that failed", Start(3, ReadEnds, Comes, Form, TabEvent.FailsWithPage, TabEvent.AsksInTheClear, TabEvent.FailsWithPage, Reload, Comes)),
            playsOne("Back from an error page that was to go", Start(3, ReadEnds, Comes, TabEvent.AsksInTheClear, TabEvent.FailsWithPage, Back, Comes)),
            playsOne("Back to a form that failed, as the next load has begun", Start(3, ReadEnds, Comes, Form, TabEvent.FailsWithPage, TabEvent.AsksInTheClear, TabEvent.FailsWithPage, TabEvent.Begins, Back)),
            playsOne("nothing is ahead of an error page that was to go", Start(1, ReadEnds, Comes, TabEvent.AsksInTheClear, TabEvent.FailsWithPage, Forward, saved = "abcd")),
            playsOne("Back after a stopped link counts from the page that is there", Start(3, ReadEnds, Comes, Back, TabEvent.Begins, TabEvent.LinkIsRefused, Back, Back)),
            playsOne("Back from what is stopped over an error page", Start(3, ReadEnds, Comes, Back, TabEvent.FailsWithPage, Asks, TabEvent.IsRefused, Back)),
            playsOne("a link over https that fails after a place inside the page was asked for", Start(3, ReadEnds, Comes, TabEvent.LinkOverHttps, TabEvent.AsksInside, Ends, TabEvent.FailsWithPage)),
            playsOne("the address of a place inside the page", Start(2, ReadEnds, Comes, TabEvent.AsksInside, Comes, TabEvent.IsDiscarded)),
            playsOne("Forward to a place inside the page, with more behind it", Start(0, ReadEnds, Comes, Forward, Comes, saved = "a1cd")),
            playsOne("a page of the list that the rules stop", Start(1, ReadEnds, Back, TabEvent.IsRefused)),
        )
        assertTrue(faults.joinToString("\n", "${faults.size} wrong:\n"), faults.isEmpty())
    }
}
