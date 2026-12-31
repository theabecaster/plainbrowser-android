package com.plainbrowser.spike.engine

import com.plainbrowser.spike.engine.webview.WebViewCookies
import com.plainbrowser.spike.engine.webview.WebViewFactory
import com.plainbrowser.spike.engine.webview.WebViewStates

/** The one place where this build names its engine. */
val engine: EngineFactory = WebViewFactory()

/** The same for probe 9. */
val states: StateEngine = WebViewStates()

/** The same for its cookies. */
val cookies: CookieEngine = WebViewCookies()
