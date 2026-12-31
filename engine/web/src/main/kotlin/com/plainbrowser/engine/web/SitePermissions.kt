package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.setSitePermissions
import com.plainbrowser.core.storage.sitePermissionClears
import com.plainbrowser.core.storage.sitePermissions
import com.plainbrowser.platform.android.AccessNotice
import com.plainbrowser.platform.android.AccessNoticeMemory
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.SystemAccessRules
import com.plainbrowser.platform.android.SystemAccessRules.isBlocked
import com.plainbrowser.platform.android.SystemFeature
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The person's answers to what sites ask. */
interface SiteAnswers {
    /** How often they were cleared. */
    suspend fun clears(): Int
    suspend fun of(site: String): Map<SitePermission, Boolean>

    /** Writes nothing if they were cleared since [clears] was read. */
    suspend fun remember(isAllowed: Boolean, permissions: Collection<SitePermission>, site: String, clears: Int)
}

class StoredAnswers(private val database: suspend () -> AppDatabase) : SiteAnswers {
    override suspend fun clears() = database().sitePermissionClears
    override suspend fun of(site: String) = database().sitePermissions(site)
    override suspend fun remember(isAllowed: Boolean, permissions: Collection<SitePermission>, site: String, clears: Int) = database().setSitePermissions(isAllowed, permissions, site, clears)
}

/** Those of private tabs: they end with the private session and are never on the disk. */
internal class MemoryAnswers : SiteAnswers {
    private val answers = HashMap<String, Map<SitePermission, Boolean>>()
    private var clears = 0

    override suspend fun clears() = clears
    override suspend fun of(site: String) = answers[site].orEmpty()
    override suspend fun remember(isAllowed: Boolean, permissions: Collection<SitePermission>, site: String, clears: Int) {
        if (clears == this.clears) answers[site] = answers[site].orEmpty() + permissions.associateWith { isAllowed }
    }

    fun clear() {
        clears++
        answers.clear()
    }
}

/** What Android lets Plain do, for the window that shows [tab]. */
interface PhoneAccess {
    suspend fun state(tab: EngineTab, feature: SystemFeature): AccessState

    /** Android's own question, or its answer without one. Returns when it is over. */
    suspend fun ask(tab: EngineTab, features: List<SystemFeature>)
}

/** A page wants to use something of the phone. */
class SiteRequest(
    val tab: EngineTab,
    val isPrivate: Boolean,
    /** In the order in which the page named them. */
    val permissions: List<SitePermission>,
    /** `PermissionSite.of` */
    val site: String,
    /** The person sees the page that asks. */
    val isShown: () -> Boolean,
    /** Waits until they do. */
    val untilShown: suspend () -> Unit,
    /** Puts the question to the person. Its answer is null when nobody was asked or nobody answered. */
    val question: (PageQuestion.Allows, (Boolean?) -> Unit) -> Unit,
)

/**
 * The camera, the microphone and the location for pages (docs/plan/02, WE-025): the site's answer first, then Android's. One for all tabs. The iPhone's
 * `WebViewPool.decide`. Main thread.
 *
 * Only a page that the person sees may bring up a question, and only such a one gets a yes. One that leaves the screen during its question holds nobody back: it begins
 * anew when it is seen again. What nobody was asked is a no for this once and is never kept: neither as an answer nor as a notice.
 *
 * @param tell shows why a page got nothing. False: it was not shown
 */
class SitePermissions(private val scope: CoroutineScope, stored: SiteAnswers, private val phone: PhoneAccess, private val tell: (EngineTab, AccessNotice) -> Boolean) {
    private class Kept<A : SiteAnswers>(val answers: A) {
        var told = AccessNoticeMemory()
        val askedWhileOff = HashSet<Pair<String, SystemFeature>>()
    }

    private val regular = Kept(stored)
    private val private = Kept(MemoryAnswers())

    private data class Key(val site: String, val isPrivate: Boolean, val clears: Int)
    private class Question(val permissions: Set<SitePermission>, val answer: Deferred<Boolean?>)

    /**
     * The question that is open for a site, one at a time: whoever wants the same waits for the same answer, and whoever wants something else asks after it, for what is
     * still open then. A clear, or the end of the private session, makes the next one another.
     */
    private val open = HashMap<Key, Question>()

    /** Counts the private sessions. */
    private var session = 0

    /** Android takes one question at a time. */
    private val phoneTurn = Mutex()

    /** Nothing of the private tabs is left. A question that is still open for one of them is not remembered. */
    fun privateSessionEnded() {
        session++
        private.answers.clear()
        private.told = AccessNoticeMemory()
        private.askedWhileOff.clear()
    }

    /** For the row in Site Settings of a site that has no answer. */
    fun askedWhileOff(site: String, feature: SystemFeature, isPrivate: Boolean) = site to feature in kept(isPrivate).askedWhileOff

