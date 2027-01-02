package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.HttpsFirst
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Every order of what can happen around a load that Plain begins again, over https first or in the mode of its site, with the engine and the page played here. After each
 * event and at the end: what was wanted last is what comes, nothing goes out after Stop, each request had its first look, no server hears of a page that its link does not
 * name, no address is asked more than twice, no form goes out again, and what is there came in the mode of its site.
 */
class SecondLoadsWalkTests {
    private enum class Event {
        ToWide, InTheClear, Script, ToItself, Again, Form, SentToWide, SentToPhones, Stop, Comes, Fails, Waits, Back, Forward, Reload, Choice, Turn, Busy, ReloadsItself, GoesBackItself, GoesForwardItself,
    }

    /** @property says it hears that it was told before it goes, and after it else @property refuses it lets nobody go anywhere a second time */
    private class Kind(val name: String, val start: String = "https://phones.example/0", val saysFirst: Boolean = false, val refuses: Boolean = false)

    @Test fun everyOrderOfFive() = walks(Kind("a page"))
    @Test fun everyOrderWhereThePageIsTheOtherSites() = walks(Kind("a desktop page", start = "https://wide.example/0"))
    @Test fun everyOrderWhereThePageAnswersFirst() = walks(Kind("it answers first", saysFirst = true), most = 4)
    @Test fun everyOrderWhereThePageRefuses() = walks(Kind("it refuses", refuses = true), most = 4)

    /** A busy page was told to go there, and was gone before it did. */
    @Test fun whatOnePageWasToldIsNotTheNextOnesLink() {
        val address = "https://wide.example/1"
        var document = "one"
        val modes = PageModes<String>({ true }) { _, _ -> }
        val tries = HttpsTry<Any>(HttpsFirst::of, FakeTime(), object : HttpsTry.Page {
            override fun stopLoading() = Unit
            override fun fallBack(address: String, way: HttpsTry.Way, isByApp: Boolean) = Unit
            override fun nothingCame() = Unit
        })
        val seconds = SecondLoads(tries, modes, FakeTime(), turn = { it() }, object : SecondLoads.Page {
            override val there get() = document
            override fun tells(address: String, own: String, heard: (SecondLoads.Heard) -> Unit) = true
            override fun loads(address: String, isTried: Boolean, begins: () -> Unit) = Unit
            override fun takesBack() = Unit
            override fun staysHere() = Unit
        })
        fun goes() = seconds.takes(address, from = null, mayTry = false, mayTurn = true) { }
        assertTrue(goes(), "in the other mode")
        seconds.over()
        document = "two"
        assertFalse(seconds.isCalledOff(address), "the next page's own")
        document = "one"
        assertTrue(seconds.isCalledOff(address), "what comes late")
    }

    /** What the view loads itself is taken back until it goes out, and not after that. */
    @Test fun whatHasGoneOutIsNotTakenBack() {
        for (hasGone in listOf(false, true)) {
            var taken = 0
            var goesOut = { }
            val modes = PageModes<String>({ true }) { _, _ -> }
            val tries = HttpsTry<Any>(HttpsFirst::of, FakeTime(), object : HttpsTry.Page {
                override fun stopLoading() = Unit
                override fun fallBack(address: String, way: HttpsTry.Way, isByApp: Boolean) = Unit
                override fun nothingCame() = Unit
            })
            val seconds = SecondLoads(tries, modes, FakeTime(), turn = { it() }, object : SecondLoads.Page {
                override val there get() = null
                override fun tells(address: String, own: String, heard: (SecondLoads.Heard) -> Unit) = true.also { heard(SecondLoads.Heard.Nobody) }
                override fun loads(address: String, isTried: Boolean, begins: () -> Unit) { goesOut = begins }
                override fun takesBack() { taken++ }
                override fun staysHere() = Unit
            })
            assertTrue(seconds.takes("https://wide.example/1", from = null, mayTry = false, mayTurn = true) { })
            assertTrue(seconds.isOpen)
            if (hasGone) goesOut()
            seconds.over()
            assertEquals(if (hasGone) 0 else 1, taken)
        }
    }

