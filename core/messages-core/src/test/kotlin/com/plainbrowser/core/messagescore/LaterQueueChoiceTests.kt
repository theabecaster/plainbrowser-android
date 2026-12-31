package com.plainbrowser.core.messagescore

class LaterQueueChoiceTests : TrustChoiceTests() {
    override fun row(q: Int) = inItsOwnQueue(q)
}
