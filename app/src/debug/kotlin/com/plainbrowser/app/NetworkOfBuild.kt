package com.plainbrowser.app

import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.ClosedNetwork
import com.plainbrowser.platform.android.PhoneNetwork
import com.plainbrowser.platform.android.SYSTEM_ACCESS
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.platform.android.scriptedAccess
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * `-PlainNetworkPath offline`: Plain takes the phone for one without a network. `-PlainSystemAccess cellular=denied`: for one whose mobile data are off for Plain. No
 * load is cut, as on the iPhone: it is a site that is not found which then fails for want of a network. An unknown word is refused.
 */
internal fun networkOfBuild(real: PhoneNetwork): PhoneNetwork {
    val path = TestLaunch.options.value("-PlainNetworkPath")
    check(path == null || path == "offline") { "-PlainNetworkPath is offline, not $path" }
    val isClosed = TestLaunch.options.value(SYSTEM_ACCESS)?.let(::scriptedAccess)?.get(SystemFeature.NETWORK) == AccessState.DENIED
    if (path == null && !isClosed) return real
    return object : PhoneNetwork {
        override val isConnected = false
        override val connected = MutableStateFlow(false)
        override val closed = MutableStateFlow(ClosedNetwork.MOBILE.takeIf { isClosed })
    }
}

/** The traffic build alone writes down which names it asks for. */
internal fun lookupOfBuild(real: (String) -> Boolean): (String) -> Boolean = real