    /** The next link may go to an app, and then the page begins nothing that would say so. */
    @Test fun theNextLinkEndsItAlsoWhereNoPageComes() {
        for (isTold in listOf(false, true)) {
            val turns = ArrayDeque<() -> Unit>()
            val told = mutableListOf<String>()
            val modes = PageModes<String>({ true }) { _, _ -> }
            val tries = HttpsTry<Any>(HttpsFirst::of, FakeTime(), object : HttpsTry.Page {
                override fun stopLoading() = Unit
                override fun fallBack(address: String, way: HttpsTry.Way, isByApp: Boolean) = Unit
                override fun nothingCame() = Unit
            })
            val seconds = SecondLoads(tries, modes, FakeTime(), turn = { turns += it }, object : SecondLoads.Page {
                override val there get() = "one"
                override fun tells(address: String, own: String, heard: (SecondLoads.Heard) -> Unit) = true.also { told += address }
                override fun loads(address: String, isTried: Boolean, begins: () -> Unit) = Unit
                override fun takesBack() = Unit
                override fun staysHere() = Unit
            })
            val address = "https://wide.example/1"
            assertTrue(seconds.takes(address, from = null, mayTry = false, mayTurn = true) { })
            if (isTold) turns.removeFirst()()
            assertFalse(seconds.isCalledOff("https://wide.example/2"))
            assertFalse(seconds.isOpen)
            while (turns.isNotEmpty()) turns.removeFirst()()
            assertEquals(if (isTold) listOf(address) else emptyList<String>(), told)
            assertEquals(isTold, seconds.isCalledOff(address), "what comes late")
        }
    }

    private fun walks(kind: Kind, most: Int = 5) {
        var count = 0
        val faults = mutableListOf<Pair<List<Event>, String>>()
        fun walk(events: List<Event>) {
            val fault = try {
                val life = Life(kind)
                if (!events.all(life::happens)) return
                count++
                life.ends()
                null
            } catch (error: IllegalStateException) { error.message ?: "$error" } catch (error: RuntimeException) { "$error" }
            // One that is wrong is wrong also with more behind it.
            if (fault != null) faults += events to fault else if (events.size < most) for (next in Event.entries) walk(events + next)
        }
        walk(emptyList())
        println("${kind.name}: $count orders of up to $most events")
        val kinds = faults.groupBy { (_, fault) -> fault.substringBefore(':') }.values
        assertTrue(faults.isEmpty(), kinds.joinToString("\n", "${faults.size} wrong:\n") { all -> "${all.size} x ${all.sortedBy { it.first.size }.take(3)}" })
    }

    private class Wish(val number: Int, val namesNobody: Boolean = false) {
        var isOff = false

        /** The hosts whose page came in the wrong mode and was loaded again: each does so once. */
        val cameAgain = HashSet<String>()
    }

    /** One view, its page and the engine's list. */
    private class Life(private val kind: Kind) {
        private class Entry(val address: String, val isForm: Boolean)
        private class Document(val name: String, var address: String, val isForm: Boolean, val isDesktop: Boolean, val isError: Boolean, var wish: Wish) {
            /** The app's word for it. One that comes back from the engine's cache has another. */
            var handle = Any()
            val ways = mutableListOf<Way>()
            val scripts = ArrayDeque<() -> Unit>()
            var isBusy = false

            /** What it says it is. One that is kept is told of no change, and may have been told of the next page's as it was left. */
            var says = isDesktop
            val set = HashMap<String, Int>()
        }
        private class Way(val address: String, val wish: Wish, val isStep: Boolean = false)
        private inner class Navigation(
            var address: String, var isForm: Boolean, val isStep: Boolean, val isReload: Boolean, val isByPage: Boolean, val isNamed: Boolean, val wish: Wish, val isDesktop: Boolean, val looks: Int,
            val inPlace: Boolean = false, val to: Int? = null,
        ) {
            /** One that goes on while the rules are asked about the next counts for its own wish. */
            val epoch = this@Life.epoch
            var isOver = false
            var isSentOn = false
        }

        private val time = FakeTime()
        private val turns = ArrayDeque<() -> Unit>()

        /** The rules answer about a load of the view in a later turn. */
        private var asksForLoad = false

        /** That load is the person's, and no page begins anything in the meantime: a window of milliseconds. */
        private var isPersonsWithRules = false

        /** The page let nobody go there for it. */
        private var refused: Wish? = null

        /** What the engine's threads have not asked about yet. */
        private val requests = ArrayDeque<() -> Unit>()
        private var isWide = true
        private val looked = mutableListOf<String>()
        private val asked = HashMap<String, Int>()
        private var epoch = 0
        private var agent = false
        private var number = 0
        private val wishes = HashMap<Int, Wish>()
        private var newest = Wish(0)
        private val list = mutableListOf(Entry(kind.start, false))
        private var at = 0
        private var current: Navigation? = null
        private var isAhead = false

