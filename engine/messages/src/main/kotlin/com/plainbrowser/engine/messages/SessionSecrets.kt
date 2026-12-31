package com.plainbrowser.engine.messages

import com.plainbrowser.core.messagescore.Bytes32
import com.plainbrowser.core.messagescore.DeviceKey
import java.io.IOException

/** Which device key this phone has now. */
sealed interface PhoneKey {
    /** [hash] is the SHA-256 of its public half. */
    class Here(val hash: Bytes32) : PhoneKey { override fun toString() = "Here" }

    /** None, or one that is lost for good. */
    data object Gone : PhoneKey

    /** It cannot be read now, and nothing follows from that. */
    data object Unknown : PhoneKey
}

/** The device key cannot be read now. Nothing has changed, and later it may be. */
class KeyUnknown : IOException("the device key cannot be read now")

/**
 * What [StoreFolder] needs of the phone's secrets. It calls these in its own turn, so none of them may ask the folder for anything, or wait for work that does: they are given all
 * they need. They wait for no server.
 */
interface SessionSecrets {
    /** [isExpected]: the session names a key. */
    suspend fun phoneKey(isExpected: Boolean): PhoneKey

    /**
     * [key] takes the place of the one that is here, also of one that opens. It stays the caller's, who clears it.
     *
     * @throws IOException the one before is still there, or none
     * @throws StoreRetired
     */
    suspend fun storeDeviceKey(key: DeviceKey, lease: SessionLease)

    /**
     * Takes away what an account left outside the folder: rows of notifications, alarms, jobs, shortcuts, and which chat opened a tab. It is on the disk that the account goes, or nobody
     * is signed in, and no store of it can be written any more. It is called again at each start without anybody signed in and before each sign-in, so a second time it does nothing.
     *
     * @throws IOException a trace may be left. The rest goes all the same, and nobody signs in before a later call ends well.
     */
    suspend fun tracesGo()

    /**
     * Takes away what belongs to a sign-in and to this device. It is called also when files of the folder are still there.
     *
     * @throws IOException something may be left
     */
    suspend fun signOut()
}
