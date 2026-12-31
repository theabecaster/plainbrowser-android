package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesOperationLife
import com.plainbrowser.core.http.ApiAnswer
import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.messagescore.ID16
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What is to be asked of the server, as [Operations] keeps it. */
class Draft(val method: String, val path: String, body: ByteArray) {
    internal val body = body.clone()
    override fun toString() = "Draft"
}

/**
 * One thing that is wanted of the server once: "one more invite", "this device's enrolment". Its [key] and its bytes are made before the first try and stay
 * the same until its outcome is known, so that the server can tell the second try from a second wish (docs/plan/05, MS-043). [since]: before it was
 * first sent.
 */
class Operation(val name: String, val key: ID16, val draft: Draft, val since: BootTime) {
    override fun toString() = "Operation"
}

/**
 * Where operations are kept until their outcome is known. In memory they do not outlive the process: the store of M5.2 and M5.4 does that. It gives none
 * back that was kept before the process began and does not know in which start of the phone.
 */
interface OperationStore {
    suspend fun find(name: String): Operation?
    suspend fun keep(operation: Operation)
    /** Whoever wanted it knows its outcome. It touches no other operation, not even one that has taken its name since. */
    suspend fun settle(operation: Operation)
}

class OperationsInMemory : OperationStore {
    private val all = HashMap<String, Operation>()

    override suspend fun find(name: String): Operation? = synchronized(all) { all[name] }
    override suspend fun keep(operation: Operation) = synchronized(all) { all[operation.name] = operation }
    override suspend fun settle(operation: Operation) = synchronized(all) { if (all[operation.name]?.key == operation.key) all -= operation.name }
}

/**
 * A kind of operation, one value for the whole process. [read] is the one judge of its answer: what it cannot read is no answer, and the outcome
 * stays unknown. It throws a [ServerError] for that, as [ApiAnswer.read] does.
 */
class OperationKind<T>(val name: String, val read: (ApiAnswer) -> T) {
    override fun toString() = "OperationKind"
}

/** How an operation ended for whoever wanted it. */
sealed interface Outcome<out T> {
    class Done<T>(val value: T) : Outcome<T> { override fun toString() = "Done" }

    /** The server said no to it in a word of the contract, and it did nothing. Whoever asks again asks for something new. */
    data class Refused(val error: ServerError.Refused) : Outcome<Nothing>

    /**
     * Whether the server has done it is not known, and Plain has stopped asking; [error] says why, [ServerError.NoToken] that nobody is signed in, [ServerError.AtRest] that it is not the time to ask. It keeps its key: the next [Operations.run] asks for the very same,
     * as long as the server remembers it. After that nothing is sent until [Operations.forget].
     */
    data class Unknown(val error: ServerError?) : Outcome<Nothing>
}

/**
 * Asks for each operation until its outcome is known, and never for two in the place of one. One for each signed-in account, with [calls] of that
 * account alone ([LiveMessages.callsOf]).
 *
 * One operation is one job: its tries, its waits and the reading of its answer. Whoever wants the same meanwhile joins it. It asks only as long as
 * somebody waits for it: a try that is under way ends, and no other follows, nor is a new body made.
 *
 * What the server has done is settled when somebody has the answer, and not before: until then it stays here and the key in the [store], and the next one
 * who wants the same gets it. A refusal is settled as soon as nobody waits for it: the server did nothing, and an old no says nothing of now.
 *
 * [now] goes on while the phone sleeps. After [FixedChoices.messagesOperationLife] nothing is sent any more, because the server forgets the key.
 */
