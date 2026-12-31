package com.plainbrowser.platform.android

/** The launch argument whose value [scriptedAccess] reads. Debug builds alone have it. */
const val SYSTEM_ACCESS = "-PlainSystemAccess"

/**
 * `camera=denied,location=switchedOff`: the names of the two enums as the iPhone writes such words. A word that means nothing ends the app: a test
 * must not run on without its state. `cellular` is the iPhone's name for the network. `notifications` is the resolver's of plan 03 and passes by here.
 */
fun scriptedAccess(words: String): Map<SystemFeature, AccessState> = words.split(',').map { it.split('=') }.filter { it.first() != "notifications" }.associate { pair ->
    fun <T : Enum<T>> named(all: List<T>, word: String?) = checkNotNull(all.firstOrNull { it.scriptName == word }) { "$SYSTEM_ACCESS does not know ${pair.joinToString("=")}" }
    named(SystemFeature.entries, if (pair[0] == "cellular") "network" else pair[0]) to named(AccessState.entries, pair.getOrNull(1))
}

private val Enum<*>.scriptName get() = name.lowercase().split('_').joinToString("") { it.replaceFirstChar(Char::uppercase) }.replaceFirstChar(Char::lowercase)
