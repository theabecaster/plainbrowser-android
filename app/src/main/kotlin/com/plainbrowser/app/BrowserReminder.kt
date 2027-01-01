package com.plainbrowser.app

import com.plainbrowser.core.browsercore.DefaultBrowserAsks
import com.plainbrowser.core.browsercore.EarlyResult
import com.plainbrowser.platform.android.BrowserRole
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Whether the reminder to make Plain the default browser may show now (iOS: `DefaultBrowserPrompts.laterAsk`). The app has one, for all its windows. Main thread.
 *
 * @param early what a start has read beside its first frame; nobody waits for it
 * @param load what is kept, and reads off the main thread
 */
internal class BrowserReminder(
    private val scope: CoroutineScope, private val role: StateFlow<BrowserRole?>, private val now: () -> Instant, private val early: EarlyResult<DefaultBrowserAsks>,
    private val load: suspend (Instant) -> DefaultBrowserAsks, private val save: suspend (DefaultBrowserAsks) -> Unit,
) {
    /** Null until they are read. Written here alone, and by the tests on a phone. */
    internal var asks: DefaultBrowserAsks? = null
    private var hasBegun = false
    /** Not on the disk yet. */
    private var unsaved: DefaultBrowserAsks? = null
    private val writing = Mutex()
    private val windows = LinkedHashSet<() -> Unit>()

    private var wasAskedBefore = false
    /** The start's own read came after the field had asked. Only tests look: they cannot tell it from a row that is missing. */
    val isLate get() = wasAskedBefore && early.take(Duration.ZERO) != null

    fun mayShow(): Boolean {
        if (asks == null) asks = early.take(Duration.ZERO)
        if (asks == null) wasAskedBefore = true
        timePassed()
        return role.value == BrowserRole.Open && asks?.mayShow(now()) == true
    }

    /** What the day changed is kept: after the clock was set back a wait would begin anew at every look. */
    private fun timePassed() = change { it }

    /** After the first frame, and whenever a window is used: an ask may have ended with its day. */
    fun begin() {
        if (hasBegun) return timePassed()
        hasBegun = true
        scope.launch {
            // Without its dates it does not show in this run.
            val read = if (asks != null) null else try { load(now()) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { null }
            // The start's own may have come meanwhile, and an ask may have ended since.
            if (asks == null) asks = read
            launch { write() }
            role.collect {
                if (it == BrowserRole.Held) change(DefaultBrowserAsks::anew)
                tell()
            }
        }
    }

    /** This ask is over. */
    fun end() = change { it.end(now()) }

    /** It was in sight long enough for today to count. */
    fun seen() = change { it.seen(now()) }

    private fun change(act: (DefaultBrowserAsks) -> DefaultBrowserAsks) {
        val before = asks ?: return
        val after = act(before.settled(now()))
        if (after == before) return
        asks = after
        unsaved = after
        if (hasBegun) scope.launch { write() }
        // Whatever ended it, it leaves every window.
        if (!after.mayShow(now())) tell()
    }

    val isWritten get() = unsaved == null

    /** What fails stays for the next change, and for the next window that leaves. @return whether all is on the disk */
    suspend fun write(): Boolean = writing.withLock {
        val next = unsaved ?: return true
        try { save(next) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { return false }
        if (unsaved == next) unsaved = null
        isWritten
    }

    /** @param changed hears that [mayShow] may have changed. @return ends that */
    fun observe(changed: () -> Unit): () -> Unit {
        windows += changed
        return { windows -= changed }
    }

    private fun tell() = windows.toList().forEach { it() }
}
