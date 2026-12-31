package com.plainbrowser.core.messagescore

/**
 * Every value that the protocol fixes (protocol 16; the reasons are there). Two apps that differ in one of them stop understanding each other,
 * so a test compares each with the pinned iPhone's, by name (`contract/vectors/messages/rules.json`). Times are milliseconds.
 */
object MessagesRules {
    const val hourMs: ULong = 3_600_000u
    const val dayMs: ULong = 86_400_000u

    const val protocolVersion = 1
    const val maxDevicesPerAccount = 5
    const val maxGroupMembers = 32
    const val maxEnvelopesPerBundle = 160

    /** Sizes of a padded plaintext. [resendBucket] is for a resend only. */
    val paddingBuckets = listOf(256, 512, 1024, 2048, 4096, 8192, 16384)
    const val resendBucket = 32768
    const val ephemeralBucket = 512
    const val maxBodyBytes = 15000
    const val maxResendBodyBytes = 21000
    const val maxTextScalars = 4000

    const val prekeyWindowMs: ULong = 604_800_000u

    /** How far ahead of the sender's own clock a prekey window may begin while the server's time is not known: a slow clock must not block. */
    const val prekeyClockAllowanceMs: ULong = 600_000u
    const val prekeyWindowsAhead = 5
    const val prekeyGraceMs: ULong = 600_000u

    /** One upload carries 1 to 10 prekeys. */
    const val maxPrekeyUpload = 10

    /** A private prekey goes this long after its window, whatever the server says. */
    const val prekeyHardDeleteMs: ULong = 30u * dayMs + hourMs

    const val clockSkewAheadMs: ULong = 600_000u
    const val submitMaxAgeMs: ULong = 30u * dayMs
    const val queueTTLMs: ULong = 30u * dayMs
    const val recipientMaxAgeMs: ULong = 61u * dayMs
    const val replayRecordTTLMs: ULong = 61u * dayMs
    const val pendingVerificationTTLMs: ULong = 7u * dayMs

    /** A removal learned from elsewhere than the queue is final this long after it was learned. */
    const val pendingRemovalFinalMs: ULong = 30u * dayMs

    const val resendRequestsPerMessage = 3
    const val resendRequestSpacingMs: ULong = dayMs
    const val resendRequestWindowMs: ULong = 7u * dayMs
    const val resendAnswersPerDevice = 3
    const val sentAudienceTTLMs: ULong = 7u * dayMs

    const val editWindowMs: ULong = 15uL * 60_000uL
    const val maxEdits = 5
    const val cardDataWindowMs: ULong = dayMs

    /** The sender's: Unsend shows for two minutes. */
    const val unsendWindowMs: ULong = 2uL * 60_000uL

    /** The recipient's: an unsend of an older app, which offered it for a day, still counts. */
    const val unsendAcceptWindowMs: ULong = dayMs

    const val maxFileNameScalars = 255
    const val maxMimeTypeBytes = 127
    const val typingMaxAgeMs: ULong = 30_000u

    /** A notification shows nothing older. */
    const val nseMaxAgeMs: ULong = 7u * dayMs
    const val snapshotMaxBytes = 1 shl 20
    const val snapshotAvatarMaxBytes = 64 shl 10

    /** A profile photo as friends get it, so that the same file serves notifications. */
    const val profilePhotoMaxBytes = snapshotAvatarMaxBytes
    const val attachmentChunkBytes = 65536
    const val attachmentTagBytes = 16

    /** The account's own profile: the server's limit, and what it is padded to, which hides the length of the name. */
    const val profileBlobMaxBytes = 163_840
    const val profilePadding = 1024
}
