package com.plainbrowser.app

import com.plainbrowser.core.http.NetworkLog
import com.plainbrowser.platform.android.PhoneNetwork

/** Debug alone can say that there is no network. */
internal fun networkOfBuild(real: PhoneNetwork): PhoneNetwork = real

/**
 * With `-PlainNetLog`, each name that Plain asks the phone's DNS for is a line of the log, and then it is asked. The answer counts as yes: the session's name has no address,
 * and with a no Plain would search for it, at a server that is not the session's.
 */
internal fun lookupOfBuild(real: (String) -> Boolean): (String) -> Boolean = if (!TestLaunch.options.has("-PlainNetLog")) real else { host ->
    NetworkLog.lookup(host)
    val _ = real(host)
    true
}
