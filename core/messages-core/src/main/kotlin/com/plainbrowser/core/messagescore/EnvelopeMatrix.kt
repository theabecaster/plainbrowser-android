package com.plainbrowser.core.messagescore

/** The kinds of a body, by its member `t` (protocol 9). A kind that is not here is one of a later version. */
enum class BodyKind(val wireName: String) {
    Text("text"), Card("card"), Media("media"), File("file"), Reaction("reaction"), Edit("edit"), Unsend("unsend"), Receipt("receipt"),
    GroupMeta("group_meta"), Profile("profile"), ResendRequest("resend_request"), Resend("resend"), Sync("sync"), Typing("typing");

    /** A message of its own, not something that happens to one. */
    val isMessage: Boolean get() = this == Text || this == Card || this == Media || this == File

    companion object {
        fun named(wireName: String): BodyKind? = entries.firstOrNull { it.wireName == wireName }
    }
}

/** Which kind may come in which class with which `notify` (protocol 8). What is not allowed here is malformed. */
object EnvelopeMatrix {
    /** [kind] is null for a kind of a later version. */
    fun allows(kind: BodyKind?, envelopeClass: EnvelopeClass, notify: Notify): Boolean = notify in when (envelopeClass) {
        EnvelopeClass.Message -> when (kind) {
            BodyKind.Text, BodyKind.Card, BodyKind.Media, BodyKind.File -> setOf(Notify.Normal, Notify.Ping)
            BodyKind.Reaction -> setOf(Notify.Quiet, Notify.None)
            null -> setOf(Notify.Normal, Notify.None)
            else -> emptySet()
        }
        EnvelopeClass.Control -> when (kind) {
            BodyKind.Unsend -> setOf(Notify.Retract, Notify.None)
            BodyKind.Edit, BodyKind.Receipt, BodyKind.GroupMeta, BodyKind.Profile, BodyKind.ResendRequest, BodyKind.Resend, null -> setOf(Notify.None)
            else -> emptySet()
        }
        EnvelopeClass.SelfCopy -> when (kind) {
            BodyKind.Typing, BodyKind.ResendRequest, BodyKind.Resend -> emptySet()
            else -> setOf(Notify.None)
        }
        EnvelopeClass.Ephemeral -> if (kind == BodyKind.Typing) setOf(Notify.None) else emptySet()
    }

    /** What the server lets through, which does not see the kind (wire 5). */
    fun serverAllows(envelopeClass: EnvelopeClass, notify: Notify): Boolean = when (envelopeClass) {
        EnvelopeClass.Message -> notify != Notify.Retract
        EnvelopeClass.Control -> notify == Notify.None || notify == Notify.Retract
        EnvelopeClass.SelfCopy, EnvelopeClass.Ephemeral -> notify == Notify.None
    }

    /**
     * [notify], or `normal` for a `ping` that does not stand: it stands for a reply to a message of the reader's, and in a group for a mention
     * of the reader. Never more than [notify].
     *
     * @param ranges those of the body that hold
     */
    fun effectiveNotify(
        notify: Notify, header: EnvelopeHeader, body: Body, ranges: List<MentionRange>, own: OwnIdentity, isGroup: Boolean, mentions: MessageMentions,
    ): Notify = when {
        notify != Notify.Ping -> notify
        header.reply?.senderAccount == own.account -> Notify.Ping
        isGroup && header.senderAccount != own.account && names(own, body, ranges, mentions) -> Notify.Ping
        else -> Notify.Normal
    }

    private fun names(own: OwnIdentity, body: Body, ranges: List<MentionRange>, mentions: MessageMentions): Boolean {
        val text = body.messageText ?: return false
        val listed = listOf(own.account).filter { body is Body.Text && it in body.mentions }
        return mentions.namesReader(mentions.readerRanges(ranges, text, listed) { own.handle }, text, own)
    }
}
