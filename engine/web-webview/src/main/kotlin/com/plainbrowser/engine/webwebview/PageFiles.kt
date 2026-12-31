package com.plainbrowser.engine.webwebview

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import com.plainbrowser.core.browsercore.FileAsk
import com.plainbrowser.core.browsercore.FileInputRules
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.PageQuestion

/** The file inputs of a page, out of WebView's words and back into them (docs/plan/02, "File inputs"). Main thread. @param own the providers of Plain's */
internal class PageFiles(private val events: EngineViewEvents, private val own: () -> Set<String>) {
    /** WebView gives the page nothing more until it has its answer: null is none. */
    fun asks(asked: FileChooserParams, answer: ValueCallback<Array<Uri>?>) {
        val ask = FileAsk(
            when (asked.mode) {
                FileChooserParams.MODE_OPEN_MULTIPLE -> FileAsk.Wants.Many
                FileChooserParams.MODE_OPEN_FOLDER -> FileAsk.Wants.Folder
                FileChooserParams.MODE_SAVE -> FileAsk.Wants.Save
                else -> FileAsk.Wants.One
            },
            asked.acceptTypes.orEmpty().filter { it.isNotEmpty() }, asked.isCaptureEnabled, asked.filenameHint,
        )
        events.asks(PageQuestion.Files(ask)) { picked ->
            val good = picked?.let { FileInputRules.allowed(it.addresses, ask, own(), it.camera) }.orEmpty()
            answer.onReceiveValue(good.map(Uri::parse).toTypedArray().ifEmpty { null })
        }
    }
}

/** The names under which other apps could reach into Plain, as Android has them. */
internal val Context.ownProviders: Set<String>
    get() = packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_PROVIDERS.toLong()))
        .providers.orEmpty().flatMap { it.authority.orEmpty().split(';') }.toSet()
