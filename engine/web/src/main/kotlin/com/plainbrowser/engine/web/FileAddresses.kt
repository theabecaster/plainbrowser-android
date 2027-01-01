package com.plainbrowser.engine.web

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.downloadAddressLetters

/** Addresses of files, as loads and requests are compared with them. One may hold a whole file, and this is the main thread. */
object FileAddresses {
    /** Else the file stands in its address or in its page: nobody asks for it or leads to it, and a '#' in it means nothing here. */
    fun hasServer(address: CharSequence) = !address.startsWith("data:", ignoreCase = true) && !address.startsWith("blob:", ignoreCase = true)

    /** Without the fragment. Of a long address only the beginning counts. */
    internal fun key(address: CharSequence): String {
        val most = minOf(address.length, FixedChoices.downloadAddressLetters)
        for (at in 0 until most) if (address[at] == '#') return address.substring(0, at)
        return address.substring(0, most)
    }
}
