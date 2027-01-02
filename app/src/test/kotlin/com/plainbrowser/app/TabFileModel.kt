package com.plainbrowser.app

/** What can happen to a tab that comes back from its file, each by itself. */
internal enum class TabEvent {
    /** The read of its file ends, and says what is there, or that it does not open. */
    ReadEnds,

    /** So long a tab waits for its file. */
    WaitIsOver,

    /** From here on no file can be read or written, or all can again, and the window comes to the front. */
    StorageTurns,

    /** The rest before a write is over. */
    Rests,

    /** A load sets out: the person taps a link, one that is asked for over https first, one whose page writes its own address anew as it is tapped, or sends a form. */
    Link,
    LinkOverHttps,
    LinkAfterRewrite,
    Form,

    /** As [LinkOverHttps], and its server sends it on before the engine has told that it began. */
    LinkSentOn,

    /** A form that is sent to the page's own address. */
    FormHere,

    /** The page sets out by itself. */
    Script,

    /** A finger goes down in the page, and nothing comes of it yet. After a while nothing does any more. */
    Taps,
    TimePasses,

    /** The address bar: another page, one that is tried over https first, the address of the tab once more, or another place in the page that is there. */
    Asks,
    AsksInTheClear,
    AsksAgain,
    AsksInside,
    Back,
    Forward,
    Reload,
    Stop,

    /** The engine begins with what Plain has asked of it. Where it is left out, that goes before the end of the load. */
    Begins,

    /** The page that set out last is there, or the one that set out before it. */
    Comes,
    EarlierComes,

    /** The one that set out last is sent on by its server, and comes from there, or fails there. */
    ComesElsewhere,
    FailsElsewhere,

    /**
     * It leads to no page; fails, and leaves what was there; or fails, and the engine's error page stands in its place. One that is tried over https goes on in the clear as
     * it fails.
     */
    Ends,
    Fails,
    FailsWithPage,

    /** The rules stop what Plain asked for before it begins, a link that is tapped, or the page that is there. The person lets the site be after that. */
    IsRefused,
    LinkIsRefused,
    PageIsRefused,
    Allows,

    /** The page that is there is cut short. */
    BreaksOff,

    /** The page goes to another entry inside itself, as the person taps, or writes another address over its own. */
    TapInside,
    Rewrites,

    /** The view is thrown away, and the tab is shown again. */
    IsDiscarded,

    /** The process of the page ends, and the tab waits for somebody to load it. */
    PageDies,

    /** The tab is closed and opened again. */
    Reopens,

    /** The process ends without a word, and another one begins, whose files open. */
    Dies,

    /** That too, and the key of its files is gone for good. */
    DiesWithTheKey,

    /** From here on nobody can read how often was cleared. It costs only what websites kept. */
    LosesTheNumber,
}

/**
 * What must be in the list of a tab and in its file after any order of [TabEvent]s. Plain bookkeeping, and nothing of the app's own code. The list is that of the file with
 * what came since put into it, whenever the file became known. The engine has some pages of it in a row, and a load changes nothing before its page is there.
 */
internal class TabFileModel(disk0: Pages, openAt: String = disk0.list[disk0.at].name) {
    data class Entry(val name: String, val isForm: Boolean = false)
    data class Pages(val list: List<Entry>, val at: Int)

    /**
     * @property isForm it is the answer of a form, or was to be
     * @property isAnswer it came as that, and not by its address
     * @property isError it is the engine's error page
     * @property document the engine goes from one to another of the same document without a load
     * @property isAnew it took the place of another one at the same address, and is what it is, whatever the file says
     */
    private class Page(var name: String, var isForm: Boolean, var isAnswer: Boolean = isForm, var isError: Boolean = false, var isAnew: Boolean = false, var document: Any = Any()) {
        val lacksAnswer get() = isForm && (isError || !isAnswer)

        /** The form that was sent for it and got no answer, as long as the tab shows that failure: Reload asks for its address. */
        var unanswered: Load? = null
    }

