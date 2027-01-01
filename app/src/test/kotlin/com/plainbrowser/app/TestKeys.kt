package com.plainbrowser.app

import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.core.storage.KeyRefusal.Reason
import com.plainbrowser.core.storage.WrappingKeys

/** A Keystore that hides nothing: what it seals stands behind the name of its key. The real rules of the sealed files: `SealedFilesTests`. */
class TestKeys : WrappingKeys {
    private val there = HashSet<String>()
    override var isPhoneUnlocked = true
    override val wasPhoneUnlocked = true

    private fun asked(name: String) { if (!isPhoneUnlocked) throw KeyRefusal(Reason.NotNow) else if (name !in there) throw KeyRefusal(Reason.Gone) }
    @Synchronized override fun names() = there.toSet()
    @Synchronized override fun make(name: String, worksWhileLocked: Boolean) = check(there.add(name))
    @Synchronized override fun seal(name: String, plain: ByteArray, bound: ByteArray) = asked(name).let { name.encodeToByteArray() + plain }
    @Synchronized override fun open(name: String, sealed: ByteArray, bound: ByteArray) = asked(name).let { sealed.copyOfRange(name.length, sealed.size) }
    @Synchronized override fun delete(name: String) { there -= name }
}