        /** As the engine keeps them. The answer to a form is none of them: it comes from what the network left, and nothing is asked for. */
        private val kept = HashMap<Int, Document>()
        private fun backAt(place: Int) = if (!list[place].isForm) kept[place] else Document("${++number}", list[place].address, isForm = true, isDesktop = agent, isError = false, newest)
        private var document: Document

        private fun isWideSite(address: String) = "//wide.example/" in address
        private fun wants(address: String): Boolean? = if (address.startsWith("http")) isWide && isWideSite(address) else null

        private val modes = PageModes<String>(::wants) { isDesktop, _ ->
            // The engine stops what loads, and loses the pages that it keeps.
            cancels()
            agent = isDesktop
            document.says = isDesktop
            kept.clear()
        }
        private val decisions: PageDecisions = PageDecisions(
            object : PageRules {
                override val hasAny get() = true
                override fun stops(address: String) = false.also { looked += address }
            },
            time, beside = { if (asksForLoad) turns += it else it() }, main = { it() },
            object : PageDecisions.Page {
                override fun cover(isOn: Boolean) = Unit
                override fun stopLoading() = cancels()
                override fun sendsNothing() = Unit
                override val isLeaving get() = current != null
                override val mayStillCome get() = current != null || isAhead
                override fun refused(address: String, isThere: Boolean) = error("nothing is refused")
            },
        )
        private val tries: HttpsTry<Navigation> = HttpsTry(HttpsFirst::of, time, object : HttpsTry.Page {
            override fun stopLoading() = cancels()
            override fun fallBack(address: String, way: HttpsTry.Way, isByApp: Boolean) = when (way) {
                HttpsTry.Way.Load -> loadsForThePerson(address)
                HttpsTry.Way.Link -> seconds.goesOn(address)
                HttpsTry.Way.InPlace -> {
                    decisions.pageHasGone()
                    isAhead = true
                    // At the commit, which has to be told to its end first.
                    replaces = address
                }
            }
            override fun nothingCame() {
                // The bar ends, and the page stands.
                newest.isOff = true
                decisions.ended()
                rests()
            }
        })
        private var replaces: String? = null

        private val seconds: SecondLoads = SecondLoads(tries, modes, time, turn = { turns += it }, object : SecondLoads.Page {
            override val there get() = document.handle

            override fun tells(address: String, own: String, heard: (SecondLoads.Heard) -> Unit): Boolean {
                val page = document
                val handle = page.handle
                if (page.isError) return true.also { heard(SecondLoads.Heard.Nobody) }
                var hasEnded = false
                fun hears(it: SecondLoads.Heard) { if (!hasEnded) { hasEnded = true; heard(it) } }
                val wait = time.after(10.seconds) { hears(SecondLoads.Heard.Nobody) }
                page.scripts += {
                    if (!hasEnded) {
                        wait.cancel()
                        if (kind.saysFirst) hears(SecondLoads.Heard.Goes)
                        hears(if (page === document && page.handle === handle) page.goes(address, own) else SecondLoads.Heard.Nobody)
                    }
                }
                wakes()
                return true
            }

            override fun loads(address: String, isTried: Boolean, begins: () -> Unit) {
                val first = if (isTried) address else tries.load(address)
                asks(first) {
                    begins()
                    goes(first)
                }
            }

            override fun takesBack() {
                decisions.takesBack()
                tries.over()
            }

            override fun staysHere() {
                isAhead = false
                rests()
            }
        })

        init {
            val first = newest
            document = Document("0", kind.start, isForm = false, isDesktop = wants(kind.start) == true, isError = false, first)
            modes.before(kind.start)
            val _ = modes.committed(kind.start, "0", mayComeAgain = true)
            decisions.committed(kind.start)
            kept[0] = document
        }

        // --- The page, as in `bridge.js` ---

        private fun wakes() { while (!document.isBusy) (document.scripts.removeFirstOrNull() ?: return)() }

        private fun Document.goes(address: String, own: String): SecondLoads.Heard {
            val place = ways.indexOfLast { it.address == own && !it.isStep }
            if (place >= 0 && place < ways.lastIndex) return SecondLoads.Heard.Stays
            val way = ways.getOrNull(place)
            return setsOut(address, isNamed = way?.wish?.namesNobody == false, isByPerson = false)
        }

