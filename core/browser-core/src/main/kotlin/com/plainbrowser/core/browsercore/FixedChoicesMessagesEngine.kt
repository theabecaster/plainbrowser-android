package com.plainbrowser.core.browsercore

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Messages' engine. Protocol limits (edit and unsend windows, sizes) are `MessagesRules`; these are the engine's own.

/**
 * How long a new phone shows only a spinner before it offers Start Fresh, when the account key is not on it. A key still on its way can
 * take minutes and nothing says it is coming, so a long spinner only hides the way forward (it was 60 s; the owner read a minute as
 * stuck). Ten seconds cover a key that lands just after sign-in, and the phone goes on looking while it asks.
 */
val FixedChoices.messagesAccountKeyWait get() = 10.seconds
/**
 * How long setup rests after the server could not be reached before it tries again by itself. Short enough that a network that just came
 * back is used within a breath of the person noticing the spinner; long enough not to hammer a server that is down.
 */
val FixedChoices.messagesEnrollRetryDelay get() = 10.seconds
/**
 * How often the wait above looks for the key: a Keychain read is cheap and off the main thread, and two seconds is quicker than a person
 * notices.
 */
val FixedChoices.messagesAccountKeyPoll get() = 2.seconds
/**
 * The background refresh asks iOS for a wake-up at most this often (review: prekeys only refreshed while Plain is open). A prekey window
 * lasts 7 days and 5 are kept ahead, so a daily wake keeps a phone reachable through months unopened; iOS decides the real times.
 */
val FixedChoices.messagesBackgroundRefresh get() = 1.days

/**
 * One request's time limit. Long enough for a slow cellular link to finish a 4 MiB bundle, short enough that the outbox's own retry takes
 * over instead of a hung request.
 */
val FixedChoices.messagesRequestTimeout get() = 20.seconds
/**
 * After a request timed out on a dead connection the next ones use a new session, at most this often. At 5 kbit/s a large body that keeps
 * the usual limit (history), or a bundle over 31 KB, times out on a link that lives, and a new connection costs about 11 s there: this way
 * every second try pays that, not each.
 */
val FixedChoices.messagesSessionRenewalInterval get() = 1.minutes
/** A request with a body up to this is done within its time limit at 5 kbit/s, a new connection included (about 11 s and 7 s of 20 s). */
val FixedChoices.messagesSessionSmallRequestBytes get() = 4096
/**
 * The most that one answer of Plain's server may hold. The largest it sends is a page of 500 queue rows (messages-api.md, §6), each under
 * 64 KiB: that is 31.3 MiB. Android's own: the iPhone reads whatever comes.
 */
val FixedChoices.messagesAnswerMaxBytes get() = 32 shl 20
/** The stream is dead after this long without a byte (docs/messages-api.md §6, client rule 6: the server writes a heartbeat every 25 s). */
val FixedChoices.messagesStreamSilence get() = 1.minutes
/**
 * The server ends a stream at 14 minutes (`rollover`); this is the client's own stop in case the event never comes, inside Railway's
 * 15-minute request limit.
 */
val FixedChoices.messagesStreamMaxAge get() = 14.minutes + 30.seconds
/** Reconnect waits (api §6 rule 6), each with ±20 % jitter; the last one repeats. */
val FixedChoices.messagesReconnectBackoff get() = messagesReconnectBackoffValue
private val messagesReconnectBackoffValue = listOf(500.milliseconds, 1.seconds, 2.seconds, 5.seconds, 15.seconds, 30.seconds)
val FixedChoices.messagesReconnectJitter get() = 0.2
/** A stream that stayed up this long resets the backoff (api §6 rule 6). */
val FixedChoices.messagesStreamStableAfter get() = 1.minutes
/**
 * Outbox waits after a failure with no answer (a timeout, no network, a 5xx): the same ladder as the stream, so one recovering server sees
 * one retry rhythm.
 */
val FixedChoices.messagesOutboxBackoff get() = messagesOutboxBackoffValue
private val messagesOutboxBackoffValue = listOf(500.milliseconds, 1.seconds, 2.seconds, 5.seconds, 15.seconds, 30.seconds)
/** The waits between looks for a friend with no device to take a message, only while Plain is open. A connect, the chat opened or a word from them looks at once. */
val FixedChoices.messagesAwayLooks get() = messagesAwayLooksValue
private val messagesAwayLooksValue =
    listOf(500.milliseconds, 1.seconds, 2.seconds, 5.seconds, 15.seconds, 30.seconds, 1.minutes, 5.minutes, 15.minutes, 1.hours, 6.hours)
