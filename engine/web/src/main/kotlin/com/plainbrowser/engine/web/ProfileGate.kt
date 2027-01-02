package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.privateProfilesPerProcess
import com.plainbrowser.core.browsercore.profileMarkRenewal
import com.plainbrowser.core.browsercore.profileSearchAtOnce
import com.plainbrowser.core.browsercore.profileSearchLimit
import com.plainbrowser.core.browsercore.profileSearchMost
import com.plainbrowser.core.browsercore.profileWaitLimit
import com.plainbrowser.core.browsercore.profileWipeRetry
import com.plainbrowser.core.browsercore.profileWipeTimeout
import com.plainbrowser.core.browsercore.uuidOrNull
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

/**
 * The one way to a profile of the engine (docs/plan/02, 2.5). A profile is known by the mark in it, never by its name, and a new name is never taken for empty: its mark is read,
 * then it is wiped, and only then a page may load in it. Main thread.
 */
class ProfileGate internal constructor(
    private val engine: EngineProfiles, private val scope: CoroutineScope, private val notes: ProfileNotes, private val isIsolated: Boolean, private val clock: TimeSource,
    private val disk: CoroutineDispatcher, private val limit: Duration = FixedChoices.profileWaitLimit, private val viewLimit: Duration = FixedChoices.profileWipeTimeout, private val mostPrivate: Int = FixedChoices.privateProfilesPerProcess, private val date: () -> Long = System::currentTimeMillis,
) {
    /**
     * @param scope of the main thread, and as long as the process
     * @param folder for the note, which no backup may hold: the engine's folders are in none either
     * @param isIsolated an isolated run of a test: without a note its store is empty, and what the run before left with the engine is nobody's
     */
    constructor(engine: EngineProfiles, scope: CoroutineScope, folder: () -> File, isIsolated: Boolean = false, disk: CoroutineDispatcher = Dispatchers.IO, mostPrivate: Int = FixedChoices.privateProfilesPerProcess) :
        this(engine, scope, ProfileNoteFile(folder), isIsolated, TimeSource.Monotonic, disk, mostPrivate = mostPrivate)

    private var note = ProfileNote()

    /** The regular profiles that there are. */
    private var ids = emptyList<ProfileID>()

    /** Else what is known here may be less than what is there. */
    private var isSettled = false

    /** The note as [open] read it. */
    private var early: NoteRead? = null

    /** The counts of the marks that the note was made from in this pass. Null: it was read. A search has a bound, so a mark that comes up after it may still be its person's latest. */
    private var counted: Map<ProfileID, Int>? = null
    private val turns = Mutex()

    /** Somebody waits for a profile, or for the end of one. */
    internal val isBusy get() = turns.isLocked

    /** Once nobody is at work here any more. */
    internal fun whenFree(act: () -> Unit) { scope.launch { turns.withLock { }; act() } }

    /** Of these profiles, which are in use. An engine that does not answer holds nobody up for long. False: one of them did not answer. */
    internal suspend fun write(names: Collection<String>): Boolean = names.map { name -> withTimeoutOrNull(FixedChoices.profileWipeRetry) { engine.make(name).write(); true } }.all { it == true }

    /** What the engine did not delete. It was loaded in this process, and stays so. */
    private val kept = HashSet<String>()

    /** Until then the engine may answer. */
    private var end: TimeMark = clock.markNow()

    /** Once in a process, and before the engine starts in it: [start] is what starts it. */
    fun open(start: () -> Unit) { scope.launch { open(); start() } }

    /**
     * Reads the note before the engine starts. Without one, or when it names a private session and not all of its profiles are listed, the settings that name sites go first ([EngineProfiles.forgetSites]):
     * no profile that may be a private one keeps a site. The first start of all and an update from a Plain without the note look the same, and both write one.
     */
    internal suspend fun open() {
        val read = withContext(disk) { notes.read() }
        early = read
        val known = (read as? NoteRead.Found)?.note
        if (known == null || known.thrown.isNotEmpty()) engine.forgetSites(listed = known?.run { thrown + regular.values.map { it.name } })
    }

    /** Every regular profile in its place, the engine's name for each. Null: this one cannot be used, and nothing of it is touched. */
    fun settle(ids: List<ProfileID>, done: (Map<ProfileID, String>?) -> Unit) { scope.launch { done(settle(ids)) } }

    internal suspend fun settle(ids: List<ProfileID>): Map<ProfileID, String>? = orNull {
        this.ids = ids
        before = engine.names().size
        val read = early ?: withContext(disk) { notes.read() }
        early = null
        when {
            read is NoteRead.Found -> note = read.note
            // Above every name of the run before, so that none of them is this one's.
            isIsolated && read is NoteRead.Missing -> note = ProfileNote(asked = highest())
            else -> rebuild(isMissing = read is NoteRead.Missing)
        }
        // A name that both the note and the list have is right without its mark. For every other one the mark decides.
        val listed = engine.names()
        // The number of such a name says nothing of the way to it. So the next starts go as far as any search does.
        val strays = note.thrown.filterTo(HashSet()) { it.startsWith(REGULAR) && it !in listed }
        if (strays.isNotEmpty()) write(note.copy(asked = note.asked + 1, thrown = note.thrown - strays + farthest(note.asked + 1)))
        lost = lostAmong(listed)
        val missing = note.regular.filterValues { it.name !in listed }.toMutableMap()
        if (missing.isNotEmpty()) find(missing)
        for (id in ids) if (note.regular[id] == null || id in missing) {
            begin(id, missing)
            if (isFirstStart && hasComeUp) isFirstStart = false.also { lookFurther() }
        }
        isSettled = true
        counted = null
        ids.associateWith { note.regular.getValue(it).name }
    }

    /** [id] turns to a new profile, whose name in the engine this is. The note says in the same write that the one before is over: [wipeOver] empties it, and the next start deletes it. Null: it stays as it was. */
    suspend fun turn(id: ProfileID): String? = orNull {
        if (!isSettled) throw Unusable()
        begin(id)
        note.regular.getValue(id).name
    }

    /** False too when nobody knows. */
    internal fun isMadeSince(id: ProfileID, time: Long) = note.regular[id]?.made?.let { it >= time } == true

    /**
     * Empties every profile that [turn] left behind, in this run or an earlier one. No view may be in one of them any more. False: something is left, and the note names it still.
     *
     * One that the engine's list has lost is looked for by its mark. One that no search reaches is named no more: a page loads only in a profile that was wiped first.
     */
    suspend fun wipeOver(): Boolean = orNull {
        if (!isSettled) throw Unusable()
        var isDone = true
        suspend fun wipe(mark: String, name: String) {
            if (inTime { engine.make(name).wipe() }) write(note.copy(over = note.over - mark)) else isDone = false
            end = clock.markNow() + limit
        }
        val listed = engine.names()
        // What took its mark may have left the rest: one without any is wiped too, and so is one with a later mark of the same person's. Under another's the name says nothing.
        val (there, away) = note.over.toList().partition { (mark, name) -> name in listed && inTime { engine.make(name).marks() }.all { parts(it)?.first == parts(mark)?.first } }
        for ((mark, name) in there) wipe(mark, name)
        if (away.isNotEmpty()) {
            val left = away.mapTo(HashSet()) { it.first }
            suspend fun look(names: List<String>) {
                for ((name, marks) in marks(names)) {
                    val mark = marks.firstOrNull { it in left }
                    // Whoever is loaded on the way is its person's, and the note has to say so: the next start deletes those that it does not name.
                    if (mark == null) { val _ = ownerOf(marks, name) } else {
                        left -= mark
                        // A wipe that fails may take the mark along, and then only the name leads to it.
                        write(note.copy(over = note.over + (mark to name)))
                        wipe(mark, name)
                    }
                }
            }
            // The search of this start may have come by it, and then it has a name of that one.
            val used = note.regular.values.mapTo(HashSet()) { it.name }
            val (privates, others) = ours().filter { it !in used && !it.startsWith(PRIVATE + launch) }.partition { it.startsWith(PRIVATE) }
            suspend fun lookAt(names: List<String>) { for (some in names.chunked(FixedChoices.profileSearchAtOnce)) if (left.isNotEmpty()) look(some) }
            lookAt(others)
            if (left.isNotEmpty()) write(note.copy(asked = note.asked + 1))
            val isWhole = search(note.asked, { left.isEmpty() }, ::look)
            // What is loaded cannot be deleted in this run, so these come last.
            lookAt(privates)
            if (left.isNotEmpty()) if (isWhole) write(note.copy(over = note.over - left)) else isDone = false
        }
        isDone
    } ?: false

    /** One after the other. Null when a disk that is full or an engine that does not answer ended it. */
    private suspend fun <T : Any> orNull(act: suspend () -> T): T? = turns.withLock {
        end = clock.markNow() + limit
        try { act() } catch (_: IOException) { null } catch (_: Unusable) { null }
    }

    /** One limit for all that is asked of the engine in one turn. What is written to the disk is never cut off: the note and what is known here would no longer be the same. */
    private suspend fun <T> inTime(act: suspend CoroutineScope.() -> T): T = (withTimeoutOrNull(-end.elapsedNow()) { Answer(act()) } ?: throw Unusable()).value

    private class Answer<T>(val value: T)

    /** Those that are missing or old ([FixedChoices.profileMarkRenewal]). An ordinary start writes none. */
    fun renewMarks(): Job = scope.launch {
        // A clear may wait for its turn.
        if (isSettled) turns.withLock { val _ = withTimeoutOrNull(FixedChoices.profileWipeRetry) { for (id in ids) note.regular.getValue(id).run { renew(engine.make(name), mark) } } }
    }

    /** The one that the note knows it by, and the latest. */
    private suspend fun renew(profile: EngineProfile, mark: String) {
        for (one in setOfNotNull(mark, latest(profile.marks()))) {
            val now = date()
            // One place is enough. Less than nothing: the clock was ahead when it was written there.
            val isYoung = profile.markSince(one).any { now - it in 0..FixedChoices.profileMarkRenewal.inWholeMilliseconds }
            if (!isYoung) { val _ = profile.putMark(one) }
        }
    }

    // --- Private sessions ---

    /** In each private name: no other start has it, so none is ever made twice. */
    private val launch = UUID.randomUUID().run { "%016x".format(mostSignificantBits xor leastSignificantBits) }
    private var sessions = 0

    /** The names that the engine had at the start of this run, and how many it has deleted since. */
    private var before = 0
    private var deleted = 0

    /** How many profiles this run has made. [lostAmong] counts by it, so what was deleted since still counts. */
    private val made get() = engine.names().size + deleted - before

    /** Numbered by [made], so that a later start knows the way to a session that is not listed ([nextTo]). */
    private fun nextName() = "$PRIVATE$launch-${made + 1}"

    /** The profile of one private session. */
    internal class Private(val name: String, internal val profile: EngineProfile)

    internal fun beginPrivate(done: (Private?) -> Unit) { scope.launch { done(beginPrivate()) } }

    /** Empty, and no page was ever in it. Null: there is none. Nobody may take another one in its place, neither a regular one nor that of a session before. */
    internal suspend fun beginPrivate(): Private? = orNull {
        if (!isSettled) throw Unusable()
        var failures = 0
        repeat(TRIES) {
            // Whatever becomes of it: the engine keeps it until the process ends.
            if (sessions + madeUp >= mostPrivate) throw Unusable()
            val name = nextName()
            write(note.copy(asked = note.asked + 1, thrown = note.thrown + name))
            sessions++
            val (profile, owner) = make(name)
            if (owner != null) return@repeat
            if (inTime { profile.wipe() }) return@orNull Private(name, profile)
            if (++failures > 1) throw Unusable()
            // The one that is tried after it has the whole time as well.
            end = clock.markNow() + limit
        }
        throw Unusable()
    }

    /** Its pages are closed. Nobody waits: a new session has a new profile, and what this one leaves goes at the next start. @param views what a view that is still there writes after the wipe takes another one */
    internal fun endPrivate(session: Private, views: List<Job> = emptyList()) {
        scope.launch {
            // Each wipe in a turn of its own, after the one in which the last view went, and never in the same one.
            yield()
            val areGone = withTimeoutOrNull(viewLimit) { views.joinAll(); true } == true
            yield()
            val _ = session.profile.wipe()
            if (areGone) return@launch
            views.joinAll()
            yield()
            val _ = session.profile.wipe()
        }
    }

    /**
     * The private sessions of before that the note names and that are not listed, and how many steps it is to each. The listed ones of the same run are no part of the way. What a search of this start made is
     * emptied as well: it may have come by one.
     */
    private var lost = emptyMap<String, Int>()

    /** Of each run with a session that is not listed, the last one that is. The way to the others is counted from it, so it goes after all of them. */
    private var ends = emptySet<String>()

    private fun lostAmong(listed: Set<String>): Map<String, Int> {
        fun lastOf(name: String) = listed.filter { it.startsWith(runOf(name)) }.maxByOrNull(::numberOf)
        val missing = note.thrown.filter { it !in listed }
        ends = missing.mapNotNullTo(HashSet(), ::lastOf)
        return missing.associateWith { numberOf(it) - (lastOf(it)?.let(::numberOf) ?: 0) }
    }

    private fun runOf(name: String) = name.dropLastWhile { it.isDigit() }
    private fun digitsOf(name: String) = name.takeLastWhile { it.isDigit() }.toIntOrNull() ?: 0

    /** A search may take two names before its first: that of the look at the first profile, and that of the profile that came up. */
    private fun numberOf(name: String) = digitsOf(name) + if (name.startsWith(SEARCH)) 2 else 0

    /** How many names this run has made on the way to sessions that are not listed. They stay loaded as sessions do, so both have one bound, and at least half of it is for sessions. */
    private var madeUp = 0
    private val mayMakeUp get() = sessions + madeUp < mostPrivate && madeUp < mostPrivate / 2

    /**
     * The next name on the way to [private], which is the last one itself. Each is numbered on in the run of that session, as if the run had gone on: when the bound ends the way, the next start sees in the
     * list how far it came ([lostAmong]).
     */
    private fun nextTo(private: String): String {
        val distance = lost.getValue(private)
        if (made + 1 >= distance) return private
        val number = digitsOf(private) - distance + made + 1
        return if (number > 0) "${runOf(private)}$number" else nextName()
    }

    /** The next one that a session of before may have left something in. */
    private fun nextPrivate(): String? {
        if (!isSettled) return null
        val names = engine.names()
        val alive = note.regular.values.mapTo(HashSet()) { it.name }
        fun isOver(name: String) = name !in alive && name !in kept && !name.startsWith(PRIVATE + launch) && (name in names || name in lost && mayMakeUp)
        val others = if (lost.isNotEmpty()) names.filter { it.startsWith(SEARCH) } else emptyList()
        val (last, first) = (names.filter { it.startsWith(PRIVATE) } + note.thrown + others).partition { it in ends }
        return (first + last).firstOrNull(::isOver)
    }

    /** Until then something private may lie on the disk that this run can take away. */
    internal val hasOldPrivate get() = nextPrivate() != null

    /** For one that cannot be deleted now, because this process has loaded it. It is emptied, and goes at the next start. One with a mark never was a private one, and is not touched. */
    private suspend fun empty(name: String) {
        val (profile, owner) = make(name)
        if (owner == null && inTime { profile.marks() }.isEmpty()) { val _ = inTime { profile.wipe() } }
    }

    /**
     * What the engine still has of a profile that is over, private ones first. One at a time: each holds the main thread. False when there is none left that can go in this process, and before [settle] came to
     * its end: until then nobody knows which profiles are in use.
     */
    fun deleteNext(): Boolean {
        val private = nextPrivate()
        if (private != null) {
            if (private !in engine.names()) {
                // The session itself last: the next start takes a listed name for found.
                val next = nextTo(private)
                madeUp++
                kept += next
                return true.also { inTurn { empty(next) } }
            }
            kept += private
            when {
                !deletes(private) -> inTurn { empty(private) }
                private in note.thrown -> inTurn { write(note.copy(thrown = note.thrown - private)) }
            }
            return true
        }
        if (!isSettled) return false
        val alive = note.regular.values.mapTo(HashSet()) { it.name }
        val name = ours().firstOrNull { !it.startsWith(PRIVATE) && it !in alive && it !in kept && (deletes(it) || !kept.add(it)) } ?: return false
        if (name in note.over.values) inTurn { write(note.copy(over = note.over.filterValues { it != name })) }
        return true
    }

    private fun deletes(name: String) = engine.delete(name).also { if (it) deleted++ }

    private fun inTurn(act: suspend () -> Unit) { scope.launch { val _ = orNull(act) } }

    private class Unusable : Exception()

    /** The file and what is known here change together, whoever waits for it. */
    private suspend fun write(changed: ProfileNote) = withContext(NonCancellable) {
        // A private name, or that of one that was over, whose profile has a regular one's mark is that person's now.
        val taken = changed.regular.values.mapTo(HashSet()) { it.name }
        val next = changed.copy(thrown = changed.thrown - taken, over = changed.over.filterValues { it !in taken })
        // The next start would take it for a damaged one.
        if (ProfileNote.of(next.text) == null) throw Unusable()
        withContext(disk) { notes.write(next) }
        note = next
    }

    private fun ours() = engine.names().filter { it.startsWith(REGULAR) || it.startsWith(SEARCH) || it.startsWith(PRIVATE) }

    private suspend fun put(id: ProfileID, entry: ProfileNote.Entry, over: ProfileNote.Entry? = null) =
        write(note.copy(regular = note.regular + (id to entry), over = note.over + listOfNotNull(over).associate { it.mark to it.name }))

    /** The profile with this name, made if it is unknown, and whose it is by its mark. For an owner the note then has this name, and nothing was wiped. */
    private suspend fun make(name: String): Pair<EngineProfile, ProfileID?> {
        val profile = engine.make(name)
        return profile to inTime { profile.marks() }.let { ownerOf(it, name) }
    }

    /** Neither a note nor a mark, so it is taken for the very first start. When a regular profile comes up all the same, it was none, and there may be more ([lookFurther]). */
    private var isFirstStart = false
    private var hasComeUp = false

    private suspend fun lookFurther() {
        write(note.copy(asked = note.asked + 1))
        val strangers = linkedSetOf(FIRST)
        search(note.asked) { names -> for ((name, marks) in marks(names)) if (ownerOf(marks, name) == null && marks.isEmpty()) strangers += name }
        write(note.copy(thrown = strangers))
    }

    /** Shows [look] what is behind names that nobody has, up to the bound. False: the time ended it before that. */
    @IgnorableReturnValue
    private suspend fun search(count: Int, isOver: () -> Boolean = { false }, look: suspend (List<String>) -> Unit): Boolean {
        val since = clock.markNow()
        for (numbers in (1..FixedChoices.profileSearchMost).chunked(FixedChoices.profileSearchAtOnce)) {
            if (isOver()) break
            if (since.elapsedNow() > FixedChoices.profileSearchLimit) return false
            look(numbers.map { "$SEARCH$count.$it" })
        }
        return true
    }

    /** The last name that a search with this count could make. */
    private fun farthest(count: Int) = "$SEARCH$count.${FixedChoices.profileSearchMost}"

    private suspend fun ownerOf(marks: List<String>, name: String): ProfileID? {
        val known = note.regular.entries.firstOrNull { it.value.mark in marks } ?: return latest(marks)?.let { strangerOf(it, name) }
        if (known.value.name == name) return known.key
        // The listed one is right. This is another profile with the same mark, and nobody's.
        if (known.value.name in engine.names()) return null
        put(known.key, known.value.copy(name = name))
        return known.key
    }

    /** One that the note does not know, or knows an older mark of, because a search ended before it. It is its person's, also if nobody asked for it now. A mark that is older than the note's is nobody's. */
    private suspend fun strangerOf(mark: String, name: String): ProfileID? {
        val (id, count) = parts(mark)?.takeIf { !isIsolated } ?: return null
        val known = note.regular[id]
        if (known != null && (counted?.get(id) ?: return null) >= count) return null
        val asked = maxOf(note.asked, count)
        hasComeUp = true
        counted?.let {
            counted = it + (id to count)
            write(note.copy(asked = asked + 1))
            isLatest(id, name, asked + 1)
        }
        // From here on the note looks whole. If the process ends before [lookFurther], the next start goes the whole way.
        val further = if (isFirstStart) setOf(farthest(maxOf(note.asked, asked) + 1)) else emptySet()
        write(note.copy(asked = maxOf(note.asked, asked), regular = note.regular + (id to ProfileNote.Entry(mark, name, count)), thrown = note.thrown + further))
        return id
    }

    /**
     * Takes out of [missing] those that are found by their marks. First under listed names that nobody uses: such a name is deleted later, so its mark has to be read before. Then under names that nobody has, never
     * under the missing one's own, because a name alone does not say whose a profile is. The private ones last: what is loaded cannot be deleted in this run.
     */
    private suspend fun find(missing: MutableMap<ProfileID, ProfileNote.Entry>) {
        suspend fun look(names: List<String>) { for ((name, marks) in marks(names)) ownerOf(marks, name)?.let { missing -= it } }
        val used = note.regular.values.mapTo(HashSet()) { it.name }
        val (privates, others) = ours().filter { it !in used }.partition { it.startsWith(PRIVATE) }
        suspend fun lookAt(names: List<String>) { for (some in names.chunked(FixedChoices.profileSearchAtOnce)) if (missing.isNotEmpty()) look(some) }
        lookAt(others)
        if (missing.isEmpty()) return
        // One count for the whole search: counts must stay behind the seconds that a note made anew begins at.
        write(note.copy(asked = note.asked + 1))
        search(note.asked, { missing.isEmpty() }, ::look)
        lookAt(privates)
    }

    /** What the profiles say, each made if it is unknown. Together: the reading alone takes long. */
    private suspend fun marks(names: List<String>) = inTime { names.map { name -> engine.make(name).let { async { name to it.marks() } } }.awaitAll() }

    /**
     * A new profile for [id]: its mark is on the disk, then the note names it, and only then the one before is nobody's. Whoever ends in between leaves the one before in its
     * place, and the new one is deleted at the next start.
     *
     * @param missing those that the search did not find. By its mark the new one may turn out to be one of them, and if it is that of [id] there is nothing to begin. Null: [id] has one, and turns away from it
     */
    private suspend fun begin(id: ProfileID, missing: MutableMap<ProfileID, ProfileNote.Entry>? = null) {
        repeat(TRIES) {
            val count = note.asked + 1
            val name = "$REGULAR${id.iosText}.$count"
            write(note.copy(asked = count))
            val (profile, owner) = make(name)
            when {
                owner == null -> if (inTime { profile.wipe() && profile.putMark(name) }) return put(id, ProfileNote.Entry(name, name, count, date()), over = note.regular[id].takeIf { missing == null })
                missing != null -> {
                    missing -= owner
                    if (owner == id) return
                }
            }
            // Somebody's, or one that cannot be used: the next name.
        }
        throw Unusable()
    }

    /**
     * Without a note the marks alone tell, all of them, listed or not. Of two marks for one profile the higher count is the later one: the other was cleared. The search has only the bound that every
     * search has.
     */
    private suspend fun rebuild(isMissing: Boolean) {
        val found = HashMap<ProfileID, ProfileNote.Entry>()
        val strangers = LinkedHashSet<String>()
        suspend fun look(names: List<String>) {
            for ((name, marks) in marks(names)) {
                val mark = latest(marks)
                if (mark == null) { strangers += name; continue }
                val (id, count) = parts(mark) ?: continue
                if ((found[id]?.count ?: 0) < count) found[id] = ProfileNote.Entry(mark, name, count)
            }
        }
        val names = ours()
        for (some in names.ifEmpty { listOf(FIRST) }.chunked(FixedChoices.profileSearchAtOnce)) look(some)
        // The very first start has neither a note nor a listed profile. One look for a mark tells whether it is one.
        isFirstStart = isMissing && found.isEmpty() && names.all { it == FIRST }
        if (!isFirstStart) search(highest() + 1, look = ::look)
        // No count is ever given twice, also when the highest one was not found: the seconds since [BEGINNING] are above it.
        val asked = if (isFirstStart) 1 else maxOf(((date() - BEGINNING) / 1000).coerceIn(0L, LATEST).toInt(), highest(), found.values.maxOfOrNull { it.count } ?: 0, FixedChoices.profileSearchMost)
        counted = found.mapValues { it.value.count }
        // Also those that nobody asks for now: they stay, and the next start that asks finds them.
        var count = asked
        for ((id, entry) in found) isLatest(id, entry.name, ++count)
        // Any of the others may have been private, so all of them go. One with a mark never was.
        write(ProfileNote(count, found, if (isFirstStart) emptySet() else strangers))
    }

    /**
     * What is found without a note is the latest from now on, and a second mark with a higher count says so on the disk, for a start that has no note again. The note knows the profile by the first mark,
     * which is on the disk for certain.
     */
    private suspend fun isLatest(id: ProfileID, name: String, count: Int) { val _ = inTime { engine.make(name).putMark("$REGULAR${id.iosText}.$count") } }

    private fun latest(marks: List<String>) = marks.maxByOrNull(::countOfMark)

    /** The highest number in a name that the engine lists: above it none is made twice. */
    private fun highest() = ours().maxOfOrNull { name -> name.split('.').maxOf { it.toIntOrNull() ?: 0 } } ?: 0

    private fun parts(mark: String): Pair<ProfileID, Int>? {
        if (!mark.startsWith(REGULAR)) return null
        val (id, count) = mark.substring(REGULAR.length).split('.').takeIf { it.size == 2 } ?: return null
        return (uuidOrNull(id) ?: return null) to (count.toIntOrNull()?.takeIf { it > 0 } ?: return null)
    }

    companion object {
        private const val TRIES = 5

        /** The beginning of 2026, in milliseconds. */
        private const val BEGINNING = 1_767_225_600_000

        /** In 2060. A phone whose clock is far ahead must have counts left. */
        private const val LATEST = Int.MAX_VALUE / 2L

        /** The beginning of a name that a profile was made with, and of one that a search made. */
        private const val REGULAR = "regular."
        private const val SEARCH = "regular-search."
        private const val PRIVATE = "private-"

        /** At the very first start. */
        private const val FIRST = "${SEARCH}0.1"
    }
}
