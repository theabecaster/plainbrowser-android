package com.plainbrowser.engine.web.scripts

import java.util.WeakHashMap

/**
 * What AutoFill's script says of the forms that somebody filled in. A page that the engine keeps for Back can say nothing as it goes, so the script says what its
 * forms hold as the page sets out (`leaving`), and here that waits until the page has really gone. Then it counts as the iPhone's word of a form that went with
 * its page (`sent`, `hide`). It waits in memory alone, and the script never puts a password in it.
 *
 * A frame does not hear that the page around it sets out. So it says once that somebody typed in it (`typed`), and it is asked before a load of the app goes out, and
 * when one of the page has begun ([ask], [answered]). No load waits for that, and an answer counts for the load it was asked for alone.
 *
 * @param on step 7.24 reads it
 */
class FormWords(private val on: (document: FrameDocument, json: String) -> Unit) : ScriptFeature {
    override val handlers = setOf(HANDLER)

    /** By the key of the form. */
    private val held = HashMap<FrameDocument, LinkedHashMap<String, String>>()

    /** The frames that are there and in which somebody typed. */
    private val inUse = LinkedHashSet<FrameDocument>()

    /** What one load asks the frames in which somebody typed. */
    class Question internal constructor(val frames: List<FrameDocument>) {
        /** The forms that were told of since. The answer may have been given before. */
        internal val sent = HashSet<Pair<FrameDocument, String>>()
    }
    private var open: Question? = null

    /** Its answers still count: no load has asked since, and nothing has ended that made them old. */
    fun isOpen(question: Question?) = question != null && question === open

    /** The documents that went, with the forms that were told of then. A word of theirs may come after that, and tells of a form that was not. */
    private val gone = WeakHashMap<FrameDocument, MutableSet<String>>()

    internal val heldCount get() = held.size

    override fun received(document: FrameDocument, handler: String, json: String) {
        val told = gone[document]
        when {
            // It sets out anew: what it held at an earlier try is old.
            json == SETS_OUT -> held -= document
            json == TYPED -> if (told == null) inUse += document
            json.startsWith(LEAVING) -> if (told == null) hold(document, json) else if (told.add(keyOf(json))) on(document, asSent(json))
            AT_ITS_END.containsMatchIn(json) -> {
                held -= document
                if (told == null || told.add(keyOf(json))) on(document, json)
            }
            else -> {
                if (json.startsWith(SENT)) sent(document, keyOf(json))
                on(document, json)
            }
        }
    }

    private fun hold(document: FrameDocument, json: String) { held.getOrPut(document) { LinkedHashMap() }[keyOf(json)] = asSent(json) }

    private fun asSent(json: String) = SENT + json.removePrefix(LEAVING)

    /** The script tells of a form once, so what is held of it is the same words again. */
    private fun sent(document: FrameDocument, key: String) {
        open?.sent?.add(document to key)
        held[document]?.remove(key)
    }

    /** A load begins. What the frames answered to the one before it is old. */
    fun ask(): Question {
        held -= inUse
        return Question(inUse.toList()).also { open = it }
    }

    /** What a frame holds, as it said when it was asked. One that is gone has said its last already. */
    fun answered(question: Question, document: FrameDocument, words: List<String>) {
        if (question !== open || document !in inUse) return
        words.filter { it.startsWith(LEAVING) && (document to keyOf(it)) !in question.sent }.forEach { hold(document, it) }
    }

    override fun ended(document: FrameDocument) {
        inUse -= document
        val words = held.remove(document).orEmpty()
        gone[document] = words.keys.toMutableSet()
        words.values.forEach { on(document, it) }
    }

    /** The page stays: its load ended with nothing, or another began. Or the view closes, or its process is gone. */
    fun drop() {
        open = null
        held.clear()
    }

    private fun keyOf(json: String) = KEY.find(json)?.groupValues?.get(1).orEmpty()

    companion object {
        const val HANDLER = "plainAutoFill"
        private const val SETS_OUT = """{"t":"setsOut"}"""
        private const val TYPED = """{"t":"typed"}"""
        private const val LEAVING = """{"t":"leaving","""
        private const val SENT = """{"t":"sent","""
        private val KEY = Regex("""^\{"t":"[^"]*","doc":"[^"]*","key":"([^"]*)"""")
        private val AT_ITS_END = Regex("""^\{"t":"sent","doc":"[^"]*","key":"[^"]*","how":"hide",""")
    }
}
