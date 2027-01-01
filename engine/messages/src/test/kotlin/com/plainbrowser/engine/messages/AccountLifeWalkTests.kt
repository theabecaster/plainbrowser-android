package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.NoFolderFlush
import com.plainbrowser.core.messagescore.AccountKey
import com.plainbrowser.core.messagescore.EndReason
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.OwedNote
import com.plainbrowser.core.messagescore.ProofWord
import com.plainbrowser.engine.messages.AccountLife.Who
import com.plainbrowser.engine.messages.SecretItem.Origin
import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir

/**
 * Three people on one phone, in any order: they sign in and out, take each other's place, delete their accounts, are banned, lose their session or its file. The server says nothing, or its answer
 * is lost; the disk is full, or the phone locked. At any look at the disk, the Keystore, Block Store or the server the process dies, whoever asked goes, or somebody does another thing.
 *
 * What each has here and what is owed of them is kept by the walk alone, from what the person did, and compared with what shows, with every file, and at the end with the server.
 */
@ExtendWith(NoFolderFlush::class)
open class AccountLifeWalkTests {
    protected open val isReal get() = false

    private enum class Fault(val words: String) {
        SHOWN("something of somebody who has left is shown"),
        GONE("something of whoever is signed in has gone"),
        WHO("somebody is signed in who cannot be"),
        LEFT("a file still says something of somebody who has left"),
        KEY("a key of a scan is here without its person"),
        KEY_GONE("a key that was made here has gone, and its account is there"),
        LOST("what was to go up has not"),
        BACK("a message that was deleted has come back"),
        MIXED("a note went with somebody else's session"),
        ASKED("the same deletion was asked for as another one"),
        TOKEN("a session is on, and its token is nowhere"),
        ON("a session of somebody who has left is on"),
        UNASKED("a deletion whose answer never came is asked for no more"),
        OWED("something is owed for ever"),
        NOT_OWED("the server is not to hear of a sign-out"),
        TWICE("two at once end the same session"),
        CUT("a start leaves a session without its token"),
        STUCK("a person cannot go on"),
        RETURNED("somebody who has left is signed in again"),
        BOUND("a new session goes on with the device of the one before"),
        UNREAD("a record came up that no other device can read"),
        OPEN("a secret stays in memory"),
        THREW("an error that nobody expects"),
    }

    private enum class Fate { None, Death, Cancel, Beside }

    /** What the walk knows of a person. */
    private class Life(val person: Person) {
        /** Texts of the store and of outside it, since the sign-in after which nothing was here. */
        val here = HashSet<String>()
        val forgotten = HashSet<ID16>()
        val records = HashSet<ID16>()
        var made = false

        /** The key of a scan was stored here, and nothing has happened that takes it away. */
        var hasKey = false

        /** Records that nobody could seal when the last note was made of them, for want of the key: they are of no use to anybody (docs/decisions.md, E15). */
        val unsealed = HashSet<ID16>()
        override fun toString() = person.name
    }

    @TempDir lateinit var temporary: File

