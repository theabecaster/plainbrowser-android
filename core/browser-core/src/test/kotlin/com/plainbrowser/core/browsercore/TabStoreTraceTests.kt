package com.plainbrowser.core.browsercore

import java.io.File
import java.text.Normalizer
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Replays operations the iPhone's own `TabStore` ran (commit 3c617c6c9) and compares the whole state after each one: windows, lists, panes,
 * splits, tabs, the recently closed stack, profiles and what went to persistence.
 *
 * `tab-store-trace.txt` is a small sample. With TAB_STORE_PROOF set to a folder, every `tabs*.txt`, `text.txt` and `splits.txt` in it is
 * replayed too. An operation is a line `> name arguments`; the next line, `= answer state`, is what the iPhone's store said.
 */
class TabStoreTraceTests {
    @Test fun theSampleComesOutAsOnTheIPhone() {
        val lines = need(javaClass.getResource("/tab-store-trace.txt")).readText().lines()
        expect(replay(lines) > 300)
    }

    @Test fun theLongRunsComeOutAsOnTheIPhone() {
        val files = proof { it.startsWith("tabs") }
        println("COST tabStore.trace operations=" + files.sumOf { replay(it.readLines()) })
    }

    @Test fun textIsCutAsOnTheIPhone() {
        val wrong = ArrayList<String>()
        var count = 0
        var unknown = 0
        var known = 0
        val folded = HashSet<String>()
        for (line in proof { it == "text.txt" }.single().readLines()) {
            val a = line.split('\t').map(::unescaped)
            // Letters newer than this JVM's Unicode are no letters to it.
            if (line.length > 3 && a.any { part -> part.codePoints().anyMatch { Character.getType(it) == Character.UNASSIGNED.toInt() } }) {
                unknown++
                continue
            }
            val mine = when (a[0]) {
                "W" -> OpenTabSearch.words(a[1]).joinToString("|")
                "N" -> Profile.cleanName(a[1] + "  " + a[1]) ?: "nil"
                "A" -> OpenTabSearch.searchableAddress(a[1]) + "\t" + AddressBarSuggestions.addressKey(a[1])
                "M" -> OpenTabSearch.matches(a[1], listOf(OpenTabSearch.Candidate(newID(), a[2], a[3], Instant.DISTANT_PAST)), 2)
                    .firstOrNull()?.strength?.name?.replaceFirstChar { it.lowercase() } ?: "none"
                "K" -> nameKey(a[1]).also { folded += a[1] }
                // One letter in two spellings: is it one text, one folded name, a name that is taken; and the two folded.
                "D" -> "${composed(a[3]) == nameKey(a[1])} ${composed(a[4]) == nameKey(a[2])} " +
                    "${sameText(a[1], a[2])} ${nameKey(a[1]) == nameKey(a[2])} ${isOneName(a[1], a[2])}"
                else -> isOneName(a[1], a[2]).toString()
            }
            val theirs = if (a[0] == "A") a[2] + "\t" + a[3] else if (a[0] == "K") composed(a[2]) else if (a[0] == "D") "true true ${a[5]}" else a.last()
            // The one known difference: on the iPhone a format sign that stands before a number joins the mark after it. Counted on its own.
            if (a[0] !in listOf("W", "N", "A", "M", "K", "D") && mine != theirs && a[2].codePoints().anyMatch { it in standsBefore }) {
                known++
                continue
            }
            count++
            if (mine != theirs) wrong += "$line\n   here: $mine"
        }
        // What the iPhone does not fold stays as it is here.
        for (point in 0x21..0x2FFFF) {
            val name = "a" + Character.toString(point) + "b"
            if (Character.getType(point) == Character.SURROGATE.toInt() || Character.getType(point) == Character.UNASSIGNED.toInt()) continue
            if (name !in folded && nameKey(name) != composed(name)) wrong += "k $name here: ${nameKey(name)}"
        }
        println("COST text.compared $count, with letters unknown here $unknown, known to differ $known")
        assertEquals(0, wrong.size, wrong.groupBy { it[0] }.values.joinToString("\n") { "${it.size}: " + it.take(25).joinToString("\n") })
    }

