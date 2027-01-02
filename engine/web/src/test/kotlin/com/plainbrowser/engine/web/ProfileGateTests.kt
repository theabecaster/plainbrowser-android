package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.privateProfilesPerProcess
import com.plainbrowser.core.browsercore.profileMarkRenewal
import com.plainbrowser.core.browsercore.profileSearchMost
import com.plainbrowser.core.browsercore.uuidOrNull
import java.io.IOException
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The engine of these tests promises as little as [EngineProfiles] does: a new name says nothing of what is in the profile. The gate has to keep its rules over it. */
class ProfileGateTests {
    private class Folder(var login: String? = null) {
        /** A setting that names a site. [EngineProfiles.forgetSites] takes it, or the deletion of the profile. */
        var site: String? = null
        val marks = arrayOfNulls<String>(3)
        val since = LongArray(3)
        var mark: String?
            get() = marks.maxByOrNull(::countOfMark)
            set(only) { marks.fill(null); marks[0] = only }
    }

    /** False: the write of a second mark fails unseen, and its place is empty. */
    private var isMarkWritten: () -> Boolean = { true }
    private var puts = 0
    private var tellsAge = true

    /** The phone's disk. */
    private val folders = sortedMapOf<Int, Folder>()
    private var list = mapOf<String, Int>()
    private var counter = 0
    private var note: NoteRead = NoteRead.Missing
    private var isDiskFull = false

    /** So many times the note can still be written. */
    private var writesLeft = Int.MAX_VALUE
    private var written: (ProfileNote) -> Unit = {}
    private var disk: CoroutineDispatcher = Dispatchers.Unconfined
    private var wipesWork = true

    /** One that fails has taken the mark all the same. */
    private var failedWipeTakesMark = false
    private var answers = true
    private val wiped = mutableListOf<Int>()

    /** So many passes of a wipe get no answer in time. What they were asked for comes when the test runs [late]. */
    private var silentPasses = 0
    private var hasCookies: suspend () -> Boolean = { false }
    private val late = mutableListOf<() -> Unit>()

    /** What the reading of one mark takes, on a clock of its own. */
    private var perMark = Duration.ZERO
    private val slowClock = TestTimeSource()

    /** The gate has that clock, which a busy machine does not move: then a start never comes too late. */
    private var isOnSlowClock = false

    /** What a wipe takes on it. */
    private var perWipe = Duration.ZERO

    /** So many things may still reach the disk before the process ends. */
    private var stepsLeft = Int.MAX_VALUE
    private class Killed : Error()
    private var beside: () -> Unit = {}
    private fun step() {
        beside()
        if (stepsLeft-- <= 0) throw Killed()
    }

    private val notes = object : ProfileNotes {
        override fun read() = note
        override fun write(note: ProfileNote) {
            step()
            if (isDiskFull || writesLeft-- <= 0) throw IOException("full")
            this@ProfileGateTests.note = NoteRead.Found(checkNotNull(ProfileNote.of(note.text)))
            written(note)
        }
    }

    /** One process. It is killed before its profiles are listed, unless [writesList] was called. */
    private inner class Engine : EngineProfiles {
        val names = LinkedHashMap(list)
        val loaded = HashSet<String>()
        private var last = counter

        fun writesList() { list = LinkedHashMap(names); counter = last; if ((note as? NoteRead.Found)?.note?.regular?.values?.all { it.name in names } != false) taken = 0 }
        fun folder(name: String) = folders.getValue(names.getValue(name))

        override fun names(): Set<String> = names.keys.toSet()
        override fun make(name: String): EngineProfile {
            if (name !in names) step()
            if (name !in names && name.startsWith("regular.")) taken++
            val number = names.getOrPut(name) { ++last }
            loaded += name
            val _ = folders.getOrPut(number, ::Folder)
            return object : EngineProfile {
                override suspend fun marks(): List<String> { slowClock += perMark; return folder(name).marks.filterNotNull() }
                override suspend fun markSince(mark: String) = if (!tellsAge) emptyList() else folder(name).run { marks.indices.filter { marks[it] == mark }.map { since[it] } }
                override suspend fun putMark(mark: String): Boolean {
                    step()
                    puts++
                    folder(name).run {
                        val place = placeOfMark(marks.toList(), since.map { if (tellsAge) it else null }, date)
                        val isFirst = marks.all { it == null }
                        since[place] = date
                        marks[place] = mark.takeIf { isFirst || isMarkWritten() }
                    }
                    return true
                }
                override suspend fun write() = Unit
                override suspend fun wipe(): Boolean {
                    step()
                    slowClock += perWipe
                    if (!answers) awaitCancellation()
                    if (!wipesWork) return false.also { if (failedWipeTakesMark) folder(name).mark = null }
                    return wipeInPasses(50.milliseconds, hasCookies = { hasCookies() }) {
                        if (silentPasses-- > 0) {
                            late += ::empty
                            awaitCancellation()
                        }
                        empty()
                    }
                }
                private fun empty() {
                    wiped += number
                    folder(name).apply { mark = null; login = null }
                }
            }
        }
        override suspend fun forgetSites(listed: Set<String>?) {
            check(loaded.isEmpty()) { "a profile that is loaded writes them again" }
            if (listed != null && list.keys.containsAll(listed)) return
            forgets++
            folders.values.forEach { it.site = null }
        }
        override fun delete(name: String): Boolean {
            if (name in loaded) return false.also { refusals++ }
            folders -= names.remove(name) ?: return false
            return true
        }
    }

    private var refusals = 0
    private var forgets = 0

    /** Every start is a minute after the one before. */
    private var date = TODAY
    private var limit = 15.seconds
    private var viewLimit = 10.seconds
    private var main: CoroutineDispatcher = Dispatchers.Unconfined

    /** As Android's main thread: what is told in a turn goes on in the same one, and a yield waits for the next. */
    private class MainTurns : CoroutineDispatcher() {
        private val line = LinkedBlockingQueue<Runnable>()
        private var isIn = false
        override fun isDispatchNeeded(context: CoroutineContext) = !isIn
        override fun dispatch(context: CoroutineContext, block: Runnable) { line += block }
        fun turn(act: () -> Unit) {
            isIn = true
            act()
            isIn = false
        }

        /** The next one that comes, also from a clock. */
        fun next() = turn(checkNotNull(line.poll(5, TimeUnit.SECONDS)) { "nothing comes" }::run)
        val isEmpty get() = line.isEmpty()
    }
    private lateinit var engine: Engine
    private lateinit var gate: ProfileGate
    private val me = Profile.defaultID
    private val other = UUID(7, 7)
    private val third = UUID(9, 9)

    private fun start(vararg ids: UUID = arrayOf(me), isIsolated: Boolean = false): Map<UUID, String>? {
        engine = Engine()
        gate = ProfileGate(engine, CoroutineScope(main), notes, isIsolated, if (isOnSlowClock || perMark > Duration.ZERO) slowClock else TimeSource.Monotonic, disk, limit, viewLimit) { date += 60_000; date }
        return runBlocking {
            gate.open()
            gate.settle(ids.toList())
        }
    }

    private fun signIn(name: String, login: String) { engine.folder(name).login = login }
    private fun loginOf(id: UUID, names: Map<UUID, String>?) = engine.folder(names!!.getValue(id)).login
    private fun loseList() { list = emptyMap(); counter = 0 }

    /** A profile that is this far away, as after so many private sessions. */
    private fun signedInAt(number: Int) {
        start()
        engine.writesList()
        counter = maxOf(counter, number - 2)
        // The one of before is nobody's now, so that the next start turns to a new one.
        note = NoteRead.Found(ProfileNote(asked = maxOf(counter, 3)))
        val names = start()
        signIn(names!!.getValue(me), "mine")
        engine.writesList()
    }

    @Test fun theFirstStartGetsAWipedFolderWithAMark() {
        val names = start()!!
        assertEquals(names.getValue(me), engine.folder(names.getValue(me)).mark)
        assertTrue(engine.names.getValue(names.getValue(me)) in wiped)
    }

    @Test fun anOrdinaryStartMakesNothing() {
        val before = start()
        engine.writesList()
        assertEquals(before, start())
        assertEquals(emptySet<String>(), engine.loaded)
    }

    @Test fun aLostListGivesNobodyTheLogins() {
        val before = start()!!
        signIn(before.getValue(me), "mine")
        engine.writesList()
        loseList()
        wiped.clear()
        assertEquals("mine", loginOf(me, start()))
        assertEquals(emptyList<Int>(), wiped)
    }

    @Test fun theSearchGoesToAHighNumber() {
        signedInAt(FixedChoices.profileSearchMost - 1)
        loseList()
        wiped.clear()
        assertEquals("mine", loginOf(me, start()))
        assertEquals(emptyList<Int>(), wiped)
        engine.writesList()
        assertEquals("mine", loginOf(me, start()))
    }

    @Test fun whatTheSearchMadeIsDeletedAtTheNextStart() {
        signedInAt(9)
        loseList()
        start()
        engine.writesList()
        val names = start()!!
        while (gate.deleteNext()) { /* one for each idle turn */ }
        assertEquals(setOf(names.getValue(me)), engine.names())
        assertEquals("mine", loginOf(me, names))
    }

    @Test fun pastTheBoundThePersonIsSignedOutOnce() {
        signedInAt(FixedChoices.profileSearchMost + 5)
        val old = folders.entries.single { it.value.login == "mine" }.key
        loseList()
        val names = start()!!
        assertNull(loginOf(me, names))
        assertEquals("mine", folders.getValue(old).login)
        // Nobody's now: whoever comes by it finds it wiped.
        engine.writesList()
        counter = old - 1
        assertEquals(old, start(other, me)!!.getValue(other).let { engine.names.getValue(it) })
        assertNull(folders.getValue(old).login)
    }

    @Test fun killedBeforeTheEngineWritesItsList() {
        val names = start()!!
        signIn(names.getValue(me), "mine")
        assertEquals("mine", loginOf(me, start()))
    }

    @Test fun twoProfilesKeepTheirOwn() {
        val names = start(me, other)!!
        signIn(names.getValue(me), "mine")
        signIn(names.getValue(other), "theirs")
        val killed = start(me, other)
        assertEquals(listOf("mine", "theirs"), listOf(me, other).map { loginOf(it, killed) })
        engine.writesList()
        loseList()
        val lost = start(me, other)
        assertEquals(listOf("mine", "theirs"), listOf(me, other).map { loginOf(it, lost) })
    }

