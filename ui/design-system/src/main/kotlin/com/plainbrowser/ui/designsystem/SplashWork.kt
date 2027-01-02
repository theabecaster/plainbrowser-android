package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.LaunchDecision.Pictures
import com.plainbrowser.ui.designsystem.SplashCache.Kind

/** Makes, reads and keeps the pictures of one icon in one window. [B] is a bitmap; the tests have none. */
internal interface SplashPainter<B> {
    /** Whether this launch shows it. Asked off the main thread. */
    fun wants(kind: Kind) = true
    /** From the disk, null if it is not there. */
    fun read(kind: Kind): List<B>?
    fun isKept(kind: Kind): Boolean
    fun draw(kind: Kind): List<B>
    /** For the next start. */
    fun keep(kind: Kind, pictures: List<B>)
    fun free(picture: B)
}

/**
 * When the splash's pictures are made, and by whom (docs/plan/03, 2.9.5). A launch that may show a splash has them read at once by two threads ([begin]), and a
 * first run, which waits for them, has them drawn. What is missing is drawn for the next launch when nobody waits ([prepare]). The main thread never waits here.
 *
 * [run] starts a thread; the first value says whether somebody waits for it.
 */
internal class SplashWork<R, B>(private val painter: (R) -> SplashPainter<B>, private val run: (Boolean, () -> Unit) -> Unit) {
    private class Job<B>(val painter: SplashPainter<B>, var left: Int) {
        val made = mutableMapOf<Kind, List<B>>()
        val fresh = mutableListOf<Kind>()
        var isOver = false
    }

    private var job: Job<B>? = null
    private var orders = 0
    /** One thread at a time writes to the disk. */
    private val writing = Any()

    /** Whether the launch has its pictures. One that cannot be drawn is too late at once. What comes later is for the next start. */
    var state = Pictures.Missing
        private set
        @Synchronized get

    /** [reads]: false on a first run, where nothing is on the disk. Else one that is missing there is too late at once. */
    @Synchronized fun begin(request: R, kinds: List<Kind>, reads: Boolean) {
        check(job == null) { "a launch begins once" }
        // The light on the paper needs its fibres, the fold needs the mark: each pair shares what is dear.
        val pairs = kinds.groupBy { it == Kind.Grain || it == Kind.Imprint }.values
        val begun = Job(painter(request), pairs.size).also { job = it }
        for (pair in pairs) run(true) { make(begun, pair, reads) }
    }

    private fun make(job: Job<B>, kinds: List<Kind>, reads: Boolean) {
        try {
            for (kind in kinds) {
                if (!job.painter.wants(kind)) continue
                if (reads && state == Pictures.TooLate) break
                val pictures = if (reads) job.painter.read(kind) else job.painter.draw(kind)
                if (pictures == null) {
                    giveUp()
                    break
                }
                synchronized(this) {
                    job.made[kind] = pictures
                    if (!reads) job.fresh += kind
                }
            }
        } catch (_: Exception) {
            giveUp()
        } catch (_: OutOfMemoryError) {
            giveUp()
        }
        val clears = synchronized(this) {
            job.left -= 1
            if (job.left == 0 && state == Pictures.Missing) state = Pictures.Ready
            job.left == 0 && job.isOver
        }
        if (clears) run(false) { clear(job) }
    }

    /** The whole set, or null. Until [atIdle] it is the caller's to show; from then on it is being freed. */
    @Synchronized fun take(): Map<Kind, List<B>>? = if (state == Pictures.Ready) job?.takeIf { !it.isOver }?.made?.toMap() else null

    /** The deadline has passed. If they came in this moment the answer is [Pictures.Ready], and the splash plays after all. */
    @Synchronized fun giveUp(): Pictures {
        if (state == Pictures.Missing) state = Pictures.TooLate
        return state
    }

    /** The first frame and the engine's start are through, and a splash that played is gone from the screen, with everything that showed its pictures. */
    fun atIdle() {
        val over = synchronized(this) { job?.takeIf { !it.isOver }?.also { it.isOver = true }?.takeIf { it.left == 0 } } ?: return
        run(false) { clear(over) }
    }

    private fun clear(job: Job<B>) = synchronized(writing) {
        try {
            for (kind in job.fresh) job.painter.keep(kind, job.made.getValue(kind))
        } catch (_: Exception) {
            // The next start draws what is not kept.
        } catch (_: OutOfMemoryError) {
        } finally {
            synchronized(this) { if (this.job === job) this.job = null }
            for (picture in job.made.values.flatten()) job.painter.free(picture)
        }
    }

    /** What the next start will want, after another icon was picked or the window got another size. Only the last order counts. */
    fun prepare(request: R, kinds: List<Kind>) {
        val order = synchronized(this) { ++orders }
        run(false) { synchronized(writing) { draw(request, kinds, order) } }
    }

    private fun draw(request: R, kinds: List<Kind>, order: Int) {
        val painter = painter(request)
        for (kind in kinds) {
            if (synchronized(this) { order != orders }) return
            if (painter.isKept(kind)) continue
            try {
                val pictures = painter.draw(kind)
                try {
                    painter.keep(kind, pictures)
                } finally {
                    for (picture in pictures) painter.free(picture)
                }
            } catch (_: Exception) {
                return
            } catch (_: OutOfMemoryError) {
                return
            }
        }
    }
}