class Operations(
    private val scope: CoroutineScope, private val store: OperationStore, private val calls: AccountCalls, private val newKey: () -> ID16, private val now: () -> BootTime,
    private val sleep: suspend (Duration) -> Unit = ::delay,
) {
    /** The end of [operation], as long as nobody has it. */
    private class Finished(val operation: Operation, val outcome: Outcome<*>)

    /** What is remembered of one name. Every member is touched under the lock of [wishes]. */
    private class Wish(val kind: OperationKind<*>) {
        var callers = 0
        /** The one that whoever comes now joins. */
        var job: Deferred<Result<Outcome<*>>>? = null
        /** All that have not ended, that one and those that nobody waits for any more. */
        var jobs = 0
        var finished: Finished? = null
        /** The job waits for its next try, so it may be ended. */
        var isResting = false
        var tries = 0
        /** The server asked for so much time, since the phone was started. */
        var notBefore = Duration.ZERO
        /** Settled, but the disk has not forgotten it yet, or refused to. */
        var over: ID16? = null
        var tidying: Job? = null
        /** Held by whoever works on the operation that is kept. */
        val turn = Mutex()

        val isWorthKeeping get() = callers > 0 || jobs > 0 || finished != null || tries > 0 || notBefore > Duration.ZERO || over != null
    }

    private val wishes = HashMap<String, Wish>()

    /** How many names it remembers something of. */
    internal val remembered get() = synchronized(wishes) { wishes.size }

    /**
     * [make] gives the body, off the main thread. It is called again when the server says that the world has changed since: it gets that refusal,
     * and the new body gets a new key. What it throws, and what the store throws before anything is sent, comes out here.
     * [which] tells two operations of one kind apart. Whoever is cancelled leaves the operation where it is.
     */
    suspend fun <T> run(kind: OperationKind<T>, which: String = "", make: suspend (ServerError.Refused?) -> Draft): Outcome<T> = onWish(name(kind, which), kind) { wish, name ->
        val (known, job) = synchronized(wishes) { wish.finished?.outcome.let { it to if (it == null) wish.job ?: begin(name, wish, make) else null } }
        // Outside the lock: all of it may run within this call.
        job?.start()
        val outcome = try {
            known ?: checkNotNull(job).await().getOrThrow()
        } catch (error: CancellationException) {
            // The account is gone, and the job with it. That is no end for whoever asked.
            currentCoroutineContext().ensureActive()
            Outcome.Unknown(null)
        }
        // From here nothing suspends until the caller has it.
        currentCoroutineContext().ensureActive()
        received(outcome, wish, name)
        // The kind is one value, so the job of its name reads what this caller wants.
        @Suppress("UNCHECKED_CAST")
        outcome as Outcome<T>
    }

    /** Under the lock, and it runs nothing yet. */
    private fun begin(name: String, wish: Wish, make: suspend (ServerError.Refused?) -> Draft): Deferred<Result<Outcome<*>>> {
        val job = scope.async(start = CoroutineStart.LAZY) { job(name, wish, make) }
        wish.job = job
        wish.jobs++
        job.invokeOnCompletion { synchronized(wishes) { wish.jobs--; prune(name, wish) } }
        return job
    }

    private fun prune(name: String, wish: Wish) { if (!wish.isWorthKeeping && wishes[name] === wish) wishes -= name }

    /** The first one who has [outcome] settles the operation. The disk hears of it later, and if it never does, the next wish gets this answer again. */
    private fun received(outcome: Outcome<*>, wish: Wish, name: String) {
        synchronized(wishes) { wish.finished?.takeIf { it.outcome === outcome }?.let { settling(it.operation, wish, name) } }?.start()
    }

    /** Under the lock. A refusal that nobody waits for is settled, and whoever comes now begins a job of their own. */
    private fun unheard(wish: Wish, name: String): Job? {
        val finished = wish.finished?.takeIf { wish.callers == 0 && it.outcome is Outcome.Refused } ?: return null
        wish.job = null
        return settling(finished.operation, wish, name)
    }

    /** Under the lock. It is settled now, and what this returns tells the disk so. It is to be started outside. */
    private fun settling(operation: Operation, wish: Wish, name: String): Job {
        end(operation, wish)
        return scope.launch(start = CoroutineStart.LAZY) {
            wish.turn.withLock { tidy(operation, wish) }
            synchronized(wishes) { prune(name, wish) }
        }.also { wish.tidying = it }
    }

    /** Somebody has looked what became of it, or does not want to know: the next one is a new wish. False: it is just being asked for. */
    suspend fun forget(kind: OperationKind<*>, which: String = ""): Boolean = onWish(name(kind, which), kind) { wish, name ->
        while (!wish.turn.tryLock()) {
            // Only the disk is still at work for what is over.
            val tidying = synchronized(wishes) { wish.tidying?.takeIf { it.isActive && wish.job == null } } ?: return@onWish false
            tidying.join()
        }
        try { store.find(name)?.let { settle(it, wish) } } finally { wish.turn.unlock() }
        true
    }

    private fun name(kind: OperationKind<*>, which: String) = if (which.isEmpty()) kind.name else "${kind.name} $which"

    private suspend fun <R> onWish(name: String, kind: OperationKind<*>, body: suspend (Wish, String) -> R): R {
        val wish = synchronized(wishes) { wishes.getOrPut(name) { Wish(kind) }.also { check(it.kind === kind) { "two kinds of one name" }; it.callers++ } }
        try {
            return body(wish, name)
        } finally {
            val tidying = synchronized(wishes) {
                if (--wish.callers == 0 && wish.isResting) {
                    wish.job?.cancel()
                    wish.job = null
                    wish.isResting = false
                }
                unheard(wish, name).also { prune(name, wish) }
            }
            tidying?.start()
        }
    }

    private suspend fun job(name: String, wish: Wish, make: suspend (ServerError.Refused?) -> Draft): Result<Outcome<*>> {
        val self = currentCoroutineContext()[Job]
        val result = try {
            Result.success(wish.turn.withLock { whole(name, wish, make) })
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        } finally {
            synchronized(wishes) { if (wish.job === self) wish.job = null }
        }
        return result
    }

    private suspend fun whole(name: String, wish: Wish, make: suspend (ServerError.Refused?) -> Draft): Outcome<*> {
        val rebuilt = HashMap<String, Int>()
        var changed: ServerError.Refused? = null
        var last: ServerError? = null
        // What another run has left here may have been sent by it.
        var isNew = false
        val named = synchronized(wishes) { wish.notBefore } - now().elapsed
        if (named > Duration.ZERO) {
            // It is no use to wait for a try that will not be.
            if (kept(name, wish)?.let { isRemembered(it, after = named) } == false) return Outcome.Unknown(null)
            if (!rest(wish, named)) return Outcome.Unknown(null)
        }
        while (true) {
            val operation = kept(name, wish) ?: run {
                if (!isWanted(wish)) return Outcome.Unknown(last)
                Operation(name, newKey(), make(changed), now()).also { store.keep(it); isNew = true }
            }
            if (!isRemembered(operation, after = Duration.ZERO)) return Outcome.Unknown(last)
            if (!isWanted(wish)) {
                // Nobody has heard of it, so whoever asks again asks with what holds then.
                if (isNew) settle(operation, wish)
                return Outcome.Unknown(last)
            }
            val error = try {
                return finished(operation, wish, name, Outcome.Done(wish.kind.read(calls.ask { token -> ApiCall(operation.draft.method, operation.draft.path, token, operation.draft.body, operation.key.uuidString) })))
            } catch (error: ServerError) {
                error
            }
            if (error is ServerError.NoToken || error is ServerError.AtRest) {
                if (isNew) settle(operation, wish)
                return Outcome.Unknown(error)
            }
            isNew = false
            last = error
            when (val next = Next.after(error, synchronized(wishes) { wish.tries })) {
                is Next.Same -> {
                    synchronized(wishes) {
                        wish.tries++
                        wish.notBefore = if (next.atLeast > Duration.ZERO) now().elapsed + next.atLeast else Duration.ZERO
                    }
                    if (!isRemembered(operation, after = next.wait) || calls.isAtRest() || !rest(wish, next.wait)) return Outcome.Unknown(error)
                }
                is Next.Anew -> {
                    changed = error as ServerError.Refused
                    if (rebuilt.merge(error.code, 1, Int::plus)!! > next.times || rebuilt.values.sum() >= MOST_BODIES) return finished(operation, wish, name, Outcome.Refused(error))
                    settle(operation, wish)
                }
                Next.Kept -> return Outcome.Unknown(error)
                Next.Never -> return finished(operation, wish, name, Outcome.Refused(error as ServerError.Refused))
            }
        }
    }

    private suspend fun kept(name: String, wish: Wish): Operation? = store.find(name)?.takeIf { it.key != synchronized(wishes) { wish.over } }

    /** The server's word on it. It stays here until somebody has it, or until nobody waits for a refusal. */
    private fun finished(operation: Operation, wish: Wish, name: String, outcome: Outcome<*>): Outcome<*> {
        synchronized(wishes) {
            wish.finished = Finished(operation, outcome)
            unheard(wish, name)
        }?.start()
        return outcome
    }

    /** Whether somebody still waits. If nobody does, this job is about to end, and whoever comes now begins one of their own. */
    private fun isWanted(wish: Wish): Boolean = synchronized(wishes) { (wish.callers > 0).also { if (!it) wish.job = null } }

    /** False: nobody waits any more. */
    private suspend fun rest(wish: Wish, time: Duration): Boolean {
        synchronized(wishes) {
            if (!isWanted(wish)) return false
            wish.isResting = true
        }
        sleep(time)
        synchronized(wishes) { wish.isResting = false }
        // Whoever left at this very moment has cancelled it.
        currentCoroutineContext().ensureActive()
        return true
    }

    /** Whether the server surely still knows its key [after] so much more time. Nobody knows how long a phone was off. */
    private fun isRemembered(operation: Operation, after: Duration): Boolean {
        val time = now()
        return operation.since.boot == time.boot && time.elapsed >= operation.since.elapsed && time.elapsed + after - operation.since.elapsed < FixedChoices.messagesOperationLife
    }

    private suspend fun settle(operation: Operation, wish: Wish) {
        synchronized(wishes) { end(operation, wish) }
        tidy(operation, wish)
    }

    /** Under the lock. From now on the next wish is another one, whatever is still on the disk. */
    private fun end(operation: Operation, wish: Wish) {
        wish.over = operation.key
        wish.finished = null
        wish.tries = 0
        wish.notBefore = Duration.ZERO
    }

    private suspend fun tidy(operation: Operation, wish: Wish) {
        try {
            store.settle(operation)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return
        }
        synchronized(wishes) { if (wish.over == operation.key) wish.over = null }
    }

    /** What a failure asks for (docs/messages-api.md, "Idempotency keys" and §14). */
    internal sealed interface Next {
        /** The same key and the same bytes. [atLeast]: what no new caller may shorten. */
        data class Same(val wait: Duration, val atLeast: Duration = Duration.ZERO) : Next
        /** Something has changed since the body was made: a new body, so a new key, at most so many [times]. */
        data class Anew(val times: Int) : Next
        /** Nothing is said of the thing itself, and no wait helps. It is told at once and keeps its key: an earlier try may have done it. */
        data object Kept : Next
        /** Told at once. It did nothing. */
        data object Never : Next

        companion object {
            private val RESEALED = setOf("membership_stale", "devices_changed", "prekey_stale", "revision_conflict")
            /** "Rebuild on the returned state, sign anew, retry once". */
            private val REBUILT_ONCE = setOf("version_conflict", "exists", "identity_exists")
            /**
             * What the contract names as a refusal of the very thing that was asked, each with its status (docs/messages-api.md §14 and §16a,
             * docs/messages-auth.md §10, docs/plan/05, 4.3). It is the list of what ends an operation. A word that is not in it may come from something
             * on the way, or from a server that is newer than this version, and then an earlier try may have done it.
             */
            private val TOLD = mapOf(
                400 to setOf(
                    "malformed", "bad_length", "bad_class_notify", "hash_mismatch", "bad_signature", "bad_version", "bad_window", "bad_retract", "bad_seq", "device_id_reused", "ack_ahead",
                    "too_many_devices", "bad_request", "bad_host",
                ),
                403 to setOf("forbidden", "not_allowed", "not_member", "comments_off", "read_only"),
                404 to setOf("not_found"),
                409 to setOf(
                    "invite_limit", "idempotency_conflict", "report_conflict", "id_reused", "not_uploaded", "join_used", "join_exists", "changed", "moved", "appeal_exists", "appeal_closed",
                    "passkey_exists", "passkey_limit", "session_bound", "session_limit", "identity_in_use", "apple_already_linked", "last_method", "handle_invalid", "handle_reserved",
                    "handle_taken", "handle_change_too_soon", "restore_key_taken",
                ),
                410 to setOf("expired", "gone"),
                413 to setOf("too_large"),
                422 to setOf("checksum_mismatch", "blocked_text", "links_not_allowed", "too_many_links", "blocked_link", "duplicate"),
            )

            /** [tries]: how many went before the one that failed. */
            fun after(error: ServerError, tries: Int): Next {
                val pause = ReconnectPace.again(tries + 1)
                if (error !is ServerError.Refused) return Same(pause)
                fun same(atLeast: Duration = Duration.ZERO, least: Duration = pause) = maxOf(atLeast, error.wait ?: Duration.ZERO).let { Same(maxOf(least, it), it) }
                val isOfPlain = error.code != "http_${error.status}"
                return when {
                    error.mustWait -> same()
                    // The first try is still under way there.
                    error.code == "idempotency_in_progress" -> same(1.seconds, least = 1.seconds)
                    error.code == "clock_ahead" -> same(1.minutes)
                    error.status == 409 && error.code in RESEALED -> Anew(MOST_BODIES)
                    error.status == 409 && error.code in REBUILT_ONCE -> Anew(1)
                    // Nothing was sent, and nothing can be: a mistake of ours.
                    error.status == 0 || TOLD[error.status]?.contains(error.code) == true -> Never
                    // Not in the words of Plain's server: something on the way answered, or the server is being changed.
                    error.status in 300..399 || error.status == 408 || error.status == 425 || error.status == 404 && !isOfPlain -> same()
                    // About the session, the device, the version or a wait for somebody else, or in words that nobody knows.
                    else -> Kept
                }
            }
        }
    }

    private companion object {
        /** `MS-041`: at most 4 bodies. One that is refused so often because of what changed is a mistake of ours. */
        const val MOST_BODIES = 4
    }
}
