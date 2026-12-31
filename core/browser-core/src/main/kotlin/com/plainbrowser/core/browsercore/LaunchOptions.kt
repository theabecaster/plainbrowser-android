package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

// Test launches only: nothing a release build runs names anything in this file, so R8 leaves it out (docs/plan/01, 2.11).

/** The arguments of a test launch as the one text that an intent carries: a JSON list of texts. */
object LaunchArguments {
    /** Letters, digits and a few signs stand as they are and every other sign as an escape, so no shell and no address changes the text. */
    fun write(arguments: List<String>): String = arguments.joinToString(",", "[", "]") { argument ->
        argument.asSequence().joinToString("", "\"", "\"") { if (it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "-_.:/") "$it" else "\\u%04x".format(it.code) }
    }

    /** The arguments in [text], or null when it is anything but a list of texts. */
    fun read(text: String): List<String>? {
        val list = try { JsonText(text, keepsHalves = true).read() } catch (_: IllegalArgumentException) { null }
        return (list as? List<*>)?.map { it as? String ?: return null }
    }
}

/**
 * The arguments of a test launch, with the iPhone's names. [accepted] has each name a build knows and how many values follow it; anything
 * else in [arguments] then throws, so that a typing mistake cannot measure the wrong thing. Without it every argument is taken.
 */
class LaunchOptions(val arguments: List<String>, accepted: Map<String, Int>? = null) {
    init {
        var at = 0
        while (accepted != null && at < arguments.size) {
            val name = arguments[at]
            val count = checkNotNull(accepted[name]) { "this build does not know the launch argument \"$name\"" }
            val values = arguments.drop(at + 1).take(count)
            check(values.size == count && values.none { it in accepted }) { "the launch argument $name needs $count value(s)" }
            at += 1 + count
        }
    }

    fun has(name: String) = name in arguments

    /** What stands [place] behind [name], or null. */
    fun value(name: String, place: Int = 1): String? = arguments.indexOf(name).takeIf { it >= 0 }?.let { arguments.getOrNull(it + place) }

    /** A few favorites, for screenshots. */
    val seedFavorites get() = has("-PlainSeedFavorites")
    /** A few archived tabs across Today, Yesterday, This Week and Earlier. */
    val seedArchive get() = has("-PlainSeedArchive")
    /** A full archive (`archivedTabLimit` tabs over its 30 days), to measure the screen at its largest. */
    val seedFullArchive get() = has("-PlainSeedFullArchive")
    /** A few visited pages. */
    val seedHistory get() = has("-PlainSeedHistory")
    /** Two other devices with open tabs, as sync would have fetched them. */
    val seedOtherDevices get() = has("-PlainFakeOtherDevices")
    /** Sync's change tracking on, without sync, so that a run measures what the triggers cost. */
    val syncTracking get() = has("-PlainSyncTracking")

    /** `-PlainSeedSitePermissions <site> camera=true,location=false`: remembered answers for one site. */
    val seedSitePermissions: Pair<String, List<Pair<String, Boolean>>>? get() {
        val site = value("-PlainSeedSitePermissions") ?: return null
        val answers = value("-PlainSeedSitePermissions", 2) ?: return null
        return site to answers.split(',').map { pair -> pair.split('=').filter { it.isNotEmpty() } }.filter { it.size == 2 }.map { it[0] to (it[1] == "true") }
    }

    /** `-PlainAwayOffset <seconds>`: how far ahead the clock of the launch rules and the tabs runs. */
    val awayOffset: Duration get() = value("-PlainAwayOffset")?.toDoubleOrNull()?.takeIf { it.isFinite() }?.seconds ?: Duration.ZERO
}
