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

/**
 * What the server has said to the one question about the commits of a chat that a look asks: all of them above [after], up to its newest. Each step takes from here what it needs, also after rows
 * have gone, and nothing of it is asked again.
 *
 * [first]: those that follow each other right behind [after], with nothing missing between them. Only by these anything is judged. [readable]: those behind a gap too, which say whose keys will be
 * needed. [version]: the last one that the server
 * has for this account, in its own words; null when it said none. [unread]: the place of the one behind [first], which this version of Plain cannot read, now or later. [error]: a page did not come,
 * and [first] is what came before it. An answer that is short says so by [version] alone, and what needs more than it has waits.
 */
internal class Commits(all: List<MembershipChain.Fetched>, val after: ULong, val version: ULong?, private val unread: ULong?, val error: ServerError?) {
    private val readable = all.sortedBy { it.version }
    private val first = readable.withIndex().takeWhile { (n, one) -> one.version == after + n.toULong() + 1uL }.map { it.value }
    /** Of a chat of two all commits are first ones, and any of them may be the one that counts. */
    val creates = all.filter { it.version == 1uL }

    /** The commits above [after] and up to [through] that somebody has to have signed, before the place [seq] where one is given. */
    fun toSign(after: ULong, through: ULong = ULong.MAX_VALUE, seq: ULong = ULong.MAX_VALUE) = readable.filter { it.version > after && it.version <= through && it.seq < seq }.map { it.commit.commit }

    fun between(after: ULong, through: ULong) = first.filter { it.version > after && it.version <= through }

    /** All above [after] and up to [through] are here. */
    fun hasAll(after: ULong, through: ULong) = between(after, through).size.toULong() == through - after

    /** Those above [after] that stand before the place [seq]. */
    fun before(after: ULong, seq: ULong) = first.filter { it.version > after && it.seq < seq }

    /** [before] has every one that there is, for a phone that has all up to [after]: the next one stands behind [seq], or there is none. */
    fun hasAllBefore(after: ULong, seq: ULong): Boolean {
        val last = maxOf(after, this.after + first.size.toULong())
        return first.any { it.version > after && it.seq >= seq } || version != null && last >= version || unread != null && unread >= seq
    }

    val isReadable get() = error == null && unread == null

    private val MembershipChain.Fetched.version get() = commit.commit.newVersion
}

/**
 * What the server has said to all steps of one look at a chat, whichever of them asked: each question goes out once, and that nobody answered is remembered too. It is what the server said and
 * nothing that was made of it, so it stays true when a transaction that used it is undone.
 */
internal class Answers {
    private val said = HashMap<Any, Result<Any?>>()
    val commits = HashMap<ID16, Commits>()

    @Suppress("UNCHECKED_CAST")
    suspend fun <T> once(question: Any, ask: suspend () -> T): T {
        said[question]?.let { return it.getOrThrow() as T }
        val answer = try { ask() } catch (error: ServerError) {
            said[question] = Result.failure(error)
            throw error
        }
        said[question] = Result.success(answer)
        return answer
    }
}

/**
 * What the server was asked for one row. Each attempt to store the row begins with all of it, so what an attempt had taken in from here comes in again, and nothing is asked twice.
 *
 * The server's own word that there is no such thing is an answer, and it is decided without ([ServerError.isNone]). Everything else leaves the row in the queue: another refusal, no answer, and one
 * that lacks something of what was asked for. Unless whoever asked can go on without ([goesOn]).
 *
 * [isTry]: for what waits already. It goes on without a list that is refused, and says then for whom it waits, also for those whom it knew before it asked. Without any answer nothing goes on.
 */
internal class RowFacts(val answers: Answers = Answers(), private val isTry: Boolean = false) {
    /** Null in one of these: asked, and there is none. */
    private val devices = LinkedHashMap<ID16, AccountDevices?>()
    private val histories = HashMap<ID16, List<SignedDeviceList>?>()
    private val evidence = HashMap<Pair<ID16, Any>, TrustEvidence>()
    private val conversations = HashMap<ID16, ConversationAnswer?>()

    /** The present lists of [accounts], those that were not asked for yet. */
    fun needDevices(accounts: Collection<ID16>, goesOn: Boolean = false) {
        val new = accounts.filter { it !in devices }.sorted()
        if (new.isNotEmpty()) throw Missing { calls ->
            for (account in new) devices[account] = list(goesOn) {
                answers.once(account) {
                    calls.ask(LISTS) { ApiCall("GET", "/v1/accounts/${account.uuidString}/devices", it) }.read(AccountDevices::read).also { if (it.accountID != account) throw ServerError.Unreadable() }
                }
            }
        }
    }

    /** The server has answered the question for their present lists, whatever it said. */
    val accountsAsked: Set<ID16> get() = devices.keys

    /** The server was asked for the present list of [account], and says nothing about it. */
    fun isRefused(account: ID16) = account in devices && devices[account] == null

    /** All lists of accounts from their first ones up to the versions in [accounts] at least, those that were not asked for yet. */
    fun needHistories(accounts: Map<ID16, ULong>) {
        val new = accounts.keys.filter { it !in histories }.sorted()
        if (new.isNotEmpty()) throw Missing { calls -> for (account in new) histories[account] = list { calls.lists(account, 0u, accounts.getValue(account)) } }
    }

