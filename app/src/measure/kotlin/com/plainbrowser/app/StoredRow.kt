package com.plainbrowser.app

import android.content.Context
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.storage.SettingsStore
import kotlinx.coroutines.runBlocking

/** One setting of an isolated run, read from its store, after [text] was written there if one is given. On a thread that may wait. */
internal fun storedRow(context: Context, text: String? = null): String? = runBlocking {
    check(TestIsolation.isActive) { "a person's store is not for a test" }
    val services = (context.applicationContext as PlainApplication).services
    SettingsStore({ services.core().main }, this)
        .update { if (text == null) it else it.copy(pageAppearance = PageAppearance.valueOf(text)) }.settings.pageAppearance?.name
}
