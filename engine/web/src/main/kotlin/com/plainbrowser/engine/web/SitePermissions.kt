package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.core.browsercore.SitePermissionValue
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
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

    /** The window is in front, as Android wants it to be. */
    fun mayAsk(tab: EngineTab): Boolean

    /** Waits for that. False: it will not be. */
    suspend fun untilItMayAsk(tab: EngineTab): Boolean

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
    /** The person sees the page that asks, now. */
    val isShown: () -> Boolean,
    /** The same, once a window that is being made anew is there again. */
    val isSeen: suspend () -> Boolean,
    /** Its window is on the screen, too. */
    val isInSight: () -> Boolean,
    /** Puts the question to the person. What it returns takes it back. */
    val question: (PageQuestion.Allows, (Boolean?) -> Unit) -> () -> Unit,
) {
    /** A question of its site has ended without an answer since it came. */
    internal var isUnanswered = false

    /** The site may have all of it, as long as the count of clears is this one. */
    internal var allowedAt: Int? = null
}

/**
 * The camera, the microphone and the location for pages (docs/plan/02, WE-025): the site's answer first, then Android's. One for all tabs. The iPhone's
 * `WebViewPool.decide`. Main thread.
 *
 * Only a page that the person sees may bring up a question, and only such a one gets a yes. Only what the person says is an answer. A question that ends without one is a no
 * for this once, for all that the site has asked for by then, and is never kept: neither as an answer nor as a notice.
 *
 * @param tell shows why a page got nothing. False: it was not shown
 */
class SitePermissions(private val scope: CoroutineScope, stored: SiteAnswers, private val phone: PhoneAccess, private val tell: (EngineTab, AccessNotice) -> Boolean) {
    private class Kept<A : SiteAnswers>(val answers: A) {
        var told = AccessNoticeMemory()
        val askedWhileOff = HashSet<Pair<String, SystemFeature>>()
    }

    /** The site may have another answer, for private pages or for the others: whoever shows it looks again. */
    var changed: (site: String, isPrivate: Boolean) -> Unit = { _, _ -> }

    /** What the phone said when a site was refused by it. */
    private val refusedAs = HashMap<SystemFeature, AccessState>()

    private val regular = Kept(stored)
    private val private = Kept(MemoryAnswers())

    private data class Key(val site: String, val isPrivate: Boolean, val clears: Int)
    private class Question(val permissions: Set<SitePermission>, val asker: SiteRequest) {
        lateinit var answer: Deferred<Boolean?>
        var takeBack = {}

        /** It makes way for a page that is in sight, or ends with another question of its site. */
        var isTakenBack = false

        /** The person has answered it, which may still have to be written, or it has ended without an answer. */
        var isOver = false

        /** The pages that wait for its answer, and what makes each look for itself. */
        private val joined = LinkedHashMap<SiteRequest, CompletableDeferred<Unit>>()

        /** Its answer for another page. Null: nobody gave one, or that page has to look for itself. */
        suspend fun answerFor(request: SiteRequest): Boolean? {
            val looks = CompletableDeferred<Unit>()
            joined[request] = looks
            return try { select { answer.onAwait { it }; looks.onAwait { null } } } finally { joined -= request }
        }

        fun sightChanged() {
            if (!isOver && !asker.isInSight()) joined.filterKeys { it.isInSight() }.values.forEach { it.complete(Unit) }
        }
    }

    /**
     * The question that is open for a site, one at a time: whoever wants the same waits for the same answer, and whoever wants something else asks after it, for what is
     * still open then. One that nobody can see makes way for a page that is in sight, and its page waits for that answer. A clear, or the end of the private session, makes the next one another.
     */
    private val open = HashMap<Key, Question>()

    /** What has no answer yet. */
    private val waiting = LinkedHashSet<SiteRequest>()

    /** Counts the answers that were written. */
    private var written = 0

    /** Counts the private sessions. */
    private var session = 0

    /** Android takes one question at a time. */
    private val phoneTurn = Mutex()

    /** Nothing of the private tabs is left. A question that is still open for one of them is not remembered. */
    fun privateSessionEnded() {
        session++
        waiting.forEach { if (it.isPrivate) it.isUnanswered = true }
        private.answers.clear()
        private.told = AccessNoticeMemory()
        private.askedWhileOff.clear()
    }

    /**
     * Clear History and Data, for a private session that is open: it asks anew. What was told to the person stays told, and a question that is open gets its answer for this once.
     * The stored answers go with their table.
     */
    fun forgetPrivateAnswers() = private.answers.clear()

