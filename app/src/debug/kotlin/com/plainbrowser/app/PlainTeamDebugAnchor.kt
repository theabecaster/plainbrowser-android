package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.uuidOrNull

/**
 * Debug's Plain Team anchor for an end-to-end run: `-PlainTeamAnchor dev:<account id>:<account key>`, asked before
 * `FixedChoices.plainTeam(server)`. The id and the key belong to the server's Plain Team account, which may be made anew, so they come from
 * the run and never from the source. A wrong key here is how a run checks that the app fails closed. Another server's anchor is ignored.
 */
internal fun debugPlainTeam(server: FixedChoices.MessagesServer, arguments: List<String> = TestLaunch.options.arguments): FixedChoices.PlainTeamAnchor? {
    val at = arguments.indexOf("-PlainTeamAnchor")
    val parts = swiftSplit(if (at < 0) return null else arguments.getOrNull(at + 1) ?: return null)
    if (parts.size != 3 || parts[0] != server.key || uuidOrNull(parts[1]) == null) return null
    return FixedChoices.PlainTeamAnchor(accountID = parts[1].lowercase(), accountKey = parts[2])
}

/** Swift's `split(separator: ":", maxSplits: 2)`: it passes over empty parts and leaves the third as it stands. */
private fun swiftSplit(text: String): List<String> {
    val parts = mutableListOf<String>()
    var rest = text
    while (parts.size < 2) {
        rest = rest.trimStart(':')
        val end = rest.indexOf(':')
        if (end < 0) break
        parts += rest.take(end)
        rest = rest.drop(end + 1)
    }
    return if (rest.isEmpty()) parts else parts + rest
}