    private inner class Walk(private val seed: Int, private val isPrinted: Boolean = false) {
        private val random = Random(seed)
        val story = ArrayList<String>()
        val seen = HashMap<String, Int>()
        private val home = temporary.resolve("walk-$seed")
        private var folders = 0
        private var wrong: Fault? = null
        private val server = LifeServer()
        private val lives = listOf("Ann", "Ben", "Cas").mapIndexed { at, name -> Life(Person(name, at)) }
        private var phone = LifePhone(folder(), isReal)
        private lateinit var process: LifeProcess

        /** Who is signed in as the person sees it, and who else may be, for a work that did not end. */
        private var here: Life? = null
        private val mayBe = HashSet<Life?>()

        /** Something failed after Sign Out: what stands outside may be there until the next good start. */
        private var mayLinger = false

        /** The person has asked to leave since the last sign-in that ended well. */
        private var hasAsked = false

        /** The disk has a Sign Out that waits. */
        private var isWished = false
        /** Only this process knows that the person has left. */
        private var isKnownInMemory = false
        /** The process that knew it is gone. */
        private var hasDied = false
        private var isFull = false

        private fun folder() = home.resolve("${folders++}")
        private fun met(what: String) { seen.merge(what, 1, Int::plus) }
        private fun fault(one: Fault, why: String) { if (wrong == null) { wrong = one; story += "  ! $why" } }

        // The moments

        private var fate = Fate.None
        private var until = 0
        @Volatile private var isWatched = false
        private var call: Job? = null
        private var dead: LifePhone? = null
        private var failsAt = 0

        /** The disk takes everything but the token of the session. */
        private var isPlaceShut = false
        private var wasShut = false

        private fun moment() {
            if (!isWatched || fate == Fate.None || fate == Fate.Beside || --until > 0) return
            if (fate == Fate.Death) { dead = phone.copy(folder()); server.isAskerDead = true } else call!!.cancel()
            met("$fate")
            story += "  $fate"
            fate = Fate.None
        }

        /** Somebody does another thing while the server is asked. */
        private suspend fun beside() {
            if (!isWatched || fate != Fate.Beside || --until > 0) return
            fate = Fate.None
            isWatched = false
            met("Beside")
            val other = lives.random(random)
            try {
                when (random.nextInt(4)) {
                    0, 1 -> { story += "  meanwhile sign out"; hasAsked = true; mayBe += here; mayBe += null; process.life.signOut() }
                    2 -> { story += "  meanwhile $other signs in"; if (other.person !in server.deleted) { mayBe += here; mayBe += other; val _ = signIn(other) } }
                    else -> { story += "  meanwhile pay"; process.life.payOwed() }
                }
            } catch (_: IOException) { mayLinger = true }
            isWatched = true
        }

        private fun start(next: LifePhone) {
            phone = next
            hasDied = true
            server.isAskerDead = false
            process = LifeProcess(phone, server)
            val (made, there) = process to phone
            if (isReal) made.beforeTake = {
                // What the walk asks is no moment of the phone's.
                val was = isWatched
                isWatched = false
                try { taken(made, there) } finally { isWatched = was }
            }
            phone.keys.before = ::moment
            phone.backup.before = { moment() }
            server.before = { server.look(phone); moment(); beside() }
            watchDisk { step, file ->
                if (!file.startsWith(phone.root)) return@watchDisk
                if (failsAt > 0 && --failsAt == 0) { met("a step of the disk fails"); story += "  a step of the disk fails"; mayLinger = true; throw IOException("the disk") }
                if (isPlaceShut && step == "Write" && file.name.startsWith("session") && file.parentFile?.name == "Keys") { mayLinger = true; wasShut = true; throw IOException("shut") }
                if (isFull && step == "Write") { mayLinger = true; throw IOException("full") }
                server.look(phone)
                moment()
            }
        }

        /**
         * A note is made now. The files say whether the key is here, and what the walk knows of the key says whether it may be missing. What an earlier note has is owed as before, and
         * with the key here nothing is excused, whatever was missing earlier.
         */
        private suspend fun taken(process: LifeProcess, phone: LifePhone) {
            if (server.isAskerDead) return
            val (person, records) = process.real.waiting() ?: return
            val life = lives.single { it.person === person }
            val names = phone.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).filterIsInstance<SecretItem.Account>()
            // One of a scan serves the session of that scan alone, and none that was refused.
            val session = process.real.folder.facts().session
            fun serves(origin: Origin) = origin == Origin.Made || origin == Origin.Joined && (session == SeenSession.Damaged || (session as? SeenSession.Stored)?.servingJoinedKey == person.key.publicKey.hex)
            if (names.any { it.account == person.id && it.key == person.key.publicKey && serves(it.origin) }) {
                if (life.unsealed.removeAll(records)) met("a key came back in time")
                return
            }
            if (records.isEmpty()) return
            if (life.hasKey && person !in server.deleted) fault(Fault.LOST, "the key of $person went before the note")
            met("a note without its key")
            life.unsealed += records - noted(process, phone, life)
        }

        private suspend fun noted(process: LifeProcess, phone: LifePhone, life: Life): Set<ID16> = try {
            notes(process, phone, life).flatMapTo(HashSet()) { note -> note.records.map { it.id } }
        } catch (_: IOException) { life.records }

        private suspend fun notes(process: LifeProcess, phone: LifePhone, life: Life): List<OwedNote> {
            val tokens = phone.owed.list().orEmpty().filter { it.startsWith("signout-") && it.endsWith(".note") }.map { ID16.parse(it.removePrefix("signout-").removeSuffix(".note"))!! }
            return (tokens.map { process.notes.note(it) } + process.notes.later(life.person.id)).filterNotNull().filter { it.account == life.person.id }
        }