    /**
     * A load is what it is from the wish on, to its end and when it is repeated.
     *
     * @property to it leads to this page of the list
     * @property standsFor the page of before that it stands in for, while nobody knows the list
     * @property isByPlain Plain asked for its address. Else the page leads on, or the engine goes to one of its own pages
     * @property inTheClear where it goes if this way, over https, fails
     * @property isOnItsOwn another one is tried over https by now, and it has no other way left
     * @property isOlder something else came after it, and nobody hears any more that it fails
     * @property isCalledOff the tab is where it was, and waits for it no more. It may still come
     * @property isInPlace it is to take the place of the engine's error page, which nobody has heard of yet
     * @property isInside it has begun, and leads to another place in the document that is there
     */
    private data class Load(
        val name: String, val isPersons: Boolean, val isByPlain: Boolean, val to: Page? = null, val standsFor: String? = null, val isForm: Boolean = false,
        val isReload: Boolean = false, val inTheClear: String? = null, val isInPlace: Boolean = false, val hasBegun: Boolean = false, val isOnItsOwn: Boolean = false, val isOlder: Boolean = false, val isCalledOff: Boolean = false, val isInside: Boolean = false,
    ) {
        /** As it was asked for. */
        val wish get() = copy(hasBegun = false, isOnItsOwn = false, isOlder = false, isCalledOff = false, isInside = false)
        val asked get() = inTheClear ?: name
        val isEnginesStep get() = to != null && !isByPlain && !isReload
        val isAddress get() = isByPlain && !isReload
        val goesOn get() = inTheClear != null && !isOnItsOwn
    }

    /** Null: nothing opens it any more. */
    var disk: Pages? = disk0
        private set
    private var waits: Pages? = null
    private var works = true
    var address = openAt
        private set

    /** So many pages Plain has asked for. */
    var asked = 0
        private set

        private enum class Knows { Nothing, ItsFile, ThatItFails }
    private inner class Tab {
        val address = this@TabFileModel.address
        var knows = Knows.Nothing
        var isLate = false

        /** Until the file is known, what came since. */
        val list = mutableListOf<Page>()

        /** On this one of them it is. */
        var at = -1
        val here get() = list[at]

        /** Those that the engine has. None: no page is there, or nothing brings it back. */
        val engines = mutableListOf<Page>()

        /** Its first page stands for this one of the file. */
        var standsFor: String? = null
        var standIn: Page? = null
        var hasGoneOn = false
        var hasChanged = false

        /** The file is being read. */
        var isAsking = true

        /** On their way, the last one last, and what the person wants while the tab waits for its file. */
        val loads = mutableListOf<Load>()
        var wanted: Load? = null
        var told: Load? = null

        /** What Plain loads now. */
        val ofPlain get() = loads.lastOrNull { (it.isAddress || it.isReload) && !it.isCalledOff }

        /** From here Back and Forward count, also while Plain loads the page of the last one. */
        val from get() = ofPlain?.takeIf { it.isAddress }?.to?.let(list::indexOf)?.takeIf { it >= 0 } ?: at

        /** The one that failed is what the tab shows. */
        var failed: Load? = null

        var failedAt = ""

        /** What the tab shows is stopped by the rules. */
        var isStopped = false

        /** The page that is there is behind the cover of the rules. */
        var isCovered = false

        /** Nothing loads before somebody asks. */
        var isDead = false

        /** So often it has loaded by itself after its page's process ended. */
        var comebacks = 0

        /** A finger touched the page a moment ago, and nothing has come of it. */
        var hasTap = false

        /** A page was there to be seen. */
        var hasShown = false
        val mayWrite get() = knows == Knows.ItsFile || knows == Knows.ThatItFails && hasGoneOn
        val mayLoad get() = knows != Knows.Nothing || isLate
        fun pages() = if (list.isEmpty()) null else Pages(list.map { Entry(it.name, it.isForm) }, at)

        /** What the last view had on its way as it ended. */
        var again: Load? = null

        /** What Reload asks for while there is no page, and none has failed. */
        fun again() = again ?: if (list.isNotEmpty()) Load(here.name, isPersons = false, isByPlain = true, to = here) else Load(address, isPersons = false, isByPlain = true, standsFor = address)

        /** It stands on a form, and there is no page. */
        val isWithoutPage get() = list.isNotEmpty() && engines.isEmpty() && here.isForm
        val isThere get() = engines.isNotEmpty() && loads.none { it.isInPlace } && failed == null && !here.isError && !isCovered
    }