/** Such a sign looks at most once in this long for the same friend. */
val FixedChoices.messagesAwayLookGap get() = 1.minutes
/** A message that never left and is this old goes under a fresh client id: the server takes one of at most 30 days. */
val FixedChoices.messagesRenewIDAfter get() = 28.days
/**
 * Once the server can be reached again, a send that waited only for want of an answer goes at a random moment within this long: the phones
 * an outage held do not all come back at once, and a second is still at once to a person.
 */
val FixedChoices.messagesOutboxReturnSpread get() = 1.seconds
/**
 * One send is brought forward that way at most once in this long, the ladder's longest wait: a link that comes and goes must not turn into
 * a fast retry loop.
 */
val FixedChoices.messagesOutboxReturnGap get() = 30.seconds
/**
 * The waits before the account's settings are read and written again after no answer, a 5xx or a 429. No shorter than the gap above: a sign
 * that the server is back is what makes it quick. The last wait repeats while Plain is in front, about 8 requests an hour.
 */
val FixedChoices.messagesSettingsRetryBackoff get() = messagesSettingsRetryBackoffValue
private val messagesSettingsRetryBackoffValue = listOf(30.seconds, 1.minutes, 2.minutes, 4.minutes, 8.minutes)
/**
 * The waits before those after a read that got no answer, until a sign-in's first answer, which a new phone needs before its first use. One
 * lost request costs a second. Once each: a server in trouble meets only the waits above.
 */
val FixedChoices.messagesFirstSettingsRetryBackoff get() = messagesFirstSettingsRetryBackoffValue
private val messagesFirstSettingsRetryBackoffValue = listOf(500.milliseconds, 1.seconds, 2.seconds, 5.seconds, 15.seconds)
/**
 * How long after its first try an operation with a key may be sent again. The server remembers a key for 24 h from the moment it did the work
 * (docs/messages-api.md, "Idempotency keys"), and a try after that would do it twice. The hour less covers a last try that is on its way,
 * and two clocks that do not run the same. Android's own: the iPhone tries once and tells.
 */
val FixedChoices.messagesOperationLife get() = 23.hours
/**
 * After a write that had to commit failed (a full disk, an I/O error, a lock held too long), the outbox or the transfers rest this long
 * before they try again. Long enough not to spin on a disk that stays full, short enough that a send whose answer is already known is
 * stored soon after space frees.
 */
val FixedChoices.messagesWriteRetryDelay get() = 15.seconds
/**
 * After a person's earlier device lists could not be fetched, sending and showing a DM that can do without them rest this long before they
 * ask again: the outbox's longest wait, so a run of sends does not wait for the same failing request each time. A queue row always asks.
 */
val FixedChoices.messagesListHistoryRetryDelay get() = 30.seconds
/**
 * The waits before each new try of a history pass after one of its writes failed with an error that may pass. The first is
 * `messagesWriteRetryDelay`; each doubles, so a disk that stays broken costs a few tries over about 15 minutes, not one every 15 s for
 * ever. After the last, history waits until the app comes back to the foreground.
 */
val FixedChoices.messagesHistoryRetryBackoff get() = messagesHistoryRetryBackoffValue
private val messagesHistoryRetryBackoffValue = listOf(15.seconds, 30.seconds, 1.minutes, 2.minutes, 4.minutes, 8.minutes)
/**
 * The waits before each new try of what Messages still owes the disk (`retryOwedWrites`: a draft, receipts, a new name's announcement):
 * the history ladder, for the same reason, but its last wait repeats, since none of these may be given up.
 */
val FixedChoices.messagesOwedWriteBackoff get() = messagesHistoryRetryBackoff
/**
 * Checks, Accepts and holds of one friend's key kept in memory while the disk refuses them, in order. More than a person makes before the
 * disk has room again; past it a further act fails with the error a full disk gives, and the friend's key stays as strict as it was.
 */
val FixedChoices.messagesKeptTrustEvents get() = 8
/**
 * The waits before each new try of a history read the server refused as too many (429), each at least the server's own `retry_after_s`: a
 * few reads over about 15 minutes instead of one per connect and stream event. After the last, reads wait for one that gets through or for
 * the foreground. Uploads are never held by it.
 */
