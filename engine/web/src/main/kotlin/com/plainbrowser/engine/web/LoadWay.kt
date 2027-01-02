package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadFormGrace
import com.plainbrowser.core.browsercore.downloadFormsKept
import com.plainbrowser.core.browsercore.downloadWaysKept
import com.plainbrowser.core.http.WebSource
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/**
 * Whose a file of the main frame is: the person's, or a page's, and whether a server of another site led there. It is the person's only where exactly one load can have come to its address, and
 * that one is theirs and stands there by a word of the engine: it was asked for there, or its start or a redirect was told there. In every other case it is a page's, and another site's.
 *
 * A load is sure only while no other one has stood, started or been named at any address of its route, and doubt never goes away again ([crosses]).
 *
 * The engine tells of a navigation in this order: its start, each redirect, its end. The request, the page's link and the client's word of a redirect come beside that, before or after. On any
 * thread. Where three loads go to one address it relies on the client hearing of a redirect before that is named (`theClientHearsOfARedirectBeforeItIsNamed` asks each WebView).
 * The engine names each redirect of a load before the file, so one that has started is nowhere else (`eachRedirectIsNamed` has the kinds). One of which nobody has told how it began may be anywhere.
 *
 * @param N a navigation of the engine
 */
class LoadWay<N : Any>(private val clock: TimeSource.WithComparableMarks) {
    /** @property isApps the person or Plain began it, and no page. @property page the one that began it, where it is known. @property agent with which it was asked for. Null: its start was not told */
    class Way internal constructor(val isApps: Boolean, val page: String?, val isForeign: Boolean, val agent: String?)

    /**
     * @property written [address] as the engine may write it. @property isPages what the engine says of it, also where a script of the app in the page began it. @property isTold somebody has told
     * how it began
     */
    private class Load<N>(val isApps: Boolean, val page: String?, var address: String, var written: String, val isPages: Boolean, var isTold: Boolean) {
        var isSure = true
        var isForeign = false
        var isRequested = false

        /** The page has said where it goes. It says so once for each load, so the next word is another one's. */
        var isLed = false
        var navigation: N? = null
        var agent: String? = null

        var hasFile = false
        var hasEnded = false
        var isForm = false

        /** Its start was told only after its file, or a form's request came where it stands: either may be another one's that goes to the same address. */
        var mayBringAnother = false

        /** What it was asked for has come. After a form another one's may follow. */
        val isDone get() = hasFile && !(isForm && mayBringAnother)

        /** It was sent on, or its start may have been told only after that. */
        var isFurther = false

        /** What a page says or sends comes before its load is sent on, ends or has a file. Later, or a second time, it is another load's that goes to the same address. */
        val isBeginning get() = !isRequested && !isFurther && !hasFile && !hasEnded

        /** It is over, or something else is wanted. Until then its file may still come. */
        var until: ComparableTimeMark? = null
        val isOpen get() = until == null

        /** Each address at which it has been, by its hash code: a page may take long ones, and two that are taken for one only ask. */
        val route = hashSetOf(address.hashCode(), written.hashCode())
        val isCertain get() = isSure && isTold
        fun isAt(plain: String) = plain == address || plain == written
        fun goesTo(plain: String) {
            if (isAt(plain)) return
            if (WebSource.siteOf(plain) != WebSource.siteOf(address)) isForeign = true
            address = plain
            written = plain
            route += plain.hashCode()
        }
    }

    /** The oldest first. */
    private val loads = ArrayList<Load<N>>()
    private var here: String? = null

    /** Where the client heard that a load is sent on to, and no navigation that is known has named it yet. One whose start comes late may be there. */
    private val heard = ArrayList<Word>()

    /** @property isAsked the request for it has gone out */
    private class Word(val address: String, var isAsked: Boolean = false)

    /** Where the engine named a redirect that may be one of which the client does not hear, and until when that counts: a form that is sent again as it is, and its next request looks like a new form's. */
    private val unheard = HashMap<String, ComparableTimeMark>()

    /** The page that is there, for what it begins from now on. */
    @Synchronized fun isAt(page: String) { here = page }

    /**
     * The app loads [address], now.
     *
     * @param isApps false: a page began it, and the app goes on with it
     * @param isInPage by a script in the page that is there
     */
    @Synchronized fun asked(address: String, isApps: Boolean, isInPage: Boolean = false) {
        val plain = FileAddresses.key(address)
        val _ = add(Load(isApps, if (isApps) null else here, plain, FileAddresses.key(WebSource.written(plain)), isPages = !isApps || isInPage, isTold = true))
        crosses()
    }