    @Test fun splitsAreReadAndWrittenAsOnTheIPhone() {
        val wrong = ArrayList<String>()
        for (line in proof { it == "splits.txt" }.single().readLines()) {
            val (kind, first, second) = line.split('\t')
            if (kind == "D") {
                val mine = SplitsJson.decode(first).joinToString(";") { "${it.id.iosText}:${it.tabs.joinToString(",") { id -> id.iosText }}:${it.focused}" }
                if (mine != second) wrong += "$first there: $second here: $mine"
                continue
            }
            val made = first.split(";").filter { it.isNotEmpty() }.map {
                val (id, left, right, focused) = it.split(",")
                TabSplit(UUID.fromString(id), listOf(UUID.fromString(left), UUID.fromString(right)), focused.toInt())
            }
            assertEquals(made, SplitsJson.decode(second))
            // The iPhone's text with its keys put in this order is this text, byte for byte. (It keeps no text for no splits: "".)
            if (made.isNotEmpty()) assertEquals(inOrder(second), SplitsJson.encode(made))
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** The Arabic, Syriac, Malayalam and Kaithi signs with Unicode's property Prepend that are no marks. */
    private val standsBefore = (0x600..0x605) + listOf(0x6DD, 0x70F, 0x890, 0x891, 0x8E2, 0xD4E, 0x110BD, 0x110CD)

    /** What the iPhone printed, in the one spelling this app's keys have. Never put around this app's own answer. */
    private fun composed(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC)

    private fun inOrder(text: String) = Regex("\\{([^}]*)\\}").replace(text) { found ->
        listOf("\"id\":\"[^\"]*\"", "\"tabs\":\\[[^]]*\\]", "\"focused\":\\d+").joinToString(",", "{", "}") { need(Regex(it).find(found.value)).value }
    }

    private fun proof(fits: (String) -> Boolean): List<File> {
        val folder = System.getenv("TAB_STORE_PROOF")
        assumeTrue(folder != null, "TAB_STORE_PROOF names no folder")
        return need(File(folder).listFiles()).filter { fits(it.name) }.sorted().also { expect(it.isNotEmpty()) }
    }

    private fun unescaped(text: String) = Regex("\\\\u\\{([0-9a-f]+)\\}").replace(text) {
        Character.toString(it.groupValues[1].toInt(16))
    }

    private fun replay(lines: List<String>): Int {
        var runner = TraceRunner()
        var seed = ""
        var operation = ""
        var count = 0
        var loose = 0
        var reopened = false
        for ((at, line) in lines.withIndex()) {
            when {
                line.startsWith("# ") -> { runner = TraceRunner(); seed = line; operation = ""; reopened = false }
                line.startsWith("> ") -> operation = line.substring(2)
                line.startsWith("= ") -> {
                    val answer = if (operation.isEmpty()) "." else runner.apply(operation)
                    val mine = "= $answer ${runner.state()}"
                    if (operation.startsWith("reopen")) reopened = true
                    if (mine != line && reopened && inOneOrder(mine) == inOneOrder(line)) loose++
                    else if (mine != line) assertEquals(line.replace(";", "\n"), mine.replace(";", "\n"), "$seed, line ${at + 1}: $operation")
                    count++
                }
            }
        }
        println("COST tabStore.trace answers=$count, with the splits of a reopened batch in another order $loose")
        return count
    }

    /** The iPhone puts the splits of a reopened batch back in a dictionary's order, another one in each run: after a reopening only the set counts. */
    private fun inOneOrder(line: String) = Regex("\\w+:\\w+,\\w+:\\d(\\+\\w+:\\w+,\\w+:\\d)+").replace(line) { it.value.split("+").sorted().joinToString("+") }
}

private class TraceRunner {
    private val start = Instant.fromEpochSeconds(1_778_307_200)
    private var clock = start
    /** What was handed to the disk since the last state, whole. */
    private val changes = ArrayList<TabChange>()
    /** The last session saved: what a relaunch finds on disk. */
    private var saved: TabSession? = null
    /** Its parts as text. */
    private var parts = emptyList<String>()
    private val archived = ArrayList<TabEntry>()
    private val persistence = object : TabPersistence {
        override fun enqueue(changes: List<TabChange>, ended: Set<TabID>) {
            this@TraceRunner.changes += changes
            for (change in changes) {
                if (change is TabChange.Archive) archived += change.tabs
                if (change is TabChange.Session) saved = change.session
            }
        }
        override suspend fun flush() = Unit
    }
    private val ids = hashMapOf("home" to Profile.defaultID)
    private val names = hashMapOf(Profile.defaultID to "home")
    private var made = 0
    private val flags = mapOf("waiting" to HashSet<TabID>(), "busy" to HashSet(), "content" to HashSet())
    private var store = newStore(TabSession.empty)

    private fun newStore(session: TabSession) = TabStore(session, persistence, { clock }).also {
        it.isLoadWaiting = flags.getValue("waiting")::contains
        it.isTabInUse = flags.getValue("busy")::contains
        it.holdsContent = flags.getValue("content")::contains
    }

    private fun name(id: UUID?): String = if (id == null) "-" else names.getOrPut(id) { "n${++made}".also { ids[it] = id } }

    private fun id(name: String): UUID? = if (name == "-") null else ids.getOrPut(name) {
        val head = if (name[0] == 'z') "FFFFFFFF" else if (name[0] == 'l') "00000000" else "AAAAAAAA"
        UUID.fromString("$head-0000-0000-0001-%012X".format(name.drop(1).toInt())).also { names[it] = name }
    }

    private fun list(text: String) = if (text == "-") emptyList() else text.split(",").map { need(id(it)) }
    private fun names(list: List<UUID>) = if (list.isEmpty()) "-" else list.joinToString(",", transform = ::name)
    private fun time(date: Instant) = (date - start).inWholeSeconds
    private fun setting(text: String) = when (text) {
        "week" -> ArchiveAfter.OneWeek
        "half" -> ArchiveAfter.TwelveHours
        "never" -> ArchiveAfter.Never
        else -> ArchiveAfter.OneDay
    }

    fun state(): String {
        val parts = ArrayList<String>()
        for (window in store.windows) {
            val head = "W ${name(window.id)} ${names(window.tabIDs)} ${names(window.privateTabIDs)}"
            val splits = window.splits.sortedBy { name(it.tabs[0]) }.joinToString("+") { "${name(it.id)}:${names(it.tabs)}:${it.focused}" }
            parts += "$head ${window.panes.joinToString(",") { name(it) }} ${window.focusedPane} ${name(window.profileID)} $splits"
            for (id in window.tabIDs + window.privateTabIDs) {
                val tab = store.tabs[id]
                if (tab == null) {
                    parts += "T missing"
                    continue
                }
                val marks = (if (tab.isPinned) "p" else "") + (if (tab.isPrivate) "x" else "") + (if (store.isFallback(id)) "f" else "") +
                    (if (id in store.emptyHalfTabIDs) "e" else "")
                parts += "T ${name(id)} ${tab.url ?: "-"} ${tab.title ?: "-"} ${name(tab.openerID)} $marks ${name(tab.profileID)} " +
                    "${time(tab.createdAt)} ${time(tab.lastActiveAt)} ${tab.thumbnail?.revision ?: 0}"
            }
        }
        for (batch in store.recentlyClosed) {
            parts += "C ${time(batch.closedAt)} " + batch.tabs.joinToString(" ") {
                "${name(it.entry.id)}/${name(it.windowID)}/${it.index}/${name(it.previousTabID)}/${it.pane ?: "-"}/${bit(it.wasFocused)}/" +
                    "${name(it.splitID)}/${it.splitSide ?: "-"}/${bit(it.splitFocused)}"
            }
        }
        parts += "P " + store.profiles.joinToString(",") { "${name(it.id)}=${it.name}" }
        parts += "A ${store.archiveRevision} ${store.tabs.size} ${store.fallbackTabIDs.size} ${store.emptyHalfTabIDs.size}"
        parts += changes.map(::written)
        changes.clear()
        return parts.joinToString(";")
    }

    private fun bit(on: Boolean) = if (on) 1 else 0

    private fun whole(tab: TabEntry): String {
        val marks = (if (tab.isPinned) "p" else "") + (if (tab.isPrivate) "x" else "")
        return "${name(tab.id)} ${tab.url ?: "-"} ${tab.title ?: "-"} ${name(tab.openerID)} $marks ${name(tab.profileID)} ${time(tab.createdAt)} " +
            "${time(tab.lastActiveAt)} ${tab.thumbnail?.let { "${it.fileName}/${it.revision}" } ?: "-"}"
    }

    /** Everything a change hands to the disk. Of a session only the parts the one before did not have are written out; the others by their place there. */
    private fun written(change: TabChange): String = when (change) {
        is TabChange.Archive -> "archive ${time(change.at)} " + change.tabs.joinToString(" | ", transform = ::whole)
        is TabChange.Unarchive -> "unarchive ${names(change.ids)}"
        is TabChange.DeleteArchived -> "deleteArchived ${change.ids?.let(::names) ?: "all"}"
        is TabChange.PruneArchive -> "prune ${time(change.archivedBefore)}"
        is TabChange.DeleteProfile -> "deleteProfile ${name(change.id)}"
        is TabChange.Session -> written(change.session)
    }

    private fun written(session: TabSession): String {
        val new = ArrayList<String>()
        for (w in session.windows) {
            new += "W ${name(w.id)} ${names(w.tabIDs)} ${w.panes.joinToString(",") { name(it) }} ${w.focusedPane} ${name(w.profileID)} " +
                w.splits.joinToString("+") { "${name(it.id)}:${names(it.tabs)}:${it.focused}" }
        }
        for (tab in session.tabs) new += "T " + whole(tab)
        for (batch in session.recentlyClosed) {
            new += "C ${name(batch.id)} ${time(batch.closedAt)} " + batch.tabs.joinToString(" | ") {
                "${whole(it.entry)} in ${name(it.windowID)}/${it.index}/${name(it.previousTabID)}/${it.pane ?: "-"}/${bit(it.wasFocused)}/" +
                    "${name(it.splitID)}/${it.splitSide ?: "-"}/${bit(it.splitFocused)}"
            }
        }
        for (profile in session.profiles) new += "P ${name(profile.id)}=${profile.name}"
        val places = HashMap<String, Int>()
        parts.forEachIndexed { at, part -> places.putIfAbsent(part, at) }
        val out = ArrayList<String>()
        var from = -1
        var to = -1
        fun end() {
            if (from >= 0) out += if (from == to) "$from" else "$from-$to"
            from = -1
        }
        for (part in new) {
            val at = places[part]
            if (at == null) {
                end()
                out += part
            } else if (from >= 0 && at == to + 1) {
                to = at
            } else {
                end()
                from = at
                to = at
            }
        }
        end()
        parts = new
        return "session [" + out.joinToString("][") + "]"
    }

    fun apply(line: String): String {
        val a = line.split(" ")
        fun on(i: Int) = a[i] == "1"
        fun int(i: Int) = a[i].toIntOrNull()
        fun number(i: Int) = a[i].toInt()
        fun id(i: Int) = need(id(a[i]))
        fun maybe(i: Int) = id(a[i])
        fun words(i: Int) = a[i].replace('_', ' ')
        fun orNull(i: Int) = a[i].takeIf { it != "-" }
        when (a[0]) {
            "tick" -> clock += number(1).seconds
            "open" -> return name(store.open(orNull(2), null, maybe(3), maybe(4), on(5), on(6), int(7), maybe(8), id(1)))
            "fallback" -> return name(store.openFallback(id(1), on(2), maybe(3)))
            "select" -> store.select(id(1), int(2), on(3))
            "close" -> store.close(list(a[1]))
            "discard" -> store.discard(id(1), on(2))
            "closeAll" -> store.closeAllTabs(id(1), on(2), maybe(3))
            "closeOthers" -> return names(store.closeOtherTabs(id(1), if (a[2] == "all") null else list(a[2])))
            "move" -> store.move(id(1), number(2))
            "moveAmong" -> store.move(id(1), number(2), list(a[3]))
            "pin" -> store.setPinned(on(2), id(1))
            "page" -> store.updatePage(id(1), orNull(2), orNull(3))
            "thumb" -> store.setThumbnail(if (number(2) == 0) null else TabThumbnail("x", number(2)), id(1))
            "split" -> store.split(id(1), maybe(2))
            "closePane" -> store.closePane(number(1), id(2), on(3))
            "focus" -> store.focusPane(number(1), id(2))
            "swapPanes" -> store.swapPanes(id(1))
            "separate" -> store.separate(id(1), id(2))
            "pair" -> return store.pair(id(1), id(2), number(3), id(4), on(5)).toString()
            "swapSplit" -> store.swapSplit(id(1), id(2))
            "moveSplit" -> store.moveSplit(id(1), id(2), number(3), list(a[4]))
            "addWindow" -> store.addWindow(id(1))
            "merge" -> store.mergeWindow(id(1), id(2))
            "closeWindow" -> store.closeWindow(id(1))
            "addProfile" -> return name(store.addProfile(words(1)))
            "rename" -> return store.renameProfile(id(1), words(2)).toString()
            "remote" -> return store.applyRemoteProfiles(listOf(Profile(id(1), words(2)))).toString()
            "deleteProfile" -> return names(store.deleteProfile(id(1)))
            "reopenLast" -> return names(store.reopenLastClosed(maybe(1), maybe(2)))
            "reopen" -> return names(store.reopenClosed((store.recentlyClosed.getOrNull(number(1)) ?: return "none").id, maybe(2), maybe(3), on(4)))
            "clearClosed" -> store.clearRecentlyClosed()
            "archive" -> return names(finished { store.archiveIdle(setting(a[1]), number(2)) })
            "idleEmpty" -> return names(store.closeIdleEmptyTabs(setting(a[1])))
            "notice" -> return store.takeArchiveNotice(id(1)).toString()
            "restore" -> {
                val entry = archived.getOrNull(number(1)) ?: return "none"
                return name(store.restoreArchived(entry, int(2)?.let { clock - it.seconds }, maybe(3), on(4)))
            }
            "deleteArchived" -> store.deleteArchived(list(a[1]))
            "prune" -> store.pruneArchive()
            "clearArchive" -> store.clearArchive()
            "forgetOpener" -> store.forgetOpener(id(1))
            "markFallback" -> store.markFallback(id(1))
            "endFallback" -> store.endFallback(id(1))
            "flag" -> flags.getValue(a[1]).let { if (on(3)) it += id(2) else it -= id(2) }
            "relaunch" -> relaunch(number(1), on(2), number(3))
            "others" -> {
                val entry = store.entry(id(1))
                return "${names(store.otherTabs(id(1)))} ${names(store.tabsKept(id(1)))} ${names(entry?.tabIDs.orEmpty())} ${name(entry?.focusedTabID)}"
            }
            "read" -> return listOf(false, true).joinToString(" ") { hidden ->
                "${names(store.tabs(id(1), hidden, maybe(2)).map { it.id })} " +
                    "${store.entries(id(1), hidden, maybe(2)).joinToString("+") { names(it.tabIDs) }} " +
                    "${name(store.loneFallback(id(1), hidden, maybe(2)))} ${store.userTabCount(id(1), hidden, maybe(2))}"
            }
            else -> error(line)
        }
        return "."
    }

    /** Another store from the saved session, as a relaunch makes it, with one part of the session damaged. */
    private fun relaunch(damage: Int, adopting: Boolean, number: Int) {
        val old = store
        // What is on disk, not what the store says now.
        val saved = saved ?: old.session
        val first = saved.windows[0]
        fun with(window: WindowSession) = saved.copy(windows = saved.windows.replacing(0, window))
        val session = when (damage) {
            1 -> with(first.copy(tabIDs = first.tabIDs + first.tabIDs.take(2)))
            2 -> with(first.copy(panes = first.tabIDs.firstOrNull()?.let { listOf(it, it) } ?: first.panes, focusedPane = 1))
            3 -> with(first.copy(panes = first.tabIDs.lastOrNull()?.let { listOf(null, it) } ?: first.panes, focusedPane = 0))
            4 -> with(first.copy(tabIDs = first.tabIDs.drop(2)))
            5 -> with(first.copy(focusedPane = 7, profileID = need(id("z99"))))
            6 -> with(first.copy(tabIDs = first.tabIDs.reversed(), panes = emptyList()))
            7 -> with(first.copy(splits = first.splits + first.splits + TabSplit(need(id("s${number + 500}")), first.tabIDs.take(2), 1) +
                TabSplit(need(id("s${number + 600}")), first.tabIDs.takeLast(3))))
            8 -> saved.copy(windows = saved.windows + first)
            9 -> saved.copy(windows = emptyList())
            10 -> saved.copy(profiles = saved.profiles.reversed())
            11 -> saved.copy(profiles = saved.profiles.dropLast(1))
            // A private tab where none belongs: among the tabs, in a list, on screen, in a split and as an opener.
            12 -> {
                val secret = TabEntry(need(id("s${number + 700}")), "https://secret.example/", "Secret", isPrivate = true, createdAt = clock)
                val child = TabEntry(need(id("s${number + 800}")), "https://child.example/", "Child", openerID = secret.id, createdAt = clock)
                with(first.copy(tabIDs = listOf(secret.id) + first.tabIDs + child.id, panes = listOf(secret.id), focusedPane = 0,
                    splits = first.splits + TabSplit(need(id("s${number + 900}")), listOf(secret.id, child.id)))).copy(tabs = saved.tabs + secret + child)
            }
            else -> saved
        }
        store = newStore(session)
        if (!adopting) return
        for (window in old.windows) store.adoptPrivateTabs(window.id, old, store.windows[0].id)
        store.keepEmptyHalves(old)
    }
}
