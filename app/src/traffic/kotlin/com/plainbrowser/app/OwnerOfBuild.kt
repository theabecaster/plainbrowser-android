package com.plainbrowser.app

import com.plainbrowser.core.browsercore.OwnerCheck

/** Debug alone can put somebody else in the owner's place. */
internal fun ownerOfBuild(real: OwnerCheck): OwnerCheck = real