    /** The page goes to [address], or the script of [asked] does. */
    @Synchronized fun leads(address: String) {
        val plain = FileAddresses.key(address)
        val load = loads.find { it.isOpen && it.isPages && it.isBeginning && !it.isLed && it.isAt(plain) } ?: add(pages(plain))
        load.isTold = true
        load.isLed = true
        crosses()
    }

    /**
     * The request of a load goes out. Nobody tells of a form before, nor of a page that loads itself anew. For a site with a service worker each redirect has a request of its own, before or after
     * the redirect is named.
     */
    @Synchronized fun requested(address: String, isForm: Boolean) {
        dropLate()
        val plain = FileAddresses.key(address)
        val begins = loads.filter { it.isBeginning && it.isAt(plain) && !(isForm && (it.isTold || !it.isPages)) }.newest()
        if (begins == null && goesOn(plain, isForm)) return
        val load = begins ?: add(pages(plain, isTold = false))
        if (isForm) {
            load.isTold = true
            load.isForm = true
            if (plain in unheard) load.isSure = false
        }
        load.isRequested = true
        crosses()
    }

    /** @return the request is that of a load which was led to [plain] */
    private fun goesOn(plain: String, isForm: Boolean): Boolean {
        if (!isForm) heard.find { it.address == plain && !it.isAsked }?.let { it.isAsked = true; return true }
        val load = loads.filter { it.isFurther && it.isAt(plain) && if (isForm) it.isForm else !it.isRequested && !it.hasFile && !it.hasEnded }.newest() ?: return false
        load.isRequested = true
        if (isForm) { load.isSure = false; load.mayBringAnother = true }
        return true
    }

    /** The client hears that a server leads on to [address]. Whose load that is, [sentOn] with the navigation says, or a start there. */
    @Synchronized fun sentOn(address: String) {
        if (loads.isEmpty()) return
        heard += Word(FileAddresses.key(address))
        crosses()
        if (heard.size <= FixedChoices.downloadFormsKept) return
        val _ = heard.removeAt(0)
        for (load in loads) load.isSure = false
    }

    @Synchronized fun sentOn(navigation: N, address: String) {
        val plain = FileAddresses.key(address)
        val load = of(navigation) ?: unknown(plain, navigation, isPages = false)
        load.isFurther = true
        // The file that it had was another's then.
        load.hasFile = false
        // Where its start was told late, all are named with the last address.
        val word = heard.find { it.address == plain } ?: if (load.isAt(plain)) heard.firstOrNull() else null
        // Of some forms the client hears nothing: then the word is another load's.
        val own = word?.takeIf { load.isTold && !load.isForm }?.also { heard -= it }
        if (own == null) {
            // Its start was told late, and nobody knows what lay before. One that is led to its own address was heard.
            if (load.isForm && load.isAt(plain) && !wasHeard(plain)) load.isSure = false
            unheard[plain] = clock.markNow() + FixedChoices.downloadFormGrace
            // The client hears of each redirect first, so another load has taken the word of this one.
            if (load.isTold && !load.isForm) for (one in loads) one.isSure = false
        }
        // Which of the words was its own is not known.
        if (own != null && own.address != plain && (heard + own).any { WebSource.siteOf(it.address) != WebSource.siteOf(load.address) }) load.isForeign = true
        if (own?.address == plain || !load.isAt(plain)) load.isRequested = own?.isAsked == true
        load.goesTo(plain)
        crosses()
    }

    /** @param isPages the engine says that a page began it, or it is a move in the list */
    @Synchronized fun started(navigation: N, address: String, isPages: Boolean, agent: String? = null) {
        val plain = FileAddresses.key(address)
        val waiting = loads.filter { it.navigation == null && it.isPages == isPages }
        val own = waiting.filter { it.isAt(plain) }
        // Told only after its redirects, with the last address.
        val late = if (wasHeard(plain)) waiting.filter { !it.isAt(plain) && !it.hasFile } else emptyList()
        val load = if (late.isEmpty()) own.newest() else late.singleOrNull().takeIf { own.isEmpty() }
        if (load == null) for (one in own + late) one.isSure = false
        else {
            if (own.any { it.isApps != load.isApps }) for (one in own) one.isSure = false
            load.navigation = navigation
            if (load.hasFile) load.mayBringAnother = true
            if (late.isNotEmpty()) {
                load.isFurther = true
                // Every redirect of it is named with the last address, and of some forms nobody has heard what lay between.
                if (load.isForm) load.isSure = false
                if (heard.any { WebSource.siteOf(it.address) != WebSource.siteOf(load.address) }) load.isForeign = true
            }
        }
        // Where one that waits may be meant, the page's word for another says nothing of it.
        val known = load ?: unknown(plain, navigation, isPages).also { if (waiting.isNotEmpty()) it.isFurther = true }
        known.agent = agent
        known.goesTo(plain)
        crosses()
    }