        /** Null: the process died. False: it failed, or was cancelled. */
        private fun go(what: String, work: suspend () -> Unit): Boolean? {
            story += what
            fate = when (random.nextInt(12)) { 0, 1, 2 -> Fate.Death; 3 -> Fate.Cancel; 4, 5 -> Fate.Beside; else -> Fate.None }
            until = 1 + if (fate == Fate.Beside) random.nextInt(3) else if (random.nextBoolean()) random.nextInt(12) else random.nextInt(120)
            val isCut = isCut()
            failsAt = if (fate == Fate.None && random.nextInt(4) == 0) 1 + random.nextInt(if ("signs in" in what) 8 else 40) else 0
            isPlaceShut = isCut && random.nextBoolean()
            wasShut = false
            dead = null
            mayBe.clear()
            mayBe += here
            val made = lives.filter { it.made }
            var error: Throwable? = null
            runBlocking {
                val job = async(Dispatchers.Default, CoroutineStart.LAZY) { runCatching { work() }.onFailure { error = it } }
                call = job
                isWatched = true
                job.join()
                if (job.isCancelled) error = error ?: CancellationException()
            }
            isWatched = false
            isPlaceShut = false
            fate = Fate.None
            failsAt = 0
            error?.let { if (it !is IOException && it !is CancellationException && it !is StoreRetired) { story += it.stackTraceToString().lines().take(6).joinToString("\n"); fault(Fault.THREW, "$it") } else mayLinger = true }
            val after = dead
            if (after != null) {
                mayLinger = true
                for (life in lives) life.made = life in made
                start(after)
                // Before the start has ended nobody else is there either.
                look()
                if (random.nextInt(4) != 0) begin()
                return null
            }
            if (error == null && !isFull && "  a step" !in story.last()) return true
            return error == null
        }

        /** The session names a token that is not in its place. Two failures in a row seldom meet here, so the walk often leaves from here, and with no way for the token to come to its place. */
        private fun isCut(): Boolean = runBlocking {
            val named = (process.folder.facts().session as? FolderFacts.Session.Here)?.takeIf { !it.isOver }?.token
            named != null && try { process.custody.token(SecretItem.Session)?.use { it.id } != named } catch (_: IOException) { false }
        }

        private fun begin() {
            val _ = go("start") { process.life.start() }
            if (!isFull && phone.keys.wasPhoneUnlocked && !wasShut && "  " !in story.last().take(2)) mayLinger = false
            look()
            if (!mayLinger && runBlocking { process.life.who() }.let { it is Who.Here && !it.isOver } && isCut()) fault(Fault.CUT, "$here")
        }

        // What a person does

        private suspend fun signIn(life: Life): Boolean {
            // The key went with whoever left, and a sign-in that fails brings none.
            if (life !== here) life.hasKey = false
            val lease = process.signIn(life.person, mayLeave = true) ?: return false
            met("signed in")
            val before = life.here.toSet()
            life.hasKey = false
            if (!life.made && random.nextBoolean()) try { process.custody.storeMade(life.person.id, AccountKey()); life.made = true } catch (_: IOException) {}
            try { process.scan(life.person, lease); life.hasKey = !server.isAskerDead } catch (_: IOException) {} catch (_: StoreRetired) {}
            check(before == life.here)
            return true
        }

        private fun come(life: Life) {
            if (life.person in server.deleted) return
            if (here != null && here !== life) met("another one's place")
            if (life === here && isReal && runBlocking { process.real.isLetIn() }) met("a device whose session is replaced")
            val left = named().takeIf { life !== here }
            val isDone = go("${life.person} signs in") { mayBe += life; val _ = signIn(life) }
            look()
            if (isDone == true && here !== life && !isBeside()) fault(Fault.WHO, "the sign-in ended well")
            if (isDone == true && !story.last().startsWith("  ")) isOwed(left)
        }

        private fun isLeaving() = runBlocking { process.life.who() } == Who.Leaving

        private fun front() {
            if (isLeaving()) met("one that waited goes on")
            val _ = go("comes to the front") { if (isLeaving()) mayBe += null; process.life.finishSignOut() }
            look()
        }