        private fun Document.setsOut(address: String, isNamed: Boolean, isByPerson: Boolean): SecondLoads.Heard {
            // What Plain or the person began is not replaced by a page on its own.
            if (!isByPerson && current?.isByPage == false) return SecondLoads.Heard.Goes
            val times = (set[address] ?: 0) + 1
            set[address] = times
            if (kind.refuses && !isByPerson && times > 1) {
                refused = wishOf(address)
                return SecondLoads.Heard.Stays
            }
            leads(address, isNamed, isByPerson = isByPerson)
            return SecondLoads.Heard.Goes
        }

        // --- The engine and the view, as in `WebViewPage` ---

        private fun cancels() {
            val navigation = current ?: return
            ends(navigation, null)
        }

        private fun hostOf(address: String) = URI(address).host
        private fun numberOf(address: String) = URI(address).path.filter(Char::isDigit).toInt()
        private fun wishOf(address: String) = numberOf(address).let { if (it == newest.number) newest else wishes[it] ?: Wish(it) }

        private fun leads(address: String, isNamed: Boolean, inPlace: Boolean = false, isByPerson: Boolean = false) {
            cancels()
            if (seconds.isCalledOff(address)) {
                check(!isByPerson) { "a link that somebody touched goes nowhere: $address" }
                return decisions.ended()
            }
            val looks = looked.size
            check(!decisions.link(address, isRedirect = false))
            if (seconds.takes(address, document.address, mayTry = !document.isError, mayTurn = true) { isAhead = true }) return decisions.ended()
            isAhead = true
            starts(Navigation(address, isForm = false, isStep = false, isReload = false, isByPage = true, isNamed, wishOf(address), agent, looks, inPlace))
        }

        private fun asks(address: String, go: () -> Unit) {
            asksForLoad = true
            decisions.load(address, go)
            asksForLoad = false
        }

        private fun loadsForThePerson(address: String) {
            isAhead = true
            isPersonsWithRules = true
            asks(address) {
                isPersonsWithRules = false
                goes(address)
            }
        }

        private fun goes(address: String) {
            isAhead = true
            modes.before(address)
            cancels()
            starts(Navigation(address, isForm = false, isStep = false, isReload = false, isByPage = false, isNamed = false, wishOf(address), agent, looked.size - 1))
        }

        private fun starts(navigation: Navigation) {
            check(!newest.isOff) { "it goes out after its end: ${navigation.address}" }
            check(navigation.wish === newest) { "an older wish goes out: ${navigation.address}" }
            isAhead = false
            current = navigation
            if (navigation.isByPage) seconds.started(navigation.address, isStep = navigation.isStep || navigation.isReload)
            if (navigation.isStep || navigation.isReload) decisions.moves(navigation.address)
            val _ = tries.started(navigation, navigation.address, isByApp = !navigation.isByPage && !navigation.isStep)
            requests(navigation)
        }

        private fun requests(navigation: Navigation) {
            val address = navigation.address
            val isForm = navigation.isForm
            requests += {
                check(!decisions.request(address, isForm))
                if (!navigation.isOver) {
                    check(address in looked.drop(navigation.looks)) { "nobody looked at it first: $address" }
                    check(!navigation.isNamed || !navigation.wish.namesNobody) { "it names its page: $address" }
                    val times = (asked["${navigation.epoch} $address"] ?: 0) + 1
                    asked["${navigation.epoch} $address"] = times
                    check(times <= if (isForm) 1 else 2) { "asked too often: $times $address" }
                }
            }
        }

        private fun asks() { while (true) (requests.removeFirstOrNull() ?: return)() }

        /** @param page what has come. Null: nothing */
        private fun ends(navigation: Navigation, page: Document?) {
            navigation.isOver = true
            if (current === navigation) current = null
            if (page != null) {
                page.handle = Any()
                document = page
                val place = navigation.to ?: if (navigation.isReload || navigation.inPlace) at else at + 1
                while (list.size > if (navigation.to == null && place > at) place else list.size) { val _ = list.removeAt(list.lastIndex) }
                if (place == list.size) list += Entry(page.address, page.isForm) else list[place] = Entry(page.address, page.isForm)
                kept.keys.removeAll { it >= place && navigation.to == null }
                kept[place] = page
                at = place
            }
            val isTriedAgain = tries.ended(navigation, didCommit = page != null)
            if (page == null) decisions.ended() else if (!isTriedAgain) {
                decisions.committed(page.address, navigation.isStep, hasFailed = page.isError)
                val way = modes.committed(page.address, page.name, mayComeAgain = !page.isError, navigation.isForm, navigation.isStep)
                if (way != null) seconds.comesAgain {
                    if (document !== page || isAhead || current != null) return@comesAgain
                    page.wish.cameAgain += hostOf(page.address)
                    reloads(page.wish) { modes.again(page.address, way) }
                }
            }
            replaces?.let {
                replaces = null
                leads(it, isNamed = false, inPlace = true)
            }
            rests()
        }

