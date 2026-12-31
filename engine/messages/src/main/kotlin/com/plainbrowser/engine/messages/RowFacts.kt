package com.plainbrowser.engine.messages

import com.plainbrowser.core.http.ApiCall
import com.plainbrowser.core.messagescore.AccountDevices
import com.plainbrowser.core.messagescore.CheckedSignatures
import com.plainbrowser.core.messagescore.CommitPage
import com.plainbrowser.core.messagescore.ConversationAnswer
import com.plainbrowser.core.messagescore.DeviceListPage
import com.plainbrowser.core.messagescore.FetchedLists
import com.plainbrowser.core.messagescore.ID16
import com.plainbrowser.core.messagescore.ListOutcome
import com.plainbrowser.core.messagescore.MembershipChain
import com.plainbrowser.core.messagescore.Place
import com.plainbrowser.core.messagescore.SignedDeviceList
import com.plainbrowser.core.messagescore.TrustDecision
import com.plainbrowser.core.messagescore.TrustEvent
import com.plainbrowser.core.messagescore.TrustEvidence

/** A row cannot be decided without this. The transaction is undone, and it is fetched. */
internal class Missing(val errand: Errand) : Exception()

/** Commits of a chat as the server gave them, in the order of their versions. [version]: the last one that this account may see, in the server's words. */
internal class Commits(val all: List<MembershipChain.Fetched>, val version: ULong, val extent: Extent) {
    enum class Extent {
        /** All that were asked for, each once. */
        Whole,

        /** Some are missing, or others came: no answer. The server has them, and says them when it is asked again. */
        Short,

        /** One of them is nothing that this version of Plain can read, or they are more than any chat has. Asking again would not change that. */
        Unreadable,
    }
}

/**
 * What the server was asked for one row. Each attempt to store the row begins with all of it, so what an attempt had taken in from here comes in again, and nothing is asked twice.
 *
 * The server's own word that there is no such thing is an answer, and it is decided without ([ServerError.isNone]). Everything else leaves the row in the queue: another refusal, no answer, and one
 * that lacks something of what was asked for. Unless whoever asked can go on without ([goesOn]).
 */
internal class RowFacts {
    /** Null in one of these: asked, and there is none. */
    private val devices = LinkedHashMap<ID16, AccountDevices?>()
    private val histories = HashMap<ID16, List<SignedDeviceList>?>()
    private val evidence = HashMap<Pair<ID16, Any>, TrustEvidence>()
    private val commits = HashMap<Triple<ID16, ULong, ULong>, Commits?>()
    private val conversations = HashMap<ID16, ConversationAnswer?>()

    /** The present lists of [accounts], those that were not asked for yet. */
    fun needDevices(accounts: Collection<ID16>, goesOn: Boolean = false) {
        val new = accounts.filter { it !in devices }.sorted()
        if (new.isNotEmpty()) throw Missing { calls ->
            for (account in new) devices[account] = answer(goesOn) {
                calls.ask(LISTS) { ApiCall("GET", "/v1/accounts/${account.uuidString}/devices", it) }.read(AccountDevices::read).also { if (it.accountID != account) throw ServerError.Unreadable() }
            }
        }
    }

    /** The server has answered the question for the present list of [account], whatever it said. */
    fun isAsked(account: ID16) = account in devices

    /** The server was asked for the present list of [account], and says nothing about it. */
    fun isRefused(account: ID16) = account in devices && devices[account] == null

    /** All lists of accounts from their first ones up to the versions in [accounts] at least, those that were not asked for yet. */
    fun needHistories(accounts: Map<ID16, ULong>) {
        val new = accounts.keys.filter { it !in histories }.sorted()
        if (new.isNotEmpty()) throw Missing { calls -> for (account in new) histories[account] = answer { calls.lists(account, 0u, accounts.getValue(account)) } }
    }

    /** All lists of an account from its first one, up to [upTo] at least. Null when the server says nothing about it. */
    fun history(account: ID16, upTo: ULong): List<SignedDeviceList>? {
        needHistories(mapOf(account to upTo))
        return histories[account]
    }