        private fun isBeside() = story.takeLast(3).any { it.startsWith("  ") }

        private fun leave() {
            if (here != null) met("signed out")
            val left = named()
            // The Keystore answers nobody for as long as the person asks: only then does a Sign Out have to wait.
            val keys = phone.keys.takeIf { random.nextInt(5) == 0 }
            val isDone = go("sign out" + if (keys != null) ", without the Keystore" else "") {
                hasAsked = true
                mayBe += null
                keys?.isDown = true
                try { process.life.signOut() } finally { keys?.isDown = false }
            }
            look()
            if (isLeaving()) met("a Sign Out that waited")
            if (isDone == true && here != null && !isBeside() && !isLeaving()) fault(Fault.WHO, "the sign-out ended well")
            // One that waits is owed as a whole.
            if (isDone == true && !isLeaving() && !story.last().startsWith("  ")) isOwed(left)
        }

        /** The token of the session that is on, if it is on the disk at all. */
        private fun named(): ID16? = runBlocking {
            val id = (process.folder.facts().session as? FolderFacts.Session.Here)?.takeIf { !it.isOver }?.token
            id?.takeIf { named -> phone.root.resolve("Keys").list().orEmpty().any { named.hex in it } || try { process.custody.token(SecretItem.Session)?.use { it.id } == named } catch (_: IOException) { false } }
        }

        /** Once the person has left, the end of that session is owed: it does not wait for a question whether it is still on. */
        private fun isOwed(left: ID16?) {
            if (left != null && !server.known(left).isOver && phone.root.resolve("Keys").list().orEmpty().none { it == "sign-out-token.${left.hex}" }) fault(Fault.NOT_OWED, "${server.known(left).person}")
        }

        /** A death or a full disk in the store itself is of another step (docs/plan/05, M5.2). */
        private fun live() {
            val life = here ?: return
            if (isFull || !phone.keys.wasPhoneUnlocked || runBlocking { process.life.who() } !is Who.Here) return
            story += "${life.person} writes"
            runBlocking {
                if (isReal && random.nextInt(4) == 0) { process.real.beginEnrollment(); met("an enrollment that was cut short"); return@runBlocking }
                repeat(1 + random.nextInt(3)) {
                    val id = life.records.randomOrNull(random)
                    when (random.nextInt(5)) {
                        0 -> process.folder.store("chat", null, life.new("message"))
                        1 -> life.person.record().let { life.records += it; process.folder.store("record", it, life.new("record")) }
                        2 -> ID16.random().let { life.forgotten += it; process.folder.store("forget", it, life.new("deleted message")) }
                        3 -> process.outside.show("countdown-${random.nextInt(3)}", life.new("countdown"))
                        else -> if (id != null) { life.records -= id; life.forgotten += id; process.folder.store("forget", id, life.new("deleted record")); met("a kept record is deleted") }
                    }
                }
                life.here.clear()
                life.here += process.shown()
            }
        }

        private fun Life.new(what: String) = person.text(what).also { here += it }

        /** The engine hears at its next question that the session is over. */
        private fun hear() {
            val token = try { runBlocking { process.custody.token(SecretItem.Session)?.use { it.id } } } catch (_: IOException) { null } ?: return
            val known = server.known(token)
            if (!known.isOver || server.isSilent || runBlocking { process.life.who() } !is Who.Here) return
            met("a session is over")
            // Any end of its session takes the key of a scan away.
            keyGoes(known.person)
            val isDone = go("the server says that ${known.person}'s session is over, ${known.why}") { process.life.ended(token, ProofWord.No, known.why) }
            if (isDone == true && known.why == EndReason.AccountDeleted) server.told += known.person
            look()
        }

        private fun delete() {
            val life = here ?: return
            val _ = go("${life.person} wants to delete the account") { process.life.wantDeletion() }
            look()
            if (random.nextInt(4) == 0) { val _ = go("and does not") { val _ = process.life.cancelDeletion() } } else {
                val were = server.losesAnswers to server.isSilent
                server.refuses = random.nextInt(5) == 0
                when (random.nextInt(6)) { 0 -> server.losesAnswers = true; 1 -> server.isSilent = true }
                var answer: DeletionAnswer? = null
                val _ = go("sends it") { answer = process.sendDeletion() }
                if (answer != null) met("deletion $answer")
                server.refuses = false
                server.losesAnswers = were.first
                server.isSilent = were.second
                // Somebody else may have signed in meanwhile.
                look()
                if (random.nextInt(3) == 0) damage(2)
            }
            look()
        }