val FixedChoices.messagesHistoryReadLimitBackoff get() = messagesHistoryReadLimitBackoffValue
private val messagesHistoryReadLimitBackoffValue = listOf(30.seconds, 1.minutes, 2.minutes, 4.minutes, 8.minutes)
/**
 * Maximum encoded size of records sent in one history upload (`POST /v1/history/records`). The server takes at most 4 MiB per history
 * upload (`historyBodyLimit`), and records are base64 in JSON; 3 MiB of encoded records leaves room for the JSON around them.
 */
val FixedChoices.messagesHistoryUploadBodyBytes get() = 3L shl 20
/**
 * History records sent in one upload: the server's most (api §4C). On a slow link single ones go instead: the records of 100 short texts
 * are 79 KB, which `messagesRequestTimeout` cuts off at 20 kbit/s, and a text waits behind whatever is on the link.
 */
val FixedChoices.messagesHistoryUpload get() = 100
/**
 * After a cut-off, uploads grow a step (`messagesSmallerPages`) only when one arrived within this. One short record needs longer at 20
 * kbit/s, so there they stay single and hold a text up for a second at most; on a quick link three steps bring the whole size back.
 */
val FixedChoices.messagesUploadQuick get() = 500.milliseconds
/**
 * A POST since the last upload took longer than this: the next starts with single records, as after a cut-off. A text takes 1.4 s at 20
 * kbit/s; a good link never comes near it.
 */
val FixedChoices.messagesSlowPost get() = 1.seconds
/**
 * A quick POST says that the link is good only from this size: the smallest bundle of a text is just above it, while an acknowledgement has
 * 15 bytes and is quick at 20 kbit/s too.
 */
val FixedChoices.messagesQuickPostBytes get() = 2000
/**
 * Single history records one phone sends in an hour, then batches of `messagesHistorySmallBatch`. The server takes 1,200 writes an hour for
 * the whole account, its other phones and what it forgets included.
 */
val FixedChoices.messagesHistorySingles get() = 300
/** Two hold a text up for 1.6 s at most at 10 kbit/s, three for 2.2 s. */
val FixedChoices.messagesHistorySmallBatch get() = 2
/**
 * Between two such batches: 300 an hour at most, so with the single records a slow phone takes half of what the server allows the account.
 */
val FixedChoices.messagesHistoryBatchPause get() = 12.seconds
/** The longest wait after the server refused an upload as too many: its window is an hour. */
val FixedChoices.messagesHistoryLimitWait get() = 1.hours
/** After a cut-off upload none starts for this long: what was handed over goes on leaving the phone and holds up every text. */
val FixedChoices.messagesHistoryCutPause get() = 1.minutes
/**
 * Texts go before history, but after this long one record goes beside them, so a chat without a gap or a text that never gets through
 * cannot hold it back for good.
 */
val FixedChoices.messagesHistoryHoldLimit get() = 10.seconds
/**
 * An item the outbox could not deliver for this long shows "Not Delivered" with Retry instead of "Sending" forever. The server refuses a
 * bundle older than 30 days anyway; a person wants to know within minutes.
 */
val FixedChoices.messagesOutboxGiveUpAfter get() = 10.minutes
/**
 * Own messages with a try the server never answered and a later one it refused, remembered until their own copy comes. Such a pair is rare,
 * so this many is months of bad links, while the list stays under 60 KB, read with each own message that arrives.
 */
val FixedChoices.messagesUnansweredSends get() = 200
/**
 * Receipts go after what else is due, but one goes after this many sends in a row, so they always get through. At 5 kbit/s a receipt takes
 * about 2 s: a text waits for that at most once in five.
 */
val FixedChoices.messagesSendsBeforeReceipt get() = 5
/**
 * DMs still waiting for an accept that each connect asks the server about, since this phone may have missed the accept. A bound, so an
 * account with many unanswered requests asks a few small questions per connect; the window moves on each time (newest first), so an older
 * one is reached in turn.
 */
