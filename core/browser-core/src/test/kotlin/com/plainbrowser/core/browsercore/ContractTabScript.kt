package com.plainbrowser.core.browsercore

import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals

/**
 * One object of a rules file, read strictly: a member that is missing or of another kind is an error, and so is one that nobody read
 * ([finished]). So a file that grows is noticed and never passes half read.
 */
internal class Given(value: Any?) {
    private val members = (value as Map<*, *>).mapKeys { it.key as String }
    private val read = HashSet<String>()

    /** What nobody read yet. */
    val rest: Map<String, Any?> get() = members - read

    fun any(name: String): Any? {
        check(name in members) { "\"$name\" is missing" }
        read += name
        return members[name]
    }

    fun text(name: String) = any(name) as String
    fun maybeText(name: String) = any(name) as String?
    fun on(name: String) = any(name) as Boolean
    fun number(name: String) = need(maybeNumber(name))
    fun maybeNumber(name: String) = (any(name) as JsonNumber?)?.let { Math.toIntExact(need(it.whole)) }
    fun texts(name: String) = need(maybeTexts(name))
    fun maybeTexts(name: String) = (any(name) as List<*>?)?.map { it as String }
    fun maybeEach(name: String) = (any(name) as List<*>).map { it as String? }
    fun <T> each(name: String, make: (Given) -> T): List<T> = (any(name) as List<*>).map { item -> Given(item).let { finished(it, make(it)) } }

    companion object {
        fun <T> finished(given: Given, made: T): T {
            check(given.rest.isEmpty()) { "unknown members: ${given.rest}" }
            return made
        }
    }
}

/**
 * One script of `tab-rules.json` on a [TabStore] (docs/development.md, "tab-rules.json"; Swift: `PlainContractTabScript.swift`). Everything has
 * a name. The ids the store makes get theirs in the order in which they are first read: in the answer, then in `after`, then in `sent`.
 */
internal class ScriptRunner {
    /** What went to persistence, in order: a [TabChange], or [FLUSH] when the store waited for it. */
    private class Recorder : TabPersistence {
        val items = ArrayList<Any>()
        override fun enqueue(changes: List<TabChange>, ended: Set<TabID>) {
            for (change in changes) items += change
        }
        override suspend fun flush() {
            items += FLUSH
        }
    }

    private val clock = TestClock()
    private val start = clock.now
    private var recorder = Recorder()
    private var store = TabStore()
    /** The store before the last launch that kept it. */
    private var early: TabStore? = null
    /** The session that went to persistence last, or the one of the launch: the only thing a new start has. */
    private var saved = TabSession.empty
    /** Every tab that `after` had since the last start. */
    private val seen = HashSet<TabID>()
    private val names = hashMapOf(Profile.defaultID to "personal")
    private val ids = hashMapOf("personal" to Profile.defaultID)
    private val counts = HashMap<String, Int>()
    private var inUse = emptySet<TabID>()
    private var waiting = emptySet<TabID>()
    private var holding = emptySet<TabID>()

    /** Does the call of [step] and compares its answer, all that was sent and the whole store. */
    fun run(step: Map<String, Any?>) {
        val given = Given(step)
        val what = given.text("do")
        val recorderBefore = recorder
        val sentBefore = recorder.items.size
        val answer = if (what == "ask") "answers" to ask() else "answer" to call(what, given)
        seen += open()
        val after = state()
        val new = if (recorder === recorderBefore) recorder.items.drop(sentBefore) else recorder.items
        val sent = new.map(::sent)
        new.filterIsInstance<TabChange.Session>().lastOrNull()?.let { saved = it.session }
        // What the call was not given is the answer, `sent` and `after`: one member more or less is a difference too.
        val mine = mapOf(answer, "sent" to sent, "after" to after)
        assertEquals(lines(given.rest), lines(mine))
        assertEquals(given.rest, mine)
    }

    private fun lines(result: Map<String, Any?>) = result.toSortedMap().entries.joinToString("\n") { (name, value) ->
        "$name: " + ((value as? List<*>)?.joinToString("") { "\n  $it" } ?: value)
    }

    // Names

    private fun know(name: String, id: UUID): UUID {
        check(ids.getOrPut(name) { id } == id && names.getOrPut(id) { name } == name) { "$name is the name of something else" }
        return id
    }

