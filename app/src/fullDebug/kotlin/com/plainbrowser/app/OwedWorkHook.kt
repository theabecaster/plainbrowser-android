package com.plainbrowser.app

import android.app.ActivityManager
import android.app.ApplicationStartInfo
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.engine.messages.BootTime
import com.plainbrowser.engine.messages.CountdownAnswer
import com.plainbrowser.engine.messages.KeepGate
import com.plainbrowser.engine.messages.Kept
import com.plainbrowser.engine.messages.KnownChat
import com.plainbrowser.engine.messages.KnownCountdown
import com.plainbrowser.engine.messages.OwedAccount
import com.plainbrowser.engine.messages.OwedClock
import com.plainbrowser.engine.messages.OwedJob
import com.plainbrowser.engine.messages.OwedRows
import com.plainbrowser.engine.messages.OwedStore
import com.plainbrowser.engine.messages.OwedWork
import com.plainbrowser.engine.messages.Sending
import com.plainbrowser.engine.messages.TestOwedStore
import com.plainbrowser.engine.messages.WorkQueue
import com.plainbrowser.engine.messages.direct
import com.plainbrowser.engine.messagesandroid.PhoneClock
import com.plainbrowser.platform.android.HeldReceiver
import com.plainbrowser.platform.android.Keeping
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay

// For the tests of a process that Android ends and starts (scripts/app-services-phone.sh), until 05's M7.2 brings the real store. In a debug build alone, and
// asleep unless the script has put its file there: a debug build has the test's store, reader, sender and notices, and dies where the script says.

private val account = OwedAccount("me", 1)
private const val REF = "ref"
/** The chat of every reply whose id begins with "other". */
private const val OTHER = "other"
private const val KEY = "countdown"

/** `files/owed-test/script`: a line `name=value` for each thing the script wants. `log` beside it tells what happened, in which process
 * and at which millisecond since the phone started. Making one asks for the folder, which works on the disk: never on the main thread. */
private class Script(context: Context) {
    private val folder = context.filesDir.resolve("owed-test")
    private val file = folder.resolve("script")
    val store: File = folder.resolve("owed.sqlite")
    val isThere get() = file.exists()

    operator fun get(name: String): String? = file.readLines().firstOrNull { it.startsWith("$name=") }?.substringAfter('=')

    @Synchronized fun note(line: String, at: Long = SystemClock.elapsedRealtime()) = folder.resolve("log").appendText("$line in ${Process.myPid()} at $at\n")

    /** Android's own end of a process: no `finally`, no callback. Once for each script, or each time with `dieAlways`. */
    fun step(place: String) {
        if (this["dieAlways"] != place && (this["dieAt"] != place || !folder.resolve("died").createNewFile())) return
        note("died $place")
        Process.killProcess(Process.myPid())
        SystemClock.sleep(10_000)
    }
}

internal suspend fun owedWork(context: Context): OwedWork? {
    if (TestIsolation.isActive) return null
    val script = Script(context)
    if (!script.isThere) return null
    script.note("core built")
    if (script["fails"] == "once" && context.filesDir.resolve("owed-test/failed").createNewFile()) throw IOException("the script wants a start that fails")
    val store = TestOwedStore.open(script.store, script::step)
    store.signIn(if (script["account"] == "none") null else account)
    if (script["chat"] == "known") for (ref in listOf(REF, OTHER)) store.addChat(ref, KnownChat("chat of $ref", false))
    if (script["countdown"] == "known") store.addCountdown(KEY, KnownCountdown("chat", isOver = false, isOwn = false))
    val clock = PhoneClock(context)
    return OwedWork(
        object : OwedStore {
            override suspend fun <T> transaction(body: (OwedRows) -> T): T {
                if (script["store"] != "fails") return store.transaction(body)
                script.note("the store fails")
                throw IOException("the script wants a store that fails")
            }
        },
        reader = {
            script.note("read")
            script.step("in the read")
            script["readMs"]?.let { delay(it.toLong()) }
            if (script["brings"] == "chat") store.addChat(REF, KnownChat("chat", false))
            if (script["brings"] == "countdown") store.addCountdown(KEY, KnownCountdown("chat", isOver = false, isOwn = false))
            true
        },
        sender = send@{ message, mayGo ->
            script.note("sending ${message.id}")
            script.note("${if (currentCoroutineContext()[CoroutineName] == direct) "directly" else "by a work"} ${message.id}")
            script.step("before the send")
            script.step("in the send of ${message.id}")
            script["sendMs"]?.let { delay(it.toLong()) }
            script.step("late in the send")
            if (!mayGo()) return@send Sending.UNWANTED
            script.note("sent ${message.id}")
            script.step("after the send")
            Sending.SENT
        },
        notices = { reply -> script.step("before the row"); script.note("row ${reply.id}"); script.step("after the row"); true },
        clock = object : OwedClock {
            // Another start of the phone, without one.
            override fun sinceBoot() = clock.sinceBoot().let { time -> BootTime(time.elapsed, script["boot"]?.toInt() ?: time.boot) }
            override fun wall() = clock.wall()
        },
    )
}

