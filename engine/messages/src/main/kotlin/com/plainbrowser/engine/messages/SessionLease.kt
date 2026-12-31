package com.plainbrowser.engine.messages

/** The session that this work belongs to is over. Nothing of it was written, and nothing will be. */
class StoreRetired : Exception("the session of this store is over")

/**
 * What work holds for as long as its session is on. There is one for each sign-in on this phone. It ends before Sign Out takes anything away, so what waited for its turn
 * meanwhile writes nothing (docs/plan/05, 2.24).
 */
interface SessionLease {
    /** @throws StoreRetired */
    fun check()
}
