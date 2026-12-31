package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.ID16

/**
 * One sign-in on this phone, and what all work for it holds. [StoreFolder] alone makes one and ends it. It is compared by what it is and not by its [account]: whoever signs
 * out and in again has another one, and what was begun under the first writes, opens and deletes nothing any more.
 */
class SignIn internal constructor(val account: ID16) : SessionLease {
    @Volatile private var isOver = false

    override fun check() { if (isOver) throw StoreRetired() }

    internal fun end() { isOver = true }

    override fun toString() = "SignIn"
}