    /** @param hasCome a page is there. Else the engine may tell of a file in a moment */
    @Synchronized fun ended(navigation: N, hasCome: Boolean) {
        val load = of(navigation) ?: return doubt()
        // The engine has one at a time: of those before it nothing starts any more.
        for (old in loads.subList(0, loads.indexOf(load))) if (old.navigation == null) ends(old)
        if (hasCome || load.isDone) { loads -= load; return }
        load.hasEnded = true
        load.until = clock.markNow() + FixedChoices.downloadFormGrace
    }

    /** Something else is wanted, or nothing any more. What comes of the loads before is still known for theirs. */
    @Synchronized fun over() {
        for (load in loads) if (load.isOpen) {
            ends(load)
            // Perhaps it never began, and then a file from there is another's.
            if (load.navigation == null && !load.isRequested) load.isSure = false
        }
    }

    /** The engine has a file from [address], and no frame asked for it. Null: no load is known to have brought it. */
    @Synchronized fun came(address: CharSequence): Way? {
        if (!FileAddresses.hasServer(address)) return null
        dropLate()
        val plain = FileAddresses.key(address)
        val there = loads.filter { !it.hasFile && it.isAt(plain) }
        val first = there.firstOrNull() ?: return null.also { doubt() }
        val isSure = first.isCertain && loads.none { it !== first && (!it.hasFile || it.mayBringAnother) && (it.isAt(plain) || it.mayBeAnywhere(plain)) }
        val way = Way(isSure && first.isApps, there.firstOrNull { !it.isApps }?.page, !isSure || first.isForeign, first.agent)
        if (!isSure) for (load in there) load.isSure = false
        // Which of several had it is not known. The start of one alone may come only now, and is no other load's.
        if (there.size == 1) first.hasFile = true
        ends(first)
        if (first.hasEnded && first.isDone) loads -= first
        return way
    }

    /** Nobody has told how it began, or its start is still to come: it may have been led to [plain] already. */
    private fun Load<N>.mayBeAnywhere(plain: String) = !hasEnded && (!isTold || navigation == null && (isForm || wasHeard(plain)))

    /** Where two loads have been at one address, or a word was heard there that is not the load's own, a file may be of either. */
    private fun crosses() {
        val open = loads.filter { !it.hasFile || it.mayBringAnother }
        if (open.size < 2) return
        for (load in open) if (load.isSure) {
            val isHeard = !load.isFurther && heard.any { it.address.hashCode() in load.route }
            if (isHeard || open.any { it !== load && it.route.any(load.route::contains) }) load.isSure = false
        }
    }

    private fun wasHeard(plain: String) = heard.any { it.address == plain }
    private fun of(navigation: N) = loads.find { it.navigation === navigation }
    private fun List<Load<N>>.newest() = lastOrNull { it.isOpen } ?: lastOrNull()
    private fun pages(plain: String, isTold: Boolean = true) = Load<N>(isApps = false, here, plain, plain, isPages = true, isTold)

    /** Nobody has told how it began. The page's word may still come, if it is one of a page. */
    private fun unknown(plain: String, navigation: N, isPages: Boolean) = add(Load<N>(isApps = false, here, plain, plain, isPages, isTold = false)).also { it.navigation = navigation }

    private fun add(load: Load<N>): Load<N> {
        dropLate()
        loads += load
        if (loads.size > FixedChoices.downloadWaysKept) {
            val _ = loads.removeAt(0)
            // Its file may still come, and would be taken for another's.
            for (left in loads) left.isSure = false
        }
        return load
    }

    private fun doubt() { for (load in loads) load.isSure = false }
    private fun ends(load: Load<N>) { if (load.isOpen) load.until = clock.markNow() + FixedChoices.downloadFormGrace }

    private fun dropLate() {
        val now = clock.markNow()
        // One that the engine still has on its way has an end to come.
        loads.removeAll { load -> (load.navigation == null || load.hasEnded) && load.until?.let { it <= now } == true }
        if (loads.isEmpty()) heard.clear()
        unheard.values.removeAll { it <= now }
    }
}
