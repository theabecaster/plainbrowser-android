package com.plainbrowser.app

import com.plainbrowser.engine.messages.AccountState
import com.plainbrowser.engine.messages.ConnectionState
import com.plainbrowser.engine.messages.MessagesBackend
import com.plainbrowser.engine.messages.MessagesEvent
import com.plainbrowser.engine.messages.SessionEnd
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

/** Messages without a server, a session or a key, for screens and their tests (docs/plan/05, MS-068). It begins as [account], and [show] plays what happens. */
internal class FixtureMessages(account: AccountState = AccountState.READY, ended: SessionEnd? = null, rule: Int? = null) : MessagesBackend {
    private val now = MutableStateFlow(
        listOf(MessagesEvent.Account(account), MessagesEvent.Connection(ConnectionState.OFFLINE), MessagesEvent.Ended(ended), MessagesEvent.BannedRule(rule)),
    )

    override fun events(): Flow<MessagesEvent> = flow {
        var told = emptyList<MessagesEvent>()
        now.collect { events ->
            events.filterNot(told::contains).forEach { emit(it) }
            told = events
        }
    }

    fun show(event: MessagesEvent) = now.update { events -> events.map { if (it::class == event::class) event else it } }

    override suspend fun setActive(isActive: Boolean) {
        val isReady = MessagesEvent.Account(AccountState.READY) in now.value
        show(MessagesEvent.Connection(if (isActive && isReady) ConnectionState.CONNECTED else ConnectionState.OFFLINE))
    }

    override suspend fun signOut() {
        show(MessagesEvent.Account(AccountState.SIGNED_OUT))
        show(MessagesEvent.Connection(ConnectionState.OFFLINE))
    }
}