    private var tab = Tab()

    /** Closed while nobody knew what their file says. */
    private val left = mutableListOf<Tab>()

    val pages get() = tab.pages()
    val mayWrite get() = tab.mayWrite

    /** What the view was told to load, and has not yet. Over https first it goes by itself. */
    val loads get() = tab.told?.takeIf { one -> tab.loads.any { it.wish == one } }?.asked

    /** The tab says that the page has expired. */
    val isExpired get() = tab.run { mayLoad && !isDead && loads.isEmpty() && failed == null && isWithoutPage }

    /** Nothing is on its way, and nothing is waited for. */
    val isQuiet get() = tab.run { mayLoad && wanted == null && loads.isEmpty() }

    /** The disk lacks something that belongs there. */
    val isOwed get() = waits != null || tab.mayWrite && pages.let { it != null && it != disk } || (left + tab).any { it.knows == Knows.Nothing && it.list.isNotEmpty() }

    fun can(event: TabEvent) = tab.run {
        when (event) {
            TabEvent.ReadEnds -> isAsking || left.isNotEmpty()
            TabEvent.WaitIsOver -> knows == Knows.Nothing && !isLate
            TabEvent.Rests -> hasChanged
            TabEvent.Link, TabEvent.LinkOverHttps, TabEvent.LinkSentOn, TabEvent.LinkAfterRewrite, TabEvent.Form, TabEvent.FormHere, TabEvent.Script, TabEvent.Rewrites, TabEvent.Taps, TabEvent.AsksInside -> isThere
            TabEvent.TimePasses -> hasTap
            TabEvent.TapInside -> isThere && !isGoingAhead
            TabEvent.Back -> canStep && (from > 0 || leavesFailure)
            TabEvent.Forward -> canStep && failed == null && from < list.lastIndex
            TabEvent.Reload -> wanted == null
            TabEvent.IsDiscarded, TabEvent.PageDies -> mayLoad && !isDead && (engines.isNotEmpty() || loads.isNotEmpty())
            TabEvent.Stop -> loads.isNotEmpty() || wanted != null
            TabEvent.Begins -> loads.lastOrNull()?.hasBegun == false
            TabEvent.Comes, TabEvent.Ends -> loads.isNotEmpty()
            TabEvent.ComesElsewhere, TabEvent.FailsElsewhere -> loads.isNotEmpty() && !loads.last().run { isInPage || isInPlace }
            TabEvent.Fails -> loads.isNotEmpty() && !loads.last().run { isInPage || isInPlace }
            TabEvent.FailsWithPage -> loads.isNotEmpty() && !loads.last().isInPage
            TabEvent.EarlierComes -> loads.size >= 2 && !isGoingAhead && loads.none { it.isInside }
            TabEvent.IsRefused -> loads.lastOrNull()?.run { isAddress && !hasBegun && !isInPlace } == true
            TabEvent.LinkIsRefused -> isThere && loads.all { it.hasBegun }
            TabEvent.PageIsRefused, TabEvent.BreaksOff -> isThere && loads.isEmpty()
            TabEvent.Allows -> isStopped && loads.isEmpty()
            TabEvent.LosesTheNumber -> isAsking && list.isEmpty()
            else -> true
        }
    }

    /** Back takes a failure away, and the page under it shows again. Under what is said of a stop there may be nothing to show: then it leads to the page before. */
    private val Tab.leavesFailure get() = failed != null && engines.isNotEmpty() && hasShown && !(isStopped && (here.isError || isCovered))

