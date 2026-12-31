package com.plainbrowser.spike.engine.webview

import android.annotation.SuppressLint
import android.webkit.CookieManager
import androidx.webkit.ProfileStore
import com.plainbrowser.spike.engine.CookieEngine

/** The engine writes its cookies down itself: `flush` is all there is to ask for. */
@SuppressLint("RequiresFeature")
class WebViewCookies : CookieEngine {
    override fun set(profile: String, address: String, cookie: String, done: () -> Unit) = manager(profile).setCookie(address, cookie) { check(it) { "refused: $cookie" }; done() }
    override fun flush(profile: String): () -> Unit = manager(profile).let { { it.flush() } }

    private fun manager(profile: String): CookieManager =
        if (profile.isEmpty()) CookieManager.getInstance() else ProfileStore.getInstance().getOrCreateProfile(profile).cookieManager
}
