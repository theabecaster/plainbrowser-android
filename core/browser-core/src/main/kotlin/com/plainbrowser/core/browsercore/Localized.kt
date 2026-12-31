package com.plainbrowser.core.browsercore

/**
 * A text that the app translates, by its English on the iPhone: `Localized("Unlock")`, with a number in it `Localized("Tab %lld", 3)`, or with
 * another text `Localized("Save %@?", card.title)`. This module sits below the ones that have string resources, so the screen that shows the
 * text looks the translation up: `word.read(context::localizedString)` (:platform:strings), the right form for a number included.
 *
 * A text takes what its string takes: the lint compares how many arguments every call gives. So a number that may be null does not compile.
 *
 * An argument can be private (a card's last digits, a name), so [toString] leaves the arguments out.
 */
@ConsistentCopyVisibility
data class Localized private constructor(
    val english: String,
    /** What goes into the text, in the order of its English: an `Int`, a `String` or another [Localized]. */
    val arguments: List<Any>,
    /** The same in every language: a brand's name, a person's. There is nothing to look up. */
    val isAsWritten: Boolean,
) {
    constructor(english: String) : this(english, emptyList(), false)
    constructor(english: String, count: Int) : this(english, listOf(count), false)
    constructor(english: String, first: Int, second: Int) : this(english, listOf(first, second), false)
    constructor(english: String, text: String, vararg more: String) : this(english, listOf(text, *more), false)
    constructor(english: String, text: Localized) : this(english, listOf(text), false)

    /** The text in the language of [lookup], which gets its arguments as `Int` and `String`. */
    fun read(lookup: (english: String, arguments: List<Any>) -> String): String =
        if (isAsWritten) english else lookup(english, arguments.map { if (it is Localized) it.read(lookup) else it })

    override fun toString() = if (isAsWritten) "asWritten" else "Localized($english)"

    companion object {
        /** A text that is said as it is in every language. */
        fun asWritten(text: String) = Localized(text, emptyList(), true)
    }
}