val FixedChoices.messagesRequestRecheckLimit get() = 20
/**
 * From this moment (Unix ms: 2027-03-15 00:00 UTC) an accept counts only with proof made by the accepting friend's phone
 * (docs/messages-protocol.md §10A). Before it the server's word still counts, because builds from before 2026-12-08 sign nothing. The date
 * is the day the last such TestFlight build has expired; it may move later, never earlier. A phone that has passed it once stays past it,
 * whatever its clock says.
 */
val FixedChoices.messagesAcceptProofRequiredFromMs get() = 1_805_068_800_000L
/**
 * "Not Delivered" for want of an answer is tried again by itself when the connection comes back, for messages sent within this long: a
 * message from this morning still goes once the phone is online; one from last week waits for the person's Retry (it may no longer fit).
 */
val FixedChoices.messagesOutboxAutoRetryWithin get() = 1.days
/**
 * A reply typed on a notification whose conversation this device could not find yet waits this long to become that conversation's draft:
 * the queue row that would bring the conversation is gone after 30 days too (api §6 rule 4).
 */
val FixedChoices.messagesWaitingReplyKeep get() = 30.days
/**
 * Queue rows asked for per page (api §6: at most 500; 200 is the server's default and keeps one page's decrypt-and-store transaction
 * short).
 */
val FixedChoices.messagesQueuePage get() = 200
/** History records asked for per page (api §4C: at most 500; 200 is the server's default). */
val FixedChoices.messagesHistoryPage get() = 200
/**
 * The sizes after a page the link cut off. A request may last 60 s: 200 short texts (227 KB) do not come at 20 kbit/s, 25 do, and 7 come at
 * 5 kbit/s. Big steps, because each try that fails can cost the whole 60 s; down to one, because one large row is about 22 KB.
 */
val FixedChoices.messagesSmallerPages get() = messagesSmallerPagesValue
private val messagesSmallerPagesValue = listOf(25, 7, 1)
/** A page grows only to a size that would arrive within this at the speed just seen: half the 60 s, since rows differ in size. */
val FixedChoices.messagesPageRoom get() = 30.seconds
/** The "visible" signal's period while a conversation is on screen (api §7: a 15 s signal, repeated every 10 s). */
val FixedChoices.messagesVisibleInterval get() = 10.seconds
/**
 * The "visible" signal's next try when the stream is not up yet (a return from the background): soon enough that a push in the first
 * seconds back is held.
 */
val FixedChoices.messagesVisibleRetry get() = 1.seconds
/**
 * A card picture's inline stand-in: the protocol allows 2,048 bytes of JPEG; 32 px on the long side at low quality fits with room to spare
 * and blurs well.
 */
val FixedChoices.messagesCardThumbPixels get() = 32

/**
 * A code's `n` is live this long from issue (share-profile §5.1): long enough to hold a phone out and be scanned, short enough that a
 * photo of the code is useless later.
 */
val FixedChoices.messagesCodeLife get() = 10.minutes
/** Live codes kept at once; a fifth drops the oldest (share-profile §5.1). */
val FixedChoices.messagesCodesMax get() = 4

/**
 * How long a card waits for its picture's upload before it goes without it (the app quit or lost the network mid-upload): a card picture
 * is a few hundred KB, a minute covers a slow link, and a person never waits longer to see their own message leave.
 */
val FixedChoices.messagesCardUploadWait get() = 1.minutes
/**
 * How long a share the extension already had accepted waits in the outbox before it may be posted again: the import settles the row in the
 * next moment, and only if the app dies in between does the post happen (the server answers it as a duplicate). Seconds, not a minute: the
 * bubble must never look stuck.
 */
val FixedChoices.messagesHandoffSettleWait get() = 10.seconds

/**
 * Commit rows one conversation may hold while they wait for their actor's key (review M2). A real group changes a few times between an
 * identity change and its Accept; more than this is a server filling the device, and the conversation then says it can't be verified.
 */
val FixedChoices.messagesHeldCommitsPerConversation get() = 64
/**
 * How long a commit row waits for its actor's key: the 30 days a removal learned out of band takes to become final (protocol §5). Past it
 * the conversation can't be verified.
 */
val FixedChoices.messagesHeldCommitMaxAge get() = 30.days

/**
 * Envelopes one conversation may hold behind a commit that waits for its actor's key. A busy group writes a few hundred messages in the
 * days an Accept may take; past this the server is filling the device, and the rest show as messages that couldn't be opened.
 */