    /** The engine counts its own steps by itself. */
    private val Tab.canStep get() = wanted == null && loads.none { it.isEnginesStep }

    /** A step between two places of one document. */
    private val Load.isInPage get() = isInside || isEnginesStep && tab.run { !here.isError && !to!!.isError && here.document === to.document } || !hasBegun && isToAPlaceInside

    /** Its address differs from that of the page that is there only in what follows a "#". */
    private val Load.isToAPlaceInside get() = isAddress && '#' in name && tab.run { engines.isNotEmpty() && !here.isError && here.name != name && here.name.substringBefore('#') == name.substringBefore('#') }

    /** To a page ahead that the engine drops as another one comes. */
    private val Tab.isGoingAhead get() = loads.any { it.isEnginesStep && list.indexOf(it.to) > at }

    /** @param storedAt the address that the store has of the tab, if it is opened anew with that */
    fun does(event: TabEvent, name: String, storedAt: String = address) {
        when (event) {
            TabEvent.ReadEnds -> {
                for (one in left.toList()) {
                    reads(one)
                    if (one.list.isNotEmpty() && one.mayWrite) one.pages()?.let(::write)
                }
                left.clear()
                if (tab.isAsking) reads(tab)
            }
            TabEvent.WaitIsOver -> {
                tab.isLate = true
                comesBack()
            }
            TabEvent.StorageTurns -> {
                works = !works
                if (works) {
                    waits?.let { disk = it }
                    waits = null
                    if (tab.knows == Knows.ThatItFails && !tab.hasGoneOn) tab.isAsking = true
                }
            }
            TabEvent.Rests -> rests()
            TabEvent.Link -> leadsOn(Load(name, isPersons = true, isByPlain = false))
            TabEvent.LinkSentOn -> leadsOverHttps(Load(name, isPersons = true, isByPlain = false))
            TabEvent.LinkOverHttps -> leadsOverHttps(Load(name, isPersons = true, isByPlain = false, inTheClear = clearOf(name)))
            TabEvent.LinkAfterRewrite -> {
                rewrites("$name#")
                leadsOn(Load(name, isPersons = true, isByPlain = false))
            }
            TabEvent.Form -> leadsOn(Load(name, isPersons = true, isByPlain = false, isForm = true))
            TabEvent.FormHere -> leadsOn(Load(tab.here.name, isPersons = true, isByPlain = false, isForm = true))
            // Somebody touched the page a moment ago, and it goes on: that was the person.
            TabEvent.Script -> leadsOn(Load(name, isPersons = tab.hasTap, isByPlain = false))
            TabEvent.Taps -> tab.hasTap = true
            TabEvent.TimePasses -> tab.hasTap = false
            TabEvent.Asks -> asks(Load(name, isPersons = true, isByPlain = true))
            TabEvent.AsksInTheClear -> asks(Load(clearOf(name), isPersons = true, isByPlain = true))
            TabEvent.AsksAgain -> asks(Load(address, isPersons = true, isByPlain = true))
            TabEvent.AsksInside -> asks(Load("${tab.here.name.substringBefore('#')}#${name.filter(Char::isDigit)}", isPersons = true, isByPlain = true))
            TabEvent.Back -> if (settles().let { !tab.leavesFailure }) steps(tab.list[tab.from - 1]) else {
                tab.hasTap = false
                areOlder()
                tab.failed = null
                tab.isStopped = false
            }
            TabEvent.Forward -> settles().let { tab.list.getOrNull(tab.from + 1)?.let(::steps) }
            TabEvent.Reload -> reloads()
            TabEvent.Stop -> if (tab.wanted != null) tab.wanted = null else endsAll()
            TabEvent.Begins -> begins()
            TabEvent.Comes -> comes(begins(), hasFailed = false)
            TabEvent.EarlierComes -> comes(tab.loads.first(), hasFailed = false)
            TabEvent.ComesElsewhere -> comes(begins(), hasFailed = false, name)
            TabEvent.Ends -> begins().let { load ->
                if (load.isInPlace) return@let errorStays()
                tab.loads.removeAll { it === load }
                tab.hasChanged = true
            }
            TabEvent.Fails -> begins().run { if (goesOn) goesOn(this) else fails(this) }
            TabEvent.FailsElsewhere -> begins().let { fails(it, name) }
            TabEvent.FailsWithPage -> begins().let { load ->
                // The engine's error page is there until the other one takes its place, and what set out before is over.
                if (!load.goesOn) comes(load, hasFailed = true) else {
                    tab.loads.retainAll { it === load }
                    goesOn(load, isInPlace = true)
                }
            }
            TabEvent.IsRefused -> {
                val load = tab.loads.last()
                tab.loads.clear()
                isStoppedAt(load)
            }
            TabEvent.LinkIsRefused -> {
                // It was for this link.
                tab.hasTap = false
                isStoppedAt(Load(name, isPersons = true, isByPlain = false))
            }
            TabEvent.PageIsRefused -> {
                tab.isStopped = true
                tab.isCovered = true
            }
            TabEvent.Allows -> if (!tab.isCovered) reloads() else {
                // Its address is asked for once more: nothing is sent again.
                setsOut(Load(tab.here.name, isPersons = false, isByPlain = true))
            }
            TabEvent.BreaksOff -> Unit
            TabEvent.IsDiscarded -> {
                val next = tab.next()
                hasNoView()
                if (!isExpired) setsOut(next)
            }
            TabEvent.PageDies -> {
                tab.again = tab.next().takeIf { tab.list.isEmpty() && it.isPersons }
                val next = tab.next()
                hasNoView()
                if (!isExpired) { if (tab.comebacks++ < 2) setsOut(next) else tab.isDead = true }
            }
            TabEvent.TapInside -> {
                // No other page has come of it so far.
                tab.hasTap = true
                comesAfter(Page(name, isForm = false, document = tab.here.document))
            }
            TabEvent.Rewrites -> rewrites(name)
            TabEvent.Reopens -> {
                if (tab.mayWrite) tab.pages()?.let(::write) else if (tab.isAsking) left += tab
                address = storedAt
                tab = Tab()
            }
            TabEvent.Dies, TabEvent.DiesWithTheKey -> {
                address = storedAt
                waits = null
                works = true
                left.clear()
                tab = Tab()
                if (event == TabEvent.DiesWithTheKey) disk = null
            }
            TabEvent.LosesTheNumber -> Unit
        }
        // That it is a form is written at once.
        if (tab.hasChanged && tab.mayWrite && tab.pages()?.run { list[at].isForm } == true) rests()
        address = tab.run { pages()?.run { list[at].name } ?: wanted?.asked ?: failed?.let { failedAt } ?: loads.lastOrNull()?.asked ?: again().name }
    }

