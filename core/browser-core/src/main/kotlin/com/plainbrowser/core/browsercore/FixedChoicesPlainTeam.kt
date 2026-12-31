package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.FixedChoices.MessagesServer
import com.plainbrowser.core.browsercore.FixedChoices.PlainTeamAnchor
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Plain Team, every account's first friend and Plain's help in a chat (docs/research/team-friend-design.md; owner decisions of 2026-12-09
// at its top).

/**
 * The Plain Team of a server, or null: then the chat with any account is an ordinary chat. The iPhone app's debug build can put
 * another account in its place at launch; that is code of the `debug` source set here, never of this module (docs/plan/01, F4.1).
 */
fun FixedChoices.plainTeam(server: MessagesServer): PlainTeamAnchor? = when (server) {
    MessagesServer.Dev -> null
    MessagesServer.Prod -> prodPlainTeam
}

/**
 * Production's `@plain.team` (lead, 2026-12-16: Plain Team launches with production's account). Both values are public: the account's id
 * and its account public key. `PlainTeamAnchorTests` checks that both are set and well-formed.
 */
internal val FixedChoices.prodPlainTeamAccountID get() = "ea0eb3ad-3552-4607-8a0c-bb7ae0433c0e"
internal val FixedChoices.prodPlainTeamAccountKey get() = "YwKC1ivrXtcWPMjZ-tYjfyfkRn2mFRGcsNoob-3l8_g"

/** Production's anchor. The iPhone app also allows for values that are not set yet; here both are set, and a test holds that. */
internal val FixedChoices.prodPlainTeam get() = prodPlainTeamValue
private val prodPlainTeamValue =
    PlainTeamAnchor(accountID = FixedChoices.prodPlainTeamAccountID, accountKey = FixedChoices.prodPlainTeamAccountKey)

/** A lowercase UUID, and an Ed25519 public key in base64url without padding: 43 characters, which are always 32 bytes. */
fun FixedChoices.isWellFormed(anchor: PlainTeamAnchor): Boolean =
    isLowercaseUUID(anchor.accountID) && anchor.accountKey.length == 43 &&
        anchor.accountKey.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }

/** All 36 characters: `java.util.UUID` also reads shorter forms. */
private fun isLowercaseUUID(text: String): Boolean = text.length == 36 && text.indices.all { at ->
    if (at == 8 || at == 13 || at == 18 || at == 23) text[at] == '-' else text[at] in '0'..'9' || text[at] in 'a'..'f'
}

/**
 * How long a cloud answer may take before the answer from the help on the phone shows instead. 9 s (lead, 2026-12-16): the moderation of a
 * slow question and of its reply, each with a second try, fit beside a slow model; the typing dots show all along. The bot's own deadline
 * is 7.5 s.
 */
val FixedChoices.teamCloudAnswerWait get() = 9.seconds

/**
 * When cloud answers keep failing (lead, 2026-12-16): this many ran out of time within the window, and the phone answers at once until one
 * works again. Two in ten minutes: one is a slow moment; two is a bot or provider that is down, and nobody should watch 9 s of dots for
 * each question then.
 */
val FixedChoices.teamCloudFailuresToSkip get() = 2
val FixedChoices.teamCloudFailingWindow get() = 10.minutes

/**
 * How long an empty Plain Team chat shows its welcome's place as loading (lead, 2026-12-16): the bot greets within seconds of the
 * friendship; a chat that stays empty past this gets no welcome (it was deleted and opened again), so the dots stop rather than promise
 * one.
 */
val FixedChoices.teamWelcomeWait get() = 15.seconds

/**
 * What a question to the cloud may hold (§4.5): a help question is a sentence or two, and a cap keeps one person's paste from costing more
 * than an answer.
 */
val FixedChoices.teamQuestionMaxScalars get() = 500
/** A report's subject and words (§9.6): the subject is the email's subject line; the words fit inside one message's text. */
val FixedChoices.teamReportSubjectMaxScalars get() = 80
val FixedChoices.teamReportWordsMaxScalars get() = 2000
/**
 * A question to the cloud expires this long after it was sent (§4.5): the app has shown the phone's answer by then, so a later one would
 * be a second. One second inside the wait: an answer that comes in time is shown, and the bot itself drops a later one.
 */