    /** The phone lets Plain do something else now: the sites are told again. */
    fun changed(features: Set<SystemFeature>) = listOf(regular, private).forEach { it.told.forget(features) }

    private fun kept(isPrivate: Boolean) = if (isPrivate) private else regular

    /**
     * @param answer is called once
     * @return ends it with a no: the page has gone, or the engine has taken the request back
     */
    fun ask(request: SiteRequest, answer: (Boolean) -> Unit): () -> Unit {
        var isOver = false
        fun end(isAllowed: Boolean) {
            if (isOver) return
            isOver = true
            answer(isAllowed)
        }
        val began = session
        val job = scope.launch {
            // The last look: the page may have left the screen meanwhile. Android's own question lies over Plain and hides nothing. And a private page has nothing after its session.
            end(try { decide(request) && request.isShown() && !(request.isPrivate && began != session) } catch (error: CancellationException) { throw error } catch (_: Exception) { false })
        }
        return {
            end(false)
            job.cancel()
        }
    }

    private suspend fun decide(request: SiteRequest): Boolean {
        val features = request.permissions.map { it.feature ?: return false }
        val answers = kept(request.isPrivate).answers
        while (true) {
            val now = states(request, features)
            // No answer of a site could help. After a last no Android still has to be asked: the person may have changed it, and Android does not tell.
            if (now.values.any { it.isBlocked && it != AccessState.DENIED_FOR_GOOD }) return refused(request, now)
            val clears = answers.clears()
            val known = answers.of(request.site)
            // What was read may be what was deleted.
            if (clears != answers.clears()) continue
            if (request.permissions.any { known[it] == false }) return false
            val isLost = features.filter { now[it] == AccessState.DENIED_FOR_GOOD }
            if (isLost.isNotEmpty() && !phoneLets(request, isLost)) return false
            val unknown = request.permissions.filterTo(LinkedHashSet()) { it !in known }
            if (unknown.isEmpty()) return phoneLets(request, features)
            if (!request.isShown()) return false
            val key = Key(request.site, request.isPrivate, clears)
            val others = open[key]
            val question = others ?: asked(key, unknown, request, answers)
            val said = question.answer.await()
            when {
                said == false && question.permissions.any { it in unknown } -> return false
                !request.isShown() -> request.untilShown()
                said == true && question.permissions == unknown -> return phoneLets(request, features)
                // Nobody was asked. Of another page's question it says nothing: this one asks for itself.
                said == null && others == null -> return false
            }
        }
    }

    /** It goes on without the page that began it: another may wait for it, and an answer that the person has given is kept. */
    private fun asked(key: Key, permissions: Set<SitePermission>, request: SiteRequest, answers: SiteAnswers): Question {
        val asking = scope.async(start = CoroutineStart.LAZY) {
            try {
                val said = suspendCancellableCoroutine { wait -> request.question(PageQuestion.Allows(request.site, permissions.toList())) { if (wait.isActive) wait.resume(it) } }
                if (said != null) try { answers.remember(said, permissions, key.site, key.clears) } catch (error: CancellationException) { throw error } catch (_: Exception) {
                    // A full disk: the page has its answer all the same.
                }
                said
            } finally { open -= key }
        }
        return Question(permissions, asking).also { open[key] = it }
    }

    private suspend fun states(request: SiteRequest, features: List<SystemFeature>) = features.associateWith { phone.state(request.tab, it) }

    private suspend fun phoneLets(request: SiteRequest, features: List<SystemFeature>): Boolean = phoneTurn.withLock {
        val missing = states(request, features).filterValues { it != AccessState.ALLOWED }.keys.toList()
        if (missing.isEmpty()) return true
        if (!request.isShown()) return false
        phone.ask(request.tab, missing)
        val now = states(request, features)
        now.values.all { it == AccessState.ALLOWED } || refused(request, now)
    }

    /** @return the page gets nothing */
    private fun refused(request: SiteRequest, now: Map<SystemFeature, AccessState>): Boolean {
        val kept = kept(request.isPrivate)
        now.filterValues { it.isBlocked }.keys.mapTo(kept.askedWhileOff) { request.site to it }
        val notice = SystemAccessRules.notice(now.keys.toList(), now::getValue)
        if (notice != null && request.isShown() && kept.told.isNew(now.keys, request.site, now::getValue) && tell(request.tab, notice)) kept.told.told(now.keys, request.site, now::getValue)
        return false
    }
}

/** Null for what no Android phone asks about. */
val SitePermission.feature: SystemFeature?
    get() = when (this) {
        SitePermission.Camera -> SystemFeature.CAMERA
        SitePermission.Microphone -> SystemFeature.MICROPHONE
        SitePermission.Location -> SystemFeature.LOCATION
        SitePermission.Motion -> null
    }