    private fun rests() {
        tab.hasChanged = false
        if (tab.mayWrite) tab.pages()?.let(::write) else if (tab.knows == Knows.ThatItFails) tab.isAsking = true
    }

    /** Once more, and as what it was. What a form held does not go out again. */
    private fun Load.asAsked() = copy(name = to?.name ?: asked, isByPlain = true, isForm = false, isInPlace = false, inTheClear = null, hasBegun = false, isOnItsOwn = false, isOlder = false, isCalledOff = false, isInside = false)
    private fun clearOf(name: String) = name.replace("https:", "http:")
    private fun overHttps(name: String) = name.replace("http:", "https:")

    /** What stands for the same page of the file as the one that came leads to that. */
    private fun Load.settled() = if (standsFor != null && tab.standIn != null && standsFor == tab.standsFor) copy(to = tab.standIn, standsFor = null) else this
    private fun asks(load: Load) { if (tab.mayLoad) setsOut(load) else tab.wanted = load }

    /** The engine has room for two that have begun. */
    private fun makesRoom() {
        if (tab.loads.count { it.hasBegun } == 2) tab.loads.removeAt(0)
        tab.loads.replaceAll { if (it.hasBegun) it.copy(isOnItsOwn = true, isOlder = true) else it }
    }

    /** The page leads on. What Plain has asked for begins after that. */
    private fun leadsOn(load: Load) {
        makesRoom()
        tab.hasTap = false
        tab.failed = null
        tab.isStopped = false
        tab.hasChanged = true
        tab.loads.add(tab.loads.count { it.hasBegun }, load.copy(hasBegun = true))
    }