    /** What [site] asked for, for its rows in Site Settings. */
    suspend fun values(tab: EngineTab, site: String): Map<SitePermission, SitePermissionValue> {
        val kept = kept(tab.isPrivate)
        val known = kept.answers.of(site)
        val values = LinkedHashMap<SitePermission, SitePermissionValue>()
        for (permission in SitePermission.entries) {
            val feature = permission.feature ?: continue
            val wasRefused = site to feature in kept.askedWhileOff
            if (permission in known || wasRefused) SystemAccessRules.siteValue(known[permission], wasRefused, phone.state(tab, feature))?.let { values[permission] = it }
        }
        return values
    }

    /**
     * The person's choice in Site Settings, over the page of [tab]. One that is taken back ends there at once, whichever tab stands in front by then.
     *
     * @param done hears whether it was written: what was not changes nothing
     */
    fun choose(isAllowed: Boolean, permission: SitePermission, site: String, tab: EngineTab, done: (isSaved: Boolean) -> Unit = {}) {
        scope.launch {
            try { kept(tab.isPrivate).answers.run { remember(isAllowed, setOf(permission), site, clears()) } } catch (error: CancellationException) { throw error } catch (_: Exception) { return@launch done(false) }
            done(true)
            // What a page has, it has until its next load. To end it counts more than the lock of the private tabs.
            if (isAllowed) tab.given.mayKeep(site to permission) else if (tab.tier.value != Tier.Discarded) tab.losesPermission(permission, site)
            changed(site, tab.isPrivate)
        }
    }

    /** The person may have been in the phone's settings. Where these let Plain do something else now, the sites are told again. */
    suspend fun lookAgain(tab: EngineTab) {
        for ((feature, before) in refusedAs.toMap()) {
            if (phone.state(tab, feature) == before) continue
            refusedAs -= feature
            listOf(regular, private).forEach { it.told.forget(setOf(feature)) }
        }
    }

