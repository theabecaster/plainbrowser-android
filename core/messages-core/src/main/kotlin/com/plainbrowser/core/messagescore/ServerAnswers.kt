package com.plainbrowser.core.messagescore

// What the server says of accounts and conversations when it is asked (wire 4 and 5). Reading refuses an answer without its members. What is signed in it is
// read one by one: a list or a commit that is none is left out, and what the answer then lacks, the rules find.

/** `GET /v1/accounts/{id}/devices`. The prekeys in it are for sealing, which reads them itself. */
class AccountDevices private constructor(o: JSONObjectReader) {
    val accountID = o.id("account_id")
    val handle = o.optional("handle", nullIsAbsent = true, o::string)
    val isDeleted = o.bool("deleted")
    /** Null for an account that has none, and for one that cannot be read or is of another account. */
    val list: SignedDeviceList? = o.nullable("list", o::obj)?.let(::Signature)?.deviceList()?.takeIf { it.list.accountID == accountID }
    override fun toString() = "AccountDevices"

    companion object {
        fun read(o: JSONObjectReader) = AccountDevices(o)
    }
}

/** `GET /v1/accounts/{id}/devices/history`: one page. [count] says whether there may be another. */
class DeviceListPage private constructor(o: JSONObjectReader) {
    private val all = o.array("lists").map { Signature(JSONObjectReader(it)) }
    val count = all.size
    val lists: List<SignedDeviceList> = java.util.List.copyOf(all.mapNotNull { it.deviceList() })
    override fun toString() = "DeviceListPage"

    companion object {
        fun read(o: JSONObjectReader) = DeviceListPage(o)
    }
}

/** `GET /v1/conversations/{id}/commits`: one page. */
class CommitPage private constructor(o: JSONObjectReader) {
    val membershipVersion = o.int("membership_version")
    private val all = o.array("commits").map(::JSONObjectReader).map { Triple(it.int("seq"), it.data("commit"), it.data("sig")) }
    val count = all.size
    val commits: List<MembershipChain.Fetched> = java.util.List.copyOf(all.mapNotNull { (seq, c, sig) -> orNull { MembershipChain.Fetched(seq, SignedCommit(c, sig)) } })
    override fun toString() = "CommitPage"

    companion object {
        fun read(o: JSONObjectReader) = CommitPage(o)
    }
}

/** `GET /v1/conversations/{id}`: how it stands for this account, and what each member has said to it. */
class ConversationAnswer private constructor(o: JSONObjectReader) {
    class Member internal constructor(o: JSONObjectReader) {
        val accountID = o.id("account_id")
        val state = ConversationState.named(o.string("state")) ?: throw MemberException("state")
        val proof = AcceptProof.read(o)
        init { if (o.string("role") !in listOf("member", "admin")) throw MemberException("role") }
        override fun toString(): String = javaClass.simpleName
    }

    val conversationID = o.id("id")
    val members: List<Member> = java.util.List.copyOf(o.array("members").map { Member(JSONObjectReader(it)) })
    /** Of its newest commit, or for whoever is no member any more, of the one that took them out. */
    val membershipVersion = o.int("membership_version")
    val mutedUntil = o.nullable("muted_until", o::int)
    val generation = o.optional("generation", nullIsAbsent = true, o::int)
    init {
        if (o.string("kind") !in listOf("dm", "group")) throw MemberException("kind")
        val _ = o.int("last_seq")
    }
    override fun toString() = "ConversationAnswer"

    companion object {
        fun read(o: JSONObjectReader) = ConversationAnswer(o)
    }
}

private class Signature(o: JSONObjectReader) {
    private val dl = o.data("dl")
    private val sig = o.data("sig")
    fun deviceList(): SignedDeviceList? = orNull { SignedDeviceList(dl, sig) }
}

private inline fun <T> orNull(read: () -> T): T? = try { read() } catch (_: MessagesRefusal) { null }