val FixedChoices.messagesHeldEnvelopesPerConversation get() = 1000
/**
 * Envelopes of one sender that may wait for conversations this phone does not hold: as many as one conversation may hold, so one account
 * never takes the others' room.
 */
val FixedChoices.messagesHeldEnvelopesPerSender get() = 1000
/**
 * Envelopes that may wait for all conversations this phone does not hold: five full ones, about 5 MB of text. Accounts this
 * person accepted have a room of this size, with the same limits inside, and all others one of theirs. Past it a row is refused as one of a
 * conversation the account is not in.
 */
val FixedChoices.messagesHeldEnvelopesOfAbsentGroups get() = 5000
/** Messages of accepted accounts that came with their room full: the header alone waits. One more full conversation, about 0.5 MB. */
val FixedChoices.messagesHeldMarksOfFriends get() = 1000
/** Commit rows that may wait for all conversations this phone does not hold: more than an account's groups begin at once. */
val FixedChoices.messagesHeldCommitsOfAbsentGroups get() = 1000
/**
 * When the store's log is wiped after a chat was deleted: at once, then again while a read still needs it, within the 5 s of storage S10.4.
 */
val FixedChoices.messagesLogWipeWaits get() = messagesLogWipeWaitsValue
private val messagesLogWipeWaitsValue = listOf(Duration.ZERO, 50.milliseconds, 250.milliseconds, 1.seconds, 3.seconds)

/**
 * How long an accepted batch waits before it goes up to the history log, so a burst of stream rows is one upload. The log only matters to
 * other devices that missed a row and to a new phone, so seconds cost nothing; what waits is in the store and goes at the next start.
 */
val FixedChoices.messagesHistoryUploadDelay get() = 3.seconds
/**
 * A parked effect (an edit, reaction or receipt whose message is not here) is dropped this long after it was parked: past it its target
 * can no longer arrive from the queue (30 days of accepted age, 30 in the queue, 1 of margin; storage S13.3), and a log read would have
 * brought it long before.
 */
val FixedChoices.messagesParkedEffectLife get() = 61.days
/**
 * A phone that signs in again under a new device id (after a server restore or a removal) sends its messages from this long back to the
 * history log once more: a restore goes back at most 34 days, so these cover every record it can have lost. Older ones are in the restored
 * log already.
 */
val FixedChoices.messagesHistoryReseedWindow get() = 35.days
/**
 * The account's profile is read again at every connect, at most this often: a rename on another phone also arrives as a stream event, so
 * this only covers a missed one, and quick app switching stays far inside the server's 120 reads an hour.
 */
val FixedChoices.messagesProfileRecheck get() = 30.seconds
/**
 * A profile photo already sent to a conversation is sent again under the same attachment while the server keeps it at least this long;
 * past it a fresh copy goes up, so whoever reads the ref later still finds the file (the server deletes it 30 days after upload).
 */
val FixedChoices.messagesProfilePhotoMargin get() = 7.days
/**
 * How often a connect looks for photos to send again (one that expires within the margin, one a refusal held back) and friends' photos
 * still to fetch: often enough that a photo is never a day late, rare enough to cost nothing on quick app switches.
 */
val FixedChoices.messagesProfilePhotoCheck get() = 6.hours
/**
 * A card's picture that failed for a passing reason is tried again after about 2 s, 15 s and 60 s, not at the next launch (owner,
 * 2026-12-16): the first wait catches a blip, the last a longer outage, and then the next try comes when the network or Plain comes back.
 * A 429's longer Retry-After is waited out.
 */
val FixedChoices.messagesCardPictureRetryDelays get() = messagesCardPictureRetryDelaysValue
private val messagesCardPictureRetryDelaysValue = listOf(2.seconds, 15.seconds, 1.minutes)
/** Each wait is moved by up to this share either way, so cards that failed together do not all ask again in the same instant. */
val FixedChoices.messagesCardPictureRetryJitter get() = 0.2
/**
 * While a picked group photo goes up, Info shows it under this much black, so it reads as not there yet without hiding what was picked.
 * Any member may set it, like the name (owner, 2026-12-09); it uses the profile photo's own values (`profilePhotoSide`,
 * `messagesProfilePhotoMargin`, `messagesProfilePhotoCheck`).
 */