    /** A window or a page came into sight or left it: a question that nobody can answer any more goes to a page that waits for it and is seen. */
    internal fun sightChanged() {
        if (open.isNotEmpty()) open.values.toList().forEach { it.sightChanged() }
    }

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
            waiting -= request
            answer(isAllowed)
        }
        val began = session
        waiting += request
        val job = scope.launch {
            // A private page has nothing after its session.
            end(try { decide(request) && !(request.isPrivate && began != session) } catch (error: CancellationException) { throw error } catch (_: Exception) { false })
        }
        return {
            end(false)
            job.cancel()
        }
    }

    private suspend fun decide(request: SiteRequest): Boolean {
        val features = request.permissions.map { it.feature ?: return false }
        val answers = kept(request.isPrivate).answers
        while (request.isSeen()) {
            val now = states(request, features)
            // No answer of a site could help. After a last no Android still has to be asked: the person may have changed it, and Android does not tell.
            if (now.values.any { it.isBlocked && it != AccessState.DENIED_FOR_GOOD }) return refused(request, now)
            val before = written
            val clears = answers.clears()
            val known = answers.of(request.site)
            // What was read may be what was deleted, or from just before an answer whose question has gone.
            if (clears != answers.clears() || before != written) continue
            if (request.permissions.any { known[it] == false }) return false
            val unknown = request.permissions.filterTo(LinkedHashSet()) { it !in known }
            request.allowedAt = clears.takeIf { unknown.isEmpty() }
            if (isOver(request)) return false
            val isLost = features.filter { now[it] == AccessState.DENIED_FOR_GOOD }
            if (isLost.isNotEmpty()) {
                if (!phoneLets(request, isLost)) return false
                // Android's question took its time. A yes of its means that all of it is granted now, and then nothing is lost until the person refuses anew.
                continue
            }
            if (unknown.isEmpty()) return phoneLets(request, features) && stillMay(request, features, unknown)
            // Its window went while Plain looked. Once the next one is there all may be another.
            if (!request.isShown()) continue
            val key = Key(request.site, request.isPrivate, clears)
            val others = open[key]?.takeUnless { !it.isOver && request.isInSight() && !it.asker.isInSight() && takesBack(key, it) }
            val question = others ?: asked(key, unknown, request, answers)
            val said = if (others == null) question.answer.await() else question.answerFor(request)
            if (said == false && question.permissions.any { it in unknown }) return false
            if (said == true && question.permissions.containsAll(unknown)) {
                request.allowedAt = answers.clears()
                return phoneLets(request, features) && stillMay(request, features, unknown)
            }
            // What is still open then is asked about after it, unless nobody answered.
        }
        return false
    }

    /**
     * The last look before the page gets it: a question and a window that is made anew take their time, and the person may have taken something back in another window, or left
     * the page. Android's own question lies over Plain and hides nothing.
     *
     * @param given what the person has just allowed: it counts for this once, also where it could not be kept
     */
    private suspend fun stillMay(request: SiteRequest, features: List<SystemFeature>, given: Set<SitePermission>): Boolean {
        while (request.isSeen()) {
            val now = states(request, features)
            if (now.values.any { it != AccessState.ALLOWED }) return refused(request, now)
            val known = kept(request.isPrivate).answers.of(request.site)
            if (request.permissions.any { known[it] == false || it !in known && it !in given }) return false
            // Nothing waits between this and the answer.
            if (request.isShown()) return true
        }
        return false
    }

    /** Its page looks for itself then, as every other that waits for it. */
    private fun takesBack(key: Key, question: Question): Boolean {
        question.isTakenBack = true
        open -= key
        question.takeBack()
        return true
    }

    /** It goes on without the page that began it: another may wait for it, and an answer that the person has given is kept. */
    private fun asked(key: Key, permissions: Set<SitePermission>, request: SiteRequest, answers: SiteAnswers): Question {
        val question = Question(permissions, request)
        val began = session
        question.answer = scope.async(start = CoroutineStart.LAZY) {
            try {
                val said = suspendCancellableCoroutine { wait ->
                    question.takeBack = request.question(PageQuestion.Allows(request.site, permissions.toList())) {
                        if (wait.isActive) {
                            question.isOver = true
                            if (it == null && !question.isTakenBack) unanswered(request.site, request.isPrivate, began)
                            wait.resume(it)
                        }
                    }
                }
                if (said != null) try {
                    answers.remember(said, permissions, key.site, key.clears)
                    written++
                    // Here, and not where the page waits: that one may have gone.
                    changed(key.site, key.isPrivate)
                } catch (error: CancellationException) { throw error } catch (_: Exception) {
                    // A full disk: the page has its answer all the same.
                }
                said
            } finally { if (open[key] === question) open -= key }
        }
        open[key] = question
        return question
    }

    /** At once, and not where the page waits: what it asks for after its no is another request. */
    private fun unanswered(site: String, isPrivate: Boolean, began: Int) {
        if (isPrivate && began != session) return
        waiting.forEach { if (it.site == site && it.isPrivate == isPrivate) it.isUnanswered = true }
        // After a clear the site may have another one.
        open.filter { (key, question) -> key.site == site && key.isPrivate == isPrivate && !question.isOver }.forEach { (key, question) -> takesBack(key, question) }
    }

    /** Nothing more is asked, told or noted for it. Suspends only after an end without an answer. */
    private suspend fun isOver(request: SiteRequest) = request.isUnanswered && request.allowedAt != kept(request.isPrivate).answers.clears()

    private suspend fun states(request: SiteRequest, features: List<SystemFeature>) = features.associateWith { phone.state(request.tab, it) }

    /**
     * For a page's file input that wants the camera at once. No site is asked about: the person sees what they take, and hands it over.
     *
     * @param isInFront looked at when Android's turn has come
     */
    suspend fun mayTakePictures(tab: EngineTab, isInFront: () -> Boolean): Boolean {
        val feature = SystemFeature.CAMERA
        do {
            phoneTurn.withLock {
                val now = phone.state(tab, feature)
                if (now == AccessState.ALLOWED || now == AccessState.BLOCKED_BY_POLICY || !isInFront()) return now == AccessState.ALLOWED
                if (!phone.mayAsk(tab)) return@withLock
                phone.ask(tab, listOf(feature))
                return phone.state(tab, feature) == AccessState.ALLOWED
            }
        } while (phone.untilItMayAsk(tab))
        return false
    }

    private suspend fun phoneLets(request: SiteRequest, features: List<SystemFeature>): Boolean {
        while (request.isSeen()) {
            val now = phoneTurn.withLock {
                val missing = states(request, features).filterValues { it != AccessState.ALLOWED }.keys.toList()
                if (missing.isEmpty()) return true
                if (isOver(request)) return false
                // Its turn may have come late. Whoever waits for a window does it outside, and holds nobody up.
                if (!request.isShown() || !phone.mayAsk(request.tab)) return@withLock null
                try { phone.ask(request.tab, missing) } finally { changed(request.site, request.isPrivate) }
                states(request, features)
            }
            if (now == null) if (request.isShown() && !phone.untilItMayAsk(request.tab)) return false else continue
            return now.values.all { it == AccessState.ALLOWED } || refused(request, now)
        }
        return false
    }

    /** @return the page gets nothing */
    private suspend fun refused(request: SiteRequest, now: Map<SystemFeature, AccessState>): Boolean {
        if (isOver(request)) return false
        val kept = kept(request.isPrivate)
        val blocked = now.filterValues { it.isBlocked }
        refusedAs += blocked
        if (blocked.keys.mapTo(LinkedHashSet()) { request.site to it }.let(kept.askedWhileOff::addAll)) changed(request.site, request.isPrivate)
        val notice = SystemAccessRules.notice(now.keys.toList(), now::getValue)
        if (notice != null && request.isSeen() && !isOver(request) && kept.told.isNew(now.keys, request.site, now::getValue) && tell(request.tab, notice)) kept.told.told(now.keys, request.site, now::getValue)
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
