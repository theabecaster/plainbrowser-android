package com.plainbrowser.app

import com.plainbrowser.engine.messages.AccountState
import com.plainbrowser.engine.messages.ConnectionState
import com.plainbrowser.engine.messages.MessagesEvent
import com.plainbrowser.engine.messages.SessionEnd
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** It says what the real one says, in the same order: the present state first, then each change alone. */
class FixtureMessagesTests {
    @Test fun aScreenHearsItAsItHearsTheRealOne() = runBlocking {
        val messages = FixtureMessages()
        val heard = CopyOnWriteArrayList<MessagesEvent>()
        val listening = launch(Dispatchers.Unconfined) { messages.events().collect(heard::add) }
        fun next(): List<MessagesEvent> = heard.toList().also { heard.clear() }
        assertEquals(listOf(MessagesEvent.Account(AccountState.READY), MessagesEvent.Connection(ConnectionState.OFFLINE), MessagesEvent.Ended(null), MessagesEvent.BannedRule(null)), next())
        messages.setActive(true)
        assertEquals(listOf(MessagesEvent.Connection(ConnectionState.CONNECTED)), next())
        messages.show(MessagesEvent.Ended(SessionEnd.REMOVED))
        assertEquals(listOf(MessagesEvent.Ended(SessionEnd.REMOVED)), next())
        messages.signOut()
        assertEquals(listOf(MessagesEvent.Account(AccountState.SIGNED_OUT), MessagesEvent.Connection(ConnectionState.OFFLINE)), next())
        messages.setActive(true)
        assertEquals(emptyList<MessagesEvent>(), next())
        listening.cancelAndJoin()
    }
}