val FixedChoices.messagesGroupPhotoSendingDim get() = 0.35
/**
 * How long Info waits for a change to a group's photo to come back from the server before it says the photo changes once it is sent:
 * longer than a slow post on a weak signal, shorter than a person waits at a spinner.
 */
val FixedChoices.messagesGroupPhotoWait get() = 20.seconds
/**
 * The days after an upload on which a phone uploads the group's photo again, each phone its own day for each picture: the server deletes a
 * file after `messagesGroupPhotoServerDays`, the first phone to reach its day uploads, and the others wait. A week is left at the latest
 * day.
 */
val FixedChoices.messagesGroupPhotoRefreshDays get() = messagesGroupPhotoRefreshDaysValue
private val messagesGroupPhotoRefreshDaysValue = 16..23
/** The server's life for an attachment, in days (docs/messages-api.md §9). */
val FixedChoices.messagesGroupPhotoServerDays get() = 30
/**
 * No ref to a group's photo is believed to last longer than this from now (the server's 30 days and a day of clock difference): a ref that
 * says "never expires" would otherwise be tried for good and keep a working one out.
 */
val FixedChoices.messagesGroupPhotoRefLife get() = 31.days
/**
 * Sign Out first sends what the account does not have yet (settings, history, a saved name), waiting at most this long: the erase never
 * hangs on a slow network, and what did not go is kept with the pending sign-out and sent later. A few round trips fit.
 */
val FixedChoices.messagesSignOutFlushWait get() = 3.seconds
/**
 * A server's "try again after" is believed up to a day: no limit of Plain's is longer, and a value past it (or below zero, or not a
 * number) is not a wait anyone meant.
 */
val FixedChoices.messagesRetryAfterRange get() = messagesRetryAfterRangeValue
private val messagesRetryAfterRangeValue = Duration.ZERO..1.days

// Photos, videos and files in Messages (media-send, owner 2026-12-07).

/**
 * The edit and unsend windows as the interface offers them (protocol §9; `MessagesRules`, which the engine enforces: a test keeps the two
 * equal). As in iMessage: Undo Send for 2 minutes, Edit for 15 minutes, up to 5 times.
 */
val FixedChoices.messagesUnsendWindow get() = 2.minutes
val FixedChoices.messagesEditWindow get() = 15.minutes
val FixedChoices.messagesMaxEdits get() = 5
/** Photos and videos one message carries (protocol §9 `media`: 1 to 10). */
val FixedChoices.messagesMaxMediaItems get() = 10
/**
 * A photo's long side once sent: 2,048 px is sharp on every iPhone screen full width and in the viewer at 2x zoom, and keeps a photo near
 * 0.5 MB (iMessage sends about the same).
 */
val FixedChoices.messagesPhotoMaxPixels get() = 2048
/** JPEG quality of a sent photo: the visible-loss threshold for photos on a phone. */
val FixedChoices.messagesPhotoQuality get() = 0.82
/**
 * The largest object the server takes (wire §9): photos 25 MiB, videos and files 100 MiB, encrypted. A file larger than this is refused at
 * the pick with one line.
 */
val FixedChoices.messagesPhotoMaxBytes get() = 25L shl 20
val FixedChoices.messagesVideoMaxBytes get() = 100L shl 20
/**
 * The largest video a pick from Files takes: it is made smaller before it goes, read as a stream, so its size costs time and the disk its
 * copy takes, not memory.
 */
val FixedChoices.messagesVideoSourceMaxBytes get() = 4L shl 30
/**
 * Videos up to this size load by themselves on arrival; larger ones on a tap, with their size shown (plan §8, storage S12.3). Photos
 * always load by themselves.
 */
val FixedChoices.messagesAutoLoadVideoBytes get() = 25L shl 20
/**
 * How often the app looks whether what was being sent when it left the screen has gone, to give iOS its background time back: the look is
 * one small read, and half a second of background time is nothing against the 30 s iOS gives.
 */
val FixedChoices.messagesSendsEndLook get() = 500.milliseconds
/**
 * After Plain left the screen, a failed send whose next try comes within this long still holds the app's background time: the ladder's first
 * steps. The later ones outlast what the system gives.
 */
val FixedChoices.messagesSendsEndNextTry get() = 5.seconds
/**
 * The longest a send without a photo or file holds that time: about what the system gives, so the wait ends by itself where the system does not.
 */