    @Test fun aNewProfileNeverTakesTheFolderOfOneInUse() {
        val before = start()!!
        signIn(before.getValue(me), "mine")
        engine.writesList()
        loseList()
        val names = start(other, me)
        assertEquals("mine", loginOf(me, names))
        assertNull(loginOf(other, names))
    }

    @Test fun anUnreadableNoteLosesNothing() {
        signedInAt(9)
        note = NoteRead.Unreadable
        assertEquals("mine", loginOf(me, start()))
        note = NoteRead.Missing
        assertEquals("mine", loginOf(me, start()))
    }

    @Test fun withoutNoteAndListTheMarksTell() {
        signedInAt(9)
        note = NoteRead.Unreadable
        loseList()
        wiped.clear()
        assertEquals("mine", loginOf(me, start()))
        assertEquals(emptyList<Int>(), wiped)
    }

    /** It looks like a first start. One look for a mark comes before that is believed, and it finds the person's profile. */
    @Test fun withNeitherNoteNorListTheFirstProfileIsFound() {
        signIn(start()!!.getValue(me), "mine")
        loseList()
        note = NoteRead.Missing
        assertEquals("mine", loginOf(me, start()))
    }

    @Test fun ofTwoMarksTheLaterOneCounts() {
        val first = start()!!.getValue(me)
        signIn(first, "cleared")
        engine.writesList()
        note = NoteRead.Found(ProfileNote(asked = 5))
        val second = start()!!.getValue(me)
        signIn(second, "mine")
        engine.writesList()
        note = NoteRead.Unreadable
        assertEquals("mine", loginOf(me, start()))
    }

    /** Of each profile the latest, and never one for another. */
    @Test fun withoutANoteEachProfileGetsItsOwn() {
        for (isListLost in listOf(false, true)) {
            folders.clear()
            note = NoteRead.Missing
            loseList()
            val names = start(me, other)!!
            signIn(names.getValue(me), "cleared")
            signIn(names.getValue(other), "theirs")
            signIn(runBlocking { gate.turn(me) }!!, "mine")
            engine.writesList()
            note = NoteRead.Unreadable
            if (isListLost) loseList()
            wiped.clear()
            val found = start(me, other)
            assertEquals(listOf("mine", "theirs"), listOf(me, other).map { loginOf(it, found) }, "list lost: $isListLost")
            assertEquals(emptyList<Int>(), wiped)
            engine.writesList()
            start(me, other)
            while (gate.deleteNext()) { /* the cleared one goes */ }
            assertEquals(listOf("mine", "theirs"), folders.values.mapNotNull { it.login }.sorted())
        }
    }

    /** Cut off after each step that reaches the disk, listed or not, with the note and without. The person has the one profile or the other, whole. */
    @Test fun aTurnThatIsCutOffLeavesOneProfile() {
        var ends = 0
        for (isWritten in listOf(true, false)) for (isNoteLost in listOf(false, true)) for (steps in 0..9) {
            folders.clear()
            note = NoteRead.Missing
            loseList()
            val before = start(me, other)!!
            signIn(before.getValue(me), "mine")
            signIn(before.getValue(other), "theirs")
            engine.writesList()
            start(me, other)
            stepsLeft = steps
            val after = try { runBlocking { gate.turn(me) } } catch (_: Killed) { null }
            stepsLeft = Int.MAX_VALUE
            if (isWritten) engine.writesList()
            val what = "after $steps steps, turned $after, list $isWritten, note lost $isNoteLost"
            val hasTurned = (note as NoteRead.Found).note.regular.getValue(me).name != before.getValue(me)
            assertEquals(after != null, hasTurned, what)
            if (after == null) ends++
            if (isNoteLost) note = NoteRead.Unreadable

            val names = start(me, other)
            assertEquals("theirs", loginOf(other, names), what)
            if (!isNoteLost) assertEquals(if (hasTurned) null else "mine", loginOf(me, names), what)
            engine.writesList()
            start(me, other)
            while (gate.deleteNext()) { /* one for each idle turn */ }
            val mine = folders.values.count { it.mark?.startsWith("regular.${me.toString().uppercase()}.") == true }
            // One that was never listed has no name to be deleted by. It is empty.
            if (isWritten) assertEquals(1, mine, what)
            assertEquals(if (loginOf(me, names) == "mine") 1 else 0, folders.values.count { it.login == "mine" }, what)
        }
        assertTrue(ends >= 8, "a turn has steps to be cut off at: $ends")
    }

    /** With nothing listed, and the note there or damaged. Cut off after each step, by a kill or because the note cannot be written, and the names of the search are listed. The next start finds the person's profile. */
    // --- What a turn left behind ---

    private val over get() = (note as NoteRead.Found).note.over

    @Test fun theOneBeforeIsEmptiedAfterATurn() {
        val before = start()!!.getValue(me)
        signIn(before, "mine")
        val next = runBlocking { gate.turn(me) }!!
        assertEquals("mine", engine.folder(before).login, "a page may be in it still")
        assertEquals(mapOf(before to before), over)
        assertTrue(runBlocking { gate.wipeOver() })
        assertNull(engine.folder(before).login)
        assertEquals(emptyMap<String, String>(), over)
        assertEquals(next, engine.folder(next).mark)
        wiped.clear()
        assertTrue(runBlocking { gate.wipeOver() })
        assertEquals(emptyList<Int>(), wiped, "nothing is over")
    }

