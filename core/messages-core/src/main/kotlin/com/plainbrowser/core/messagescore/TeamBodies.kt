package com.plainbrowser.core.messagescore

// The bodies between a person and Plain Team (MS-613). Whether one counts is for the caller: only from the account and with the key that the
// app ships.

/** The member `team` of a text from Plain Team. One that cannot be read is ignored, and the text shows all the same. */
data class TeamMark(
    val by: By, val kind: Kind,
    /** A place of the help; one that this build does not know shows no card. */
    val place: String?,
    val inReplyTo: String?,
    /** The first build that has the fix. */
    val fixedIn: ULong?,
    val offer: String?,
    /** 2 says that the owner can read this chat. */
    val notice: ULong?,
) {
    override fun toString() = "TeamMark"

    enum class By(val wireName: String) { Assistant("assistant"), Owner("owner") }
    enum class Kind(val wireName: String) { Welcome("welcome"), Answer("answer"), Reply("reply"), Fixed("fixed"), Notice("notice"), Chat("chat") }

    companion object {
        const val MEMBER = "team"

        fun of(json: JSONValue): TeamMark? {
            if (json.member("t") != JSONValue.Text(BodyKind.Text.wireName)) return null
            val o = json.member(MEMBER) ?: return null
            if (o.member("v") != JSONValue.Whole(1u)) return null
            return TeamMark(
                By.entries.firstOrNull { it.wireName == o.textAt("by") } ?: return null, Kind.entries.firstOrNull { it.wireName == o.textAt("kind") } ?: return null,
                o.shortText("place", 64), o.shortText("in_reply_to", 64), o.numberAt("fixed_in"), o.shortText("offer", 16), o.numberAt("notice")?.takeIf { it <= 1000u },
            )
        }
    }
}

/** An answer of Plain Team (`team_a`). Never a message: only the phone that asked shows it. */
data class TeamAnswer(
    val inReplyTo: String, val kind: String, val text: String, val place: String?, val offer: String?,
    /** The server's word that Plain's AI wrote it. */
    val ai: Boolean,
    /** Only of a question about this phone. */
    val reason: DeviceReason?,
    /** Only of [CONSENT]: which choice the text names. */
    val epoch: ULong?,
) {
    override fun toString() = "TeamAnswer"

    enum class DeviceReason(val wireName: String) { Version("version"), Screen("screen"), Problem("problem") }

    companion object {
        /** The account's choice about Plain's AI, `yes`, `no` or `none` as its text. Never shown. */
        const val CONSENT = "consent"

        /** Asks for details of this phone. One without a reason that this build knows is no answer. */
        const val DEVICE = "device"
        private const val MAX_SCALARS = 1000

        /** Null for every other body, and for one that keeps to no limit. */
        fun of(json: JSONValue): TeamAnswer? {
            if (json.member("t") != JSONValue.Text(TeamBodies.ANSWER) || json.member("v") != JSONValue.Whole(1u)) return null
            val reply = json.shortText("in_reply_to", 64) ?: return null
            val kind = json.shortText("kind", 16) ?: return null
            val text = MessageText.sanitized(json.textAt("text") ?: return null)
            if (text.codePointCount(0, text.length) !in 1..MAX_SCALARS) return null
            val reason = if (kind == DEVICE) DeviceReason.entries.firstOrNull { it.wireName == json.shortText("reason", 16) } ?: return null else null
            if (kind == CONSENT && text !in listOf("yes", "no", "none")) return null
            return TeamAnswer(
                reply, kind, text, json.shortText("place", 64), json.shortText("offer", 16), json.member("ai") == JSONValue.Bool(true), reason,
                if (kind == CONSENT) json.numberAt("epoch") else null,
            )
        }
    }
}

/** What the card of a report shows, and exactly that goes. [device] is `phone-small`, `phone-large` or `tablet`. */
data class TeamReport(
    val id: String, val subject: String, val words: String, val version: String, val build: ULong, val system: String, val device: String, val lang: String,
) {
    override fun toString() = "TeamReport"
}