/** Says when a work is stored: a death before that leaves Android nothing to start. */
internal fun watched(queue: WorkQueue, context: Context): WorkQueue = object : WorkQueue by queue {
    override suspend fun enqueue(job: OwedJob, isFound: Boolean): String? =
        queue.enqueue(job, isFound).also { Script(context).run { if (isThere) note("stored $job") } }
}

/** What 05's receiver will do, on the same path: hold the process, the core, one transaction, then the work. Only the shell may send to it. */
class OwedTestReceiver : HeldReceiver() {
    override suspend fun receive(app: Context, intent: Intent, keeping: Keeping) {
        val arrived = System.nanoTime()
        val what = intent.getStringExtra("do")
        val id = intent.getStringExtra("id").orEmpty()
        val script = Script(app)
        script.note("received $what")
        // By the same clock as every line here, so that the script can tell whether this broadcast started it.
        if (id.isNotEmpty()) script.note("process of $id started", at = Process.getStartElapsedRealtime())
        if (what == "restore") return script.note("restore ${canRestore(app)}")
        if (what == "measure") return script.note(startCost(app, arrived))
        val edition = (app as PlainApplication).services.core().edition
        script.note("core ready")
        val owed = edition.owed ?: return
        val gate = object : KeepGate {
            override fun mayKeep() = keeping.mayKeep()
            override fun kept() = keeping.kept()
        }
        val keep: suspend () -> Kept = {
            val kept = if (what == "reply") {
                owed.keepReply(account, if (id.startsWith(OTHER)) OTHER else REF, "words", id, hasNetwork = script["network"] != "none", gate)
            } else {
                owed.keepAnswer(account, KEY, CountdownAnswer.IN, id, gate)
            }
            script.note("kept $id $kept")
            kept
        }
        when {
            what == "open" -> owed.chatOpened(REF)
            what != "reply" && what != "answer" -> Unit
            script["enqueue"] == "no" -> keep()
            // Not the product's way: it shows what the urgent work does alone, and is the time before that the direct way is measured against.
            script["direct"] == "no" -> (keep() as? Kept.Waiting)?.let { watched(edition.queue, app).enqueue(it.job, isFound = false) }
            else -> edition.delivery?.deliver(keep)
        }
        keeping.kept()
        if (id.isNotEmpty()) script.note("delivered $id")
    }

    override suspend fun tooLate(app: Context, intent: Intent) = Script(app).note("too late ${intent.getStringExtra("id")}")

    /** Android's own times of this start: the code, the providers and `PlainApplication` until `onCreate`, then that until this receiver's work, both in microseconds. */
    private fun startCost(app: Context, arrived: Long): String {
        val times = app.getSystemService(ActivityManager::class.java).getHistoricalProcessStartReasons(1).firstOrNull()?.startupTimestamps.orEmpty()
        val bound = times[ApplicationStartInfo.START_TIMESTAMP_BIND_APPLICATION]
        val created = times[ApplicationStartInfo.START_TIMESTAMP_APPLICATION_ONCREATE]
        return if (bound == null || created == null) "start unknown $times" else "start ${(created - bound) / 1000} ${(arrived - created) / 1000}"
    }

    /** A bare context, as the backup's agent gets one: whoever asks it for the application is told no. */
    private fun canRestore(app: Context): Boolean {
        val bare = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = error("a restore asked for the application")
            override fun getSystemService(name: String): Any = error("a restore asked for $name")
        }
        return RestoreBootstrap.create(bare).incoming().name == "restore"
    }
}