    /** The commits of a chat above the version [after], up to [through]. Null: the server knows no such chat of this account. */
    fun commits(chat: ID16, after: ULong, through: ULong): Commits? {
        val key = Triple(chat, after, through)
        if (key !in commits) throw Missing { calls -> commits[key] = answer { calls.commits(chat, after, through) } }
        return commits[key]
    }

    /** Those that an envelope names, which anybody can write there. Null: the server says that there are none such. */
    fun commitsIfAny(chat: ID16, after: ULong, through: ULong): Commits? {
        val key = Triple(chat, after, through)
        if (key !in commits) throw Missing { calls ->
            val answer = try { calls.commits(chat, after, through) } catch (error: ServerError.Refused) {
                if (error.status to error.code !in NOT_THERE) throw error
                null
            }
            // The server has it and left something out.
            if (answer?.extent == Commits.Extent.Short && answer.version >= through) throw ServerError.Unreadable()
            commits[key] = answer?.takeUnless { it.extent == Commits.Extent.Short }
        }
        return commits[key]
    }

    /** What the server says of a chat. Null: this account is no member of it now. */
    fun conversation(chat: ID16): ConversationAnswer? {
        if (chat !in conversations) throw Missing { calls ->
            conversations[chat] = answer {
                calls.ask { ApiCall("GET", "/v1/conversations/${chat.uuidString}", it) }.read(ConversationAnswer::read).also { if (it.conversationID != chat) throw ServerError.Unreadable() }
            }
        }
        return conversations[chat]
    }

    /** What was asked of accounts, taken in as a fetch is. Before anything of the row is decided. What the rule needs for them is asked for at once. */
    fun takeIn(pins: StorePins, nowMs: Long, goesOn: Boolean) {
        val missing = ArrayList<Errand>()
        for ((account, answer) in devices.entries.toList()) {
            if (answer != null) try { takeIn(pins, nowMs, goesOn, account, answer) } catch (one: Missing) { missing += one.errand }
        }
        if (missing.isNotEmpty()) throw Missing { calls -> for (errand in missing) errand.run(calls) }
    }

    private fun takeIn(pins: StorePins, nowMs: Long, goesOn: Boolean, account: ID16, answer: AccountDevices) {
        answer.handle?.let { pins.noteHandle(account, it) }
        val list = answer.list
        val pin = pins.pin(account)
        if (answer.isDeleted) {
            // The last list of an account that is gone stays, for what it signed.
            if (if (pin != null) !pin.deleted else list != null || !pins.isDeleted(account)) { val _ = pins.decide(account, TrustEvent.Deleted(list)) }
        } else if (list != null && list.listHash != pin?.head?.listHash && list.listHash != pin?.candidate?.head?.listHash) {
            val _ = decide(pins, account, list.listHash, goesOn) { TrustEvent.NewList(list, Place.Asked(nowMs.toULong()), it) }
        }
    }

    /** Asks the rule, and fetches what it asks for. [what] tells two questions about one account apart. */
    fun decide(pins: StorePins, account: ID16, what: Any, goesOn: Boolean = false, event: (TrustEvidence) -> TrustEvent): TrustDecision {
        val key = account to what
        val known = evidence[key] ?: TrustEvidence()
        val asked = event(known)
        val decision = pins.decide(account, asked, CheckedSignatures(known.lists()))
        val need = decision.need
        if (need != null) throw Missing { calls ->
            val after = (need as? TrustDecision.Need.Lists)?.after ?: 0uL
            // An entry of the account's record is judged without the lists too: a friend who was checked waits for a person then, never for the network.
            val offered = (asked as? TrustEvent.NewList)?.list?.list?.version ?: 1uL
            val lists = answer(goesOn || asked is TrustEvent.Record) { calls.lists(account, after, if (need is TrustDecision.Need.Lists) offered - 1uL else offered) }?.let(FetchedLists::Lists) ?: FetchedLists.Refused
            evidence[key] = if (need is TrustDecision.Need.Lists) known.copy(between = lists, after = after) else known.copy(full = lists)
        }
        if (decision.comparesRecord) return decide(pins, account, RECORD, goesOn) { TrustEvent.Record(it) }.takeIf { it.outcome is ListOutcome.Changed } ?: decision
        return decision
    }