val FixedChoices.messagesSendsEndLimit get() = 30.seconds
/**
 * The larger videos that load by themselves while their chat is open on a free network: the newest ones only. They are what someone
 * opening a chat came to see, at most 100 MB each, and a chat with years of videos must not fill the phone. Older ones load on a tap.
 */
val FixedChoices.messagesOpenChatVideos get() = 3
/** Downloads at once (storage S12.3). */
val FixedChoices.messagesMaxDownloads get() = 3
/**
 * An upload or download that fails for the network tries again on this ladder and on each reconnect; an upload past its last step marks
 * the message Not Delivered.
 */
val FixedChoices.messagesTransferRetries get() = messagesTransferRetriesValue
private val messagesTransferRetriesValue = listOf(2.seconds, 10.seconds, 30.seconds, 2.minutes, 10.minutes)
/**
 * A download that got this much further than ever before starts that ladder over, so on a link that keeps breaking it goes on as long as it
 * gets anywhere: 4 KB is 7 s at 5 kbit/s.
 */
val FixedChoices.messagesDownloadStep get() = 4096
/**
 * A download may hear nothing for this long. Its bytes come in sealed records of up to 16 KB, of which nothing shows before the last byte:
 * 27 s at 5 kbit/s, and 14 s for a new connection.
 */
val FixedChoices.messagesDownloadSilence get() = 45.seconds
/**
 * A download that was cut uses its address again for this long, which saves a round trip and at 5 kbit/s about 10 s. The server signs it
 * for 5 minutes; the rest is for the connection.
 */
val FixedChoices.messagesDownloadAddressKeep get() = 4.minutes
/**
 * Parts of downloads that nobody went on with are kept this long, and this much and this many of them in all, the newest first: three
 * videos of the largest size, as many as load at once. The number keeps the folder quick to read.
 */
val FixedChoices.messagesIncomingKeep get() = 7.days
val FixedChoices.messagesIncomingMaxBytes get() = 300L shl 20
val FixedChoices.messagesIncomingMaxFiles get() = 100
/**
 * Earlier devices of this phone kept to leave out of its next list: more than the 5 an account's list can hold, so only tries that never
 * landed are ever dropped for the limit.
 */
val FixedChoices.messagesRetiringDevices get() = 8

/**
 * One upload or download may run this long: a 100 MB video over a slow cellular link (about 2 Mbit/s) takes about 7 minutes; past an hour
 * it is stuck, and its retry starts over.
 */
val FixedChoices.messagesTransferTimeout get() = 1.hours
/**
 * A photo or file on the server that ends within this time goes up again before its message is written: a message without an answer is sent
 * by itself for this long, and names the object.
 */
val FixedChoices.messagesUploadedObjectMargin get() = messagesOutboxAutoRetryWithin
/**
 * Sealed files kept between two tries, for a request the server may have taken, are this large in all: one of the largest size. Past it the
 * oldest goes, and its item is sealed and reserved anew.
 */
val FixedChoices.messagesOpenReservesMaxBytes get() = messagesVideoMaxBytes
/**
 * An upload of [bytes] may hear nothing for this long: a whole photo may be taken at once, and nothing is heard while it drains, so the
 * limit is the time it needs at 20 kbit/s. No less than any request's; no more than 2 minutes, since a dead link holds the chat's later
 * messages that long at each try (its address lives 5).
 */
fun FixedChoices.messagesUploadTimeout(bytes: Long): Duration =
    maxOf(messagesRequestTimeout, (bytes / 2_500.0).seconds).coerceAtMost(2.minutes)
/**
 * A bundle, profile or report of [bytes] may hear nothing for this long, for the same reason: the time it needs at 5 kbit/s (600 bytes a
 * second beside the packet headers), and 8 s for the round trip and the answer. Up to 7,200 bytes, as every usual text, it is any request's
 * limit, so a dead link shows as early. No more than the 60 s the whole request has, after which the server gives up too: on a dead link a
 * larger bundle holds the later messages of every chat that long, not 20 s.
 */
fun FixedChoices.messagesRequestTimeout(bytes: Long): Duration =
    maxOf(messagesRequestTimeout, 8.seconds + (bytes / 600.0).seconds).coerceAtMost(messagesRequestTimeout * 3)
