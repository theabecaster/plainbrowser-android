package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.privateProfilesPerProcess
import com.plainbrowser.engine.web.EngineFactory

/** Debug alone can say that an engine is broken. */
internal fun engineOfBuild(real: EngineFactory): EngineFactory = real

internal fun privateSessionsOfBuild() = FixedChoices.privateProfilesPerProcess
