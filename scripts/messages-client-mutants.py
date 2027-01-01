#!/usr/bin/env python3
"""Breaks the rules of Plain's client for Messages, and of the stream it reads, one at a time and says which break no test notices (docs/plan/05, M5.1).

Each break is made in a copy of the repository under build/ and tried there; the files of the working tree are not touched.
scripts/messages-client-mutants.py [words of a break's name]

One break was tried and is not here, since 6,000 walks did not notice it. In `Operations.unheard` the line `wish.job = null` keeps whoever comes from joining the
job whose refusal was just settled. That job clears the same field itself a few instructions later, and nothing in between waits, so no test can hold it there.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

ERROR, PACE, CALLS, STREAM = "ServerError.kt", "ReconnectPace.kt", "ServerCalls.kt", "LiveStream.kt"
EVENTS, ROWS, JSON = "EventStream.kt", "QueueRows.kt", "StrictJSON.kt"
LIVE, STATE, SESSION, OPS, RESTORE, SEAM = "LiveMessages.kt", "SessionState.kt", "MessagesSession.kt", "Operations.kt", "RestoreKeyClient.kt", "MessagesBackend.kt"


def without(name, file, text):
    return (name, file, text, "")


BREAKS = [
    # Errors
    ("error: an unreadable answer is known", ERROR, "this is NoAnswer || this is Unreadable || ", "this is NoAnswer || "),
    ("error: no answer is known", ERROR, "this is NoAnswer || this is Unreadable || ", "this is Unreadable || "),
    ("error: 500 is known", ERROR, "status >= 500\n\n    /** Nothing", "status > 500\n\n    /** Nothing"),
    ("error: a 401 is the end of what was asked", ERROR, "(status == 401 || status == 429)", "(status == 429)"),
    ("error: a 429 is the end of what was asked", ERROR, "(status == 401 || status == 429)", "(status == 401)"),
    ("error: any 401 is bare", ERROR, "isBare get() = isOfToken && reason == null", "isBare get() = isOfToken"),
    ("error: the header wins", ERROR, "(if (code != null) wait?.let(::number) else null) ?: retryAfter?.let(::number)", "retryAfter?.let(::number) ?: (if (code != null) wait?.let(::number) else null)"),
    ("error: a head that is none names a wait", ERROR, "(if (code != null) wait?.let(::number) else null)", "wait?.let(::number)"),
    ("error: a wait of the wrong kind", ERROR, "takeIf { wait == null || wait == JSONValue.Null || number(wait) != null }", "takeIf { true }"),
    ("error: a wait without an end", ERROR, "seconds.seconds.coerceIn(FixedChoices.messagesRetryAfterRange)", "seconds.seconds"),
    ("error: a wait of no number", ERROR, "if (seconds.isFinite()) ", "if (!seconds.isNaN()) "),
    ("error: no sixteens", ERROR, 'if (SIXTEENS.matches(text)) "${text}p0".toDouble() else null', "null"),
    ("error: no minute to wait for a person", ERROR, "wait ?: 60.seconds", "wait ?: 5.seconds"),
    ("error: its code is printed", ERROR, 'ServerError("$status")', 'ServerError("$status $code")'),
    ("error: a person's code is printed", ERROR, '{ override fun toString() = "Server" }', ""),
    # Waits
    ("pace: a named wait is for nothing", PACE, "maxOf(wait(failures, random()), atLeast ?: Duration.ZERO)", "wait(failures, random())"),
    ("pace: a named wait in the place of the ladder", PACE, "maxOf(wait(failures, random()), atLeast ?: Duration.ZERO)", "atLeast ?: wait(failures, random())"),
    ("pace: the ladder never ends", PACE, "if (isLong(up)) failures = 0", "failures = failures"),
    ("pace: a short stream is a long one", PACE, "if (isLong(up)) failures = 0", "failures = 0"),
    ("pace: 60 s are not long", PACE, "up >= FixedChoices", "up > FixedChoices"),
    ("pace: a rollover without a pause and an end", PACE, "if (!isLong(up) && isRenewed) return failed(null)", "if (false) return failed(null)"),
    ("pace: every rollover waits", PACE, "if (!isLong(up) && isRenewed) return failed(null)", "if (!isLong(up)) return failed(null)"),
    ("pace: no chance", PACE, "(random * 2 - 1)", "0"),
    # One call
    ("calls: a refusal is an answer", CALLS, "answer.status !in 200..299", "answer.status !in 200..499"),
    ("calls: 299 is a refusal", CALLS, "answer.status !in 200..299", "answer.status !in 200..201"),
    ("calls: too long is no answer", CALLS, "HttpFailure.Kind.TOO_LONG -> ServerError.Unreadable()", "HttpFailure.Kind.TOO_LONG -> ServerError.NoAnswer()"),
    ("calls: the code is written down", CALLS, 'log.write("$call refused ${it.status}")', 'log.write("$call refused ${it.code}")'),
    ("calls: the client stays open", CALLS, "override fun close() = api.close()", "override fun close() = Unit"),
    # The stream
    ("stream: opened before the queue is read", STREAM, "if (drained is Drained.Failed) {", "if (drained is Drained.Failed && drained.wait != null) {"),
    ("stream: the queue's wait is forgotten", STREAM, "                rest(drained.wait)\n", "                rest(null)\n"),
    ("stream: a store that does not open ends it", STREAM, "            rest(null)\n        }\n", "            throw CancellationException()\n        }\n"),
    ("stream: a store that does not open is asked without a pause", STREAM, "            rest(null)\n        }\n", "        }\n"),
    ("live: a store for every stream", LIVE, "{ receiver ?: receivers.of(session).also { receiver = it } }", "{ receivers.of(session).also { receiver = it } }"),
    ("stream: a named wait can be cut short", STREAM, "waits.wait(time, atLeast ?: Duration.ZERO)", "waits.wait(time, Duration.ZERO)"),
    ("stream: revoked is a cut", STREAM, "StreamEvent.Revoked -> return End.Revoked", "StreamEvent.Revoked -> return End.Dropped(up())"),
    ("stream: replaced is a cut", STREAM, "is StreamEvent.Replaced -> return End.Stopped", "is StreamEvent.Replaced -> return End.Dropped(up())"),
    ("stream: rollover is a cut", STREAM, "StreamEvent.Rollover, is StreamEvent.Resync -> return End.Renewed(up())", "StreamEvent.Rollover, is StreamEvent.Resync -> return End.Dropped(up())"),
    ("stream: a place that is not there is kept", STREAM, 'if (error.code == "ack_ahead")', 'if (error.code == "party")'),
    ("stream: what is not stored is passed over", STREAM, "if (!stored(false) { receiver.take(host, event.row) }) return End.Dropped(up())", "stored(false) { receiver.take(host, event.row) }"),
    ("stream: a full disk ends the app", STREAM, "        } catch (_: Exception) {\n            otherwise", "        } catch (_: IllegalStateException) {\n            otherwise"),
    ("stream: a stream without an end", STREAM, "if (bytes > MOST) return End.Flooded", ""),
    ("stream: a flood counts as a long stream", STREAM, "End.Flooded -> pause(pace.flooded(), null)", "End.Flooded -> pause(pace.renewed(Duration.ZERO), null)"),
    ("stream: an event without an end", STREAM, "            if (parser.failed) return End.Dropped(up())\n", ""),
    ("stream: it never says again", STREAM, "isAgain = true", "isAgain = false"),
    ("stream: the refusal's wait is its own", STREAM, "        error.wait?.let(host::named)\n", ""),
    ("stream: rows before the receiver heard of it", STREAM, "                    stored(Unit) { receiver.connected(isAgain) }\n                    isAgain = true\n                    read(stream, begun)", "                    read(stream, begun).also { stored(Unit) { receiver.connected(isAgain) }; isAgain = true }"),
    ("stream: a run that is over says that it connects", STREAM, "            if (end == End.Stopped) return\n            currentCoroutineContext().ensureActive()\n", "            if (end == End.Stopped) return\n"),
    ("stream: a run that is over connects", STREAM, "        currentCoroutineContext().ensureActive()\n        return result\n", "        return result\n"),
    ("stream: whoever stops says that it connects", STREAM, "            if (end == End.Stopped) return\n", ""),
    ("stream: nobody hears the others", STREAM, "stored(Unit) { receiver.told(event) }", "Unit"),
    ("stream: one that is over begins again", STREAM, "launch { go(); isOver = true }", "launch { go() }"),
    # The state of the session
    ("state: an answer of any age counts", LIVE, "            if (number != state.number) return later(null)\n", ""),
    ("state: a doubt is nothing new", STATE, "    fun owe() {\n        number++\n", "    fun owe() {\n"),
    ("state: a ban is nothing new", STATE, "    private fun moveOn(session: SavedSession?, isOwed: Boolean) {\n        number++\n", "    private fun moveOn(session: SavedSession?, isOwed: Boolean) {\n        if (session?.isBanned != true) number++\n"),
    ("state: an opened stream is nothing new", STATE, "        moveOn(session, isOwed = false)\n        goodSince = number\n", "        moveOn(session, isOwed = false)\n"),
    ("state: an old ban counts", LIVE, "if (state.isOld(number)) state.owe() else banned(", "if (false) state.owe() else banned("),
    ("state: an old ban is for nothing", LIVE, "if (state.isOld(number)) state.owe() else banned(", "if (state.isOld(number)) return else banned("),
    ("state: an old refusal counts", LIVE, "val isOld = state.isOld(number)", "val isOld = false"),
    ("state: a doubt lasts longer than its reason", STATE, "        session?.let { doubted -= it.token }\n", ""),
    ("state: a doubt is a question alone", STATE, "        doubted += token\n", ""),
    ("state: a lifted ban is kept", STATE, "        isBanned -> Learned.LIFTED", "        false -> Learned.LIFTED"),
    ("state: an answered question stays owed", STATE, "else -> Learned.NOTHING.also { isOwed = false }", "else -> Learned.NOTHING"),
    ("state: the rule is asked for again", STATE, "isOwed = !isKnown", "isOwed = true"),
    ("state: nobody asks for the rule", STATE, "isOwed = !isKnown", "isOwed = false"),
    ("state: a stream behind", STATE, "get() = isInFront && !version.isTooOld", "get() = !version.isTooOld"),
    ("state: a stream of a version that is too old", STATE, "get() = isInFront && !version.isTooOld", "get() = isInFront"),
    ("state: a stream before the handle", STATE, "it.hasHandle && it.isEnrolled && ", "it.isEnrolled && "),
    ("state: a stream before the enrolment", STATE, "it.hasHandle && it.isEnrolled && ", "it.hasHandle && "),
    ("state: a banned account has a stream", STATE, " && !it.isBanned }", " }"),
    # The version
    ("version: a 426 is forgotten", CALLS, "        if (it.code == ServerError.UPGRADE_REQUIRED) version.isTooOld = true\n", ""),
    ("version: a request after a 426", CALLS, "        open()\n        val answer", "        val answer"),
    ("version: nobody is told of a 426", LIVE, "        show { it.copy(account = AccountState.UPDATE_REQUIRED) }\n", ""),
    ("version: too old holds for one account", LIVE, "if (version.isTooOld) AccountState.UPDATE_REQUIRED else state", "state"),
    # The question
    ("ask: a question without an answer is forgotten", LIVE, "            restFor(maxOf(", "            require(Duration.ZERO <= maxOf("),
    ("ask: the server's wait is forgotten", LIVE, "ReconnectPace.wait(++failures, random()), wait ?: Duration.ZERO", "ReconnectPace.wait(++failures, random()), Duration.ZERO"),
    ("ask: the ladder is forgotten", LIVE, "ReconnectPace.wait(++failures, random()), wait ?: Duration.ZERO", "Duration.ZERO, wait ?: Duration.ZERO"),
    ("ask: the ladder does not climb", LIVE, "ReconnectPace.wait(++failures", "ReconnectPace.wait(1"),
    ("ask: behind it goes on", LIVE, "if (!state.isOwed || !state.isInFront || version.isTooOld) return", "if (!state.isOwed || version.isTooOld) return"),
    ("ask: whoever left before it began is asked for", LIVE, "            if (!state.isOwed || !state.isInFront) return\n", ""),
    ("ask: an old answer is asked again at once", LIVE, "if (number != state.number) return later(null)", "if (number != state.number) return status()"),
    ("ask: a new reason while the disk writes is forgotten", LIVE, "            if (isLive && state.isOwed) later(null)\n", ""),
    ("ask: another session of the account shortens it", STATE, "named.getOrPut(account, ::Named)", "Named()"),
    ("ask: the account of before waits too", STATE, "named.getOrPut(account, ::Named)", "named.getOrPut(ID16(0uL, 0uL), ::Named)"),
    ("ask: nobody asks when Plain comes back", LIVE, "            if (state.isOwed) scope.launch { question() }\n", ""),
    ("ask: coming back shortens a named wait", LIVE, "                left(named.status) > Duration.ZERO -> return restFor(left(named.status))\n", ""),
    ("ask: a ban is for ever", LIVE, "            if (state.isBanned) state.owe()\n", ""),
    ("ask: the status is asked by each", LIVE, "val running = asking ?: when", "val running = when"),
    ("ask: no wait between two", LIVE, "!isLive || !state.isOwed || rest != null -> return", "!isLive || !state.isOwed -> return"),
    ("ask: a stream leaves the question", LIVE, "            state.opened()\n            stopResting()\n", "            state.opened()\n"),
    # The session
    ("live: the first step is cut short", LIVE, "delay(first)\n", ""),
    ("live: nothing ends a wait", LIVE, "withTimeoutOrNull(time - first) { wakes.receive() }", "delay(time - first)"),
    ("live: news shortens a named wait", LIVE, "maxOf(atLeast, minOf(time, SHORTEST))", "minOf(time, SHORTEST)"),
    ("live: an old wake ends a new wait", LIVE, "        wakes.tryReceive()\n", ""),
    ("live: the client of the last account stays", LIVE, "            close()\n            former?.join()\n", ""),
    ("live: the next one does not wait for the end", LIVE, "        // Its stream may take its time to end, and nothing of it may run beside the next.\n        former?.join()\n", ""),
    ("live: a session goes on beside its change", LIVE, "            former?.join()\n            writeEnds()\n", "            writeEnds()\n"),
    ("live: another session is not begun", LIVE, "now is Loaded.Here && now.session.token == state.saved?.token", "now is Loaded.Here && state.saved != null"),
    ("live: a session that is on begins again", LIVE, "        if (now is Loaded.Here && now.session.token == state.saved?.token) return@turn\n", ""),
    ("live: an unreadable session is nobody", LIVE, "if (now.isKnown) AccountState.SETTING_UP else AccountState.LOADING", "AccountState.SIGNED_OUT"),
    ("live: an ended session is signed in", LIVE, "deletionOf(account) ?: ends[token]", "deletionOf(account)"),
    ("live: only the present client hears of the end", LIVE, "error.reason != null -> over(", "error.reason != null -> if (here != null) over("),
    ("live: an end while it begins is for nobody", LIVE, "shown.value.let { endOf(it.whose, it.token) }", "state.saved?.let { endOf(it.account, it.token) }"),
    ("live: an end is for whoever is signed in", LIVE, "shown.value.let { endOf(it.whose, it.token) }", "ends.values.lastOrNull()"),
    ("live: an end that was not written is forgotten", LIVE, "        if (isActive && ends.values.any { !it.isWritten }) process.launch { refresh() }\n", ""),
    ("live: an end that was not written is written", LIVE, "            vault.ended(end.session, end.why, end.word)\n            end.isWritten = true\n", "            end.isWritten = true\n            vault.ended(end.session, end.why, end.word)\n"),
    ("live: a turn is forgotten", LIVE, "suspend fun setActive(isActive: Boolean) = withContext(own + NonCancellable)", "suspend fun setActive(isActive: Boolean) = withContext(own)"),
    ("live: two streams", LIVE, "                streaming.withLock {\n", "                run {\n"),
    ("live: the door is open", LIVE, "                    if (!state.mayStream) return@launch\n", ""),
    ("live: coming back shortens the stream's named wait", LIVE, "else Duration.ZERO, left(named.stream))", "else Duration.ZERO, Duration.ZERO)"),
    ("live: the queue's wait is not the stream's", LIVE, "                if (isForStream) (error as? ServerError.Refused)?.wait?.let(::named)\n", ""),
    ("live: any wait is the stream's", LIVE, "if (isForStream) (error as?", "if (isForStream || true) (error as?"),
    ("live: behind the stream goes on", LIVE, "            stream?.cancel()\n            show(ConnectionState.OFFLINE)", "            show(ConnectionState.OFFLINE)"),
    ("live: an answer to the last account", LIVE, "            if (!isLive) throw ServerError.NoAnswer()\n            answer", "            answer"),
    ("live: a refusal to the last account", LIVE, "if (!wasLive || !isLive && !isOver) throw ServerError.NoAnswer()", "if (!wasLive && isLive) throw ServerError.NoAnswer()"),
    ("live: the refusal that ends it is no answer", LIVE, "if (!wasLive || !isLive && !isOver)", "if (!isLive)"),
    ("live: a refusal of the last account is heard", LIVE, "live?.takeIf { state.saved?.token == session.token }", "live"),
    ("live: a 401 without a question", LIVE, "                if (isOld) return false\n                here?.question()\n", "                over(session, null, ProofWord.CannotSay)\n"),
    ("live: a word that nobody knows is active", LIVE, "else -> Said.Nothing() }", "else -> Said.Active }"),
    ("live: a lifted ban has no pause", LIVE, "if (lifts > 1) ", "if (false) "),
    ("live: a lifted ban always waits", LIVE, "if (lifts > 1) ", "if (lifts > 0) "),
    ("live: a ban leaves the stream", LIVE, "            state.ban(rule, isKnown)\n            stopStream()\n", "            state.ban(rule, isKnown)\n"),
    ("live: the rule is not written", LIVE, "quietly { vault.banned(now, now.isBanned, now.rule) }", "Unit"),
    ("live: a deleted account is asked to sign in", LIVE, "if (isDeletion) AccountState.SIGNED_OUT else AccountState.SIGN_IN_AGAIN", "AccountState.SIGN_IN_AGAIN"),
    ("live: revoked is not asked about", LIVE, "            error.status == 401 -> revoked()\n", ""),
    ("live: calls of any account", LIVE, "opened()?.takeIf { state.saved?.account == account }", "live"),
    ("live: a state is told twice", LIVE, "events.filterNot(told::contains)", "events"),
    # The session's values
    ("session: a token of any length", SESSION, ".takeIf { Base64URL.decode(text)?.size == Bytes32.SIZE }", ""),
    ("session: the token is printed", SESSION, 'override fun toString() = "SessionToken"', "override fun toString() = text"),
    # Operations
    ("ops: the key of the next try is new", OPS, "            val operation = kept(name, wish) ?: run {", "            val operation = run {"),
    ("ops: a wish that is over is wanted again", OPS, "store.find(name)?.takeIf { it.key != synchronized(wishes) { wish.over } }", "store.find(name)"),
    ("ops: a done one is kept", OPS, "            wish.turn.withLock { tidy(operation, wish) }\n", ""),
    ("ops: what nobody heard is forgotten", OPS, "        // From here nothing suspends until the caller has it.\n        currentCoroutineContext().ensureActive()\n", ""),
    ("ops: settled when it is known", OPS, "    private fun finished(operation: Operation, wish: Wish, name: String, outcome: Outcome<*>): Outcome<*> {\n        synchronized(wishes) {\n            wish.finished = Finished(operation, outcome)\n            unheard(wish, name)\n        }?.start()\n", "    private suspend fun finished(operation: Operation, wish: Wish, name: String, outcome: Outcome<*>): Outcome<*> {\n        check(name.isNotEmpty())\n        settle(operation, wish)\n"),
    ("ops: what nobody heard is asked for again", OPS, "wish.finished?.outcome.let {", "(null as Outcome<*>?).let {"),
    ("ops: an answer is for ever", OPS, "        wish.over = operation.key\n        wish.finished = null\n", "        wish.over = operation.key\n"),
    ("ops: a wish is dropped with its answer", OPS, " || finished != null || tries > 0", " || tries > 0"),
    ("ops: a job that nobody waits for is not counted", OPS, "callers > 0 || jobs > 0 || ", "callers > 0 || "),
    ("ops: a wish is remembered for ever", OPS, "private fun prune(name: String, wish: Wish) { if (!wish.isWorthKeeping && wishes[name] === wish) wishes -= name }", "private fun prune(name: String, wish: Wish) { check(name.isEmpty() || wish.callers >= 0) }"),
    ("ops: it runs before it is known", OPS, "scope.async(start = CoroutineStart.LAZY) { job(name, wish, make) }", "scope.async { job(name, wish, make) }"),
    ("ops: a first body for nobody", OPS, "                if (!isWanted(wish)) return Outcome.Unknown(last)\n", ""),
    ("ops: a request for nobody", OPS, "            if (!isWanted(wish)) {\n", "            if (false) {\n"),
    ("ops: what was never sent keeps its body", OPS, "                // Nobody has heard of it, so whoever asks again asks with what holds then.\n                if (isNew) settle(operation, wish)\n", ""),
    ("ops: whoever comes now joins a job that ends", OPS, "(wish.callers > 0).also { if (!it) wish.job = null }", "(wish.callers > 0)"),
    ("ops: it cannot be forgotten while the disk works", OPS, "takeIf { it.isActive && wish.job == null }", "takeIf { false }"),
    ("ops: settled before it is read", OPS, "return finished(operation, wish, name, Outcome.Done(wish.kind.read(calls.ask { token -> ApiCall(operation.draft.method, operation.draft.path, token, operation.draft.body, operation.key.uuidString) })))", "val raw = calls.ask { token -> ApiCall(operation.draft.method, operation.draft.path, token, operation.draft.body, operation.key.uuidString) }; settle(operation, wish); return finished(operation, wish, name, Outcome.Done(wish.kind.read(raw)))"),
    ("ops: a refused one is kept", OPS, "Next.Never -> return finished(operation, wish, name, Outcome.Refused(error as ServerError.Refused))", "Next.Never -> return Outcome.Refused(error as ServerError.Refused)"),
    ("ops: the last of many bodies is kept", OPS, "return finished(operation, wish, name, Outcome.Refused(error))", "return Outcome.Refused(error)"),
    ("ops: two taps are two wishes", OPS, "wish.job ?: begin(name, wish, make)", "begin(name, wish, make)"),
    ("ops: two kinds of one name", OPS, 'check(it.kind === kind) { "two kinds of one name" }; ', ""),
    ("ops: the ladder does not climb", OPS, "                        wish.tries++\n", ""),
    ("ops: a new tap shortens a named wait", OPS, "            if (!rest(wish, named)) return Outcome.Unknown(null)\n", ""),
    ("ops: a new tap waits for a try that will not be", OPS, "            if (kept(name, wish)?.let { isRemembered(it, after = named) } == false) return Outcome.Unknown(null)\n", ""),
    ("ops: nobody waits and it goes on", OPS, "if (--wish.callers == 0 && wish.isResting)", "if (--wish.callers == 0 && false)"),
    ("ops: a rest begins for nobody", OPS, "            if (!isWanted(wish)) return false\n", ""),
    ("ops: sent when the server may have forgotten", OPS, "            if (!isRemembered(operation, after = Duration.ZERO)) return Outcome.Unknown(last)\n", ""),
    ("ops: a day less nothing", OPS, "< FixedChoices.messagesOperationLife", "< FixedChoices.messagesOperationLife * 2"),
    ("ops: another start of the phone is the same", OPS, "operation.since.boot == time.boot && ", ""),
    ("ops: a clock that began anew", OPS, "time.elapsed >= operation.since.elapsed && ", ""),
    ("ops: waits for a try that will not be", OPS, "!isRemembered(operation, after = next.wait) || ", ""),
    # With this one every walk asks for a day, and 3,000 of them do not end in time: it is run with PLAIN_WALKS=150.
    ("ops: without a token it goes on", OPS, "if (error is ServerError.NoToken || error is ServerError.AtRest) {", "if (error is ServerError.AtRest) {"),
    ("ops: what was refused at rest keeps its body", OPS, "if (error is ServerError.NoToken || error is ServerError.AtRest) {", "if (error is ServerError.NoToken) {"),
    ("ops: a refusal is for the next one", OPS, "wish.callers == 0 && it.outcome is Outcome.Refused", "wish.callers < 0 && it.outcome is Outcome.Refused"),
    ("ops: what was done is for nobody", OPS, "wish.callers == 0 && it.outcome is Outcome.Refused", "wish.callers == 0"),
    ("ops: a refusal stays when the last one leaves", OPS, "                unheard(wish, name).also { prune(name, wish) }\n", "                (null as Job?).also { prune(name, wish) }\n"),
    ("ops: a refusal stays that comes for nobody", OPS, "            unheard(wish, name)\n        }?.start()\n        return outcome\n", "        }\n        check(name.isNotEmpty())\n        return outcome\n"),
    ("rest: an operation tries once more", OPS, " || calls.isAtRest()", ""),
    ("rest: there is none", STATE, "refusedBehind >= MOST_BEHIND", "refusedBehind < 0"),
    ("rest: after two", STATE, "const val MOST_BEHIND = 3", "const val MOST_BEHIND = 2"),
    ("rest: after four", STATE, "const val MOST_BEHIND = 3", "const val MOST_BEHIND = 4"),
    ("rest: in front too", STATE, "        if (!isInFront) refusedBehind++\n", "        refusedBehind++\n"),
    ("rest: it outlives the way back", STATE, "        set(value) { field = value; refusedBehind = 0 }\n", ""),
    ("rest: it outlives what is known", STATE, "        this.isOwed = isOwed\n        refusedBehind = 0\n", "        this.isOwed = isOwed\n"),
    ("rest: a question is sent all the same", LIVE, "            if (state.isAtRest) throw ServerError.AtRest()\n", ""),
    ("rest: an operation does not hear of it", LIVE, "        override suspend fun isAtRest() = this@LiveMessages.isAtRest()\n", ""),
    ("rest: it says something else to a person", ERROR, "is NoToken, is AtRest -> MessagesError.NotSignedIn", "is NoToken -> MessagesError.NotSignedIn\n            is AtRest -> MessagesError.Offline"),
    ("ops: without a token the key is gone", OPS, "                if (isNew) settle(operation, wish)\n                return Outcome.Unknown(error)", "                settle(operation, wish)\n                return Outcome.Unknown(error)"),
    ("ops: without a token the body stays", OPS, "                if (isNew) settle(operation, wish)\n                return Outcome.Unknown(error)", "                return Outcome.Unknown(error)"),
    ("ops: a sent one counts as new", OPS, "            isNew = false\n            last = error\n", "            last = error\n"),
    ("ops: five bodies", OPS, "const val MOST_BODIES = 4", "const val MOST_BODIES = 5"),
    ("ops: a second new body for a version", OPS, "in REBUILT_ONCE -> Anew(1)", "in REBUILT_ONCE -> Anew(2)"),
    ("ops: a changed world is the end", OPS, "in RESEALED -> Anew(MOST_BODIES)", "in RESEALED -> Never"),
    ("ops: a limit is asked for again", OPS, "?.contains(error.code) == true -> Never", "?.contains(error.code) == true -> Anew(1)"),
    ("ops: a word that nobody knows frees the key", OPS, "                    else -> Kept\n", "                    else -> if (isOfPlain) Never else Kept\n"),
    ("ops: the refusal is not handed on", OPS, "changed = error as ServerError.Refused\n", "changed = null; check(error is ServerError.Refused)\n"),
    ("ops: a word with another status counts", OPS, "TOLD[error.status]?.contains(error.code) == true", "TOLD.values.any { error.code in it }"),
    ("ops: what cannot be sent is kept", OPS, "error.status == 0 || TOLD", "TOLD"),
    ("ops: a named wait is for nothing", OPS, "maxOf(atLeast, error.wait ?: Duration.ZERO)", "atLeast"),
    ("ops: a 404 on the way is the end", OPS, " || error.status == 404 && !isOfPlain", ""),
    ("ops: the clock is asked at once", OPS, "same(1.minutes)", "same()"),
    ("ops: the first is still under way", OPS, "same(1.seconds, least = 1.seconds)", "same()"),
    ("ops: a disk that does not forget ends it", OPS, "        } catch (_: Exception) {\n            return\n", "        } catch (_: IllegalStateException) {\n            return\n"),
    ("ops: the store settles another one", OPS, "if (all[operation.name]?.key == operation.key) all -= operation.name", "all -= operation.name"),
    # The restore
    ("restore: on the thread of whoever asks", RESTORE, "withContext(Dispatchers.Default) { body() }", "body()"),
    ("restore: without the token", RESTORE, 'post("register/begin", token)', 'post("register/begin", null)'),
    ("restore: a token of any form", RESTORE, 'SessionToken.of(it.string("session_token")) ?: throw ServerError.Unreadable()', 'SessionToken.of(it.string("session_token"))!!'),
    # The seam
    ("seam: behind is in front", SEAM, "isInFront.collect(::setActive)", "isInFront.collect { setActive(true) }"),
]

# The wire of the stream, in :core:messages-core
WIRE = [
    ("wire: a CRLF is two ends", EVENTS, "if (bytes[start] == LF) { start++; continue }", ""),
    ("wire: a CR is no end", EVENTS, "bytes[end] != LF && bytes[end] != CR) end++", "bytes[end] != LF) end++"),
    ("wire: a line without an end", EVENTS, "if (line.size() + (end - start) > MAX_HELD) { fail(events); break }", ""),
    ("wire: an event without an end", EVENTS, "            if (data.size() > MAX_HELD) fail(events)\n", ""),
    ("wire: it reads on after it has failed", EVENTS, "while (start < bytes.size && !failed)", "while (start < bytes.size)"),
    ("wire: the blank after the colon stays", EVENTS, "if (from < line.size && line[from] == SPACE) from++", ""),
    ("wire: any comment is a heartbeat", EVENTS, "if (value.contentEquals(HEARTBEAT)) StreamEvent.Heartbeat else null", "StreamEvent.Heartbeat"),
    ("wire: two lines of data are one", EVENTS, "if (hasData) data.write(LF.toInt())", ""),
    ("wire: an id with a zero", EVENTS, "if (value.none { it == 0.toByte() }) {", "run {"),
    ("wire: an event without data", EVENTS, "if (hasData) StreamEvent.read", "if (name != null) StreamEvent.read"),
    ("wire: a row without data vanishes", EVENTS, "name == StreamEvent.ROW || hasPlace", "hasPlace"),
    ("wire: a row of another name vanishes", EVENTS, "name == StreamEvent.ROW || hasPlace && (name != null || hasData)", "name == StreamEvent.ROW"),
    ("wire: a place alone is a row", EVENTS, " && (name != null || hasData)", ""),
    ("wire: a known event with a place is a row", EVENTS, "read == null || read is StreamEvent.Unknown", "read !is StreamEvent.Row"),
    ("wire: an empty place is one", EVENTS, "hasPlace = value.isNotEmpty()", "hasPlace = true"),
    ("wire: the place of the last event", EVENTS, "        hasPlace = false\n", ""),
    ("wire: the name of the last event", EVENTS, "        name = null\n        data.reset()", "        data.reset()"),
    ("wire: the data of the last event", EVENTS, "        name = null\n        data.reset()", "        name = null"),
    ("wire: rollover needs no object", EVENTS, "{ reader(); Rollover }", "Rollover"),
    ("wire: a name of the server's is printed", EVENTS, "final override fun toString(): String = javaClass.simpleName", 'final override fun toString(): String = if (this is Unknown) name else javaClass.simpleName'),
    ("wire: a row without its place", ROWS, 'class Unknown internal constructor(o: JSONObjectReader) : QueueRow(o.int("q"),', 'class Unknown internal constructor(o: JSONObjectReader) : QueueRow(o.optional("q", nullIsAbsent = true, o::int) ?: 0uL,'),
    ("wire: a state that nobody knows", ROWS, 'ConversationState.named(o.string("state")) ?: throw MemberException("state")', 'ConversationState.named(o.string("state")) ?: ConversationState.Accepted'),
    ("wire: a name twice in a refusal", JSON, "if (!names.add(name) && isStrict)", "if (!names.add(name))"),
    ("wire: a name twice in anything", JSON, "if (!names.add(name) && isStrict)", "if (!names.add(name) && !isStrict)"),
]
WIRE_TESTS = {EVENTS: {"EventStreamTests"}, ROWS: {"EventStreamTests"}, JSON: {"StrictJSONTests", "StrictRulesTests", "RefusalTests", "EventStreamTests"}}

# BreakEverywhereTests is not among them: it takes a minute each time.
LIFE = {"StreamLifeTests", "LiveMessagesTests", "SessionRulesTests", "SessionWalkTests", "AnyMomentWalkTests"}
TESTS = {
    ERROR: {"ServerErrorTests", "LiveMessagesTests", "OperationsTests", "SessionRulesTests"}, PACE: LIFE, CALLS: LIFE | {"RestoreKeyClientTests"}, STREAM: LIFE, LIVE: LIFE, STATE: LIFE,
    SESSION: {"LiveMessagesTests", "RestoreKeyClientTests"}, OPS: {"OperationsTests", "ServerErrorTests", "SessionRulesTests", "SessionWalkTests", "AnyMomentWalkTests"}, RESTORE: {"RestoreKeyClientTests"}, SEAM: {"LiveMessagesTests"},
}

PARTS = [(BREAKS, TESTS, "engine/messages"), (WIRE, WIRE_TESTS, "core/messages-core")]

if __name__ == "__main__":
    words = sys.argv[1:]
    chosen = [part for part in PARTS if not words or any(word in rule[0] for word in words for rule in part[0])]
    sys.exit(max([mutants.main("messages-client-mutants", rules, tests, module=module, only=sorted(set().union(*tests.values()))) for rules, tests, module in chosen], default=1))