    private fun id(name: String): UUID = ids[name] ?: know(name, UUID.nameUUIDFromBytes(name.toByteArray()))

    private fun name(id: UUID, kind: String): String = names[id] ?: run {
        val number = (counts[kind] ?: 0) + 1
        counts[kind] = number
        "$kind$number".also { know(it, id) }
    }

    private fun tab(id: UUID?) = if (id == null) "-" else name(id, "new")
    private fun window(id: UUID) = name(id, "w-new")
    private fun split(id: UUID) = name(id, "s")
    private fun batch(id: UUID) = name(id, "c")
    private fun profile(id: UUID) = name(id, "p-new")
    private fun list(ids: List<UUID>) = ids.joinToString(" ", "[", "]", transform = ::tab)
    private fun yes(holds: Boolean) = if (holds) "yes" else "no"
    private fun url(host: String?) = host?.let { "https://$it.example/" }
    private fun picture(tab: String, revision: Int?) = revision?.let { TabThumbnail("$tab.jpg", it) }

    private fun seconds(date: Instant): String {
        val whole = (date - start).inWholeSeconds
        check(start + whole.seconds == date) { "$date is no whole second" }
        return whole.toString()
    }

    // The store as text

    private fun open() = store.windows.flatMap { it.tabIDs + it.privateTabIDs }

    private fun text(s: TabSplit) = "${split(s.id)}(${s.tabs.joinToString("+", transform = ::tab)} focus ${s.focused})"

    private fun line(
        id: WindowID, owner: ProfileID, panes: List<TabID?>, focus: Int, tabs: List<TabID>, private: List<TabID>?, splits: List<TabSplit>,
    ): String {
        val head = "window ${window(id)}: profile ${profile(owner)}, panes [${panes.joinToString(" ", transform = ::tab)}] focus $focus, " +
            "tabs ${list(tabs)}" + (private?.let { ", private ${list(it)}" } ?: "")
        val order = tabs + private.orEmpty()
        return "$head, splits [${splits.sortedBy { order.indexOf(it.tabs.first()) }.joinToString(" ", transform = ::text)}]"
    }

    private fun line(t: TabEntry) =
        "tab ${tab(t.id)}: url ${t.url ?: "-"}, title ${t.title ?: "-"}, opener ${tab(t.openerID)}, profile ${profile(t.profileID)}, " +
            "made ${seconds(t.createdAt)}, seen ${seconds(t.lastActiveAt)}" +
            (t.thumbnail?.let { ", picture ${it.fileName} ${it.revision}" } ?: "") +
            (if (t.isPinned) ", pinned" else "") + (if (t.isPrivate) ", private" else "")

    private fun lines(b: ClosedTabBatch): List<String> {
        val places = "closed ${batch(b.id)} at ${seconds(b.closedAt)}: " + b.tabs.joinToString("; ") { c ->
            "${tab(c.entry.id)} in ${window(c.windowID)} place ${c.index} after ${tab(c.previousTabID)} pane ${c.pane ?: "-"}" +
                (if (c.wasFocused) " focused" else "") +
                (c.splitID?.let { " split ${split(it)} side ${c.splitSide ?: "-"}" + if (c.splitFocused) " its focus" else "" } ?: "")
        }
        return listOf(places) + b.tabs.map { "closed ${line(it.entry)}" }
    }

    private fun line(profiles: List<Profile>) = "profiles: " + profiles.joinToString(", ") { "${profile(it.id)} \"${it.name}\"" }

    private fun lines(s: TabSession) =
        s.windows.map { line(it.id, it.profileID, it.panes, it.focusedPane, it.tabIDs, null, it.splits) } + s.tabs.map(::line) +
            s.recentlyClosed.flatMap(::lines) + line(s.profiles)