    private fun TrustEvidence.lists() = listOf(between, full).filterIsInstance<FetchedLists.Lists>().flatMap { it.lists }

    private inline fun <T : Any> answer(goesOn: Boolean = false, ask: () -> T?): T? = try { ask() } catch (error: ServerError) {
        if (!error.isNone && !goesOn) throw error
        null
    }

    /** The lists above the version [after], none left out, up to [upTo] at least. Null: one of them is nothing that this version of Plain can read, and asking again would not change that. */
    private suspend fun AccountCalls.lists(account: ID16, after: ULong, upTo: ULong): List<SignedDeviceList>? {
        val pages = pages(after) { at ->
            val page = ask(LISTS) { ApiCall("GET", "/v1/accounts/${account.uuidString}/devices/history?after=$at&limit=$PAGE", it) }.read(DeviceListPage::read)
            Triple(page.lists, page.count, page.lists.lastOrNull()?.list?.version)
        }
        if (!pages.isReadable) return null
        val lists = pages.all.sortedBy { it.list.version }
        if (!lists.map { it.list.version }.follow(after) || after + lists.size.toULong() < upTo) throw ServerError.Unreadable()
        return lists
    }

    private suspend fun AccountCalls.commits(chat: ID16, after: ULong, through: ULong): Commits {
        var version = 0uL
        val pages = pages(after) { at ->
            val page = ask(LISTS) { ApiCall("GET", "/v1/conversations/${chat.uuidString}/commits?after=$at&limit=$PAGE&through=$through", it) }.read(CommitPage::read)
            // No server gives the place 0. Here it stands for a commit whose row has not come.
            if (page.commits.any { it.seq == 0uL }) throw ServerError.Unreadable()
            version = maxOf(version, page.membershipVersion)
            Triple(page.commits, page.count, page.commits.lastOrNull()?.commit?.commit?.newVersion)
        }
        val all = pages.all.filter { it.commit.commit.conversationID == chat }.sortedBy { it.commit.commit.newVersion }
        val isWhole = all.size.toULong() == through - after && all.map { it.commit.commit.newVersion }.follow(after)
        return Commits(all, version, if (!pages.isReadable) Commits.Extent.Unreadable else if (isWhole) Commits.Extent.Whole else Commits.Extent.Short)
    }

    /** One after the other, the first right behind [after]. */
    private fun List<ULong>.follow(after: ULong) = withIndex().all { (n, version) -> version == after + n.toULong() + 1uL }

    private class Pages<T>(val all: List<T>, val isReadable: Boolean)

    /** Page after page, while they are full and go on. */
    private suspend fun <T> pages(after: ULong, page: suspend (ULong) -> Triple<List<T>, Int, ULong?>): Pages<T> {
        val all = ArrayList<T>()
        var at = after
        var isReadable = true
        repeat(MOST_PAGES) {
            val (some, count, last) = page(at)
            all += some
            if (some.size != count) isReadable = false
            if (count != PAGE || last == null || last <= at) return Pages(all, isReadable)
            at = last
        }
        return Pages(all, isReadable = false)
    }

    private companion object {
        /** In the words of Plain's server. The same status from something in front of it says nothing, nor does a ban, which may end. */
        val NOT_THERE = setOf(400 to "malformed", 403 to "forbidden", 404 to "not_found")
        const val PAGE = 100
        /** 5,000 lists or commits. No account and no chat has so many. */
        const val MOST_PAGES = 50
        /** Bytes of one page: a hundred lists of the most devices, or commits of the most members. */
        const val LISTS = 8 shl 20
        const val RECORD = "record"
    }
}