    private fun areOlder() = tab.loads.replaceAll { it.copy(isOnItsOwn = true, isOlder = true) }

    /** One thing at a time is tried over https. */
    private fun leadsOverHttps(load: Load) {
        tab.loads.replaceAll { it.copy(isOnItsOwn = true) }
        leadsOn(load)
    }

    /** Plain wants it, and what it has asked for and the engine has not begun with is no more. */
    private fun setsOut(next: Load) {
        errorStays()
        val wish = next.settled()
        // What Plain asks for in the clear goes over https first, whoever wants it.
        val load = if (wish.isByPlain && !wish.isReload && wish.name.startsWith("http:")) wish.copy(name = overHttps(wish.name), inTheClear = wish.name) else wish
        if (load.isAddress) {
            asked++
            tab.told = load
        }
        tab.hasTap = false
        tab.failed = null
        tab.isStopped = false
        tab.isDead = false
        tab.again = null
        tab.hasChanged = true
        tab.loads.removeAll { !it.hasBegun }
        areOlder()
        tab.loads += load
    }

    /** @return the last one, begun */
    private fun begins(): Load {
        val load = tab.loads.last()
        if (load.hasBegun) return load
        val isInside = load.isInPage
        // One inside the page takes the place of no other.
        if (isInside) { if (tab.loads.count { it.hasBegun } == 2) tab.loads.removeAt(0) } else {
            tab.hasTap = false
            makesRoom()
        }
        return load.copy(hasBegun = true, isInside = isInside && load.isAddress).also { tab.loads[tab.loads.lastIndex] = it }
    }

    /** Back or Forward, to [to]. */
    private fun steps(to: Page) = when {
        // While Plain loads a page for the step before, it does so for this one as well.
        tab.ofPlain?.let { it.isAddress && it.to in tab.list } != true && to in tab.engines && !to.lacksAnswer -> setsOut(Load(to.name, isPersons = true, isByPlain = false, to = to))
        to.isForm -> isGone(to)
        else -> setsOut(Load(to.name, isPersons = true, isByPlain = true, to = to))
    }

    /** @param name where its server has sent it on to: that is another page than the one that was asked for */
    private fun comes(load: Load, hasFailed: Boolean, name: String = load.name) {
        // Whatever set out before it is over.
        tab.loads.subList(0, tab.loads.indexOfFirst { it === load } + 1).clear()
        tab.hasChanged = true
        tab.failed = null
        tab.isStopped = false
        tab.isCovered = false
        if (!hasFailed) tab.hasShown = true
        if (load.isInside) return comesInside(load)
        if (load.isInPage) return run { tab.at = tab.list.indexOf(load.to) }
        // A finger on the page of before says nothing about this one.
        tab.hasTap = false
        tab.list.forEach { it.unanswered = null }
        val isSentOn = name != load.name && clearOf(name) != load.name
        val isForm = load.isForm && !isSentOn
        // That page may have gone from the list since.
        val to = load.to?.takeIf { it in tab.list }
        val isHere = to == null && tab.engines.isNotEmpty() && tab.here.name == if (load.isInPlace) overHttps(name) else name
        var isMoved = true
        when {
            to != null -> {
                isMoved = tab.at != tab.list.indexOf(to) || to.name != name
                tab.at = tab.list.indexOf(to)
                if (isSentOn) {
                    to.isForm = false
                    to.isAnew = true
                }
                to.name = name
                to.isError = hasFailed
                if (load.isAddress) {
                    to.isAnswer = false
                    to.document = Any()
                }
                // The engine's others are not of this list, or lie elsewhere in it.
                if (load.isAddress || to !in tab.engines) {
                    tab.engines.clear()
                    tab.engines += to
                }
            }
            isHere -> tab.here.run {
                isMoved = isForm
                this.name = name
                this.isForm = isForm
                isAnswer = isForm
                isError = hasFailed
                isAnew = true
                document = Any()
            }
            else -> {
                if (tab.list.isEmpty()) tab.standsFor = load.standsFor
                comesAfter(Page(name, isForm, isError = hasFailed, isAnew = isSentOn))
                // What else is on its way for the page of the file leads to this one.
                if (load.standsFor != null) tab.standIn = tab.here
                tab.loads.replaceAll { it.settled() }
            }
        }
        if (load.isPersons && isMoved) tab.hasGoneOn = true
        if (hasFailed && isForm) tab.here.unanswered = load
    }