    private fun state(): List<String> {
        val open = open()
        expect(open.toSet() == store.tabs.keys && open.size == store.tabs.size, "a tab is in no list, or in two")
        val lines = ArrayList<String>()
        store.windows.mapTo(lines) { line(it.id, it.profileID, it.panes, it.focusedPane, it.tabIDs, it.privateTabIDs, it.splits) }
        open.mapTo(lines) { id ->
            line(store.tabs.getValue(id)) + (if (id in store.fallbackTabIDs) ", fallback" else "") +
                (if (id in store.emptyHalfTabIDs) ", empty half" else "")
        }
        store.recentlyClosed.flatMapTo(lines, ::lines)
        lines += line(store.profiles)
        fun sorted(ids: Set<ProfileID>) = ids.map(::profile).sorted().joinToString(" ", "[", "]")
        val notices = store.unannouncedArchived.map { "${profile(it.key)} ${it.value}" }.sorted().joinToString(", ")
        lines += "besides: tabs held ${store.tabs.size}, archive revision ${store.archiveRevision}, to announce [$notices], " +
            "named ${sorted(store.namedProfileIDs)}, deleted ${sorted(store.deletedProfileIDs)}"
        return lines
    }

    private fun sent(item: Any): Any = when (item) {
        FLUSH -> FLUSH
        is TabChange.Session -> mapOf("session" to lines(item.session))
        is TabChange.Archive -> mapOf("archive" to item.tabs.map(::line), "at" to seconds(item.at))
        is TabChange.Unarchive -> "unarchive ${list(item.ids)}"
        is TabChange.DeleteArchived -> "delete archived ${item.ids?.let(::list) ?: "all"}"
        is TabChange.PruneArchive -> "prune archive before ${seconds(item.archivedBefore)}"
        is TabChange.DeleteProfile -> "delete profile ${profile(item.id)}"
        else -> error("an unknown change: $item")
    }

    // The questions

    private fun ask(): List<String> {
        val nobody = id("nobody")
        val windows = store.windows.map { it.id } + nobody
        val here = open()
        val profiles = store.profiles.map { it.id } + nobody
        fun batches(p: ProfileID) = (store.recentlyClosed.map { it.id } + nobody).filter { store.closedBatch(it, p) }
        val answers = ArrayList<String>()
        for (w in windows) {
            answers += "window ${window(w)}: there ${yes(store.window(w) != null)}, profile ${profile(store.profileID(w))}, " +
                "selected ${tab(store.selectedTabID(w))}"
            for (private in listOf(false, true)) {
                for (p in listOf(null) + (if (private) listOf(nobody) else profiles)) {
                    val tabs = store.tabs(w, private, p).map { it.id }
                    // Android's own short way to the same number.
                    assertEquals(tabs.size, store.tabCount(w, private, p))
                    answers += "in ${window(w)}, ${if (private) "private" else "regular"}, ${p?.let(::profile) ?: "no profile"}: " +
                        "tabs ${list(tabs)}, entries [${store.entries(w, private, p).joinToString(" ", transform = ::text)}], " +
                        "lone fallback ${tab(store.loneFallback(w, private, p))}, tabs of the user ${store.userTabCount(w, private, p)}"
                }
            }
        }
        for (t in here + nobody) {
            answers += "tab ${tab(t)}: window ${store.windowID(t)?.let(::window) ?: "-"}, entry ${text(store.entry(t))}, " +
                "fallback ${yes(store.isFallback(t))}, close others keeps ${list(store.tabsKept(t))} and closes ${list(store.otherTabs(t))}, " +
                "beside the one shown in " + windows.joinToString(", ") { "${window(it)} ${yes(store.canPairWithShown(t, it))}" }
        }
        answers += "gone " + (seen - here.toSet()).sortedBy(::tab).joinToString(", ") { t ->
            "${tab(t)} window ${store.windowID(t)?.let(::window) ?: "-"} fallback ${yes(store.isFallback(t))}"
        }
        for (p in profiles) {
            answers += "profile ${profile(p)}: name ${store.profile(p)?.name ?: "-"}, " +
                "last closed ${store.lastClosedBatch(p)?.let { batch(it.id) } ?: "-"}, " +
                "has tabs in [${batches(p).joinToString(" ", transform = ::batch)}]"
        }
        for (name in listOf("Personal", " p\u00e9rsonal ", "WORK", "Nobody", " \n")) {
            answers += "name \"$name\": taken ${yes(store.isProfileNameTaken(name))}, " +
                "besides personal ${yes(store.isProfileNameTaken(name, Profile.defaultID))}"
        }
        val visible = store.visibleTabIDs
        expect(here.containsAll(visible), "a tab on screen is in no list")
        answers += "visible ${list(here.filter { it in visible })}, one more profile ${yes(store.canAddProfile)}"
        return answers
    }