val FixedChoices.teamQuestionLifetime get() = 8.seconds
/**
 * An answer as the chat showed it, sent for the owner to read (`team_log`): the phone's answers are a few sentences, and Plain Team
 * refuses longer (team_chats.go, chatAnswerMax).
 */
val FixedChoices.teamLogAnswerMaxScalars get() = 2000
/**
 * How many help-chat entries this phone keeps (the local help log, §10.1). Enough to scroll back through a long conversation; old answers
 * belong to old builds anyway.
 */
val FixedChoices.teamHelpLogLimit get() = 200

/**
 * The ids of the Plain Team chat's deletes this phone remembers as seen (review r28): one delete reaches it twice (settings record and
 * sync), close together; more than this many deletes between the two is not a real case.
 */
val FixedChoices.teamHelpEraseSeenLimit get() = 64
/**
 * The consent card's version (§10.5): a new wording asks again. 2 (2026-12-11): the card names who processes the questions. 3
 * (2026-12-20): the card is back after the days when the bot implied a yes; those yeses and the old card's no longer count.
 */
val FixedChoices.teamConsentCardVersion get() = 3
/**
 * How long a question waits for the account's AI choice from Plain Team, on a device that does not know it, before the card shows: long
 * enough for a round trip on a slow network, short enough that the question never seems lost. The typing dots show meanwhile.
 */
val FixedChoices.teamConsentAskWait get() = 3.seconds
/**
 * How often the chat reads `team_assist` from the account status (§8.6): a new provider needs no release, and an hour is quick enough for
 * a change nobody expects daily.
 */
val FixedChoices.teamAssistCheckInterval get() = 1.hours
/**
 * A deletion notice the server took this long before Plain Team is blocked goes again after the unblock: a block voids what still waits in
 * Plain Team's queue, and the phone cannot see whether the bot read it first. A day also covers a bot that was down for hours, and a
 * second notice costs little: it deletes what Plain Team kept of the chat since the first.
 */
val FixedChoices.teamForgetUnsureAfter get() = 1.days

// Layer 1's decision (§4.3, §18); mirrored in scripts/help-eval.py.

/**
 * BM25's term saturation and length normalisation: the textbook values; the help is short and even, and the eval showed no gain from
 * tuning them.
 */
val FixedChoices.helpBM25K1 get() = 1.2
val FixedChoices.helpBM25B get() = 0.75
/**
 * Field weights: a title names the thing, keys are the words people use for it, the body explains. Repeating a field that many times is
 * how BM25 weighs it.
 */
val FixedChoices.helpTitleWeight get() = 2
val FixedChoices.helpKeysWeight get() = 3
val FixedChoices.helpBodyWeight get() = 1
/**
 * How close the question is to one an article already names (its titles, keys and asks), from 0 to 1 (the same words): a search word
 * weighs its idf, a stop word this. BM25 alone tied "open a private tab" between private tabs and leaving them (team-first-answer,
 * 2026-12-21).
 */
val FixedChoices.helpAskStopWeight get() = 0.4
/**
 * The score is multiplied by (1 + this x closeness squared) / (1 + this / 2). Tuned on questions the help never lists: 648 of 972 answered
 * right at once, 497 before.
 */
val FixedChoices.helpAskBoost get() = 3.0
/**
 * Up to this much is added, from `helpAskFloor` (none) to the same words (all): "What can Plain do?" is all stop words, and still a
 * question the help lists.
 */
val FixedChoices.helpAskBonus get() = 4.0
val FixedChoices.helpAskFloor get() = 0.6
/**
 * A sentence of an answer ("It blocks ads and trackers") that holds the whole question is this close, less by the weight it lacks; only
 * for a question of two search words or more.
 */