        private fun damage(which: Int = random.nextInt(3)) {
            val (place, content) = when (which) {
                0 -> phone.messages.resolve("session.json") to { text: String -> text.take(9) }
                1 -> phone.owed.resolve("signouts.json") to { text: String -> text.dropLast(1) }
                else -> phone.owed.resolve("deletions.json") to { text: String -> text.dropLast(1) }
            }
            if (!place.exists() || place.length() < 10) return
            // Each entry stays whole: of one that is gone itself nobody can say what it was.
            if (which != 0 && !place.readText().endsWith("]}")) return
            story += "${place.name} is damaged"
            met(place.name)
            if (which == 0) runBlocking {
                val named = (process.folder.facts().session as? FolderFacts.Session.Here)?.token
                val held = try { process.custody.token(SecretItem.Session)?.use { it.id } } catch (_: IOException) { named }
                if (named != held) met("damaged in the middle of a sign-in")
            }
            place.writeText(content(place.readText()))
            start(phone)
        }

        private fun trouble() {
            when (random.nextInt(6)) {
                0 -> server.isSilent = true
                1, 2 -> server.losesAnswers = true
                3 -> isFull = true
                4 -> phone.keys.wasPhoneUnlocked = false
                5 -> phone.backup.isDown = true
            }
            story += "trouble: silent ${server.isSilent}, loses ${server.losesAnswers}, full $isFull, locked ${!phone.keys.wasPhoneUnlocked}, no Block Store ${phone.backup.isDown}"
        }

        private fun allWorks() {
            story += "all works"
            server.isSilent = false
            server.losesAnswers = false
            isFull = false
            phone.keys.wasPhoneUnlocked = true
            phone.backup.isDown = false
        }

        private fun step() {
            val life = lives.random(random)
            val token = here?.let { runCatching { runBlocking { process.custody.token(SecretItem.Session)?.use { it.id } } }.getOrNull() }
            if (random.nextInt(6) == 0) allWorks()
            if (isCut()) met("a sign-in was cut short")
            if (isCut() && random.nextBoolean()) return if (random.nextBoolean()) leave() else come(life)
            when (random.nextInt(24)) {
                0, 1, 2, 3 -> come(life)
                4, 5, 6 -> leave()
                7, 8, 9, 10 -> live()
                11 -> { val _ = go("pay") { process.life.payOwed() }; look() }
                12 -> begin()
                13 -> front()
                14 -> { val _ = go("pay, as after a sign-in") { process.life.payOwed() }; look() }
                15 -> delete()
                16 -> trouble()
                17 -> if (token != null) server.known(token).run { if (!isOver) { isOver = true; why = listOf(null, EndReason.Removed).random(random); if (why == EndReason.Removed) keyGoes(person); story += "the server ends $person's session" } }
                18 -> if (random.nextInt(3) == 0) { server.delete(life.person); story += "${life.person} is deleted elsewhere" }
                19 -> if (server.banned.remove(life.person)) story += "${life.person} is no longer banned" else {
                    server.banned += life.person
                    story += "${life.person} is banned"
                    if (life === here && phone.keys.wasPhoneUnlocked && !isFull && random.nextBoolean() && runBlocking { process.life.who() } is Who.Here) runBlocking { process.folder.banned() }
                }
                20 -> if (token != null) { server.known(token).hasDevice = false; story += "no device" }
                21 -> damage()
                22 -> if (isReal) come(here ?: life) else hear()
                else -> hear()
            }
        }

        private fun keyGoes(person: Person) { lives.single { it.person === person }.hasKey = false }

        // The rules

