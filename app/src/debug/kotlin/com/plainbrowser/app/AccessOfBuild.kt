package com.plainbrowser.app

import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.platform.android.AppForeground
import com.plainbrowser.platform.android.SYSTEM_ACCESS
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.platform.android.scriptedAccess
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * `-PlainSystemAccess camera=denied`: what the phone allows, whatever it says itself. `-PlainSystemAccessOnReturn`: the same from the moment on when Plain is left, as if
 * somebody had been in the settings meanwhile.
 */
internal fun accessOfBuild(scope: CoroutineScope): Map<SystemFeature, AccessState> {
    fun said(argument: String) = TestLaunch.options.value(argument)?.let(::scriptedAccess).orEmpty()
    val answers = ConcurrentHashMap(said(SYSTEM_ACCESS))
    val later = said("${SYSTEM_ACCESS}OnReturn")
    if (later.isNotEmpty()) scope.launch {
        val _ = AppForeground.changes.first { !it }
        answers += later
    }
    return answers
}
