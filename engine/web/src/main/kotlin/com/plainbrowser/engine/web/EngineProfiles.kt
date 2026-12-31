package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.profileWipeRetry
import com.plainbrowser.core.browsercore.profileWipeTimeout
import com.plainbrowser.core.browsercore.profileWipeTries
import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** The engine's profiles. [ProfileGate] alone asks for one. Main thread. */
interface EngineProfiles {
    /** Those that the engine has a name for, without its default one, which Plain does not use. */
    fun names(): Set<String>

    /** The one with this name, made when the engine does not know the name. Never take it for empty: read its mark, then wipe it. It stays loaded until the process ends. */
    fun make(name: String): EngineProfile

    /** With everything in it. False: it was loaded in this process, or there is none. Holds the main thread until the files are gone. */
    fun delete(name: String): Boolean

    /**
     * Takes the settings that name sites out of every profile. A regular one keeps its sign-ins, and a site asks again. Call it before anything of the engine is touched in this process: later it
     * does nothing.
     *
     * @param listed nothing happens when the engine's list on the disk has all of these. Null: in any case
     */
    suspend fun forgetSites(listed: Set<String>?)
}

/** Main thread; what suspends does its waiting off it. */
interface EngineProfile {
    /** What [putMark] left there: the last one, and up to two of before. */
    suspend fun marks(): List<String>

    /** When this one was written in each place that has it, by the phone's clock. None: it is not there, or the engine does not tell, as one without `GET_COOKIE_INFO`. That says nothing about whether it is there: [marks] does. */
    suspend fun markSince(mark: String): List<Long>

    /** On the disk when it returns, unless the disk is full. False: the engine did not take it. Whatever happens on the way, a mark that was there stays ([placeOfMark]). No site ever gets it. */
    suspend fun putMark(mark: String): Boolean

    /** The cookies that came until now are on the disk when it returns. */
    suspend fun write()

    /**
     * Takes everything out of it that a page or a person left there, the mark too, in two passes. False: something is left, or there was no answer in time. Such a profile is never used again: what was asked for
     * may still come, and no new mark or sign-in may be there then.
     */
    suspend fun wipe(): Boolean
}

/**
 * The place for the next mark among the three of a profile, [there] being what each holds. The only copy of a mark is never written over, so a write that fails costs none. An empty place comes first, then one
 * whose mark stands in another as well, and only then the oldest.
 *
 * @param since when each was written, as far as it is known. Of two alike the one that was written first goes, and before it one from a time to come: else the young one could go, and its mark would be old again.
 */
fun placeOfMark(there: List<String?>, since: List<Long?>, now: Long): Int =
    there.indexOf(null).takeIf { it >= 0 }
        ?: there.indices.filter { place -> there.count { it == there[place] } > 1 }.minByOrNull { place -> since[place]?.takeIf { it <= now } ?: Long.MIN_VALUE }
        ?: there.indices.minBy { countOfMark(there[it]) }

/** The higher one is the later one. */
internal fun countOfMark(mark: String?) = mark?.substringAfterLast('.')?.toIntOrNull() ?: 0

/**
 * What [EngineProfile.wipe] promises, for an engine that empties a profile in passes.
 *
 * @param pass returns when the engine says that it is done, which may be never
 */
suspend fun wipeInPasses(patience: Duration = FixedChoices.profileWipeTimeout, hasCookies: suspend () -> Boolean, pass: suspend () -> Unit): Boolean {
    repeat(FixedChoices.profileWipeTries) { round ->
        if (round > 0) delay(FixedChoices.profileWipeRetry)
        // Always two: the second takes what a page stored while the first ran.
        repeat(2) { withTimeoutOrNull(patience) { pass() } ?: return false }
        if (!(withTimeoutOrNull(patience) { hasCookies() } ?: return false)) return true
    }
    return false
}