/** The bodies of a person to Plain Team: class `control`, notify `none`, sealed to its devices only. */
object TeamBodies {
    const val ANSWER = "team_a"
    const val QUESTION = "team_q"
    val personKinds = setOf("team_report", QUESTION, "team_consent", "team_log", "team_device", "team_forget")

    /** `ask` records nothing: Plain Team answers with the choice of the account. */
    enum class Consent(val wireName: String) { Yes("yes"), No("no"), Off("off"), Ask("ask") }

    /** The system goes in the member `ios`, whatever it is: Plain Team's mail prints it (plan 05, 2.21). */
    fun report(r: TeamReport, subjectMost: Int, wordsMost: Int): ByteArray = body(
        "team_report", "id" to jsonOf(r.id), "subject" to jsonOf(cut(r.subject, subjectMost)), "words" to jsonOf(cut(r.words, wordsMost)),
        "version" to jsonOf(r.version), "build" to jsonOf(r.build), "ios" to jsonOf(r.system), "device" to jsonOf(r.device), "lang" to jsonOf(r.lang),
        "contact" to jsonOf(true),
    )

    /**
     * @param log this phone showed that the owner can read the chat, before the question was asked
     * @param can the cards that this build can show beside an answer; Plain Team asks for no other
     */
    fun question(
        id: String, text: String, build: ULong, lang: String, provider: String, epoch: ULong, expires: ULong, most: Int, log: Boolean = false,
        can: List<String> = emptyList(),
    ): ByteArray = body(
        QUESTION, "id" to jsonOf(id), "text" to jsonOf(cut(text, most)), "build" to jsonOf(build), "lang" to jsonOf(lang), "provider" to jsonOf(provider),
        "epoch" to jsonOf(epoch), "expires" to jsonOf(expires), "log" to jsonOf(true).takeIf { log },
        "can" to JSONValue.Array(can.map { jsonOf(it) }).takeIf { can.isNotEmpty() },
    )

    /** A question and the answer that the chat showed for it, for the owner to read. [at] is when it was asked, in seconds. */
    fun log(
        id: String, question: String, answer: String, place: String?, at: ULong, questionMost: Int, answerMost: Int, ai: Boolean = false,
    ): ByteArray = body(
        "team_log", "id" to jsonOf(id), "q" to jsonOf(cut(question, questionMost)), "a" to jsonOf(cut(answer, answerMost)), "at" to jsonOf(at),
        "place" to place?.let { jsonOf(it) }, "ai" to jsonOf(true).takeIf { ai },
    )

    /** Android tells nothing of the phone: Plain Team knows only Apple's (SRV-33). */
    fun deviceDeclined(inReplyTo: String): ByteArray = body("team_device", "in_reply_to" to jsonOf(inReplyTo), "declined" to jsonOf(true))

    /** The person deleted the chat: Plain Team deletes its copy. */
    fun forget(): ByteArray = body("team_forget")

    /** [after] is the epoch of the newest no that this phone knew of, 0 without one: so Plain Team tells a new yes from an old one that is sent again. */
    fun consent(provider: String, cardVersion: ULong, state: Consent, epoch: ULong, after: ULong): ByteArray = body(
        "team_consent", "provider" to jsonOf(provider), "card_v" to jsonOf(cardVersion), "state" to jsonOf(state.wireName), "epoch" to jsonOf(epoch),
        "after" to jsonOf(after),
    )

    private fun body(t: String, vararg members: Pair<String, JSONValue?>): ByteArray = objectOf("t" to jsonOf(t), "v" to jsonOf(1uL), *members).serialized()

    private fun cut(text: String, most: Int): String = MessageText.sanitized(text).firstScalars(most)
}

private fun JSONValue.textAt(name: String): String? = (member(name) as? JSONValue.Text)?.text
private fun JSONValue.numberAt(name: String): ULong? = (member(name) as? JSONValue.Whole)?.number

/** Counted as it came, then sanitized, as on the iPhone. */
private fun JSONValue.shortText(name: String, most: Int): String? =
    textAt(name)?.takeIf { it.isNotEmpty() && it.codePointCount(0, it.length) <= most }?.let(MessageText::sanitized)
