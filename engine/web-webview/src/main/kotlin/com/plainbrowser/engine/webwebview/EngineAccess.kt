package com.plainbrowser.engine.webwebview

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import com.plainbrowser.core.browsercore.TestIsolation
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The calls that reach the engine without a view. Each loads WebView where it stands, if nobody has, and that may be the main thread before the first
 * frame. So they stand here alone (`sourceRules`), and a debug build ends when one comes before the engine has started (docs/plan/02, 2.14). A view needs no such look:
 * [WebViewFactory] makes none before. Any thread.
 */
internal class EngineAccess(private val isDebug: Boolean) {
    @Volatile private var isThere = false
    private val firstCall = AtomicReference<String?>()

    /** What reached the engine first. It should be the preparation. */
    val first: String? get() = firstCall.get()

    /** Where the engine keeps its profiles. */
    fun folder(app: Context): File = app.dataDir.resolve(if (TestIsolation.isActive) "app_webview_${TestIsolation.storeName}" else "app_webview")

    /** False: this phone's WebView cannot start, as while an update of it is being installed, or there is none: a person may have switched it off. */
    suspend fun start(app: Context): Boolean = suspendCancellableCoroutine { on ->
        starts()
        // An isolated run has folders of its own beside the person's, so that no profile of his is ever within its reach. One for each kind of run, used again by the next.
        if (TestIsolation.isActive) WebView.setDataDirectorySuffix(TestIsolation.storeName)
        val isTold = AtomicBoolean()
        fun tell(works: Boolean) { if (isTold.compareAndSet(false, true)) on.resume(works) }
        val config = WebViewStartUpConfig.Builder(telling(Dispatchers.IO.asExecutor()) { tell(false) }).setShouldRunUiThreadStartUpTasks(true).build()
        WebViewCompat.startUpWebView(app, config, object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
            override fun onResult(result: WebViewStartUpResult) {
                hasStarted()
                tell(true)
            }

            override fun onError(error: WebViewStartupException) = tell(false)
        })
    }

    /**
     * The library looks for the WebView package inside a task of [executor] and catches nothing there, so a phone without one would end Plain. [failed] is told instead.
     */
    internal fun telling(executor: Executor, failed: () -> Unit) = Executor { task ->
        executor.execute {
            try { task.run() } catch (_: RuntimeException) { failed() } catch (_: LinkageError) { failed() }
        }
    }

    fun supports(feature: String): Boolean {
        reached("isFeatureSupported($feature)")
        return WebViewFeature.isFeatureSupported(feature)
    }

    fun allowInspecting(isAllowed: Boolean) {
        reached("setWebContentsDebuggingEnabled")
        WebView.setWebContentsDebuggingEnabled(isAllowed)
    }

    /** For [WebViewProfiles] alone. */
    @SuppressLint("RequiresFeature")
    fun profiles(): ProfileStore {
        reached("ProfileStore")
        return ProfileStore.getInstance()
    }

    /** The app that brings the engine. */
    fun provider(): String? = WebView.getCurrentWebViewPackage()?.packageName

    fun starts() { firstCall.compareAndSet(null, "startUpWebView") }

    fun hasStarted() { isThere = true }

    fun reached(what: String) {
        firstCall.compareAndSet(null, what)
        check(isThere || !isDebug) { "$what reached the engine before it was prepared; the first call was $first" }
    }
}
