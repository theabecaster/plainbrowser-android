package com.plainbrowser.app

import com.plainbrowser.platform.android.PhoneNetwork

/** Debug alone can say that there is no network. */
internal fun networkOfBuild(real: PhoneNetwork): PhoneNetwork = real

/** The traffic build alone writes down which names it asks for. */
internal fun lookupOfBuild(real: (String) -> Boolean): (String) -> Boolean = real
