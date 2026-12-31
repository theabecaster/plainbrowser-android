package com.plainbrowser.platform.android

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.PersistableBundle
import com.plainbrowser.core.browsercore.TestIsolation

/** What Plain gives to the phone's clipboard. Android says itself that something was copied. */
class Clips(private val context: Context) {
    /** What an isolated test run copied: that never reaches the clipboard of the person. */
    var copiedInIsolation: ClipData? = null
        private set

    /** @param isPrivate Android and the keyboards are asked to show dots in place of the address. A keyboard may still keep it. */
    fun copyAddress(address: String, isPrivate: Boolean) {
        copy(ClipData.newPlainText(null, address), isPrivate)
    }

    /** @param place from [Pictures.toCopy] */
    fun copyPicture(place: Uri, type: String, isPrivate: Boolean) = copy(ClipData(null, arrayOf(type), ClipData.Item(place)), isPrivate)

    private fun copy(clip: ClipData, isPrivate: Boolean) {
        if (isPrivate) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        if (TestIsolation.isActive) copiedInIsolation = clip else context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }
}
