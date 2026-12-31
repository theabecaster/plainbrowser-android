package com.plainbrowser.ui.designsystem.compose

import com.plainbrowser.core.browsercore.FirstFrame

internal fun refuseBeforeFirstFrame(frame: FirstFrame) =
    check(frame.isDrawn) { "Compose before this window's first frame: wait with FirstFrame.after (docs/plan/01, 2.2)" }
