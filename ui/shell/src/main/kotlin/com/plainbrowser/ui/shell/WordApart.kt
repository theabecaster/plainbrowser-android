package com.plainbrowser.ui.shell

/**
 * A word that a keyboard composes, after a Backspace took only the completion: the keyboard believes that its last letter went, and the field still has it. The field
 * tells it, but a keyboard may go on with its own word, or send the next one before it hears of it. Taken as it is, that word would double or lose a letter.
 *
 * @param theirs the word as the keyboard has it
 * @param ours the same word in the field
 */
class WordApart(val theirs: String, val ours: String) {
    /** What the field's word becomes when the keyboard sends [word] for it; null when that is a word of its own, to stand after ours. */
    fun next(word: String): WordApart? = when {
        word.startsWith(theirs) -> WordApart(word, ours + word.substring(theirs.length))
        theirs.startsWith(word) -> WordApart(word, ours.dropLast(theirs.length - word.length))
        // The keyboard corrects it.
        word.isNotEmpty() && word.first().equals(theirs.first(), ignoreCase = true) -> WordApart(word, word)
        else -> null
    }
}