        private fun rests() { if (!isAhead && current == null) modes.rests() }

        private fun commands() {
            isPersonsWithRules = false
            seconds.over()
            decisions.command()
            tries.over()
        }

        /** @param isPersons only then a form goes out again */
        private fun reloads(wish: Wish, isPersons: Boolean = false, turn: () -> Unit) {
            commands()
            isAhead = true
            turn()
            decisions.moves(document.address)
            cancels()
            if (document.isForm && !isPersons) return declines()
            starts(Navigation(document.address, document.isForm, isStep = false, isReload = true, isByPage = false, isNamed = false, wish, agent, looked.size))
        }

        /** The engine asks whether to send a form again, and Plain does not by itself. */
        private fun declines() {
            newest.isOff = true
            isAhead = false
            rests()
        }

        private fun comes(isError: Boolean) {
            val navigation = current!!
            asks()
            ends(navigation, Document("${++number}", navigation.address, navigation.isForm && !isError, navigation.isDesktop, isError, navigation.wish))
        }

        private companion object {
            /** What a page or a finger in it begins. */
            val PAGES = setOf(Event.ToWide, Event.InTheClear, Event.Script, Event.ToItself, Event.Again, Event.Form, Event.ReloadsItself, Event.GoesBackItself, Event.GoesForwardItself)
        }

        // --- What happens ---

        private fun wish(namesNobody: Boolean = false): Wish {
            val wish = Wish(wishes.size + 1, namesNobody)
            wishes[wish.number] = wish
            newest = wish
            return wish
        }

