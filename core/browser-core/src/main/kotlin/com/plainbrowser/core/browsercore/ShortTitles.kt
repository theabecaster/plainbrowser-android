package com.plainbrowser.core.browsercore

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Writes a short title with a model on the phone. Tests use a scripted one. */
fun interface ShortTitleWriter {
    /**
     * The model's raw answer for [title], or null when it can't run now (unavailable, busy, declined). [ShortTitleGuard] checks it. One that throws has
     * no answer.
     */
    suspend fun shortTitle(title: String, host: String?): String?
}

/**
 * The page, the title its short one was made from (a new title on the same page is shortened again) and whether the page is private, so a private
 * row never shares a regular row's entry. Two spellings of one title are one, as Swift's texts are.
 */
data class ShortTitleKey(val url: String?, val title: String, val isPrivate: Boolean = false) {
    /** Made once: rows ask for their titles on the main thread. */
    private val spelling = title.inOneSpelling()

    override fun equals(other: Any?) = other is ShortTitleKey && url == other.url && spelling == other.spelling && isPrivate == other.isPrivate
    override fun hashCode() = 31 * (31 * url.hashCode() + spelling.hashCode()) + isPrivate.hashCode()

    /** It names a page that a person visited. */
    override fun toString() = "ShortTitleKey"
}

/**
 * Short titles for rows too narrow for a page's title.
 *
 * The rules' result ([TitleShortener]) is made off the main thread the first time a title is seen. A row asks [improve] only when even that doesn't
 * fit; a model then writes one in the background, one request at a time, at most once for each title. Rows read [cached] on the main thread and fit
 * their text again when a change is told. Results live in memory only (`FixedChoices.shortTitleCacheLimit`); private pages never reach the model.
 *
 * Without a [writer] the rules' result is all there is. Every function may be called on any thread.
 *
 * @param scope where the work runs: never the main thread.
 * @param allowsModel whether the model may run now. It is asked for each request, because battery saver and heat change
 *   (`FixedChoices.shortTitleModelSkipsLowPower`).
 */
class ShortTitles(
    private val scope: CoroutineScope,
    private val writer: ShortTitleWriter? = null,
    private val allowsModel: () -> Boolean = { true },
) {
    /** Told, on a thread of [scope], when a short title changed: lists fit their visible rows again. */
    @Volatile
    var onChange: () -> Unit = {}

    /** @property isModelDone the model was asked, or the rules left nothing for it to cut: don't ask again. */
    private class Entry(val rules: ShortTitle, val model: String? = null, val isModelDone: Boolean = false)

    private class Request(val key: ShortTitleKey, val generation: Int)

    private val lock = Any()

    /** The oldest first, for the limit. */
    private val entries = LinkedHashMap<ShortTitleKey, Entry>()
    private val pendingRules = HashSet<ShortTitleKey>()
    private val modelQueue = ArrayDeque<Request>()

    /** The keys in [modelQueue] and the one the model works on. */
    private val modelQueued = HashSet<ShortTitleKey>()
    private var isModelRunning = false

    /** Raised by every clear: work that began before it is dropped when it ends. */
    private var generation = 0

    /** The short title for [key], if one is ready: the model's when it passed the guard, else the rules'. */
    fun cached(key: ShortTitleKey): ShortTitle? {
        val entry = synchronized(lock) { entries[key] } ?: return null
        return if (entry.model == null) entry.rules else ShortTitle(entry.model, entry.rules.site, ShortTitle.Source.Model)
    }

    /** Makes the rules' short title off the main thread, if there is none yet; [onChange] follows. Call it for every title a row may show. */
    fun prepare(key: ShortTitleKey) {
        val started = synchronized(lock) {
            if (key in entries || !pendingRules.add(key)) return
            generation
        }
        scope.launch {
            val rules = TitleShortener.shorten(key.title, key.url)
            if (store(key, started) { Entry(rules, it?.model, it?.isModelDone == true) }) onChange()
        }
    }

    /**
     * The rules' result doesn't fit the row: asks the model for a shorter one, when the page is not private, there is a model and it may run, the rules
     * left enough words to cut, and it wasn't asked before for this title. Else nothing happens.
     */
    fun improve(key: ShortTitleKey) {
        // Battery saver or heat: the rules' result stands, and a later look asks again.
        if (key.isPrivate || writer == null || !allowsModel()) return
        synchronized(lock) {
            val entry = entries[key] ?: return
            if (entry.isModelDone || key in modelQueued) return
            if (TitleShortener.wordCount(entry.rules.core) < FixedChoices.shortTitleModelMinimumWords) {
                entries[key] = Entry(entry.rules, isModelDone = true)
                return
            }
            modelQueued += key
            // The newest request first: it is the row on screen now.
            modelQueue.addFirst(Request(key, generation))
            if (isModelRunning) return
            isModelRunning = true
        }
        scope.launch { runModelQueue(writer) }
    }

    /** Forgets every short title (Clear History and Data). */
    fun removeAll() = synchronized(lock) {
        generation++
        entries.clear()
        pendingRules.clear()
        modelQueue.clear()
        modelQueued.clear()
    }

    /** Forgets the short titles of private pages: the private session ended. Work that is under way is dropped too. */
    fun removePrivate() {
        synchronized(lock) {
            generation++
            entries.keys.removeAll { it.isPrivate }
            pendingRules.removeAll { it.isPrivate }
        }
    }

    // The model's queue

    private suspend fun runModelQueue(writer: ShortTitleWriter) {
        var hasEnded = false
        try {
            while (true) {
                val request = nextRequest() ?: break
                write(request, writer)
            }
            hasEnded = true
        } finally {
            // Something broke, or the scope ended: the next request starts the queue again.
            if (!hasEnded) synchronized(lock) { isModelRunning = false }
        }
    }

    private fun nextRequest(): Request? = synchronized(lock) {
        modelQueue.removeFirstOrNull().also { if (it == null) isModelRunning = false }
    }

    private suspend fun write(request: Request, writer: ShortTitleWriter) {
        val key = request.key
        try {
            val rules = synchronized(lock) { entries[key] }?.rules ?: return
            if (!allowsModel()) return
            val accepted = answer(key, writer)?.let { ShortTitleGuard.accept(it, key.title, rules) }
            // Asked once for each title, whatever the answer: a refusal or a busy model is not worth a second run for polish.
            val isStored = store(key, request.generation) { it?.let { entry -> Entry(entry.rules, accepted, isModelDone = true) } }
            if (isStored && accepted != null) onChange()
        } finally {
            synchronized(lock) { modelQueued -= key }
        }
    }

    /** Null also from a writer that throws, so that the titles behind this one have their turn. Only the end of the queue's own scope goes on. */
    private suspend fun answer(key: ShortTitleKey, writer: ShortTitleWriter): String? = try {
        writer.shortTitle(key.title, key.url?.let(WebAddress::of)?.host)
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    // The cache

    /** Changes the entry of [key], unless a clear came after the work began in generation [started]. Returns whether it did. */
    private fun store(key: ShortTitleKey, started: Int, change: (Entry?) -> Entry?): Boolean = synchronized(lock) {
        pendingRules -= key
        if (started != generation) return false
        change(entries[key])?.let { entries[key] = it }
        if (entries.size > FixedChoices.shortTitleCacheLimit) entries.remove(entries.keys.first())
        true
    }
}
