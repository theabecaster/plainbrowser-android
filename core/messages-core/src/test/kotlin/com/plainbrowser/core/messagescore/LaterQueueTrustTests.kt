package com.plainbrowser.core.messagescore

/** Each place in a queue of its own, and the later the queue the lower the number. Every rule about places says the same. */
internal fun inItsOwnQueue(q: Int) = Place.Row(1000u - q.toULong(), q.toULong())

class LaterQueueTrustTests : TrustTests() {
    override fun row(q: Int) = inItsOwnQueue(q)
}