/**
 * A card, profile or group picture of [bytes] may hear nothing for this long: a bundle's time (above) within [messagesUploadTimeout]'s
 * bounds. 64 KB, the largest profile or group picture, take 79 s at 8 kbit/s and 124 s at 5, silent for less of it.
 */
fun FixedChoices.messagesPictureUploadTimeout(bytes: Long): Duration =
    maxOf(messagesUploadTimeout(bytes), 8.seconds + (bytes / 600.0).seconds).coerceAtMost(2.minutes)
/**
 * How long a profile or group picture goes up beside the texts, as long as any request may take. After it the picture goes on only until a
 * text is sent.
 */
val FixedChoices.messagesPictureUploadShare get() = 1.minutes
/**
 * Minimum time between consecutive download progress callbacks when progress moved by at least `messagesDownloadProgressMinDelta` (~8 Hz
 * max): smooth for a progress ring without spawning an actor hop per TCP chunk.
 */
val FixedChoices.messagesDownloadProgressMinInterval get() = 125.milliseconds
/**
 * Maximum silence between download progress callbacks while bytes are still arriving (4 Hz, matching upload polling): keeps a slow
 * cellular transfer visibly moving.
 */
val FixedChoices.messagesDownloadProgressMaxSilence get() = 250.milliseconds
/**
 * Minimum fraction change (1%) required to emit a download progress callback before `messagesDownloadProgressMaxSilence` elapses; initial
 * and completion updates always emit.
 */
val FixedChoices.messagesDownloadProgressMinDelta get() = 0.01
/**
 * Maximum unread SSE framed lines buffered in memory between `URLSession` and the engine's stream loop before failing the connection so
 * the engine reconnects cleanly (never silently dropping event lines).
 */
val FixedChoices.messagesStreamMaxBufferedLines get() = 4096

// Typing indicators (docs/decisions.md, "Messages: typing indicators").

/**
 * While the person keeps typing, "typing" is sent again at most this often: the first keystroke sends one, and a keystroke this long after
 * the last one sent sends the next. Half the receiver's wait, so one lost signal never drops the bubble mid-sentence, and 12 small
 * requests a minute at most.
 */
val FixedChoices.messagesTypingRefresh get() = 5.seconds
/**
 * The bubble leaves this long after the last "typing" when nothing else ends it (a "stopped" that never came: the app was closed, the
 * network dropped). Two refreshes: a pause to think keeps the bubble no longer than a person would believe it.
 */
val FixedChoices.messagesTypingTimeout get() = 10.seconds
/**
 * Two typing signals of one conversation are never closer than this. The server takes one per 3 s per device per conversation (api §10);
 * half a second more covers two requests that arrive closer together than they left. A "stopped" inside the gap waits for its end.
 */
val FixedChoices.messagesTypingMinGap get() = 3500.milliseconds
/**
 * The next "typing" waits this many times as long as the last signal's request took, so typing has a quarter of a slow link at most. Up to
 * 1.25 s a request, `messagesTypingRefresh` is longer and nothing changes. One without an answer counts as `messagesRequestTimeout`.
 */
val FixedChoices.messagesTypingSlowRest get() = 4.0
/**
 * But never longer than this: one lost signal must not keep typing silent for over a minute on a link that is good again. One signal in 30
 * s is little even at 5 kbit/s.
 */
val FixedChoices.messagesTypingLongestRest get() = 30.seconds

// Batching, caching and cleanup bounds (Messages performance).

/**
 * Simultaneous `/v1/accounts/{id}/devices` fetches allowed when sealing to a group in the app or Share extension: 6 matches URLSession's
 * per-host comfort zone, cutting a 30-member group from 30 sequential round trips to about 5 without spiking rate limits or memory in an
 * extension.
 */
val FixedChoices.messagesDeviceFetchConcurrency get() = 6
/**
 * Maximum verified `TrustSnapshot` entries kept in `SnapshotCache` keyed by path and POSIX `stat`: normal operation holds one App Group
 * snapshot file, and 4 leaves room for tests or container transitions without unbounded memory growth.
 */
val FixedChoices.messagesSnapshotCacheCapacity get() = 4
/**
 * The most attachment files removed inside one SQLite write: small cleanups finish in one, while clearing a large media conversation gives
 * the writer up between chunks, so messages and sends never stall behind thousands of deletions.
 */
val FixedChoices.messagesAttachmentSweepChunkSize get() = 64
