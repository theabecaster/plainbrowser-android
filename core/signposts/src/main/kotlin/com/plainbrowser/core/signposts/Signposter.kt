package com.plainbrowser.core.signposts

import java.util.concurrent.atomic.AtomicInteger

/**
 * The name of a mark. Only [Signposts] makes one, from a text in the code (`sourceRules` watches this module, the compiler every other), so
 * no address and no title can become a name. Only [SignpostSink] gets the text. In the running app it is that text and no object.
 */
@JvmInline value class Signpost internal constructor(internal val text: String)

/**
 * Where marks go. `:platform:android` binds it to Android's system trace; nothing else calls a tracing API. A detail is an outcome or a
 * kind, never an address or a text of a person's.
 */
interface SignpostSink {
    /** Asked before every mark, so it must cost next to nothing. */
    val isRecording: Boolean
    /** [cookie] tells this interval from another one with the same name that is open too. */
    fun begin(name: String, cookie: Int)
    fun end(name: String, cookie: Int, detail: String?)
    fun event(name: String, detail: String?)

    /** Until a sink is installed, and in tests: nothing is recorded. */
    object None : SignpostSink {
        override val isRecording get() = false
        override fun begin(name: String, cookie: Int) = Unit
        override fun end(name: String, cookie: Int, detail: String?) = Unit
        override fun event(name: String, detail: String?) = Unit
    }
}

/** An interval that began: [Signposter.end] wants it back. A number, not an object. */
@JvmInline value class Interval internal constructor(val cookie: Int) {
    companion object {
        /** An interval that began while nobody recorded. Its end is not recorded either. */
        val None = Interval(0)
    }
}

/**
 * Marks what a person waits for or feels, under the names of [Signposts]. From any thread, and an interval may end on another thread than
 * it began on. While no trace is recorded a mark is one question and no object, so marks stay in the shipped app, as on the iPhone.
 *
 * A detail is a constant of an enum, so that no address and no text can get into a trace. An interval that nobody ends stays open in the
 * trace and gives no time; [OpenIntervals] is for those whose end may never come. Ending one twice does nothing in the shipped app, and
 * cannot end another one; a debug build stops there.
 */
object Signposter {
    /**
     * When something that moves counts as at rest, in points: within this distance of its place on every edge, and moving less than this
     * in a frame. Half a point is below what the eye can see move. The end of `gallery.show` and other intervals of motion.
     */
    const val visualSettle = 0.5

    @Volatile var sink: SignpostSink = SignpostSink.None
        private set
    private val cookies = AtomicInteger()

    fun install(sink: SignpostSink) { this.sink = sink }

    fun begin(name: Signpost): Interval {
        val sink = sink
        if (!sink.isRecording) return Interval.None
        var cookie = cookies.incrementAndGet()
        if (cookie == Interval.None.cookie) cookie = cookies.incrementAndGet()
        sink.begin(name.text, cookie)
        return Interval(cookie)
    }

    fun end(name: Signpost, interval: Interval, detail: Enum<*>? = null) {
        if (interval != Interval.None) sink.end(name.text, interval.cookie, detail?.name)
    }

    fun event(name: Signpost, detail: Enum<*>? = null) {
        val sink = sink
        if (sink.isRecording) sink.event(name.text, detail?.name)
    }

    /** For [WriteFailures], whose detail holds a code. */
    internal inline fun eventSaying(name: Signpost, detail: () -> String) {
        val sink = sink
        if (sink.isRecording) sink.event(name.text, detail())
    }

    /** The time [body] takes, also when it throws, and when it suspends. */
    inline fun <T> interval(name: Signpost, body: () -> T): T {
        val open = begin(name)
        try {
            return body()
        } finally {
            end(name, open)
        }
    }
}