        private fun look() {
            if (isPrinted) runBlocking { try { print() } catch (_: IOException) {} }
            if (wrong != null) return
            runBlocking {
                val shown = try { process.shown().toSet() } catch (_: IOException) { return@runBlocking }
                when (val who = process.life.who()) {
                    is Who.Here -> {
                        val life = lives.single { it.person.id == who.account }
                        if (life !in mayBe && life !== here) fault(Fault.WHO, "${life.person}")
                        if (life !== here) leaves()
                        if (life === here && isWished) fault(Fault.RETURNED, "${life.person}")
                        if (life !== here) { hasAsked = false; isWished = false }
                        // A full disk took no wish, and the process that knew it is gone: the person is back, and what stood outside was taken away for good.
                        if (life === here && isKnownInMemory && !hasDied) fault(Fault.RETURNED, "${life.person}, without a death")
                        if (life === here && isKnownInMemory) { life.here.removeAll { "countdown" in it && it !in shown }; met("a wish that the disk did not take"); hasAsked = false }
                        isKnownInMemory = false
                        here = life
                        if (shown != life.here) fault(if (life.here.containsAll(shown)) Fault.GONE else Fault.SHOWN, "$shown for ${life.here}")
                    }
                    Who.Nobody -> {
                        val life = here
                        if (life != null && null !in mayBe && life.person !in server.deleted && mayBe.none { it != null && it !== life }) fault(Fault.WHO, "nobody, and ${life.person} has done nothing")
                        if (life != null) leaves()
                        here = null
                        hasAsked = false
                        isWished = false
                        isKnownInMemory = false
                        if (!mayLinger && shown.isNotEmpty()) fault(Fault.SHOWN, "$shown for nobody")
                        if (!mayLinger) lives.forEach(::left)
                    }
                    Who.Damaged -> if (here?.here?.containsAll(shown) == false) fault(Fault.SHOWN, "$shown")
                    Who.Leaving -> {
                        if (!hasAsked) fault(Fault.WHO, "$here has not asked to leave")
                        if (!mayLinger && shown.isNotEmpty()) fault(Fault.SHOWN, "$shown while $here leaves")
                        // Once it is on the disk nothing but its end takes it away.
                        isWished = isWished || phone.owed.resolve("leaving.json").exists()
                        isKnownInMemory = !isWished
                        hasDied = false
                    }
                    Who.NotNow, Who.Going -> {}
                }
                lives.forEach { if (it !== here && here != null && !mayLinger) left(it) }
                val names = phone.root.resolve("Keys").list().orEmpty()
                val session = try { process.custody.token(SecretItem.Session)?.use { it.id } } catch (_: IOException) { return@runBlocking }
                for ((id, known) in server.held()) if (id != session && names.none { id.hex in it }) fault(Fault.TOKEN, "${known.person}")
                val named = (process.folder.facts().session as? FolderFacts.Session.Here)?.takeIf { !it.isOver }?.token
                if (named != null && named != session && names.none { named.hex in it }) fault(Fault.TOKEN, "the session of $here names it")
                val isListed = named != null && phone.owed.resolve("signouts.json").run { exists() && named.uuidString in readText() }
                if (isListed && names.none { it.startsWith("sign-out-token.${named.hex}") }) fault(Fault.TOKEN, "the list alone says that $here left")
                for (life in lives) if (life.person !in server.deleted) for (id in life.forgotten) {
                    if (id !in server.forgotten[life.person.id].orEmpty() && !waits(life, id)) fault(Fault.LOST, "a forget of ${life.person} is nowhere")
                }
                if (server.isMixed) fault(Fault.MIXED, "")
                if (server.isAskedTwiceAtOnce) fault(Fault.TWICE, "")
                if (server.unread.isNotEmpty()) fault(Fault.UNREAD, "${server.unread.size}")
                if (isReal) process.real.unbound()?.let { fault(Fault.BOUND, it) }
                if (phone.keys.opened.toList().any { secret -> secret.any { it != 0.toByte() } }) fault(Fault.OPEN, "")
                phone.keys.opened.clear()
            }
        }

        /** Where everything is, after each step of a walk that is walked alone (plain.walkSeeds=1). */
        private suspend fun print() {
            val names = phone.root.resolve("Keys").list().orEmpty().groupingBy { it.substringBefore('.') }.eachCount()
            val notes = phone.owed.list().orEmpty().filter { it.endsWith(".note") }.map { name ->
                val id = ID16.parse(name.substringAfter('-').removeSuffix(".note"))!!
                name.substringBefore('-') + " " + (if (name.startsWith("signout")) process.notes.note(id) else null)?.let { "${it.forgets.size}+${it.records.size}" }
            }
            println("${story.takeLast(3)}")
            println("   here $here, folder ${process.folder.facts().session}, takes ${process.folder.take()?.let { "${it.forgets.size}+${it.records.size}" }}, owed ${phone.owed.list().orEmpty().map { it.substringBefore('-') }}, notes $notes")
            println("   later ${lives.map { life -> process.notes.later(life.person.id)?.let { "${it.forgets.size}+${it.records.size}" } }}, keys $names")
            println("   server ${server.sessions.values.map { "${it.person} ${if (it.hasDevice) "" else "no device "}${if (it.isOver) "over" else "on"}${if (it.isHeld) "" else " not held"}" }}, forgotten ${server.forgotten.map { (id, all) -> lives.single { it.person.id == id }.person to all.size }}, asked ${server.asked}")
        }

