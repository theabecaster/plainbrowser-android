package com.plainbrowser.core.shared

/** Links of a build with [scheme]. Without [hostNames] a test that needs a host mapped fails. */
internal fun plainLink(scheme: String? = null, isDebugBuild: Boolean = false, hostNames: HostNames = HostNames { error("a host to map: $it") }) =
    PlainLink(scheme, hostNames, isDebugBuild)

/** [PlainCommand.toString] hides what a command is about; a failed test has to say it. */
internal fun PlainCommand?.inFull(): String = when (this) {
    is PlainCommand.Search -> "search <$text>"
    is PlainCommand.Open -> "open <$url> $from"
    is PlainCommand.OpenChat -> "openChat <$conversationID> <$messageID> <$accountTag> <$countdownKey>"
    else -> toString()
}
