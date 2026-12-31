package com.plainbrowser.engine.messages

import kotlinx.coroutines.flow.Flow

/** How the account of this phone stands (`MessagesAccountState` of the iPhone). */
enum class AccountState { LOADING, SIGNED_OUT, NEEDS_HANDLE, SETTING_UP, READY, SIGN_IN_AGAIN, UPDATE_REQUIRED, BANNED }

enum class ConnectionState { OFFLINE, CONNECTING, CONNECTED }

/** What the interface hears. Each is a whole value, and never a change that somebody could have missed. */
sealed interface MessagesEvent {
    data class Account(val state: AccountState) : MessagesEvent
    data class Connection(val state: ConnectionState) : MessagesEvent

    /** Why the session ended, null when it goes on or nobody knows. */
    data class Ended(val why: SessionEnd?) : MessagesEvent

    /** The rule that a ban names. */
    data class BannedRule(val rule: Int?) : MessagesEvent
}

/**
 * The one door between the interface and Messages (docs/plan/05, MS-068). Every call may come from the main thread and leaves it by itself. Each
 * step of Messages adds its own calls and events here.
 */
interface MessagesBackend {
    /** The present state at once, whenever somebody begins to listen, and then what changes. Who listens slowly hears the newest. */
    fun events(): Flow<MessagesEvent>

    /** Whether a window of Plain is on the screen. The stream lives only so long. */
    suspend fun setActive(isActive: Boolean)

    /** Returns when this phone holds the session no more. The server is told then, and again later if it does not answer. */
    suspend fun signOut()
}

/** The stream lives while Plain is on the screen. [isInFront]: the present answer first, then each change. It ends with whoever runs it. */
suspend fun MessagesBackend.follow(isInFront: Flow<Boolean>) = isInFront.collect(::setActive)