    private fun text(entry: WindowEntry?) = when (entry) {
        null -> "-"
        is WindowEntry.Tab -> tab(entry.id)
        is WindowEntry.Split -> text(entry.split)
    }

    // The calls

    private fun begin(session: TabSession) {
        saved = session
        recorder = Recorder()
        seen.clear()
        store = TabStore(session, recorder, now = { clock.now })
        store.isTabInUse = { it in inUse }
        store.isLoadWaiting = { it in waiting }
        store.holdsContent = { it in holding }
    }

    private fun profiles(given: Given) = given.each("profiles") {
        Profile(know(it.text("profile"), UUID.fromString(it.text("id"))), it.text("name"))
    }

    private fun entry(t: Given): TabEntry {
        val name = t.text("tab")
        val seen = start - t.number("seen_before").seconds
        return TabEntry(
            id = id(name), url = url(t.maybeText("url")), title = t.maybeText("title"), openerID = t.maybeText("opener")?.let(::id),
            isPinned = t.on("pinned"), isPrivate = t.on("private"), profileID = id(t.text("profile")), createdAt = seen, lastActiveAt = seen,
            thumbnail = picture(name, t.maybeNumber("picture")),
        )
    }

    /** A saved split comes from its text: only there the focus can be a number that is neither half. */
    private fun savedSplit(s: Given): TabSplit {
        val tabs = s.texts("tabs").joinToString(",") { "\"${id(it).iosText}\"" }
        val text = """[{"id":"${id(s.text("split")).iosText}","tabs":[$tabs],"focused":${s.number("focused")}}]"""
        return SplitsJson.decode(text).single()
    }

    private fun session(given: Given): TabSession {
        // First, because only profiles bring their real ids.
        val profiles = profiles(given)
        return TabSession(
            windows = given.each("windows") { w ->
                WindowSession(
                    id = id(w.text("window")), tabIDs = w.texts("tabs").map(::id), panes = w.maybeEach("panes").map { it?.let(::id) },
                    focusedPane = w.number("focused"), profileID = id(w.text("profile")), splits = w.each("splits", ::savedSplit),
                )
            },
            tabs = given.each("tabs", ::entry),
            recentlyClosed = given.each("closed") { b ->
                ClosedTabBatch(id(b.text("closed")), start - b.number("closed_before").seconds, b.each("tabs", ::closedTab))
            },
            profiles = profiles,
        )
    }

    private fun closedTab(c: Given) = ClosedTab(
        entry = Given(c.any("entry")).let { Given.finished(it, entry(it)) }, windowID = id(c.text("window")), index = c.number("place"),
        previousTabID = c.maybeText("after")?.let(::id), pane = c.maybeNumber("pane"), wasFocused = c.on("focused"),
        splitID = c.maybeText("split")?.let(::id), splitSide = c.maybeNumber("side"), splitFocused = c.on("split_focused"),
    )

