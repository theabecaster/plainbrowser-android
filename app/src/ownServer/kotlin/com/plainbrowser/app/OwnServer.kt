package com.plainbrowser.app

import com.plainbrowser.core.http.PlainServer

/** The server of this build, and no way to another one. */
internal fun plainServer(): PlainServer = PlainServer.of(BuildConfig.SERVER_HOST)
