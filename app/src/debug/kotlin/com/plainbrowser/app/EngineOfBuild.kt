package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.engineStartLimit
import com.plainbrowser.core.browsercore.privateProfilesPerProcess
import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.engine.web.EngineTrouble
import com.plainbrowser.engine.web.MainLater
import kotlin.time.Duration.Companion.seconds

/** `-PlainEngine`: `broken` does not start, `old` lacks what Plain needs, `late` answers once Plain has given it up, and `full` opens no private session. An ordinary start has no arguments, and an unknown word is refused. */
internal fun engineOfBuild(real: EngineFactory): EngineFactory {
    val trouble = when (val word = TestLaunch.options.value("-PlainEngine")) {
        null, "full" -> return real
        "broken" -> EngineTrouble.DoesNotStart
        "old" -> EngineTrouble.TooOld("com.google.android.webview")
        "late" -> return object : EngineFactory by real {
            override fun prepare(done: (EngineTrouble?) -> Unit) { val _ = MainLater().after(FixedChoices.engineStartLimit + 5.seconds) { real.prepare(done) } }
        }
        else -> error("-PlainEngine is broken, old, late or full, not $word")
    }
    return object : EngineFactory by real {
        override fun prepare(done: (EngineTrouble?) -> Unit) = done(trouble)
    }
}

internal fun privateSessionsOfBuild() = if (TestLaunch.options.value("-PlainEngine") == "full") 0 else FixedChoices.privateProfilesPerProcess
