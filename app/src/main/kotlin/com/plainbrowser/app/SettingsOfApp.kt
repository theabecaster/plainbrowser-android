package com.plainbrowser.app

import android.app.UiModeManager
import android.content.Context
import com.plainbrowser.core.browsercore.Appearance
import com.plainbrowser.core.browsercore.BrowserSettings
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.messagesSupportURL
import com.plainbrowser.core.browsercore.privacyPolicyURL
import com.plainbrowser.core.browsercore.sourceURL
import com.plainbrowser.core.browsercore.termsURL
import com.plainbrowser.core.storage.SettingsStore
import com.plainbrowser.ui.feature.sheets.AboutPlain
import com.plainbrowser.ui.feature.sheets.SettingsSource

internal class SettingsOfApp(private val store: SettingsStore) : SettingsSource {
    override val current get() = store.current
    override suspend fun load() { if (store.current.value == null) store.load() }
    override suspend fun update(change: (BrowserSettings) -> BrowserSettings) { store.update(change) }
}

/** The engine that words go to. */
internal class ChosenEngine(private val source: SettingsSource) {
    /** Plain's own until the settings are read: for what the screen shows, never for where words go. */
    val now get() = source.current.value?.settings?.searchEngine ?: FixedChoices.defaultSearchEngine

    /** Words wait for the settings, however long they take. After a read that failed they go to Plain's own engine, and the next ones have the settings read again. */
    suspend fun onceRead(): SearchEngine {
        source.load()
        return now
    }
}

/** Plain's light or dark, whatever the phone's is. The system keeps it, and gives it to every window, the splash and the pages. */
internal object AppearanceOfApp {
    fun set(context: Context, appearance: Appearance) = context.getSystemService(UiModeManager::class.java).setApplicationNightMode(
        when (appearance) {
            // For an app this means: as the phone.
            Appearance.System -> UiModeManager.MODE_NIGHT_AUTO
            Appearance.Light -> UiModeManager.MODE_NIGHT_NO
            Appearance.Dark -> UiModeManager.MODE_NIGHT_YES
        },
    )
}

internal fun aboutPlain(): AboutPlain {
    val host = FixedChoices.MessagesServer.of(BuildConfig.SERVER_HOST).webHost
    return AboutPlain(
        BuildConfig.APP_NAME, BuildConfig.VERSION_NAME, "${BuildConfig.VERSION_CODE}",
        FixedChoices.sourceURL, FixedChoices.privacyPolicyURL(host), FixedChoices.termsURL(host), FixedChoices.messagesSupportURL(host),
    )
}