        private suspend fun waits(life: Life, id: ID16): Boolean = try {
            (notes(process, phone, life) + process.folder.take()).any { it != null && it.account == life.person.id && id in it.forgets }
        } catch (_: IOException) { true }

        private fun leaves() { for (life in lives) if (life === here) { life.here.clear(); life.hasKey = false } }

        /** A search of every file. */
        private fun left(life: Life) {
            if (runBlocking { process.folder.facts() }.session is FolderFacts.Session.Damaged) return
            for ((name, content) in phone.files()) {
                val text = content.decodeToString() + name
                life.person.texts.firstOrNull { it in text }?.let { fault(Fault.LEFT, "$name: $it") }
                if (!name.startsWith("Keys") && "deletions" !in name && (life.person.id.uuidString in text || life.person.id.hex in text)) fault(Fault.LEFT, "$name names ${life.person}")
            }
            val keys = phone.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named).filterIsInstance<SecretItem.Account>().filter { it.account == life.person.id }
            if (keys.any { it.origin == Origin.Joined }) fault(Fault.KEY, "${life.person}")
            if (life.made && keys.none { it.origin == Origin.Made } && life.person !in server.deleted) fault(Fault.KEY_GONE, "${life.person}")
        }

        private fun quietly(what: String, work: suspend () -> Unit) {
            story += what
            mayBe.clear()
            mayBe += here
            try { runBlocking { work() } } catch (error: Exception) { fault(Fault.STUCK, "$what: ${error.stackTraceToString().lines().take(8).joinToString("\n")}") }
        }

        /** All works again. A damaged list needs three starts. */
        private fun end() {
            allWorks()
            server.banned.clear()
            repeat(4) { at ->
                start(phone)
                quietly("a last start") {
                    if (isLeaving()) mayBe += null
                    process.life.start()
                    process.life.finishSignOut()
                    val token = process.custody.token(SecretItem.Session)?.use { it.id }
                    if (token != null) server.known(token).let {
                        // As in [hear].
                        if (it.isOver) keyGoes(it.person)
                        // Two starts in which a damaged list of deletions is not believed yet: until then no account is taken away.
                        try { if (it.isOver) process.life.ended(token, ProofWord.No, it.why) } catch (error: NotNow) { if (at >= 2 || seen["deletions.json"] == null) throw error }
                    }
                }
                mayLinger = false
                look()
            }
            val comeBack = HashSet<Life>()
            // Of a session that is damaged only signing out is left to a person.
            val way = if (runBlocking { process.life.who() } == Who.Damaged) 1 else random.nextInt(3)
            if (way > 0) quietly("a last sign-out") { hasAsked = true; mayBe += null; process.life.signOut() }
            look()
            if (way > 0 && here != null) fault(Fault.STUCK, "signed out, and ${here} is there")
            // Each comes back once, and what was owed of them goes up. What a session without a device leaves only now goes with one more.
            for (life in lives + lives) if (life.person !in server.deleted) {
                if (comeBack.add(life).not() && runBlocking { process.notes.later(life.person.id) } == null) continue
                quietly("${life.person} comes back") { mayBe += life; if (process.signIn(life.person, mayLeave = true) == null) throw IOException("no"); process.life.payOwed() }
                look()
                if (here !== life) fault(Fault.STUCK, "${life.person} is not there")
            }
            if (here != null) quietly("the very last sign-out") { hasAsked = true; mayBe += null; process.life.signOut() }
            look()
            repeat(2) { start(phone); quietly("the very last start") { process.life.start() } }
            look()
            if (wrong != null) return
            for (life in lives) if (life.person !in server.deleted) {
                val id = life.person.id
                val there = server.records[id].orEmpty().keys
                if (!server.forgotten[id].orEmpty().containsAll(life.forgotten) || !there.containsAll(if (isReal) life.records - life.unsealed else life.records)) fault(Fault.LOST, "${life.person}: ${life.forgotten.size} and ${life.records.size}")
                if (isReal && (life.records - life.unsealed).isNotEmpty()) met("a sealed record came up")
                if (there.any { it in life.forgotten }) fault(Fault.BACK, "${life.person}")
            }
            for (life in lives) if (server.held().values.any { it.person === life.person }) fault(Fault.ON, "${life.person}")
            for ((request, person) in server.sent) if (person !in server.deleted && request !in server.refusals) fault(Fault.UNASKED, "$person")
            if (server.isSentAnew) fault(Fault.ASKED, "")
            val names = phone.root.resolve("Keys").list().orEmpty().mapNotNull(SecretItem::named)
            // What a deleted account left for its next session stays when nobody tells the phone of the deletion.
            val kept = lives.count { life -> life.person in server.deleted && life.person !in server.told && runBlocking { process.notes.later(life.person.id) } != null }
            val owed = (phone.owed.list().orEmpty().map { it.substringBefore('-') } + names.filter { it !is SecretItem.Account }.map { it.name.substringBefore('.') }).toMutableList()
            repeat(kept) { owed -= "later"; owed -= "note-key" }
            if (owed.isNotEmpty() || phone.messages.list().orEmpty().isNotEmpty() || phone.backup.there.isNotEmpty()) fault(Fault.OWED, "$owed ${phone.messages.list().orEmpty().toList()} ${phone.backup.there.size}")
            for (item in names) if (item is SecretItem.Account && lives.single { it.person.id == item.account }.person in server.told && seen["deletions.json"] == null) fault(Fault.OWED, "a key of a deleted account")
        }

        /** The first rule that was broken. */
        fun go(): String? {
            try {
                phone.root.mkdirs().let { check(it) }
                start(phone)
                repeat(40) {
                    step()
                    wrong?.let { return it.words }
                }
                end()
                return wrong?.words
            } finally {
                watchDisk(null)
                val _ = home.deleteRecursively()
            }
        }
    }

    @AfterEach fun nobodyWatches() = watchDisk(null)

    @Timeout(900)
    @Test fun fromEveryStateAPersonGoesOnAndSeesNothingOfAnother() {
        val seeds = Integer.getInteger("plain.walkSeeds", if (isReal) 20 else 60)
        val first = Integer.getInteger("plain.walkFrom", 0)
        val seen = HashMap<String, Int>()
        val wrong = LinkedHashMap<String, Pair<Int, List<String>>>()
        for (seed in first until first + seeds) {
            val walk = Walk(seed, isPrinted = seeds == 1)
            val found = walk.go()
            for ((what, count) in walk.seen) seen.merge(what, count, Int::plus)
            if (found != null) println("RED seed $seed: $found :: " + walk.story.takeLast(9).joinToString(" ; "))
            if (found != null) wrong[found] = (wrong[found]?.first ?: 0) + 1 to listOfNotNull(wrong[found]?.second, listOf("seed $seed") + walk.story).minBy { it.size }
        }
        println("MET $seen")
        if (isReal) for (what in listOf("a sealed record came up", "an enrollment that was cut short", "a device whose session is replaced")) assertTrue(seen.getOrDefault(what, 0) >= seeds / 10, "$what: ${seen[what]}, or the walks prove nothing")
        assertEquals("", wrong.entries.joinToString("\n\n") { (what, one) -> "WRONG $what, in ${one.first} of $seeds walks:\n${one.second.joinToString("\n")}" })
        // What the walks meet does not depend on the folder.
        if (!isReal) for (what in MET) assertTrue(seen.getOrDefault(what, 0) >= maxOf(1, seeds / 50), "$what: ${seen[what]}, or the walks prove nothing")
    }

    private companion object {
        val MET = listOf(
            "Death", "Cancel", "Beside", "a step of the disk fails", "signed in", "signed out", "another one's place", "a session is over", "a kept record is deleted", "deletion Deleted", "deletion Refused",
            "deletion Unknown", "a Sign Out that waited", "one that waited goes on", "session.json", "signouts.json", "deletions.json",
        )
    }
}
