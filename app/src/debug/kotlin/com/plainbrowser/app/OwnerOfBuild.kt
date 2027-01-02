package com.plainbrowser.app

import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.core.browsercore.TestIsolation

/** In a test run the phone has no screen lock until a case says so: private tabs are then left and found again as they were, whatever phone it is. */
internal fun ownerOfBuild(real: OwnerCheck): OwnerCheck = if (TestIsolation.isActive) TestOwner.also { it.phone = real } else real

/** Main thread. */
internal object TestOwner : OwnerCheck {
    lateinit var phone: OwnerCheck
    /** Asks the phone itself. */
    var isReal = false
    var hasLock = false
    /** What a person answers, and how often somebody was asked. */
    var answer: suspend () -> OwnerCheck.Answer = { OwnerCheck.Answer.Cancelled }
    var asked = 0

    override val canAsk get() = if (isReal) phone.canAsk else hasLock
    override suspend fun ask(): OwnerCheck.Answer {
        asked += 1
        return if (isReal) phone.ask() else answer()
    }
}