val FixedChoices.helpAnswerShare get() = 0.7
val FixedChoices.helpAnswerMinWords get() = 2
/** A troubleshooting flow gives way to an article as close. */
val FixedChoices.helpFixWeight get() = 0.8
/**
 * Asked how or where, with no negation: an article on something broken gives way to one on how it works ("How do I send a message?" is not
 * "A message didn't send").
 */
val FixedChoices.helpHowWeight get() = 0.65
val FixedChoices.helpHowKinds get() = helpHowKindsValue
private val helpHowKindsValue = setOf(HelpArticle.Kind.Problem, HelpArticle.Kind.Fix)
val FixedChoices.helpHowPhrases get() = helpHowPhrasesValue
private val helpHowPhrasesValue = listOf(
    "how do i", "how can i", "how to", "how do you", "where is", "where are", "where do i", "como", "donde",
)
val FixedChoices.helpNegations get() = helpNegationsValue
private val helpNegationsValue = setOf("not", "no", "cant", "wont", "dont", "doesnt", "didnt", "isnt", "nunca", "never")
/**
 * A Spanish question is searched by stems ("borro" and "borrar" are one word): the first of these endings goes from words this long, if
 * this much is left. Never "e": "soporte" (support) is not "no soporto más".
 */
val FixedChoices.helpSpanishEndings get() = helpSpanishEndingsValue
private val helpSpanishEndingsValue = listOf("ar", "ir", "as", "os", "o", "a")
val FixedChoices.helpStemMinLength get() = 5
val FixedChoices.helpStemKeep get() = 3
/**
 * A clear match: the top article's score at least this, and ahead of the second by `helpClearLead` of its own score. Tuned on the eval so
 * a wrong article is stated as the answer at most 1 % (0 of 147 on 2026-12-09).
 */
val FixedChoices.helpClearScore get() = 6.0
val FixedChoices.helpClearLead get() = 0.15
/** A likely match (the `mightBe` line, "Could be this one:"): at least this, but not clear. */
val FixedChoices.helpLikelyScore get() = 3.5
/** Two close matches: the second at least this share of the top (and likely itself): the chat asks which, with both cards. */
val FixedChoices.helpCloseRatio get() = 0.85
/**
 * Small talk only when at most this many of the message's words are outside its phrases, and none of them is a word of the help: "thanks!"
 * is small talk, "thanks, video is broken" a question.
 */
val FixedChoices.helpSmalltalkExtraWords get() = 3
/** Words that never make small talk a question ("thank you so much", "hi again"). */
val FixedChoices.helpSmalltalkFiller get() = helpSmalltalkFillerValue
private val helpSmalltalkFillerValue = setOf(
    "app", "much", "lot", "again", "ok", "okay", "great", "cool", "man", "guy", "bro", "there", "anyway", "mucha", "mucho", "otra", "vez",
    "vale", "bueno",
)
/**
 * With a problem phrase, only these kinds of article may answer ("my password won't autofill" is the passwords article, never AutoFill's
 * card steps); anything else gets the report card.
 */
val FixedChoices.helpProblemKinds get() = helpProblemKindsValue
private val helpProblemKindsValue = setOf(HelpArticle.Kind.Problem, HelpArticle.Kind.Absent, HelpArticle.Kind.Fix)
/**
 * A feature Plain lacks ("Plain doesn't …") scoring at least this share of a feature it has makes the chat ask which: "Can you save
 * passwords?" must never read as yes.
 */
val FixedChoices.helpAbsentRatio get() = 0.85
/**
 * With an @handle in the message, these words ask for someone else's details: not sure on the phone (the bot's off-topic line,
 * `OTHER_DATA_WORDS`).
 */
val FixedChoices.helpOtherDataWords get() = helpOtherDataWordsValue
private val helpOtherDataWordsValue = setOf(
    "email", "mail", "correo", "phone", "number", "numero", "telefono", "address", "direccion", "password", "contrasena", "location",
    "ubicacion", "live", "vive", "ip", "real", "birthday",
)
/** A trailing "s" is trimmed from words this long or longer ("tabs" is "tab", "bus" stays). */
val FixedChoices.helpPluralMinLength get() = 4