    /** The process ends after the turn. With the engine's list or without it, the next start knows what is over, and a wipe that fails is none. */
    @Test fun whatIsOverIsEmptiedByTheNextStart() {
        for (isListLost in listOf(false, true)) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            val before = start(me, other)!!
            signIn(before.getValue(me), "mine")
            signIn(before.getValue(other), "theirs")
            engine.writesList()
            val _ = runBlocking { gate.turn(me) }
            if (isListLost) loseList() else engine.writesList()
            val names = start(me, other)
            assertEquals(listOf(null, "theirs"), listOf(me, other).map { loginOf(it, names) })
            wipesWork = false
            assertFalse(runBlocking { gate.wipeOver() })
            assertEquals(1, over.size, "it is named still")
            wipesWork = true
            assertTrue(runBlocking { gate.wipeOver() }, "list lost $isListLost")
            assertEquals(listOf("theirs"), folders.values.mapNotNull { it.login })
            assertEquals(emptyMap<String, String>(), over)
        }
    }

    /** A wipe may have taken the mark and not the rest. A name that another's mark stands under by now says nothing: that one stays. */
    @Test fun whatIsOverIsEmptiedWithoutItsMark() {
        val before = start()!!.getValue(me)
        signIn(before, "mine")
        val _ = runBlocking { gate.turn(me) }
        engine.folder(before).mark = null
        assertTrue(runBlocking { gate.wipeOver() })
        assertNull(engine.folder(before).login)
        val next = runBlocking { gate.turn(me) }!!
        val named = over.values.single()
        engine.folder(named).run { mark = "regular.${other.iosText}.9"; login = "theirs" }
        assertTrue(runBlocking { gate.wipeOver() })
        assertEquals("theirs" to true, engine.folder(named).login to (engine.folder(next).mark == next))
    }

    /** The search for one that is over comes by another person's, whom no note names. */
    @Test fun whoeverTheSearchForWhatIsOverComesByStays() {
        val before = start(me, other)!!
        signIn(before.getValue(me), "mine")
        signIn(before.getValue(other), "theirs")
        val new = runBlocking { gate.turn(me) }!!
        engine.writesList()
        list = list.filterKeys { it == new }
        counter = 0
        note = NoteRead.Found((note as NoteRead.Found).note.run { copy(regular = regular - other) })
        start()
        assertTrue(runBlocking { gate.wipeOver() })
        assertEquals(listOf("theirs"), folders.values.mapNotNull { it.login })
        engine.writesList()
        start()
        while (gate.deleteNext()) { /* one for each idle turn */ }
        engine.writesList()
        assertEquals("theirs", loginOf(other, start(me, other)))
    }

    /** The engine has lost its name, and the wipe that fails takes its mark: only the name of the search leads to it. */
    @Test fun whatWasFoundAndNotEmptiedIsKnownByItsNewName() {
        signIn(start()!!.getValue(me), "mine")
        val _ = runBlocking { gate.turn(me) }
        loseList()
        start()
        wipesWork = false
        failedWipeTakesMark = true
        assertFalse(runBlocking { gate.wipeOver() })
        wipesWork = true
        assertTrue(runBlocking { gate.wipeOver() })
        assertEquals(emptyList<String>(), folders.values.mapNotNull { it.login })
    }

    @Test fun aSearchForWhatIsOverThatItsLimitStopsIsNotDone() {
        isOnSlowClock = true
        // Past what the start makes on its way, and within the next search.
        signedInAt(FixedChoices.profileSearchMost * 2 - 20)
        val _ = runBlocking { gate.turn(me) }
        loseList()
        start()
        perMark = 110.milliseconds
        assertFalse(runBlocking { gate.wipeOver() })
        assertEquals(1, over.size, "it is named still")
        perMark = Duration.ZERO
        assertTrue(runBlocking { gate.wipeOver() })
        assertEquals(emptyList<String>(), folders.values.mapNotNull { it.login })
    }

    /** From a note without times: a clear that is finished later takes it. */
    @Test fun aProfileWithoutAnAgeIsNotNew() {
        start()
        engine.writesList()
        assertTrue(gate.isMadeSince(me, 0))
        note = NoteRead.Found((note as NoteRead.Found).note.run { copy(regular = regular.mapValues { (_, one) -> ProfileNote.Entry(one.mark, one.name, one.count) }) })
        start()
        assertFalse(gate.isMadeSince(me, 0))
    }

    @Test fun whatIsOverAndDeletedIsNamedNoMore() {
        signIn(start()!!.getValue(me), "mine")
        val _ = runBlocking { gate.turn(me) }
        engine.writesList()
        start()
        while (gate.deleteNext()) { /* one for each idle turn */ }
        assertEquals(emptyMap<String, String>(), over)
        assertEquals(emptyList<String>(), folders.values.mapNotNull { it.login })
    }

    /** Past the bound of every search nobody comes by it, and the note does not name it for ever. */
    @Test fun whatIsOverAndOutOfReachIsNamedNoMore() {
        signedInAt(FixedChoices.profileSearchMost + 5)
        val _ = runBlocking { gate.turn(me) }
        loseList()
        start()
        assertTrue(runBlocking { gate.wipeOver() })
        assertEquals(emptyMap<String, String>(), over)
    }

    @Test fun aTurnThatFailsLeavesNothingOver() {
        val before = start()!!
        for (fails in listOf({ isDiskFull = true }, { isDiskFull = false; wipesWork = false })) {
            fails()
            assertNull(runBlocking { gate.turn(me) })
            assertEquals(emptyMap<String, String>(), over)
        }
        wipesWork = true
        engine.writesList()
        assertEquals(before, start())
    }

    @Test fun aSearchThatIsCutOffLosesNobody() {
        var ends = 0
        for (lost in listOf(null, NoteRead.Unreadable)) for (isKilled in listOf(true, false)) for (steps in 0..(if (isKilled) 30 else 3)) {
            folders.clear()
            note = NoteRead.Missing
            loseList()
            signedInAt(14)
            loseList()
            if (lost != null) note = lost
            wiped.clear()
            if (isKilled) stepsLeft = steps else writesLeft = steps
            val names = try { start() } catch (_: Killed) { null }
            stepsLeft = Int.MAX_VALUE
            writesLeft = Int.MAX_VALUE
            val what = "note $lost, killed $isKilled, after $steps"
            if (names == null) {
                ends++
                assertFalse(gate.deleteNext(), what)
                assertNull(runBlocking { gate.turn(me) }, what)
            }
            engine.writesList()

            val found = start()
            assertEquals("mine", loginOf(me, found), what)
            assertEquals(emptyList<Int>(), wiped, what)
            engine.writesList()
            assertEquals(found, start(), what)
            while (gate.deleteNext()) { /* one for each idle turn */ }
            assertEquals("mine", loginOf(me, found), what)
        }
        assertTrue(ends >= 40, "a search has steps to be cut off at: $ends")
    }

    /** A search that its limit stops has not read every mark. A new name that comes by such a profile gives it back to its person. With the note and without, for one profile, for two, and for one that is new. */
    @Test fun aSearchThatStopsAtItsLimitLosesNobody() {
        val cases = listOf(listOf(me) to listOf(me), listOf(me) to listOf(other, me), listOf(me, other) to listOf(me, other), listOf(me, other) to listOf(other, me))
        for (isNoteLost in listOf(false, true)) for ((before, after) in cases) {
            val what = "note lost $isNoteLost, ${before.size} before, first ${if (after.first() == me) "the same" else "the other"}"
            folders.clear()
            list = emptyMap()
            // Without a note the search looks at the first profile beside the two times ten.
            counter = if (isNoteLost) 21 else 20
            note = NoteRead.Found(ProfileNote(asked = counter))
            val names = start(*before.toTypedArray())
            for (id in before) signIn(names!!.getValue(id), "of $id")
            loseList()
            if (isNoteLost) note = NoteRead.Unreadable
            wiped.clear()
            perMark = 110.milliseconds
            val found = start(*after.toTypedArray())
            perMark = Duration.ZERO
            for (id in after) assertEquals("of $id".takeIf { id in before }, loginOf(id, found), what)
            engine.writesList()
            assertEquals(found, start(*after.toTypedArray()), what)
            while (gate.deleteNext()) { /* one for each idle turn */ }
            for (id in before) assertEquals("of $id", loginOf(id, found), what)
        }
    }

    /** Without a note every mark counts, listed or not, and the later one is the person's. Also when nobody needs a new name. */
    @Test fun aListThatIsOlderThanTheFoldersIsNotTheWholeTruth() {
        for (all in listOf(listOf(me, third, other), listOf(me, other))) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            start()
            engine.writesList()
            stepsLeft = 4
            assertNull(try { start(me, other) } catch (_: Killed) { null })
            stepsLeft = Int.MAX_VALUE
            fun isTheirs(name: String) = name.startsWith("regular.${other.toString().uppercase()}.")
            assertEquals(1, engine.names().count { engine.folder(it).mark == it && isTheirs(it) }, "marked, and not in the note")
            engine.writesList()
            signIn(start(me, other)!!.getValue(other), "theirs")
            assertEquals(listOf(null), list.filterKeys(::isTheirs).values.map { folders.getValue(it).login }, "the list knows only the one without the login")
            note = NoteRead.Unreadable
            val names = start(*all.toTypedArray())
            assertEquals(all.map { if (it == other) "theirs" else null }, all.map { loginOf(it, names) })
        }
    }

    /** A new name comes by another person's profile, after a damaged note. The note that is written then can be read again. */
    @Test fun aNoteIsNeverWrittenThatTheNextStartRefuses() {
        start()
        engine.writesList()
        note = NoteRead.Found((note as NoteRead.Found).note.copy(asked = 90))
        signIn(start(me, other)!!.getValue(other), "theirs")
        note = NoteRead.Unreadable
        val names = start(third, me, other)
        assertEquals("theirs", loginOf(other, names))
        assertEquals("theirs", loginOf(other, start(third, me, other)))
    }

    /** A listed profile stays in its place, whatever another one with the same mark says. */
    @Test fun aProfileThatIsInItsPlaceIsNotMoved() {
        val names = start(me, other)!!
        engine.make("regular-search.5.1")
        engine.folder("regular-search.5.1").mark = names.getValue(other)
        engine.writesList()
        signIn(names.getValue(other), "theirs")
        signIn(start(me, other, third)!!.getValue(third), "of the third")
        val found = start(me, other, third)
        assertEquals(listOf("theirs", "of the third"), listOf(other, third).map { loginOf(it, found) })
    }

    /** Two profiles with one mark could not be told apart, and of two counts the higher one must be the later. */
    @Test fun aCountIsNeverGivenTwiceThoughTheNoteIsLost() {
        note = NoteRead.Found(ProfileNote(asked = 300))
        start()
        fun count() = (note as NoteRead.Found).note.regular.getValue(me).count
        val before = count()
        // Its profile is far behind the search.
        list = emptyMap()
        counter = 500
        note = NoteRead.Unreadable
        start()
        assertTrue(count() > before, "$before, then ${count()}")
    }

    /** The count stays when the clock is right again, so there must be some left. */
    @Test fun aClockThatIsFarOffStopsNobody() {
        val (now, farAhead) = date to 9_000_000_000_000_000
        for (off in listOf(farAhead, 0L, -farAhead)) {
            folders.clear()
            loseList()
            note = NoteRead.Unreadable
            date = off
            start()
            date = now
            repeat(3) {
                signIn(runBlocking { gate.turn(me) }!!, "mine")
                engine.writesList()
                note = NoteRead.Unreadable
                assertEquals("mine", loginOf(me, start()), "$off")
            }
        }
    }

    /** A start that did not come to its end knows less than there is. What could go is there: the next start lets it. */
    @Test fun nothingIsDeletedBeforeAllIsInItsPlace() {
        start()
        engine.writesList()
        writesLeft = 0
        assertNull(start(me, other))
        writesLeft = Int.MAX_VALUE
        assertFalse(gate.deleteNext())
        assertEquals(0, refusals, "the engine was not even asked")
        start(me, other)
        assertTrue(gate.deleteNext(), "it was there to be deleted")
    }

    /** A profile comes up that the note does not know, and nobody asks for it. The note may not be whole, so the profile is neither wiped nor deleted. */
    @Test fun aProfileThatTheNoteDoesNotKnowIsFoundAgain() {
        for (isNoteLost in listOf(false, true)) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            signIn(start(other, me)!!.getValue(other), "theirs")
            loseList()
            note = if (isNoteLost) NoteRead.Unreadable else NoteRead.Found((note as NoteRead.Found).note.run { copy(regular = regular - other) })
            assertEquals(setOf(me), start()!!.keys)
            engine.writesList()
            start()
            while (gate.deleteNext()) { /* one for each idle turn */ }
            engine.writesList()
            assertEquals("theirs", loginOf(other, start(me, other)), "note lost $isNoteLost")
        }
    }

    /** Only a word of its own ends a profile: a list without it may be one that could not be read. */
    @Test fun aProfileThatNobodyAsksForKeepsItsFolder() {
        val names = start(me, other)!!
        signIn(names.getValue(other), "theirs")
        engine.writesList()
        loseList()
        start()
        engine.writesList()
        start()
        while (gate.deleteNext()) { /* one for each idle turn */ }
        assertEquals("theirs", loginOf(other, start(me, other)))
    }

    /**
     * A known limit (docs/plan/02, 2.5): a search has a bound. Each time a new profile is made and Plain ends before it is listed, the way gets longer. Ten in a row are still found; after the eleventh
     * the person signs in anew.
     */
    @Test fun aFolderIsOutOfReachOnceElevenWereTakenWithoutAList() {
        start()
        engine.writesList()
        val base = counter
        val places = mutableListOf<Int>()
        while (places.isEmpty() || loginOf(me, start()) == "login ${places.size}") {
            val name = runBlocking { gate.turn(me) }!!
            places += engine.names.getValue(name) - base
            signIn(name, "login ${places.size}")
        }
        assertEquals((0..9).map { it * 10 + 1 } + 92, places)
        assertEquals(FEWEST, places.size)
    }

    /**
     * What is found without a note is the one in use from then on. It stays so when the note is lost again and a later one of the same person is in reach.
     */
    @Test fun whatWasFoundWithoutANoteStaysTheLatest() {
        val _ = start()
        engine.writesList()
        counter = 100
        signIn(start()!!.getValue(me), "before")
        signIn(runBlocking { gate.turn(me) }!!, "out of reach")
        loseList()
        note = NoteRead.Unreadable
        val found = start()
        assertEquals("before", loginOf(me, found))
        signIn(found!!.getValue(me), "now")
        engine.writesList()
        note = NoteRead.Unreadable
        assertEquals("now", loginOf(me, start()))
    }

    /** A later profile of the same person comes up behind the search. It is the one in use from then on, and stays so when the note is lost again. */
    @Test fun whatComesUpBehindTheSearchStaysTheLatest() {
        val _ = start()
        engine.writesList()
        counter = 91
        signIn(start()!!.getValue(me), "before")
        signIn(runBlocking { gate.turn(me) }!!, "mine")
        loseList()
        note = NoteRead.Unreadable
        assertEquals("mine", loginOf(me, start(me, other)))
        engine.writesList()
        note = NoteRead.Unreadable
        assertEquals("mine", loginOf(me, start(me, other)))
    }

    /**
     * A known limit. With the clock set back, what is found gets a lower count than one that was not found. When the note is lost again, that older profile of the same person comes back, and never another's.
     */
    @Test fun withAClockThatIsBehindAnOlderFolderCanComeBack() {
        val _ = start()
        engine.writesList()
        counter = 200
        note = NoteRead.Unreadable
        signIn(start()!!.getValue(me), "before")
        repeat(4) { val _ = runBlocking { gate.turn(me) } }
        signIn(runBlocking { gate.turn(me) }!!, "out of reach")
        loseList()
        note = NoteRead.Unreadable
        date = 0
        val found = start()
        assertEquals("before", loginOf(me, found))
        signIn(found!!.getValue(me), "now")
        engine.writesList()
        counter = 290
        note = NoteRead.Unreadable
        assertEquals("out of reach", loginOf(me, start()))
    }

    /**
     * A known limit. After a search without a note the first clear is found again, listed or not; the second one has to be listed before Plain ends. When nothing was listed before the search, that holds for
     * the first clear already.
     */
    @Test fun afterASearchWithoutANoteTheSecondClearNeedsTheEnginesList() {
        for (hadList in listOf(true, false)) for (clears in 1..2) for (isWritten in listOf(true, false)) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            signIn(start()!!.getValue(me), "before")
            if (hadList) engine.writesList()
            note = NoteRead.Unreadable
            assertEquals("before", loginOf(me, start()))
            repeat(clears - 1) { val _ = runBlocking { gate.turn(me) } }
            signIn(runBlocking { gate.turn(me) }!!, "now")
            if (isWritten) engine.writesList()
            assertEquals("now".takeIf { isWritten || hadList && clears == 1 }, loginOf(me, start()), "a list before: $hadList, clears $clears, list written: $isWritten")
        }
    }

    /**
     * A known limit. The very first start ended with a damaged note and no profile. The first profile is made behind the whole search then, and has to be listed before Plain ends, or the person signs
     * in anew.
     */
    @Test fun afterADamagedNoteTheFirstProfileNeedsTheEnginesList() {
        for (isWritten in listOf(true, false)) {
            folders.clear()
            loseList()
            note = NoteRead.Unreadable
            val name = start()!!.getValue(me)
            assertEquals(92, engine.names.getValue(name))
            signIn(name, "now")
            if (isWritten) engine.writesList()
            assertEquals("now".takeIf { isWritten }, loginOf(me, start()), "list written: $isWritten")
        }
    }

    /** The new count is above every one that the search came by, whatever the clock says. */
    @Test fun aClockThatIsBehindHarmsNobodyInReach() {
        val _ = start()
        signIn(runBlocking { gate.turn(me) }!!, "now")
        engine.writesList()
        note = NoteRead.Unreadable
        assertEquals("now", loginOf(me, start()))
        date = 0
        repeat(3) {
            // The names in the list have counts too: without it the marks alone tell.
            loseList()
            note = NoteRead.Unreadable
            val names = start()
            assertEquals("now", loginOf(me, names))
            val counts = folders.values.map { countOfMark(it.mark) }.sorted()
            assertEquals(counts.last(), countOfMark(engine.folder(names!!.getValue(me)).mark), "$counts")
            assertTrue(counts.last() > counts[counts.size - 2], "$counts")
            engine.writesList()
        }
        signIn(runBlocking { gate.turn(me) }!!, "cleared, and new")
        engine.writesList()
        note = NoteRead.Unreadable
        assertEquals("cleared, and new", loginOf(me, start()))
    }

    /** Killed at each step of a start that writes a second mark, or that mark is not written. The first one stands, and after the next loss, of any kind, the person's profile is found. */
    @Test fun theSecondMarkNeverCostsTheFirst() {
        for (steps in (0..4) + null) for (isWritten in listOf(true, false)) for (next in listOf("nothing", "list", "note", "both")) for (times in 1..4) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            isMarkWritten = { true }
            signIn(start()!!.getValue(me), "mine")
            engine.writesList()
            val what = "killed after $steps, written $isWritten, then $next is lost, $times times"
            repeat(times) {
                note = NoteRead.Unreadable
                isMarkWritten = { isWritten }
                stepsLeft = steps ?: Int.MAX_VALUE
                try { val _ = start() } catch (_: Killed) { /* the next start */ }
                stepsLeft = Int.MAX_VALUE
                assertTrue(folders.values.single { it.login == "mine" }.mark != null, what)
            }
            if (next == "list" || next == "both") loseList()
            if (next == "note" || next == "both") note = NoteRead.Unreadable
            assertEquals("mine", loginOf(me, start()), what)
        }
    }

    /** Neither the one that the note knows a profile by nor the latest is ever the only one of its kind that is written over. */
    @Test fun aMarkIsNeverWrittenOverWhileItStandsAlone() {
        fun place(vararg there: String?, since: List<Long?> = listOf(1, 2, 3)) = placeOfMark(there.toList(), since, now = 5)
        assertEquals(0, place(null, null, null))
        assertEquals(1, place("a.1", null, "a.2"))
        assertEquals(0, place("a.7", "a.7", "a.2"))
        assertEquals(1, place("a.2", "a.7", "a.7"))
        assertEquals(2, place("a.10", "a.9", "a.8"))
        assertEquals(1, place("a.7", "a.7", "a.2", since = listOf(4, 3, 1)), "the one that was written first")
        assertEquals(1, place("a.7", "a.7", "a.2", since = listOf(4, 9, 1)), "the one from a time to come")
        assertEquals(1, place("a.2", "a.7", "a.7", since = listOf(null, null, null)))
    }

    /** Both, the one that the note knows and the latest, and only when they are old, or from a time that is still to come. */
    @Test fun onlyOldMarksAreRenewed() {
        val _ = start()
        engine.writesList()
        note = NoteRead.Unreadable
        val name = start()!!.getValue(me)
        val before = engine.folder(name).marks.filterNotNull()
        assertEquals(2, before.toSet().size)
        val week = FixedChoices.profileMarkRenewal.inWholeMilliseconds
        for ((passed, expected) in listOf(0L to 0, week / 2 to 0, week to 2, week / 2 to 0, week to 2, week to 2, -9 * week to 2, 0L to 0)) {
            date += passed
            puts = 0
            val _ = gate.renewMarks()
            assertEquals(expected, puts, "$passed")
            assertEquals(before.toSet(), engine.folder(name).marks.filterNotNull().toSet())
        }
    }

    /** An engine that does not tell a mark's age: it is there all the same, and written again at each start. */
    @Test fun aMarkOfUnknownAgeIsRenewedAndNotMissing() {
        tellsAge = false
        val name = start()!!.getValue(me)
        signIn(name, "mine")
        puts = 0
        val _ = gate.renewMarks()
        assertEquals(1, puts)
        assertEquals(listOf(name), engine.folder(name).marks.filterNotNull().distinct())
        loseList()
        assertEquals("mine", loginOf(me, start()))
        note = NoteRead.Unreadable
        loseList()
        assertEquals("mine", loginOf(me, start()))
    }

    /** From day to day nothing is written: no mark, no note, no name. */
    @Test fun anOrdinaryStartWritesNothing() {
        val _ = start(me, other)
        engine.writesList()
        val before = note
        puts = 0
        repeat(5) {
            stepsLeft = 0
            assertTrue(start(me, other) != null)
            // A write without a step left ends unseen and uncounted.
            stepsLeft = Int.MAX_VALUE
            val _ = gate.renewMarks()
        }
        assertEquals(0 to before, puts to note)
    }

    /** One line for each profile that Plain ever had, however often it was cleared, the note was lost, or nobody asked for the others. */
    @Test fun theNoteDoesNotGrow() {
        repeat(30) { times ->
            val names = if (times % 3 == 0) start(me, other, third) else start()
            assertTrue(names != null)
            repeat(3) { assertTrue(runBlocking { gate.turn(me) } != null) }
            engine.writesList()
            if (times % 5 == 4) note = NoteRead.Unreadable
        }
        start()
        assertEquals(setOf(me, other, third), (note as NoteRead.Found).note.regular.keys)
    }

    /** A private profile has no mark. When a search comes by it, the note takes nothing of it, and it goes at the next start with the names of the search. */
    @Test fun aPrivateFolderThatASearchComesByIsNotKept() {
        for (isNoteLost in listOf(false, true)) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            start()
            val _ = engine.make("private-1")
            engine.folder("private-1").login = "private"
            assertTrue(runBlocking { gate.turn(me) } != null)
            engine.writesList()
            loseList()
            if (isNoteLost) note = NoteRead.Unreadable
            start()
            assertTrue(folders.values.any { it.login == "private" }, "the search came by it")
            assertEquals(setOf(me), (note as NoteRead.Found).note.regular.keys)
            engine.writesList()
            start()
            while (gate.deleteNext()) { /* one for each idle turn */ }
            assertEquals(emptyList<Folder>(), folders.values.filter { it.login == "private" }, "note lost $isNoteLost")
        }
    }

    // --- Private sessions ---

    /** A person signs in to something in a new private session. */
    private fun privately(login: String = "private"): ProfileGate.Private = runBlocking { gate.beginPrivate() }!!.also { signIn(it.name, login) }
    private fun privateFolders() = folders.values.count { it.login?.startsWith("private") == true }
    private fun tidies() { while (gate.deleteNext()) { /* one for each idle turn */ } }

    /** Which folders have something private, and what the engine's list and the note say of names. */
    private fun where() = "private in ${folders.filterValues { it.login?.startsWith("private") == true }.keys}, list to $counter, now to ${engine.names.values.maxOrNull()}, ${(note as? NoteRead.Found)?.note?.run { "thrown ${thrown.map { engine.names[it] }}, regular ${regular.values.map { engine.names[it.name] }}" }}"
    private val thrown get() = (note as NoteRead.Found).note.thrown

    /** Killed right after it, before it is listed. */
    @Test fun aPrivateSessionBeginsWithNothingOfTheOneBefore() {
        val mine = start()!!
        signIn(mine.getValue(me), "mine")
        engine.writesList()
        start()
        val at = privately().let { engine.names.getValue(it.name) }
        start()
        val next = runBlocking { gate.beginPrivate() }!!
        assertEquals(at to null, engine.names.getValue(next.name) to engine.folder(next.name).login)
        assertEquals("mine", loginOf(me, start()))
    }

    @Test fun afterAClearNeitherSeesTheOther() {
        signIn(start()!!.getValue(me), "before")
        engine.writesList()
        start()
        signIn(runBlocking { gate.turn(me) }!!, "mine")
        assertEquals("mine", loginOf(me, start()))
        assertNull(engine.folder(runBlocking { gate.beginPrivate() }!!.name).login)
    }

    @Test fun aRegularProfileBeginsWithNothingOfAPrivateOne() {
        start()
        engine.writesList()
        start()
        privately()
        assertNull(loginOf(other, start(me, other)))
    }

    /** A regular profile that comes up behind a private name stays its person's, by its mark, and the session takes another one. */
    @Test fun aRegularFolderBehindAPrivateNameGoesBack() {
        signIn(start(me, other)!!.getValue(other), "theirs")
        engine.writesList()
        val at = folders.entries.single { it.value.login == "theirs" }.key
        folders[200] = folders.remove(at)!!
        loseList()
        note = NoteRead.Unreadable
        start()
        engine.writesList()
        counter = 199
        start()
        val session = runBlocking { gate.beginPrivate() }!!
        assertEquals(201 to null, engine.names.getValue(session.name) to engine.folder(session.name).login)
        assertFalse(thrown.any { engine.names[it] == 200 }, "nobody deletes it")
        engine.writesList()
        val names = start(me, other)
        tidies()
        assertEquals("theirs", loginOf(other, names))
    }

    /** Wherever a session is cut off, listed or not: after two quiet starts nothing of it is there, and the note is as short as before. */
    @Test fun nothingOfASessionIsLeftWhereverItEnds() {
        for (isListed in listOf(true, false)) for (steps in 0..8) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            signIn(start()!!.getValue(me), "mine")
            engine.writesList()
            start()
            stepsLeft = steps
            val isWhole = try { gate.endPrivate(privately()); true } catch (_: Killed) { false }
            stepsLeft = Int.MAX_VALUE
            if (isListed) engine.writesList()
            repeat(2) {
                start()
                tidies()
                engine.writesList()
            }
            val why = "listed $isListed, $steps steps, whole $isWhole"
            assertEquals(0, privateFolders(), why)
            assertEquals(emptySet<String>(), thrown, why)
            assertEquals("mine", loginOf(me, start()), why)
            assertEquals(1, engine.names.size, "$why: ${engine.names}")
        }
    }

    /** Killed before its wipe, and not listed: the next start empties it. */
    @Test fun aLostSessionIsEmptiedByTheNextStart() {
        for (isRegularLost in listOf(false, true)) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            signIn(start()!!.getValue(me), "mine")
            if (!isRegularLost) engine.writesList()
            start()
            privately()
            assertEquals("mine", loginOf(me, start()))
            assertTrue(gate.hasOldPrivate)
            tidies()
            assertFalse(gate.hasOldPrivate)
            assertEquals(0, privateFolders(), "the regular one lost too: $isRegularLost")
        }
    }

    /** The person's own keep theirs as long as every profile is listed: each such site would have to ask again. */
    @Test fun noStartKeepsTheSitesOfALostSession() {
        val name = start()!!.getValue(me)
        engine.folder(name).site = "own"
        engine.writesList()
        engine.folder(privately().name).site = "private"
        engine.writesList()
        val _ = start()
        assertEquals("own", engine.folder(name).site)
        // And once more, as after a start that ended before its profiles were listed.
        repeat(2) {
            loseList()
            folders.values.last().site = "private"
            val _ = start()
            assertEquals(emptyList<String>(), folders.values.mapNotNull { it.site })
        }
    }

    @Test fun withoutTheNoteNoStartKeepsTheSitesEither() {
        val _ = start()
        engine.folder(privately().name).site = "private"
        engine.writesList()
        note = NoteRead.Missing
        val _ = start()
        assertEquals(emptyList<String>(), folders.values.mapNotNull { it.site })
    }

    /** Nobody knows the name of the session any more. What a page stored goes all the same, listed or not, also when Plain ends before the tidying, and nobody's login goes with it. */
    @Test fun withoutTheNoteNothingOfAPrivateSessionStays() {
        for (lost in listOf(NoteRead.Unreadable, NoteRead.Missing)) for (isListLost in listOf(false, true)) for (isKilled in listOf(false, true)) for (isWritten in listOf(false, true)) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            val names = start(me, other)!!
            signIn(names.getValue(me), "mine")
            signIn(names.getValue(other), "theirs")
            engine.writesList()
            val _ = start(me, other)
            val _ = privately()
            note = lost
            if (isListLost) loseList()
            val why = "note $lost, list lost $isListLost, killed before the tidying $isKilled, new list written $isWritten"
            val _ = start(me, other)
            if (!isKilled) {
                tidies()
                assertEquals(0, privateFolders(), why)
            }
            if (isWritten) engine.writesList()
            val _ = start(me, other)
            tidies()
            // Else the way to it takes more than one start.
            if (isWritten || !isKilled) assertEquals(0, privateFolders(), why)
            engine.writesList()
            repeat(5) {
                val _ = start(me, other)
                tidies()
                engine.writesList()
            }
            val found = start(me, other)
            assertEquals(0, privateFolders(), why)
            assertEquals(listOf("mine", "theirs"), listOf(me, other).map { loginOf(it, found) }, why)
            assertEquals(emptySet<String>(), thrown, why)
            assertEquals(2, engine.names.size, "$why: ${engine.names}")
        }
    }

    /**
     * Wherever such a start ends, the next ones go on: the note may look whole before the search went to its end. A known limit: without note and list it looks like the first start of all, and one that
     * ends before any mark was read leaves nothing that tells them apart.
     */
    @Test fun withoutNoteAndListAKillOnTheWayKeepsNothingPrivate() {
        for (lost in listOf(NoteRead.Unreadable, NoteRead.Missing)) for (steps in 0..12) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            signIn(start()!!.getValue(me), "mine")
            engine.writesList()
            val _ = start()
            val session = privately()
            // Further than the next search for the person's own goes.
            folders[40] = folders.remove(engine.names.getValue(session.name))!!
            note = lost
            loseList()
            stepsLeft = steps
            try { val _ = start() } catch (_: Killed) { /* the next one goes on */ }
            stepsLeft = Int.MAX_VALUE
            if (lost == NoteRead.Missing && (note as? NoteRead.Found)?.note?.regular?.isEmpty() == true) continue
            repeat(7) {
                val _ = start()
                tidies()
                engine.writesList()
            }
            assertEquals(0 to "mine", privateFolders() to loginOf(me, start()), "note $lost, $steps steps")
        }
    }

    /** The search for a regular profile finds it before it loads a private one, so that one can go in this run, and no start keeps its site. */
    @Test fun theSearchForAnotherLeavesAPrivateOneToBeDeleted() {
        val _ = start()
        engine.writesList()
        val _ = start()
        val session = privately().name
        engine.folder(session).site = "private"
        engine.writesList()
        signIn(runBlocking { gate.turn(me) }!!, "mine")
        assertEquals("mine", loginOf(me, start()))
        assertEquals(emptyList<String>(), folders.values.mapNotNull { it.site })
        assertFalse(session in engine.loaded)
        tidies()
        assertFalse(session in engine.names())
    }

    /** What is made on the way to a session that is not listed stays loaded, as a session does. One start goes half as far as sessions may, and the next one goes on from there. */
    @Test fun theWayToAFolderFarAwayTakesMoreThanOneStart() {
        val most = FixedChoices.privateProfilesPerProcess
        val _ = start()
        engine.writesList()
        folders[counter + 60] = Folder("private")
        note = NoteRead.Found((note as NoteRead.Found).note.copy(thrown = setOf("private-0123456789abcdef-60")))
        val left = List(4) {
            val _ = start()
            tidies()
            assertTrue(engine.loaded.size <= most / 2, "${engine.loaded}")
            assertFalse(gate.hasOldPrivate, "no more in this run")
            assertTrue(runBlocking { gate.beginPrivate() } != null, "there is room for sessions")
            engine.writesList()
            privateFolders() to thrown.count { it.endsWith("-60") }
        }
        assertEquals(listOf(1 to 1, 1 to 1, 0 to 1, 0 to 0), left)
    }

    /** The end may come in the middle of the tidying. The next start still sees how far the way was gone, so nobody goes it twice. */
    @Test fun aStartThatIsCutOffKeepsTheWayThatWasGone() {
        val most = FixedChoices.privateProfilesPerProcess
        val _ = start()
        engine.writesList()
        folders[counter + 60] = Folder("private")
        note = NoteRead.Found((note as NoteRead.Found).note.copy(thrown = setOf("private-0123456789abcdef-60")))
        val _ = start()
        tidies()
        engine.writesList()
        val _ = start()
        repeat(most / 2) { assertTrue(gate.deleteNext()) }
        engine.writesList()
        repeat(3) {
            val _ = start()
            tidies()
            engine.writesList()
        }
        assertEquals(0 to emptySet<String>(), privateFolders() to thrown)
    }

    /** Both together have one bound, whichever comes first. */
    @Test fun namesOnTheWayCountAsSessions() {
        val most = FixedChoices.privateProfilesPerProcess
        val _ = start()
        engine.writesList()
        val before = note
        for (isWayFirst in listOf(true, false)) {
            note = NoteRead.Found((before as NoteRead.Found).note.copy(thrown = setOf("private-0123456789abcdef-90")))
            val _ = start()
            if (isWayFirst) tidies() else repeat(most - 5) { val _ = privately() }
            if (isWayFirst) while (runBlocking { gate.beginPrivate() } != null) { /* as many as there may be */ } else tidies()
            assertEquals(most, engine.loaded.size, "the way first: $isWayFirst")
        }
    }

    /** What a clear left has a mark, also when no note knows it. So it is not private, and is not emptied for being unknown. */
    @Test fun whatHasAMarkIsNotEmptiedForAPrivateOne() {
        signIn(start()!!.getValue(me), "before")
        signIn(runBlocking { gate.turn(me) }!!, "mine")
        engine.writesList()
        note = NoteRead.Unreadable
        val _ = start()
        tidies()
        assertEquals(listOf("before", "mine"), folders.values.mapNotNull { it.login }.sorted())
    }

    /** Whoever opens a private tab meanwhile would wait for as long as the engine is silent. */
    @Test fun aTidyingThatGetsNoAnswerFreesTheGate() {
        val _ = start()
        engine.writesList()
        val _ = start()
        val _ = privately()
        isOnSlowClock = true
        limit = 200.milliseconds
        for (isWipeSilent in listOf(true, false)) {
            val _ = start()
            if (isWipeSilent) answers = false else hasCookies = { awaitCancellation() }
            assertTrue(gate.deleteNext())
            assertTrue(gate.isBusy)
            answers = true
            hasCookies = { false }
            assertTrue(runBlocking { withTimeoutOrNull(5.seconds) { gate.beginPrivate() } } != null, "the whole wipe $isWipeSilent")
        }
    }

    /** No wipe begins in the turn in which a view goes, neither the first nor the one after a view that stayed too long. */
    @Test fun aWipeBeginsInATurnAfterTheLastViewWent() {
        val turns = MainTurns()
        val _ = start()
        for (staysLong in listOf(false, true)) {
            main = turns
            if (staysLong) viewLimit = 50.milliseconds
            val _ = start()
            val session = privately()
            wiped.clear()
            val views = List(2) { Job() }
            turns.turn { gate.endPrivate(session, views) }
            // The beginning, and the turn that it waits for.
            while (!turns.isEmpty) turns.next()
            if (staysLong) {
                while (wiped.isEmpty()) turns.next()
                assertEquals(PASSES, wiped.size, "it does not wait for ever")
            } else assertEquals(emptyList<Int>(), wiped)
            val before = wiped.size
            val _ = views[0].complete()
            while (!turns.isEmpty) turns.next()
            assertEquals(before, wiped.size, "one is still there")
            turns.turn {
                val _ = views[1].complete()
                assertEquals(before, wiped.size, "in the turn in which it goes")
            }
            assertEquals(before, wiped.size, "at the end of that turn")
            turns.next()
            assertEquals(before + PASSES, wiped.size)
            assertTrue(turns.isEmpty)
        }
    }

    /** An engine that never says whether cookies are left holds the first wipe, and not the one after the last view. */
    @Test fun theLastWipeComesAlsoAfterOneWithoutAnAnswer() {
        val turns = MainTurns()
        val _ = start()
        main = turns
        viewLimit = 50.milliseconds
        val _ = start()
        val session = privately()
        wiped.clear()
        val view = Job()
        hasCookies = { awaitCancellation() }
        turns.turn { gate.endPrivate(session, listOf(view)) }
        while (wiped.size < PASSES) turns.next()
        hasCookies = { false }
        turns.turn { val _ = view.complete() }
        while (wiped.size < 2 * PASSES) turns.next()
    }

    /** The last name of a search comes by the person's profile, so it is theirs. The others that the search loaded are nobody's all the same, and what is in them goes. */
    @Test fun aProfileBehindTheLastNameOfASearchHidesNoPrivateFolder() {
        for (isKilled in listOf(false, true)) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            val name = start()!!.getValue(me)
            signIn(name, "mine")
            val at = engine.names.getValue(name)
            // The look at the first one takes one place, and the search has the others.
            folders[FixedChoices.profileSearchMost + 1] = folders.remove(at)!!
            folders[3] = Folder("private")
            loseList()
            note = NoteRead.Unreadable
            assertEquals("mine", loginOf(me, start()))
            assertEquals(FixedChoices.profileSearchMost + 1, engine.names.getValue((note as NoteRead.Found).note.regular.getValue(me).name))
            assertEquals(1, privateFolders())
            if (!isKilled) {
                tidies()
                assertEquals(0, privateFolders(), "in the same run")
            }
            engine.writesList()
            val names = start()
            tidies()
            assertEquals(0 to 0, privateFolders() to thrown.size, "killed before the tidying: $isKilled")
            assertEquals("mine", loginOf(me, names))
        }
    }

    /** A regular name without a mark, and no note: what is in the profile may be private, so it goes. */
    @Test fun aRegularNameWithoutAMarkMayBeAPrivateFolder() {
        for (isListLost in listOf(false, true)) for (isSearchShort in listOf(false, true)) {
            folders.clear()
            loseList()
            note = NoteRead.Missing
            signIn(start()!!.getValue(me), "mine")
            engine.writesList()
            // Its number is a count of clears, and says nothing of the way to it, which is longer than the search for the person's own.
            counter = 50
            val _ = start()
            val _ = engine.make("regular.${other.iosText}.1")
            engine.folder("regular.${other.iosText}.1").login = "private"
            engine.writesList()
            note = NoteRead.Unreadable
            // A whole search leaves a name that leads as far as any. One that its limit ends does not.
            if (isSearchShort) perMark = 110.milliseconds
            val _ = start()
            perMark = Duration.ZERO
            assertTrue("regular.${other.iosText}.1" in thrown)
            engine.writesList()
            if (isListLost) loseList()
            repeat(if (isListLost) 8 else 2) {
                val _ = start()
                tidies()
                engine.writesList()
            }
            assertEquals(0 to 0, privateFolders() to thrown.size, "list lost $isListLost, search cut short $isSearchShort")
            assertEquals("mine", loginOf(me, start()))
        }
    }

    @Test fun theFirstStartOfAllIsNoLostNoteTwice() {
        repeat(3) {
            val _ = start()
            engine.folder(privately().name).site = "private"
            engine.writesList()
        }
        assertEquals(1, forgets)
    }

    /** A Plain from before the note: there are listed profiles with marks. */
    @Test fun anUpdateWithoutANoteIsNoLostNoteTwice() {
        signIn(start()!!.getValue(me), "mine")
        engine.writesList()
        note = NoteRead.Missing
        forgets = 0
        repeat(3) {
            assertEquals("mine", loginOf(me, start()))
            engine.writesList()
        }
        assertEquals(1, forgets)
    }

    /**
     * A regular profile may stand on the way to a private one that is not listed. It goes back to its person, by its mark, and the private one behind it is emptied.
     */
    @Test fun aLostSessionFarBehindTheListIsEmptiedToo() {
        signIn(start(me, other)!!.getValue(other), "theirs")
        engine.writesList()
        val at = engine.names.getValue((note as NoteRead.Found).note.regular.getValue(other).name)
        folders[counter + 6] = folders.remove(at)!!
        folders[counter + 8] = Folder("private")
        list = list.filterValues { it != at }
        note = NoteRead.Found((note as NoteRead.Found).note.run { copy(thrown = setOf("private-0123456789abcdef-8"), regular = regular - other) })
        start()
        tidies()
        assertEquals(0, privateFolders())
        assertEquals(setOf(me, other), (note as NoteRead.Found).note.regular.keys)
        engine.writesList()
        assertEquals("theirs", loginOf(other, start(me, other)))
    }

    /** Forty sessions in one run, and the end comes right after the last: the list has the others, so one new name is enough. */
    @Test fun theSessionsThatTheEngineListsAreNotLookedFor() {
        start()
        repeat(5) { privately() }
        engine.writesList()
        privately()
        start()
        tidies()
        assertEquals(0, privateFolders())
        assertEquals(1, engine.loaded.count { it.startsWith("private-") })
    }

    @Test fun oldPrivateProfilesGoFirst() {
        start()
        engine.writesList()
        start()
        privately()
        assertTrue(runBlocking { gate.turn(me) } != null)
        engine.writesList()
        start()
        val before = engine.names().size
        assertTrue(gate.hasOldPrivate && gate.deleteNext())
        assertEquals(0, privateFolders())
        assertEquals(before - 1, engine.names().size)
        assertFalse(gate.hasOldPrivate)
        assertTrue(gate.deleteNext(), "the one that was cleared goes after it")
    }

    /** Each session has a name of its own, for good, and is emptied once at its end. */
    @Test fun theEndOfASessionEmptiesItOnceAndNoNameComesTwice() {
        val names = mutableListOf<String>()
        repeat(4) {
            start()
            tidies()
            repeat(3) {
                val session = privately()
                names += session.name
                wiped.clear()
                gate.endPrivate(session)
                assertEquals(0 to 1, privateFolders() to wiped.toSet().size)
                assertEquals(PASSES, wiped.size, "one wipe")
                assertFalse(gate.hasOldPrivate, "this run cannot delete it")
            }
            if (it % 2 == 0) engine.writesList()
        }
        assertEquals(names.size, names.toSet().size)
    }

    /** The next session does not wait for the wipe of the one before. */
    @Test fun aSessionBeginsWhileTheWipeOfTheOneBeforeRuns() {
        start()
        val before = privately()
        silentPasses = 1
        gate.endPrivate(before)
        assertFalse(gate.isBusy)
        val next = runBlocking { gate.beginPrivate() }!!
        assertNotEquals(before.name, next.name)
        signIn(next.name, "private too")
        late.forEach { it() }
        assertEquals(1, privateFolders(), "the late answer empties its own alone")
    }

    /** A wipe before the first load that fails is no reason yet to say that private tabs do not work. */
    @Test fun afterAFailedWipeOneMoreProfileIsTried() {
        isOnSlowClock = true
        start()
        start()
        silentPasses = 1
        // The first one leaves nothing of the limit.
        perWipe = limit
        val first = runBlocking { gate.beginPrivate() }
        assertEquals(2, engine.loaded.count { it.startsWith("private-") }, "each has the whole time")
        assertTrue(first != null)
        wipesWork = false
        assertNull(runBlocking { gate.beginPrivate() })
        assertEquals(4, engine.loaded.count { it.startsWith("private-") })
        wipesWork = true
        assertTrue(runBlocking { gate.beginPrivate() } != null, "the next session tries again")
    }

    /** The engine keeps every profile that it has loaded until the process ends. */
    @Test fun aRunOfPlainHasSoManySessions() {
        start()
        repeat(FixedChoices.privateProfilesPerProcess) { gate.endPrivate(privately()) }
        val before = engine.names.size
        assertNull(runBlocking { gate.beginPrivate() })
        assertEquals(before, engine.names.size)
        assertTrue(runBlocking { gate.turn(me) } != null, "a clear goes on")
        start()
        assertTrue(runBlocking { gate.beginPrivate() } != null)
    }

    @Test fun withAFullDiskNoSessionBegins() {
        start()
        val before = engine.names.size
        isDiskFull = true
        assertNull(runBlocking { gate.beginPrivate() })
        assertEquals(before, engine.names.size, "its name must be on the disk first")
    }

    /** The regular profiles are in their place before any private name is made. */
    @Test fun noSessionBeginsBeforeTheOthersAreSettled() {
        wipesWork = false
        assertNull(start())
        wipesWork = true
        assertNull(runBlocking { gate.beginPrivate() })
    }

    /** A search takes one count, whatever it finds, so that none is above the seconds of a note that is made anew. */
    @Test fun aSearchTakesOneCount() {
        start()
        val before = (note as NoteRead.Found).note.asked
        start()
        assertEquals(before + 1, (note as NoteRead.Found).note.asked)
    }

    /**
     * Many starts in a row, as a phone has them when nothing from outside damages a file and its clock is right. A start or a clear ends after any step, the disk may be full, profiles are listed at any time or
     * never, and a profile may be missing from the list of Plain's own for a while. Every seed goes to its end, and no login is ever lost before [FEWEST] new profiles were made and none of them listed.
     */
    @Test fun aPhoneThatNobodyDamagesKeepsEveryLogin() = walk("sound phone", lives = 60, damage = 0).also { assertTrue(fewest >= FEWEST, "after $fewest folders"); assertTrue(quiet > SEEDS / 4, "$quiet") }

    /** With the clock right, a note that is lost once costs nobody anything that a whole one would not have. */
    @Test fun oneLostNoteKeepsEveryLogin() = walk("one lost note", lives = 30, damage = 0, isNoteLostOnce = true).also { assertTrue(fewest >= FEWEST_WITHOUT_A_NOTE, "after $fewest folders") }

    /**
     * As before, and now and then the list or the note is lost, or the clock is set back. After each start the note can be read, every person has a profile of their own, and in it what they left there, and
     * nothing else. Two known limits can cost a person their own login, and nobody ever gets another's: a profile that no search reaches, and a mark of later. Each time is counted, and the life goes on.
     */
    @Test fun noOrderOfEndsAndLossesTakesOrMixesALogin() {
        walk("damaged phone", lives = 14, damage = DAMAGE)
        assertTrue(touched <= SEEDS / 2, "most seeds meet neither, $touched")
    }

    private fun walk(what: String, lives: Int, damage: Int, isNoteLostOnce: Boolean = false) {
        var starts = 0
        val red = mutableListOf<String>()
        try {
            for (seed in 1..SEEDS) {
                val before = lost.values.sum()
                try { starts += livesOf(seed, lives, damage, isNoteLostOnce) } catch (wrong: AssertionError) { red += "$what, ${wrong.message}" }
                if (lost.values.sum() > before) touched++
            }
        } finally {
            red.forEach { println("RED $it") }
            println("WALK $what: $SEEDS seeds, ${red.size} red, $starts starts, $touched seeds met a limit, $lost, fewest folders taken without a list before one was out of reach ${fewest.takeIf { it < Int.MAX_VALUE } ?: "none"}")
        }
        assertTrue(red.isEmpty()) { "${red.size} of $SEEDS seeds, the first: ${red.first()}" }
        assertTrue(starts > SEEDS * lives / 2, "most lives begin, $starts")
    }

    /** What the lives met, and what it cost: of the logins that were there before a start, those that are gone, and those that were cleared and came back. */
    private val lost = listOf("out of reach", "a mark of later", "gone, out of reach", "back, out of reach", "gone, a mark of later", "back, a mark of later").associateWithTo(LinkedHashMap()) { 0 }
    private var touched = 0

    /** Lives after which nothing private may be left. */
    private var quiet = 0

    /** New profiles, by a clear or a beginning, since all that are in use were listed, and the fewest after which one was out of reach. */
    private var taken = 0
    private var fewest = Int.MAX_VALUE
    private fun met(what: String) { lost[what] = lost.getValue(what) + 1 }

    /** @param damage one start in so many has a loss of each kind before it. 0: none ever, and then no limit counts as an excuse */
    private fun livesOf(seed: Int, lives: Int, damage: Int, isNoteLostOnce: Boolean): Int {
        val random = Random(seed)
        val noteGoes = if (isNoteLostOnce) random.nextInt(1, lives) else null
        fun oneIn(many: Int) = random.nextInt(many) == 0
        fun isDamaged() = damage > 0 && oneIn(damage)
        fun countOf(id: UUID, folder: Folder?) = folder?.mark?.removePrefix("regular.")?.split('.')?.takeIf { it.size == 2 && uuidOrNull(it[0]) == id }?.get(1)?.toInt() ?: 0
        val story = mutableListOf("seed $seed")
        val logins = HashMap<UUID, String?>()
        val used = HashMap<UUID, Int>()
        // A clear that was cut off left a mark with a higher count. Without a note it counts, and the clear is done after all.
        val mayBeCleared = HashSet<UUID>()
        // Past its bound a search finds nobody: a known limit.
        val outOfReach = HashSet<UUID>()
        // Counts given while the clock is behind can be lower than that of a profile that was out of reach. Without a note that one is taken for the later.
        val laterMark = HashSet<UUID>()
        var isClockBehind = false
        // Without a note a search has only its bound: a known limit.
        var isPrivateOutOfReach = false
        var ids = listOf(me)
        var starts = 0
        folders.clear()
        loseList()
        note = NoteRead.Missing
        date = TODAY
        taken = 0
        stepsLeft = Int.MAX_VALUE
        writesLeft = Int.MAX_VALUE
        // Opened, cleared and ended at once, again and again, so that nothing is ever listed. No phone has one life in four like that: with the share of a real one no walk would ever meet the limit.
        val isHasty = oneIn(4)
        beside = { if (!isHasty && oneIn(8)) engine.writesList() }
        // Only one that joins others: a new profile's first mark has nothing to fall back on.
        isMarkWritten = { !isDamaged() }
        repeat(lives) { life ->
            // Missing together with the list looks like a first start: a known limit.
            if (starts > 0 && note !is NoteRead.Missing) if (isDamaged()) loseList().also { story += "list lost" }
            if (note is NoteRead.Found && (life == noteGoes || isDamaged())) note = (if (list.keys.any { it.startsWith("regular.") } && oneIn(2)) NoteRead.Missing else NoteRead.Unreadable).also { story += "note $it" }
            if (ids.size < 3 && oneIn(4)) ids = ids + listOf(other, third)[ids.size - 1]
            if (note !is NoteRead.Found) mayBeCleared += used.filter { (id, at) -> folders.values.any { countOf(id, it) > countOf(id, folders[at]) } }.keys
            if (note !is NoteRead.Found && isClockBehind) for ((id, at) in used) if (folders.any { (number, it) -> number != at && it.login != null && countOf(id, it) >= countOf(id, folders[at]) } && laterMark.add(id)) met("a mark of later")
            if (note !is NoteRead.Found && folders.any { (number, it) -> it.login?.startsWith("private") == true && number !in list.values && number > counter + FixedChoices.profileSearchMost }) isPrivateOutOfReach = true
            for ((id, at) in used) if (at !in list.values && at > counter + FixedChoices.profileSearchMost + 1 && outOfReach.add(id)) met("out of reach").also { fewest = minOf(fewest, taken); story += "${ids.indexOf(id)} is out of reach" }
            if (CLOCKS && isDamaged()) random.nextLong(36_000_000).let { date = if (it % 4 == 0L) 0 else date - it }.also { isClockBehind = true; story += "the clock is behind" }
            if (oneIn(3)) stepsLeft = random.nextInt(40)
            if (oneIn(6)) writesLeft = random.nextInt(4)
            if (oneIn(5)) date += FixedChoices.profileMarkRenewal.inWholeMilliseconds
            // A profile that the caller did not ask for is not over.
            val asked = ids.filter { it == me || !oneIn(8) }.shuffled(random)
            story += "start of ${asked.map(ids::indexOf)}, $stepsLeft steps and $writesLeft writes left"
            var isAlive = true
            val names = try { start(*asked.toTypedArray()) } catch (_: Killed) { null.also { isAlive = false } } catch (wrong: IllegalStateException) { throw AssertionError("$story", wrong) }
            stepsLeft = Int.MAX_VALUE
            writesLeft = Int.MAX_VALUE
            if (names == null) {
                if (isAlive) assertFalse(gate.deleteNext(), "$story")
                if (!isHasty && oneIn(2)) engine.writesList()
                return@repeat
            }
            starts++
            for (id in asked) {
                val login = loginOf(id, names)
                if (login != logins[id] && !(login == null && id in mayBeCleared)) {
                    val why = if (id in outOfReach) "out of reach" else "a mark of later"
                    assertTrue(id in outOfReach || id in laterMark, "$story: ${ids.indexOf(id)} has $login and not ${logins[id]}")
                    assertTrue(login == null || login.endsWith(" of ${ids.indexOf(id)}"), "$story: ${ids.indexOf(id)} has $login, which is another's")
                    met("${if (login == null) "gone" else "back"}, $why")
                }
                logins[id] = login
                used[id] = engine.names.getValue(names.getValue(id))
            }
            mayBeCleared -= asked
            outOfReach -= asked
            laterMark -= asked
            assertEquals(ids.count { it in (note as NoteRead.Found).note.regular }, (note as NoteRead.Found).note.regular.values.mapTo(HashSet()) { engine.names[it.name] ?: it.name }.size, "$story: a folder for each")
            fun signsIn(id: UUID, name: String) { "life $life of ${ids.indexOf(id)}".let { signIn(name, it); logins[id] = it } }
            for (id in asked) if (oneIn(2)) signsIn(id, names.getValue(id))
            if (isHasty || oneIn(2)) {
                val id = asked.random(random)
                fun entry() = (note as NoteRead.Found).note.regular.getValue(id)
                val before = entry()
                if (oneIn(2)) stepsLeft = random.nextInt(7)
                story += "clear of ${ids.indexOf(id)}, $stepsLeft steps left"
                val turned = try { runBlocking { gate.turn(id) } } catch (_: Killed) { null.also { isAlive = false } }
                stepsLeft = Int.MAX_VALUE
                assertEquals(turned != null, entry() != before, "$story")
                if (turned != null) {
                    logins[id] = null
                    used[id] = engine.names.getValue(turned)
                    if (oneIn(2)) signsIn(id, turned)
                }
            }
            if (isAlive && oneIn(2)) {
                if (oneIn(2)) stepsLeft = random.nextInt(9)
                story += "private session, $stepsLeft steps left"
                val held = HashMap<UUID, String?>().also { for (id in asked) it[id] = engine.folder((note as NoteRead.Found).note.regular.getValue(id).name).login }
                try {
                    val session = runBlocking { gate.beginPrivate() }
                    if (session != null) {
                        assertNull(engine.folder(session.name).login, "$story")
                        signIn(session.name, "private of life $life")
                        if (oneIn(2)) gate.endPrivate(session)
                    }
                } catch (_: Killed) { isAlive = false }
                stepsLeft = Int.MAX_VALUE
                for (id in asked) assertEquals(held[id], engine.folder((note as NoteRead.Found).note.regular.getValue(id).name).login, "$story: ${ids.indexOf(id)}'s own")
            }
            if (isAlive) { val _ = gate.renewMarks() }
            if (isAlive) repeat(random.nextInt(200)) { val _ = gate.deleteNext() }
            if (!isHasty && oneIn(2)) engine.writesList()
            story += "then ${where()}"
        }
        if (damage == 0 && !isPrivateOutOfReach) {
            // What is far away takes up to four starts for each run that lost some. What was stored goes on the way.
            var ends = 0
            while (ends++ < 2 || thrown.isNotEmpty() && ends < 40) {
                assertTrue(start(*ids.toTypedArray()) != null)
                story += "last start ${where()}"
                tidies()
                engine.writesList()
                story += "tidied ${where()}"
            }
            assertEquals(0 to 0, privateFolders() to thrown.size, "$story: of the private sessions")
            quiet++
        }
        return starts
    }

    /** An answer may come when its time is long over. The profile that it was for is given up by then, so it takes nothing from anybody. */
    @Test fun aWipeWhoseAnswerIsLateTakesNothingFromAnybody() {
        silentPasses = 1
        val names = start()!!
        val name = names.getValue(me)
        signIn(name, "mine")
        assertEquals(1, late.size)
        late.forEach { it() }
        assertEquals("mine" to name, engine.folder(name).run { login to mark })
    }

    /** The one who asked has gone, just as the note was written. What is known here goes to the disk again with the next one's turn. */
    @Test fun aTurnWhoseCallerLeavesIsKnownHereAsOnTheDisk() {
        disk = Dispatchers.Default
        start(me, other)
        lateinit var job: Job
        val isAsked = CompletableDeferred<Unit>()
        val before = (note as NoteRead.Found).note.regular.getValue(me).name
        written = { if (it.regular.getValue(me).name != before) job.cancel() }
        runBlocking(Dispatchers.Default) {
            job = launch {
                isAsked.await()
                gate.turn(me)
            }
            isAsked.complete(Unit)
            job.join()
        }
        written = {}
        val turned = (note as NoteRead.Found).note.regular.getValue(me)
        assertNotEquals(before, turned.name)
        assertTrue(job.isCancelled, "the caller has gone")
        val _ = runBlocking { gate.turn(other) }
        assertEquals(turned, (note as NoteRead.Found).note.regular.getValue(me))
    }

    /** Whoever asked with a limit of his own hears of his own, and not that the profile cannot be used. */
    @Test fun theLimitOfACallerIsHis() {
        start()
        answers = false
        var wentOn = false
        assertNull(runBlocking {
            withTimeoutOrNull(100.milliseconds) {
                gate.turn(me)
                wentOn = true
            }
        })
        assertFalse(wentOn)
    }

    @Test fun aWipeThatFailsGivesNoProfile() {
        wipesWork = false
        assertNull(start())
        wipesWork = true
        assertNotEquals(null, start())
    }

    /** One limit for all tries together, and then the same as for a wipe that fails. */
    @Test fun anEngineThatDoesNotAnswerIsWaitedForOnce() {
        val before = start()!!
        signIn(before.getValue(me), "mine")
        engine.writesList()
        start()
        answers = false
        limit = 100.milliseconds
        gate = ProfileGate(engine, CoroutineScope(Dispatchers.Unconfined), notes, false, TimeSource.Monotonic, Dispatchers.Unconfined, limit)
        runBlocking { gate.settle(listOf(me)) }
        val since = TimeSource.Monotonic.markNow()
        assertNull(runBlocking { gate.turn(me) }, "a clear hears that it did not work")
        note.let { assertEquals(before.getValue(me), (it as NoteRead.Found).note.regular.getValue(me).name) }
        note = NoteRead.Missing
        folders.clear()
        loseList()
        assertNull(start(), "a first start")
        assertTrue(since.elapsedNow() < 5.seconds)
        answers = true
        limit = 15.seconds
        assertNotEquals(null, start())
    }

    @Test fun aFullDiskGivesNoNewProfileAndKeepsTheOldOne() {
        isDiskFull = true
        assertNull(start())
        isDiskFull = false
        val names = start()
        engine.writesList()
        isDiskFull = true
        assertEquals(names, start())
    }

    /** Without its mark nothing tells whose a profile is. So nobody gets it, and the person signs in anew. */
    @Test fun aMissingMarkWithTheListOrTheNoteLostGivesNobodyTheLogin() {
        for (isListLost in listOf(true, false)) {
            folders.clear()
            note = NoteRead.Missing
            loseList()
            val name = start()!!.getValue(me)
            signIn(name, "somebody's")
            engine.folder(name).mark = null
            engine.writesList()
            if (isListLost) loseList() else note = NoteRead.Unreadable
            assertNull(loginOf(me, start()), "list lost: $isListLost")
        }
    }

    /** Also without a note no name is made that the engine has, so a new profile never begins as an old one. */
    @Test fun withoutANoteNoNameIsMadeTwice() {
        start()
        note = NoteRead.Found(ProfileNote(asked = 400))
        start()
        engine.writesList()
        note = NoteRead.Unreadable
        val old = engine.names()
        start()
        assertTrue(runBlocking { gate.turn(me) }!! !in old)
        assertTrue((note as NoteRead.Found).note.asked > 401)
    }

    /** A test that asks for an empty store gets one, whatever the run before left with the engine. */
    @Test fun anIsolatedRunWithAnEmptyStoreKnowsNobody() {
        signIn(start(isIsolated = true)!!.getValue(me), "of the last run")
        engine.writesList()
        assertEquals("of the last run", loginOf(me, start(isIsolated = true)))
        note = NoteRead.Missing
        val before = engine.names()
        val names = start(isIsolated = true)!!
        assertNull(loginOf(me, names))
        assertFalse(names.getValue(me) in before, "a name that the engine has is loaded with what is in it")
    }

    /** The engine says no for as long as the process lives, and each asking holds the main thread. */
    @Test fun whatTheEngineKeepsIsAskedForOnce() {
        signedInAt(9)
        loseList()
        start()
        refusals = 0
        repeat(5) { assertFalse(gate.deleteNext()) }
        assertEquals(engine.names().size - 1, refusals)
    }

    /** A mark can end by itself, as any cookie can. The list and the note are whole, so the profile stays, and gets its mark again. */
    @Test fun aMissingMarkAloneChangesNothing() {
        val name = start()!!.getValue(me)
        signIn(name, "mine")
        engine.folder(name).mark = null
        engine.writesList()
        wiped.clear()
        val before = note
        assertEquals("mine", loginOf(me, start()))
        assertEquals(before to emptyList<Int>(), note to wiped)
        val _ = gate.renewMarks()
        assertEquals(name, engine.folder(name).mark)
        loseList()
        assertEquals("mine", loginOf(me, start()))
    }

    @Test fun theNoteIsReadAsItWasWritten() {
        start(me, other)
        val now = (note as NoteRead.Found).note
        assertEquals(now, ProfileNote.of(now.text))
        for (cut in 0 until now.text.length) assertNull(ProfileNote.of(now.text.take(cut)))
        // One wrong character may be another profile's name.
        for ((at, was) in now.text.withIndex()) for (wrong in "0Af. \n") if (wrong != was) assertNull(ProfileNote.of(now.text.replaceRange(at, at + 1, "$wrong")), "$at: $wrong")
        fun isRead(regular: Map<UUID, ProfileNote.Entry>) = ProfileNote.of(now.copy(regular = regular).text) != null
        val (mine, theirs) = listOf(me, other).map(now.regular::getValue)
        val search = "regular-search.7.1"
        assertTrue(isRead(mapOf(me to mine.copy(name = search), other to theirs)))
        assertFalse(isRead(mapOf(me to mine.copy(name = search), other to theirs.copy(name = search))), "one name for two")
        assertFalse(isRead(mapOf(me to theirs, other to mine)), "each has the other's mark")
        assertTrue(isRead(mapOf(me to mine.copy(name = theirs.name))), "another name that got this folder")
        assertFalse(isRead(mapOf(me to mine.copy(name = "private-1"))), "a name that the gate never makes")
        assertFalse(isRead(mapOf(me to mine.copy(count = mine.count + 1))), "another count than its mark")
        val session = "private-0123456789abcdef-4"
        fun isReadWith(vararg thrown: String, regular: Map<UUID, ProfileNote.Entry> = now.regular) = now.copy(regular = regular, thrown = thrown.toSet()).let { ProfileNote.of(it.text) == it }
        assertTrue(isReadWith(session, "private-0123456789abcdef-5"))
        assertTrue(isReadWith(regular = mapOf(me to mine.copy(name = session))), "a folder that a private name came by")
        assertFalse(isReadWith(session, regular = mapOf(me to mine.copy(name = session))), "in use and thrown away")
        assertFalse(isReadWith("private-1"))
        assertFalse(isReadWith(mine.name))
    }

    private companion object {
        /** Of one wipe that nothing disturbs. */
        const val PASSES = 2

        const val SEEDS = 300
        const val DAMAGE = 20

        /** `aFolderIsOutOfReachOnceElevenWereTakenWithoutAList` says how it comes about. */
        const val FEWEST = 11

        /** A clock may be set back. */
        const val CLOCKS = true
        /** Two with a profile from before ([afterASearchWithoutANoteTheSecondClearNeedsTheEnginesList]), and the first one of all when there was none ([afterADamagedNoteTheFirstProfileNeedsTheEnginesList]). */
        const val FEWEST_WITHOUT_A_NOTE = 1
        const val TODAY = 1_800_000_000_000
    }
}