    /** All lists of an account from its first one, up to [upTo] at least. Null when the server says nothing about it. */
    fun history(account: ID16, upTo: ULong): List<SignedDeviceList>? {
        needHistories(mapOf(account to upTo))
        return histories[account]
    }

    /**
     * The commits of a chat above the version [after]. One question is for all that need some, so it is for all that there are. Null: the server knows no such chat of this account, or, [ofEnvelope],
     * says in any way that it has none such: anybody can name one there. A page that did not come is no failure here: whoever needs what is missing decides that ([Commits.error]).
     */
    fun commits(chat: ID16, after: ULong, ofEnvelope: Boolean = false): Commits? {
        val said = said(chat)?.takeIf { it.after <= after } ?: throw Missing { calls -> answers.commits[chat] = calls.fetchedCommits(chat, after) }
        val no = said.error as? ServerError.Refused
        return said.takeUnless { no != null && it.version == null && (no.isNone || ofEnvelope && no.status to no.code in NOT_THERE) }
    }

    /** What the server has said of the commits of [chat], if this look has asked. */
    fun said(chat: ID16): Commits? = answers.commits[chat]

    /** What the server says of a chat. Null: this account is no member of it now. */
    fun conversation(chat: ID16): ConversationAnswer? {
        if (chat !in conversations) throw Missing { calls ->
            conversations[chat] = answer {
                answers.once("chat" to chat) {
                    calls.ask { ApiCall("GET", "/v1/conversations/${chat.uuidString}", it) }.read(ConversationAnswer::read).also { if (it.conversationID != chat) throw ServerError.Unreadable() }
                }
            }
        }
        return conversations[chat]
    }

    /** What was asked of accounts, taken in as a fetch is. Before anything of the row is decided. What the rule needs for them is asked for at once. */
    fun takeIn(pins: StorePins, nowMs: Long, goesOn: Boolean) {
        val missing = LinkedHashMap<ID16, Errand>()
        for ((account, answer) in devices.entries.toList()) {
            if (answer != null) try { takeIn(pins, nowMs, goesOn, account, answer) } catch (one: Missing) { missing[account] = one.errand }
        }
        if (missing.isNotEmpty()) throw Missing { calls ->
            for ((account, errand) in missing) if (list { errand.run(calls) } == null) devices[account] = null
        }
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

    private inline fun <T : Any> list(goesOn: Boolean = false, ask: () -> T?): T? = try { answer(goesOn, ask) } catch (error: ServerError) {
        if (!isTry || error.isOfAll) throw error
        null
    }

    private inline fun <T : Any> answer(goesOn: Boolean = false, ask: () -> T?): T? = try { ask() } catch (error: ServerError) {
        if (!error.isNone && !goesOn) throw error
        null
    }

    /** The lists above the version [after], none left out, up to [upTo] at least. Null: one of them is nothing that this version of Plain can read, and asking again would not change that. */
    private suspend fun AccountCalls.lists(account: ID16, after: ULong, upTo: ULong): List<SignedDeviceList>? = answers.once(listOf(account, after, upTo)) { fetchedLists(account, after, upTo) }

    private suspend fun AccountCalls.fetchedLists(account: ID16, after: ULong, upTo: ULong): List<SignedDeviceList>? {
        val pages = pages(after) { at ->
            val page = ask(LISTS) { ApiCall("GET", "/v1/accounts/${account.uuidString}/devices/history?after=$at&limit=$PAGE", it) }.read(DeviceListPage::read)
            Triple(page.lists, page.count, page.lists.lastOrNull()?.list?.version)
        }
        if (!pages.isReadable) return null
        val lists = pages.all.sortedBy { it.list.version }
        if (!lists.map { it.list.version }.follow(after) || after + lists.size.toULong() < upTo) throw ServerError.Unreadable()
        return lists
    }

    /** Page after page up to the server's newest one, or to the first that cannot be read or does not come. */
    private suspend fun AccountCalls.fetchedCommits(chat: ID16, after: ULong): Commits {
        val all = ArrayList<MembershipChain.Fetched>()
        var version: ULong? = null
        fun said(unread: ULong? = null, error: ServerError? = null) = Commits(all, after, version, unread, error)
        var at = after
        repeat(MOST_PAGES) {
            val page = try {
                ask(LISTS) { ApiCall("GET", "/v1/conversations/${chat.uuidString}/commits?after=$at&limit=$PAGE", it) }.read { CommitPage.read(it, at) }
                    .also { page -> if (page.commits.any { it.commit.commit.conversationID != chat }) throw ServerError.Unreadable() }
            } catch (error: ServerError) { return said(error = error) }
            version = page.membershipVersion
            all += page.commits
            at += page.count.toULong()
            if (page.unread != null || page.count != PAGE || at >= page.membershipVersion) return said(page.unread)
        }
        // More than any chat has. What comes next is not read, wherever it stands behind these.
        return said(all.lastOrNull()?.seq ?: 0uL)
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
