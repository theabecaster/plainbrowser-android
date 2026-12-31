package com.plainbrowser.core.messagescore

/** `PK` of protocol 7: one X25519 key for one window of 7 days, signed by its device key. [listVersion] was the newest list at that time. */
data class Prekey(val accountID: ID16, val deviceID: ID16, val listVersion: ULong, val prekeyPub: Bytes32, val notBefore: ULong) {
    init { if (notBefore > ULong.MAX_VALUE - MessagesRules.prekeyWindowMs) throw CanonicalException(CanonicalError.BadValue) }

    val notAfter: ULong get() = notBefore + MessagesRules.prekeyWindowMs
    val prekeyID: ID16 get() = Identifiers.prekeyID(prekeyPub)

    /** Without the last instant, so that no instant is in two windows that follow each other. */
    fun contains(ms: ULong): Boolean = ms >= notBefore && ms < notAfter

    fun encoded(): ByteArray = ByteWriter().apply {
        label(LABEL)
        id(accountID)
        id(deviceID)
        u64(listVersion)
        b32(prekeyPub)
        u64(notBefore)
        u64(notAfter)
    }.data

    override fun toString(): String = javaClass.simpleName

    companion object {
        private const val LABEL = "plain.prekey.v1"

        fun parse(bytes: ByteArray): Prekey = ByteReader(bytes).run {
            label(LABEL)
            val account = id()
            val device = id()
            val listVersion = u64()
            val key = b32()
            val notBefore = u64()
            val notAfter = u64()
            finish()
            Prekey(account, device, listVersion, key, notBefore).also {
                if (it.notAfter != notAfter) throw CanonicalException(CanonicalError.BadValue)
            }
        }
    }
}

class SignedPrekey(pk: ByteArray, sig: ByteArray) : Signed(pk, sig) {
    val pk: ByteArray get() = bytes

    /** Read from the bytes that are kept ([SignedDeviceList.list]). */
    val prekey = Prekey.parse(bytes)

    fun isSignedBy(deviceKey: Bytes32): Boolean = verifies(deviceKey)

    companion object {
        fun signing(prekey: Prekey, key: DeviceKey): SignedPrekey = prekey.encoded().let { SignedPrekey(it, key.sign(it)) }
    }
}

sealed interface PrekeyChoice {
    data class Use(val prekey: SignedPrekey) : PrekeyChoice

    /** A prekey names a newer list than the accepted one: fetch the list first. */
    data object NeedNewerList : PrekeyChoice

    /** None is good for this device now, and it is treated as one that is away. */
    data object NoCurrentPrekey : PrekeyChoice
}

/** Protocol 7, for the one who seals and for the device that owns the prekeys. */
object PrekeyRules {
    /** A prekey this device holds, and one the server says is retired, with the row up to which everything sealed to it has come. */
    data class Held(val id: ID16, val notAfter: ULong)
    data class Retired(val id: ID16, val watermark: ULong)

    /**
     * The prekey to seal to: the one whose window holds [nowMs] (the server's time when it is known, else the own clock), signed by the
     * device's key of the accepted list, for this account and device. When there is none and the server's time is not known, the first
     * window that starts within [aheadAllowanceMs]: a clock that is a few minutes slow still reaches a device that is new. Never a window
     * that is over.
     */
    fun select(
        offered: List<SignedPrekey>, device: DeviceList.Entry, account: ID16, acceptedListVersion: ULong, nowMs: ULong, aheadAllowanceMs: ULong = 0u,
    ): PrekeyChoice {
        var needNewer = false
        var ahead: SignedPrekey? = null
        for (p in offered) {
            val prekey = p.prekey
            val current = prekey.contains(nowMs)
            val soon = prekey.notBefore > nowMs && prekey.notBefore - nowMs <= aheadAllowanceMs
            if (!current && !soon) continue
            if (prekey.accountID != account || prekey.deviceID != device.deviceID || !p.isSignedBy(device.deviceKey)) continue
            when {
                prekey.listVersion > acceptedListVersion -> needNewer = true
                current -> return PrekeyChoice.Use(p)
                ahead == null || prekey.notBefore < ahead.prekey.notBefore -> ahead = p
            }
        }
        return ahead?.let { PrekeyChoice.Use(it) } ?: if (needNewer) PrekeyChoice.NeedNewerList else PrekeyChoice.NoCurrentPrekey
    }

    /**
     * The starts of the windows to sign, so that there are 5 from now on, each from the end of the one before. When all are over (a new
     * device, or one that was away for long) the first starts now.
     */
    fun windowsToCreate(existing: List<Prekey>, nowMs: ULong): List<ULong> {
        val live = existing.filter { it.notAfter > nowMs }.sortedBy { it.notBefore }
        val out = mutableListOf<ULong>()
        var start = live.lastOrNull()?.notAfter ?: nowMs
        // A clock at the end of time has no window left.
        while (live.size + out.size < MessagesRules.prekeyWindowsAhead && start <= ULong.MAX_VALUE - MessagesRules.prekeyWindowMs) {
            out += start
            start += MessagesRules.prekeyWindowMs
        }
        return out
    }

    /**
     * The private prekeys to delete: the retired ones whose rows this device has all stored, and, whatever the server says, those that are
     * over since 30 days and 1 hour. Never called while a push is shown.
     */
    fun deletable(held: List<Held>, retired: List<Retired>, queueCommitted: ULong, nowMs: ULong): List<ID16> {
        val drained = retired.filter { it.watermark <= queueCommitted }.mapTo(HashSet()) { it.id }
        return held.filter { it.id in drained || nowMs >= it.notAfter && nowMs - it.notAfter >= MessagesRules.prekeyHardDeleteMs }.map { it.id }
    }
}