        /** @return it can be now */
        fun happens(event: Event): Boolean {
            val navigation = current
            if (isPersonsWithRules && event in PAGES) return false
            when (event) {
                Event.ToWide, Event.InTheClear, Event.Script -> {
                    val isByPerson = event != Event.Script
                    if (document.isError || isByPerson && document.isBusy || !isByPerson && navigation?.isByPage == false) return false
                    val wish = wish(namesNobody = event == Event.ToWide)
                    val address = when (event) {
                        Event.ToWide -> "https://wide.example/"
                        Event.InTheClear -> "http://clear.example/"
                        else -> "https://phones.example/"
                    } + wish.number
                    document.ways += Way(address, wish)
                    val _ = document.setsOut(address, isNamed = !wish.namesNobody, isByPerson)
                }
                Event.ToItself -> {
                    if (document.isError || document.isBusy || kind.refuses && document.address in document.set) return false
                    newest = Wish(numberOf(document.address))
                    epoch++
                    document.ways += Way(document.address, newest)
                    val _ = document.setsOut(document.address, isNamed = true, isByPerson = true)
                }
                // The last link of this page once more.
                Event.Again -> {
                    val before = document.ways.lastOrNull { !it.isStep } ?: return false
                    if (document.isError || document.isBusy) return false
                    newest = Wish(before.wish.number, before.wish.namesNobody)
                    epoch++
                    document.ways += Way(before.address, newest)
                    val _ = document.setsOut(before.address, isNamed = !newest.namesNobody, isByPerson = true)
                }
                // No link and no command tells of these, only their start.
                Event.ReloadsItself, Event.GoesBackItself, Event.GoesForwardItself -> {
                    val isStep = event != Event.ReloadsItself
                    val to = at + when (event) { Event.ReloadsItself -> 0; Event.GoesBackItself -> -1; else -> 1 }
                    if (document.isError || navigation?.isByPage == false || to !in list.indices) return false
                    val page = if (isStep) backAt(to) else null
                    if (page == null && list[to].isForm) return false
                    newest = Wish(numberOf(list[to].address))
                    // The browser tells the page of a step to its own site alone. A busy page that was told to go and steps to another site first is a known limit.
                    if (hostOf(list[to].address) == hostOf(document.address)) document.ways += Way(list[to].address, newest, isStep = true) else if (document.scripts.isNotEmpty()) return false
                    epoch++
                    cancels()
                    val step = Navigation(list[to].address, list[to].isForm, isStep, isReload = !isStep, isByPage = true, isNamed = false, newest, agent, looked.size, to = to)
                    if (page == null) starts(step) else {
                        page.wish = newest
                        isAhead = false
                        seconds.started(step.address, isStep = true)
                        ends(step, page)
                    }
                }
                Event.Form -> {
                    if (document.isError || document.isBusy) return false
                    val wish = wish()
                    val address = "https://wide.example/${wish.number}"
                    document.ways += Way(address, wish)
                    cancels()
                    starts(Navigation(address, isForm = true, isStep = false, isReload = false, isByPage = true, isNamed = true, wish, agent, looked.size))
                }
                Event.SentToWide, Event.SentToPhones -> {
                    if (navigation == null || navigation.isSentOn) return false
                    asks()
                    navigation.isSentOn = true
                    val address = "https://${if (event == Event.SentToWide) "wide" else "phones"}.example/on${navigation.wish.number}"
                    if (address == navigation.address) return false
                    navigation.address = address
                    // Of a form the engine tells no redirect.
                    if (navigation.isForm) navigation.isForm = false else {
                        check(!decisions.link(address, isRedirect = true))
                        tries.answered(address, isSameLoad = true)
                    }
                    requests(navigation)
                }
                Event.Stop -> {
                    newest = Wish(-1).also { it.isOff = true }
                    commands()
                    isAhead = false
                    decisions.stop()
                    cancels()
                    rests()
                }
                Event.Comes -> if (navigation == null) return false else comes(isError = false)
                Event.Fails -> {
                    if (navigation == null) return false
                    tries.failed(navigation.address)
                    comes(isError = true)
                }
                Event.Waits -> time.pass(11.seconds)
                Event.Back, Event.Forward -> {
                    val to = at + if (event == Event.Back) -1 else 1
                    val entry = list.getOrNull(to) ?: return false
                    newest = Wish(numberOf(entry.address))
                    epoch++
                    commands()
                    isAhead = true
                    modes.before(entry.address)
                    decisions.moves(entry.address)
                    cancels()
                    val page = backAt(to)
                    val step = Navigation(entry.address, entry.isForm, isStep = true, isReload = false, isByPage = false, isNamed = false, newest, agent, looked.size, to = to)
                    if (page == null) starts(step) else {
                        isAhead = false
                        page.wish = newest
                        ends(step, page)
                    }
                }
                Event.Reload -> {
                    newest = Wish(numberOf(document.address))
                    epoch++
                    reloads(newest, isPersons = true) { modes.reloads(document.address, sendsForm = true) }
                }
                Event.Choice -> {
                    isWide = !isWide
                    epoch++
                    // As the pool: the page on its way comes again, and without one the page that is there.
                    if (navigation != null) {
                        commands()
                        loadsForThePerson(tries.load(navigation.address))
                    } else {
                        newest = Wish(numberOf(document.address))
                        reloads(newest) { modes.reloads(document.address, sendsForm = false) }
                    }
                }
                Event.Turn -> {
                    if (turns.isEmpty() && requests.isEmpty()) return false
                    asks()
                    turns.removeFirstOrNull()?.invoke()
                }
                Event.Busy -> {
                    if (document.isError) return false
                    document.isBusy = !document.isBusy
                    wakes()
                }
            }
            return true
        }

        /** Everything that is on its way comes to its end, in this order. */
        fun ends() {
            var rounds = 0
            while (true) {
                check(++rounds < 200) { "it never ends" }
                document.isBusy = false
                wakes()
                asks()
                val turn = turns.removeFirstOrNull()
                if (turn != null) turn() else if (current != null) comes(isError = false) else if (time.waits > 0) time.pass(500.milliseconds) else break
            }
            check(!isAhead) { "it waits for a load that nobody begins" }
            val isRefused = refused === newest
            check(newest.isOff || isRefused || document.wish === newest) { "what was wanted last has not come: ${document.address}" }
            // What stands for a page that failed asks for nothing.
            if (document.isError) return
            check(agent == document.isDesktop) { "the page asks in another way than it came: $agent" }
            check(document.says == document.isDesktop) { "the page says it is another than it came as: ${document.says}" }
            val isLeft = hostOf(document.address) in document.wish.cameAgain
            if (document.isForm || newest.isOff || isRefused || isLeft) return
            check(document.isDesktop == wants(document.address)) { "the mode is not its site's: ${document.address}" }
        }
    }
}
