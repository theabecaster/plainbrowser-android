package com.plainbrowser.app

import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.OnPhoneSpeech
import com.plainbrowser.platform.android.SystemFeature
import kotlinx.coroutines.CoroutineScope

/** Debug alone can say what the phone allows. */
@Suppress("UNUSED_PARAMETER")
internal fun accessOfBuild(scope: CoroutineScope): Map<SystemFeature, AccessState> = emptyMap()

internal fun speechOfBuild(real: () -> OnPhoneSpeech): OnPhoneSpeech = real()
