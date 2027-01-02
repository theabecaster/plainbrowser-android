package com.plainbrowser.ui.designsystem

/** What a [CardDialog] hears: one answer or none. Main thread. */
internal class DialogTurn {
    var isOver = false
        private set
    private var hasEnded = false

    /** The first answer counts. It is said before the card goes, and may itself take the card away. */
    fun answers(answer: () -> Unit, leave: () -> Unit) = goes {
        answer()
        if (!hasEnded) leave()
    }

    /** The card goes without an answer. */
    fun goes(leave: () -> Unit) {
        if (isOver) return
        isOver = true
        leave()
    }

    /** It was taken away: a touch that is still on its way says nothing. */
    fun ends() {
        isOver = true
        hasEnded = true
    }
}

/** How a card's title and its message share the height that the rest leaves. Each is whole where it can be, and scrolls where not; the title never has less than half. */
internal object DialogRoom {
    /**
     * The title, the message and the fields scroll together: too little is left for the words alone.
     *
     * @param least of each of the two at least
     * @param isOneWhole the words are never in a part of their own
     */
    fun scrolls(room: Int, title: Int, message: Int, least: Int, isOneWhole: Boolean) = title + message > room && (isOneWhole || room < minOf(title, least) + minOf(message, least))

    /**
     * How high the answers' part is. Where not everything has room, they keep their place and scroll only beyond half of the card, as on the iPhone.
     *
     * @param words what stands over them, with the fields
     * @param spare the part of the space under them that a low window does without
     * @param least what stays for the words in any case
     */
    fun answers(most: Int, words: Int, answers: Int, spare: Int, least: Int = most - most / 2) = minOf(answers, maxOf(minOf(answers - spare, maxOf(most - least, most / 2)), most - words))

    /** Where the part over the answers begins: at the top if all of it is seen, else at the warning, as far as it rolls. */
    fun start(warning: Int, all: Int, room: Int) = minOf(warning, maxOf(0, all - room))

    fun title(room: Int, title: Int, message: Int) = minOf(title, maxOf(room / 2, room - message)).coerceAtLeast(0)

    /** @param given what the title got */
    fun message(room: Int, given: Int, message: Int) = minOf(message, room - given).coerceAtLeast(0)
}