    /** Plain's own list stays whole, and the engine has no other page of it then. */
    private fun comesInside(load: Load) {
        val to = load.to?.takeIf { it in tab.list } ?: return comesAfter(Page(load.name, isForm = false, document = tab.here.document))
        to.document = tab.here.document
        tab.at = tab.list.indexOf(to)
        tab.engines.clear()
        tab.engines += to
    }

    private fun comesAfter(page: Page) {
        while (tab.list.lastIndex > tab.at) { val _ = tab.list.removeAt(tab.list.lastIndex) }
        tab.engines.retainAll(tab.list)
        tab.list += page
        tab.engines += page
        tab.at++
        tab.hasChanged = true
    }

    /** Https has failed it, and it comes in the clear: but nobody asks for a form's address again. */
    private fun goesOn(load: Load, isInPlace: Boolean = false) {
        if (load.to?.isForm == true) return isGone(load.to)
        val next = load.copy(name = load.inTheClear!!, inTheClear = null, isInPlace = isInPlace, hasBegun = !isInPlace)
        tab.loads[tab.loads.indexOfFirst { it === load }] = next
        if (tab.told == load.wish) tab.told = next.wish
        tab.hasChanged = true
    }

    /** Nothing comes in its place any more: the error page is the page of that load. */
    private fun errorStays() {
        val load = tab.loads.lastOrNull { it.isInPlace } ?: return
        comes(load, hasFailed = true, overHttps(load.name))
    }

    /** That is the end of it. @param at its server had sent it on to there */
    private fun fails(load: Load, at: String = load.name) {
        tab.loads.removeAll { it === load }
        tab.hasChanged = true
        if (load.isOlder) return
        // A link has no other address than the one it has come to.
        hasFailed(if (load.isByPlain) load else load.copy(name = at, inTheClear = null), at)
    }

    private fun isStoppedAt(load: Load) {
        areOlder()
        tab.loads.replaceAll { it.copy(isCalledOff = true) }
        hasFailed(load, load.name)
        tab.isStopped = true
    }

    private fun hasFailed(load: Load, at: String) {
        tab.hasChanged = true
        tab.failed = load
        tab.failedAt = at
        tab.list.forEach { it.unanswered = null }
        // Without a page under it the tab is where that one was to be.
        if (tab.engines.isEmpty() && load.to in tab.list) tab.at = tab.list.indexOf(load.to)
    }

    private fun hasNoView() {
        tab.list.forEach { it.unanswered = null }
        tab.engines.clear()
        tab.loads.clear()
        tab.hasTap = false
        tab.failed = null
        tab.isStopped = false
        tab.isCovered = false
        tab.hasChanged = true
    }

    /** The next view of the tab loads the page that it showed, or what was on its way or had failed while there was none. */
    private fun Tab.next(): Load = (if (list.isNotEmpty()) null else loads.lastOrNull { it.isAddress } ?: failed)?.run { asAsked() } ?: again()

    /** The tab is at a form that nobody asks for again. */
    private fun isGone(at: Page) {
        tab.at = tab.list.indexOf(at)
        hasNoView()
        tab.isDead = false
        tab.again = null
    }

