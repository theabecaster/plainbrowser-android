package com.plainbrowser.engine.webwebview

import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.engine.web.scripts.ShippedScripts
import com.plainbrowser.engine.web.scripts.TabScripts
import com.plainbrowser.testing.webcontract.ContractCase
import com.plainbrowser.testing.webcontract.ContractRun
import com.plainbrowser.testing.webcontract.inWindow
import com.plainbrowser.testing.webcontract.tell
import org.junit.AfterClass
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** The page-script contract on System WebView (`:testing:web-contract`). */
@RunWith(Parameterized::class)
class WebViewContractTests(private val case: ContractCase) {
    @Test fun holds() = phone.inWindow { run.run(case, it) }

    companion object {
        private val phone get() = InstrumentationRegistry.getInstrumentation()
        internal fun asset(name: String) = phone.context.assets.open(name).use { it.readBytes().decodeToString() }
        internal val scripts by lazy { ShippedScripts { asset("page-scripts/$it") } }
        /** `-e private true`: every case that names no kind of tab runs in a private one. */
        private val usual get() = if (InstrumentationRegistry.getArguments().getString("private") == "true") TabScripts.PRIVATE else TabScripts.REGULAR

        /** `-e optional missing`: as on a WebView that has no more than Plain needs (docs/plan/02, R32). */
        internal val hasOptional get() = InstrumentationRegistry.getArguments().getString("optional") != "missing"
        private lateinit var run: ContractRun

        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun cases() = ContractRun.cases(scripts::text, scripts.handlers, InstrumentationRegistry.getArguments().getString("only"))

        @JvmStatic @BeforeClass fun open() {
            run = ContractRun(WebViewEngine(scripts, phone::tell, hasOptional), ::asset, usual, phone::tell)
            phone.inWindow(run::prepare)
        }

        @JvmStatic @AfterClass fun close() = run.close()
    }
}
