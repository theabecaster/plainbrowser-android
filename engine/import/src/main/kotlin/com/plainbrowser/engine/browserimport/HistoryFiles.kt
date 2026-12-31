package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.ImportRules
import com.plainbrowser.core.storage.ImportedPage
import kotlin.time.Instant

/** Collects the pages of a history file that lists one entry for each address. */
internal class CountedPages(private val kept: Kept, private val mostPages: Int = FixedChoices.historyMaxPlaces) {
    private val before = kept.now()
    private val pages = LinkedHashMap<String, ImportedPage>()

    fun add(page: ImportedPage) {
        val known = pages[page.url]
        if (known != null && known.date >= page.date) return
        if (known != null) kept.forget(known.url, known.title)
        kept.add(page.url, page.title)
        pages[page.url] = page
        // Of a file with a million pages only the newest stay in memory. One that comes again was older than all of them, or is newer now.
        if (pages.size >= 2L * mostPages) for (old in pages.values.sortedByDescending { it.date }.drop(mostPages)) {
            val _ = pages.remove(old.url)
            kept.forget(old.url, old.title)
        }
    }

    /** The newest first, no more than history holds. */
    fun newest(): List<ImportedPage> {
        val newest = pages.values.sortedByDescending { it.date }.take(mostPages)
        kept.back(before)
        for (page in newest) kept.add(page.url, page.title)
        return newest
    }
}

/** Collects the pages of a history file that lists each visit. */
internal class SingleVisits(private val kept: Kept, private val mostPages: Int = FixedChoices.historyMaxPlaces) {
    private val before = kept.now()
    private val visits = ArrayList<ImportedPage>()

    /** The first visit to each address: the later ones share its texts. */
    private val first = HashMap<String, ImportedPage>()

    /** A visit with these texts, or with the equal ones that are here already. */
    private fun visit(url: String, title: String?, date: Instant): ImportedPage {
        val known = first[url] ?: return ImportedPage(url, title, date)
        return ImportedPage(known.url, if (known.title == title) known.title else title, date)
    }

    fun add(url: String, title: String?, date: Instant): ImportedPage = visit(url, title, date).also {
        count(it)
        visits += it
    }

    private fun count(visit: ImportedPage) {
        val known = first.putIfAbsent(visit.url, visit)
        if (known == null) kept.add(visit.url, visit.title) else if (visit.title === known.title) kept.addVisit() else kept.add(visit.title)
    }

    /** The newest first. With more pages than history holds only the newest pages stay, each with all of its visits. */
    fun newest(): List<ImportedPage> {
        visits.sortByDescending { it.date }
        val stay = HashSet<String>()
        for (visit in visits) if (stay.size < mostPages) stay += visit.url
        if (stay.size < first.size) visits.retainAll { it.url in stay }
        kept.back(before)
        first.clear()
        visits.forEach(::count)
        return visits
    }
}

/**
 * Safari's export (`History.json`, one entry for each address with the number of its visits) and Google Takeout's history of Chrome
 * (`BrowserHistory.json`, one for each visit). Known by what is in them, never by their names, which Safari translates (iOS:
 * BrowserImport/HistoryFiles.swift). Pages that were last seen before `historyMaxAge` are left out: maintenance would delete them.
 */
internal class HistoryFiles(private val json: JsonFile, private val now: Instant, private val kept: Kept, private val limit: Int = FixedChoices.importMaxRecords) {
    private val oldest = now - FixedChoices.historyMaxAge

    /** The first [limit] entries that are objects or not: a made file cannot hold it up for longer. */
    private inline fun eachEntry(list: Int, use: (Entry) -> Unit) {
        var left = limit
        json.eachElement(list) { at ->
            if (left-- == 0) return
            val entry = Entry()
            json.eachMember(at) { name, value -> entry.take(name, value) }
            use(entry)
        }
    }

    /** What both kinds of entries have, as places in the file. */
    private inner class Entry {
        private var address = NONE
        private var title = NONE
        private var time = NONE
        private var count = NONE
        private var target = NONE
        private var failure = NONE

        fun take(name: String?, value: Int) {
            when (name) {
                "url" -> if (address == NONE) address = value
                "title" -> if (title == NONE) title = value
                "time_usec" -> if (time == NONE) time = value
                "visits_count" -> if (count == NONE) count = value
                "destination_url" -> if (target == NONE) target = value
                "latest_visit_was_load_failure" -> if (failure == NONE) failure = value
            }
        }

        /** The page went on to another one, which has an entry of its own. */
        val leadsOn: Boolean get() = target != NONE && json.isText(target)
        val visits: Long get() = (if (count == NONE) null else json.number(count))?.toLong()?.coerceIn(1, FixedChoices.importMaxVisitCount) ?: 1
        val failed: Boolean get() = failure != NONE && json.isTrue(failure)

        /** Null for a page that Plain does not import. The date is asked first: most of a long history ends there. */
        inline fun page(use: (String, String?, Instant) -> Unit) {
            val date = (if (time == NONE) null else json.number(time))?.let { ImportRules.microseconds(it, now) } ?: return
            if (date < oldest || address == NONE) return
            val url = json.text(address, LONGEST_ADDRESS)?.let(ImportRules::page) ?: return
            use(url, if (title == NONE) null else json.title(title), date)
        }
    }

    /** Null when the file is no history of Safari's. */
    fun safari(): List<ImportedPage>? {
        val kind = json.member(json.root, "metadata")?.let { json.member(it, "data_type") }?.let { json.text(it, JsonFile.LONGEST_NAME) }
        val list = json.member(json.root, "history")
        if (kind != "history" || list == null || !json.isList(list)) return null
        val pages = CountedPages(kept)
        eachEntry(list) { entry ->
            // A page whose only visit failed was never seen.
            if (!entry.leadsOn && !(entry.failed && entry.visits <= 1)) {
                entry.page { url, title, date -> pages.add(ImportedPage(url, title, date, entry.visits)) }
            }
        }
        return pages.newest()
    }

    /** Null when the file is no history of Takeout's. */
    fun takeout(): List<ImportedPage>? {
        val list = json.member(json.root, "Browser History")
        if (list == null || !json.isList(list)) return null
        val visits = SingleVisits(kept)
        eachEntry(list) { entry -> entry.page { url, title, date -> val _ = visits.add(url, title, date) } }
        return visits.newest()
    }

    private companion object {
        const val NONE = -1

        // Bytes of the file, where every letter may be an escape of six.
        const val LONGEST_ADDRESS = 6 * FixedChoices.importMaxURLLength + 64
    }
}