    /** The page is the same one: a form stays one. */
    private fun rewrites(name: String) {
        tab.here.name = name
        tab.hasChanged = true
    }

    /** What was on its way leads to nothing. The tab is where it was. */
    private fun endsAll() {
        errorStays()
        tab.loads.clear()
        tab.hasTap = false
        tab.hasChanged = true
    }

    /** Over a page the person's next word is for the error page that is there, and not for what was to take its place. */
    private fun settles() { if (tab.engines.isNotEmpty() && tab.loads.any { it.isInPlace }) endsAll() }

    private fun reloads() {
        if (!tab.mayLoad || isExpired) return
        settles()
        // A page that did not come as it was loaded again is there still.
        // What was asked for since is what the bar says by then.
        val failed = tab.failed?.takeUnless { it.isReload } ?: tab.list.getOrNull(tab.at)?.unanswered?.let { form -> tab.ofPlain?.takeIf { it.isAddress } ?: form }
        // While there is no page, the one that was to come.
        val next = if (failed == null && tab.engines.isEmpty()) tab.loads.lastOrNull { it.isAddress } else null
        val isForm = when {
            failed != null -> failed.to?.isForm == true
            next != null -> next.to?.isForm == true
            tab.engines.isEmpty() -> tab.isWithoutPage
            else -> tab.here.lacksAnswer
        }
        when {
            isForm -> isGone((failed ?: next)?.to ?: tab.here)
            failed != null -> setsOut(failed.asAsked())
            next != null -> setsOut(next.asAsked())
            tab.engines.isEmpty() -> setsOut(tab.again())
            else -> setsOut(Load(tab.here.name, isPersons = false, isByPlain = true, to = tab.here, isReload = true))
        }
    }

    /** The tab may load: what the person wants, or the page that it had. */
    private fun comesBack() {
        val wanted = tab.wanted
        tab.wanted = null
        if (wanted != null) setsOut(wanted) else if (!isExpired) setsOut(tab.again())
    }

    private fun reads(one: Tab) {
        one.isAsking = false
        // It went on since, and has the say.
        if (one.mayWrite) return
        val isFirst = one.knows == Knows.Nothing && !one.isLate
        if (waits == null && (!works || disk == null)) one.knows = Knows.ThatItFails else {
            one.knows = Knows.ItsFile
            comesInto(one, waits ?: disk!!)
        }
        if (one.list.isNotEmpty() && one.mayWrite) one.hasChanged = true
        if (one === tab && isFirst) comesBack()
    }

    /** The pages of the file come before and behind what the tab has by now. */
    private fun comesInto(one: Tab, file: Pages) = one.run {
        val saved = file.list.map { Page(it.name, it.isForm, isAnswer = false) }
        fun nearest(name: String?) = saved.indices.filter { saved[it].name == name }.minByOrNull { if (it > file.at) it - file.at else file.at - it }
        val same = nearest(standsFor)
        val isSame = same != null && list.isNotEmpty()
        val first = list.firstOrNull()
        if (list.isEmpty()) {
            list += saved
            // Where it was, or at the page whose stand-in failed.
            at = nearest(failed?.standsFor) ?: file.at
        } else if (same == null) {
            list.addAll(0, saved.take(file.at + 1))
            at += file.at + 1
        } else {
            if (!list[0].isAnew && saved[same].isForm) list[0].isForm = true
            if (list.size == 1) list += saved.drop(same + 1)
            list.addAll(0, saved.take(same))
            at += same
        }
        fun Load.known() = if (standsFor == null) this else copy(to = nearest(standsFor)?.let { if (isSame && it == same) first else saved[it] }, standsFor = null)
        loads.replaceAll { it.known() }
        told = told?.known()
        failed = failed?.known()
    }

    private fun write(pages: Pages) {
        // It says that already, or will.
        if (pages == (waits ?: disk)) return
        waits = pages
        if (!works) return
        disk = pages
        waits = null
    }
}