    /** Does the call [what] and gives its answer as text; null when it answers nothing. */
    private fun call(what: String, given: Given): String? {
        fun one(name: String) = id(given.text(name))
        fun maybe(name: String) = given.maybeText(name)?.let(::id)
        fun ids(name: String) = given.texts(name).map(::id)
        fun maybeIDs(name: String) = given.maybeTexts(name)?.map(::id)
        fun idle() = given.text("idle_for").let { name -> ArchiveAfter.entries.single { it.name.replaceFirstChar(Char::lowercase) == name } }
        /** A place below zero is written as text. */
        fun place() = when (val to = given.any("to")) {
            is String -> to.toInt().also { check(it < 0) }
            else -> given.number("to")
        }
        when (what) {
            "launch" -> {
                val session = session(given)
                if (given.on("keeps_early")) early = store
                begin(session)
            }
            "relaunch" -> begin(saved)
            "wait" -> clock.advance(given.number("seconds"))
            "engine" -> {
                inUse = ids("in_use").toSet()
                waiting = ids("waiting").toSet()
                holding = ids("holding").toSet()
            }
            "open" -> return tab(store.open(
                url(given.maybeText("url")), title = given.maybeText("title"), window = maybe("window"), opener = maybe("opener"),
                inBackground = given.on("background"), isPrivate = given.on("private"), pane = given.maybeNumber("pane"),
                profile = maybe("profile"), id = one("tab"),
            ))
            "open_fallback" -> return tab(store.openFallback(one("window"), given.on("private"), maybe("profile")))
            "mark_fallback" -> store.markFallback(one("tab"))
            "end_fallback" -> store.endFallback(one("tab"))
            "forget_opener" -> store.forgetOpener(one("tab"))
            "select" -> store.select(one("tab"), given.maybeNumber("pane"), given.on("picking_profile"))
            "close" -> ids("tabs").let { if (it.size == 1) store.close(it[0]) else store.close(it) }
            "discard" -> store.discard(one("tab"), given.on("refill"))
            "close_all" -> store.closeAllTabs(one("window"), given.on("private"), maybe("profile"))
            "close_others" -> return list(store.closeOtherTabs(one("tab"), maybeIDs("confirmed")))
            "move" -> {
                val among = maybeIDs("among")
                if (among == null) store.move(one("tab"), place()) else store.move(one("tab"), place(), among)
            }
            "pin" -> store.setPinned(given.on("on"), one("tab"))
            "page" -> store.updatePage(one("tab"), url(given.maybeText("url")), given.maybeText("title"))
            "set_thumbnail" -> store.setThumbnail(picture(given.text("tab"), given.maybeNumber("picture")), one("tab"))
            "split" -> store.split(one("window"), maybe("tab"))
            "close_pane" -> store.closePane(given.number("pane"), one("window"), given.on("touching"))
            "focus_pane" -> store.focusPane(given.number("pane"), one("window"))
            "swap_panes" -> store.swapPanes(one("window"))
            "separate" -> store.separate(one("split"), one("window"))
            "swap_split" -> store.swapSplit(one("split"), one("window"))
            "move_split" -> store.moveSplit(one("split"), one("window"), place(), ids("among"))
            "pair" -> return store.pair(one("left"), one("right"), given.number("focused"), one("window"), given.on("show"), one("split"))
                .toString()
            "add_window" -> return window(store.addWindow(one("window")))
            "close_window" -> store.closeWindow(one("window"))
            "merge_window" -> store.mergeWindow(one("window"), one("into"))
            "reopen_last" -> return list(store.reopenLastClosed(maybe("profile"), maybe("window")))
            "reopen" -> return list(store.reopenClosed(one("closed"), maybe("fallback_window"), maybe("profile"), given.on("background")))
            "clear_closed" -> store.clearRecentlyClosed()
            "archive_idle" -> return list(finished { store.archiveIdle(idle(), given.maybeNumber("room") ?: Int.MAX_VALUE) })
            "close_idle_empty" -> return list(store.closeIdleEmptyTabs(idle()))
            "take_archive_notice" -> return store.takeArchiveNotice(one("profile")).toString()
            "restore_archived" -> {
                // What an archived tab may hold and its restored one may not: an opener and a pin.
                val name = given.text("tab")
                val entry = TabEntry(
                    id = id(name), url = url(given.text("url")), title = given.maybeText("title"), openerID = id("t1"), isPinned = true,
                    profileID = one("profile"), createdAt = start - 50.seconds, thumbnail = picture(name, given.maybeNumber("picture")),
                )
                val at = given.maybeNumber("archived_at")?.let { start + it.seconds }
                return store.restoreArchived(entry, at, maybe("window"), given.on("background"))?.let(::tab)
            }
            "delete_archived" -> store.deleteArchived(ids("tabs"))
            "prune_archive" -> store.pruneArchive()
            "clear_archive" -> store.clearArchive()
            "add_profile" -> return store.addProfile(given.text("name"))?.let(::profile)
            "rename_profile" -> return store.renameProfile(one("profile"), given.text("name")).toString()
            "delete_profile" -> return list(store.deleteProfile(one("profile")))
            "remote_profiles" -> return store.applyRemoteProfiles(profiles(given)).toString()
            "restore_private" -> store.restorePrivateTabs(given.each("tabs", ::entry), one("window"))
            "adopt_private" -> {
                val homes = given.each("homes") { id(it.text("tab")) to id(it.text("window")) }.toMap()
                store.adoptPrivateTabs(one("early_window"), need(early), one("window"), homes)
            }
            "keep_empty_halves" -> store.keepEmptyHalves(need(early))
            "save" -> store.save()
            "flush" -> finished { store.flush() }
            else -> error("an unknown call: $what")
        }
        return null
    }

    private companion object {
        const val FLUSH = "flush"
    }
}
