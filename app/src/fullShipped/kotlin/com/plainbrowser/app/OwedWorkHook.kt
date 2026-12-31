package com.plainbrowser.app

import android.content.Context
import com.plainbrowser.engine.messages.OwedWork
import com.plainbrowser.engine.messages.WorkQueue

/** Until 05's M7.2 there is no store of Messages. The debug build has a test's (src/fullDebug). */
internal suspend fun owedWork(@Suppress("UNUSED_PARAMETER") context: Context): OwedWork? = null

/** The debug build writes down when a work is stored. */
internal fun watched(queue: WorkQueue, @Suppress("UNUSED_PARAMETER") context: Context): WorkQueue = queue
