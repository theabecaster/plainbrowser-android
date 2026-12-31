package com.plainbrowser.testing.support

/**
 * Whether Android compiled Plain by Plain's own Baseline Profile (docs/development.md). The libraries bring profiles too, so one of Plain's methods is looked for in what
 * `pm dump-profiles` wrote down. `:benchmark` asks; the rule is here, where a test needs no phone.
 */
object OwnProfile {
    /** R8 keeps this name, because the manifest has it. */
    const val MARK = "Lcom/plainbrowser/app/PlainApplication;"

    fun question(app: String) = "grep -c -F $MARK /data/misc/profman/$app-primary.prof.txt"

    /** [answer]: a number of lines, or what `grep` says when it cannot read the file. */
    fun isIn(answer: String): Boolean = (answer.trim().toIntOrNull() ?: 0) > 0
}
