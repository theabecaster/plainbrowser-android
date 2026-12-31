package com.plainbrowser.core.http

import com.plainbrowser.core.http.HttpFailure.Kind

/**
 * Whose pages a request belongs to. The engine keeps their cookies apart, and so their connections stay apart too.
 *
 * The engine makes the ids, and never uses one twice: a group that was closed stays closed, and what still asks for it is refused.
 */
sealed interface ClientGroup {
    /** One of the person's profiles, the first one ("Personal") too. [id]: the profile's own, which no later profile gets. */
    data class Profile(val id: String) : ClientGroup {
        override fun toString() = "Profile"
    }

    /**
     * One private session: the private tabs, whatever profile they were opened from, from the first that opens until the last one closes. [id]: the name
     * of the web engine's profile for that session (`private-<launch>-<n>`, docs/plan/02), so the next session is another group.
     */
    data class Private(val id: String) : ClientGroup {
        override fun toString() = "Private"
    }
}

/**
 * A client of one kind for each [ClientGroup], for what reads web content: over one connection, or one TLS session taken up again, a site would see
 * that a private tab and a regular one, or two private sessions, are the same person. A group that never asks costs nothing.
 */
internal class GroupedClient(private val rules: ClientRules, private val limits: Limits, private val trust: Trust? = null) {
    private val clients = HashMap<ClientGroup, PlainClient>()
    private val over = HashSet<ClientGroup>()

    fun of(group: ClientGroup): PlainClient = synchronized(this) {
        if (group in over) throw HttpFailure(Kind.CLOSED)
        clients.getOrPut(group) { PlainClient(rules, null, limits, trust, isPrivate = group is ClientGroup.Private) }
    }

    private fun end(group: ClientGroup): PlainClient? = synchronized(this) {
        over += group
        clients.remove(group)
    }

    /** The group is over, for good: its last private tab is closed, or its profile is deleted. */
    fun close(group: ClientGroup) { end(group)?.close() }

    /** As [close], but what [held] runs already goes on to its end. */
    fun retire(group: ClientGroup) { end(group)?.retire() }

    /** Runs [work] with the group's client, which [retire] leaves open until then. */
    suspend fun <T> held(group: ClientGroup, work: suspend (PlainClient) -> T): T {
        val client = synchronized(this) { of(group).also(PlainClient::hold) }
        return try { work(client) } finally { client.leave() }
    }
}
