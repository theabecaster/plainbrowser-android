package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import com.plainbrowser.engine.web.PageAgent

/** What a view says it is, and how wide its pages are: a phone's browser, or a desktop's. */
@SuppressLint("RequiresFeature") // USER_AGENT_METADATA is in the floor (`WebViewFactory`)
internal class WebViewMode(private val web: WebView, private val widens: () -> ScriptHandler) {
    private val phones = WebSettingsCompat.getUserAgentMetadata(web.settings)
    private var wide: ScriptHandler? = null

    /** The engine may begin to load the page there again. That is stopped before it asks for anything, and is nobody's news. */
    var isTurning = false
        private set

    /** @param isLeft the page there is left for a load. The engine may have one under way then that its progress does not show, also right after the page's last. */
    fun turn(isDesktop: Boolean, isLeft: Boolean) {
        val agent = PageAgent.of(web.settings.userAgentString, isDesktop) ?: return
        val isLoading = isLeft || !isAtRest
        isTurning = true
        if (isLoading) web.stopLoading()
        WebSettingsCompat.setUserAgentMetadata(web.settings, if (isDesktop) desktops() else phones)
        web.settings.userAgentString = agent
        if (isLoading) web.stopLoading()
        isTurning = false
        wide?.remove()
        wide = if (isDesktop) widens() else null
    }

    val isAtRest get() = web.progress == WHOLE

    /** As the text beside it, which is that of Chrome's own desktop pages on Android. */
    private fun desktops() = UserAgentMetadata.Builder(phones).setMobile(false).setPlatform("Linux").setPlatformVersion("").setModel("").setArchitecture("x86").setBitness(64).build()

    private companion object {
        const val WHOLE = 100
    }
}

/** Before the first load. */
@SuppressLint("RequiresFeature") // as above
internal fun WebSettings.asABrowser() {
    val agent = PageAgent.of(userAgentString) ?: return
    if (userAgentString == agent) return
    val theirs = WebSettingsCompat.getUserAgentMetadata(this)
    WebSettingsCompat.setUserAgentMetadata(this, UserAgentMetadata.Builder(theirs).setBrandVersionList(PageAgent.brands(theirs.brandVersionList) { it.brand }).build())
    userAgentString = agent
}
