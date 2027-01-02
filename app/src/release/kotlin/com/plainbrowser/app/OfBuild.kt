package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.core.browsercore.privateProfilesPerProcess
import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.OnPhoneSpeech
import com.plainbrowser.platform.android.PhoneNetwork
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.ui.shell.MoreSheet
import com.plainbrowser.ui.shell.SearchRow
import kotlinx.coroutines.CoroutineScope

// The twins of what the other builds put in place. Not in TestLaunch.kt: R8's list of names tells where a line came from, and `verifyTestCode` takes that file's name for code of the tests.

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

/** And who owns the phone. */
internal fun ownerOfBuild(real: OwnerCheck): OwnerCheck = real

internal fun speechOfBuild(real: () -> OnPhoneSpeech): OnPhoneSpeech = real()

/** And that More has a field behind it. */
internal fun moreOfBuild(real: MoreSheet): MoreSheet = real

/** And that rows stand under the field before anything is typed. */
internal fun untypedOfBuild(): List<SearchRow> = emptyList()
