package com.plainbrowser.app

import android.app.Activity
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.privateProfilesPerProcess
import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.PhoneNetwork
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.ui.shell.MoreSheet
import com.plainbrowser.ui.shell.SearchRow
import kotlinx.coroutines.CoroutineScope

/** The twin of src/measure's: a release takes no launch arguments. Whoever starts a window calls it all the same, and R8 leaves nothing of it. */
object TestLaunch {
    @Suppress("UNUSED_PARAMETER")
    fun begin(activity: Activity, restored: Boolean) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun whenStoreIsReady(scope: CoroutineScope, store: suspend () -> Unit) = Unit

    fun drewAhead() = Unit
}

/** Debug alone can say that an engine is broken. */
internal fun engineOfBuild(real: EngineFactory): EngineFactory = real

/** And that it has no room for a private session. */
internal fun privateSessionsOfBuild() = FixedChoices.privateProfilesPerProcess

/** And that there is no network. */
internal fun networkOfBuild(real: PhoneNetwork): PhoneNetwork = real

/** The traffic build alone writes down which names it asks for. */
internal fun lookupOfBuild(real: (String) -> Boolean): (String) -> Boolean = real

/** And what the phone allows. */
@Suppress("UNUSED_PARAMETER")
internal fun accessOfBuild(scope: CoroutineScope): Map<SystemFeature, AccessState> = emptyMap()

/** And that More has a field behind it. */
internal fun moreOfBuild(real: MoreSheet): MoreSheet = real

/** And that rows stand under the field before anything is typed. */
internal fun untypedOfBuild(): List<SearchRow> = emptyList()
