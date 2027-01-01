package com.plainbrowser.engine.contentblocking

import android.content.res.AssetManager
import android.os.Looper
import android.os.Process
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The blocker as pages and workers ask it, with what the person chose for their sites. One for the process, any thread. Whoever asks before [prepare] is done waits for it,
 * so that no page of a launch goes out unblocked. Only the main thread never waits.
 */
class PageBlocker internal constructor(private val blocker: Blocker, val choices: BlockingChoices, private val now: Now = Now(), /** Names what was stopped, for the Privacy Report. */ val judge: TrackerJudge, private val isMain: () -> Boolean) {
    constructor(assets: AssetManager, choices: BlockingChoices) : this(Blocker(AssetRuleFiles(assets), quietWorker()), choices, judge = TrackerJudge(AssetRuleFiles(assets)), isMain = { Looper.getMainLooper().isCurrentThread })

    internal enum class Rules { AWAITED, ABSENT, THERE }

    /** One value, read once for each answer, so that nobody meets a moment in which there seem to be no rules. Open for the test that publishes between two reads. */
    internal open class Now {
        @Volatile private var value = Rules.AWAITED
        open fun read() = value
        fun publish(next: Rules) { value = next }
    }

    private val prepared = CountDownLatch(1)

    /** False once it is known that this app has no rules: then nothing is asked, and no load waits for a thread. */
    val hasAny get() = now.read() != Rules.ABSENT

    /** Puts the rules in place. Once, and never on the main thread. @param readChoices comes back when the stored choices are there */
    fun prepare(readChoices: () -> Unit) {
        var found = Rules.ABSENT
        try {
            if (blocker.prepare()) found = Rules.THERE
            readChoices()
        } finally {
            now.publish(found)
            prepared.countDown()
        }
    }

    /** Whether the page at [address] may not open in a tab. Null: on the main thread, and nobody can say it yet. */
    fun stopsPage(address: String, isPrivate: Boolean): Boolean? {
        val isThere = isThere()
        if (isThere != true) return isThere
        return blocker.decide(address, PageOrigin.unknown, LoadKind.PAGE, choices.on(PageOrigin.of(address), isPrivate)) != BlockDecision.LOAD
    }

    /**
     * Who stops a load that is no page of a tab.
     *
     * @param source the page in the tab. Null for a service worker: it has no tab, and its loads say themselves where it is. One that does not say has no exception, since a
     * site that is allowed says nothing about others
     */
    fun decide(address: String, method: String, headers: Map<String, String>, source: PageOrigin?, isPrivate: Boolean): BlockDecision {
        if (isThere() != true) return BlockDecision.LOAD
        val from = source ?: PageOrigin.of(workerSource(headers))
        return blocker.decide(address, from, LoadKind.ofWebView(isForMainFrame = false, method, address, headers), choices.on(from, isPrivate))
    }

    /** What a page or a frame at [address] hides. Never on the main thread. @param source the page in the tab, whose site the person's choices are for */
    fun hides(address: String, source: PageOrigin, isPrivate: Boolean): List<HideRules> = if (isThere() == true) blocker.hideRules(address, choices.on(source, isPrivate)) else emptyList()

    fun hideByName(rules: HideRules, classes: Collection<String>, ids: Collection<String>) = blocker.hideByName(rules, classes, ids)

    /** Null: on the main thread, and nobody knows yet. */
    private fun isThere(): Boolean? {
        if (now.read() == Rules.AWAITED) {
            if (isMain()) return null
            Signposter.interval(Signposts.contentBlockingFirstRules) { prepared.await() }
        }
        return now.read() == Rules.THERE
    }

    private companion object {
        /** One thread behind all others, which goes when it has nothing to do. */
        fun quietWorker(): Executor = ThreadPoolExecutor(1, 1, 1, TimeUnit.SECONDS, LinkedBlockingQueue()) { work ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); work.run() }, "blocker")
        }.apply { allowCoreThreadTimeOut(true) }
    }
}
