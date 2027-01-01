package com.plainbrowser.engine.webwebview

import android.webkit.WebView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.plainbrowser.engine.web.EngineFactory
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.testing.webcontract.EngineRule
import com.plainbrowser.testing.webcontract.OneRule
import com.plainbrowser.testing.webcontract.PageCases
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.AfterClass
import org.junit.BeforeClass
import org.junit.Test

/** What an engine can do (`PageCases`), on the views that the app ships. */
class EngineContractTests {
    @Test fun loadAndCommit() = cases.loadAndCommit()
    @Test fun backAndForward() = cases.backAndForward()
    @Test fun titleAndAddress() = cases.titleAndAddress()
    @Test fun stopLoading() = cases.stopLoading()
    @Test fun firstPaint() = cases.firstPaint()
    @Test fun aViewBetweenTwoHosts() = cases.aViewBetweenTwoHosts()
    @Test fun aBlockedRequest() = cases.aBlockedRequest()
    @Test fun aVisitForEachPage() = cases.aVisitForEachPage()
    @Test fun whyThereIsNoPage() = cases.whyThereIsNoPage()
    @Test fun aQuestionHasItsAnswer() = cases.aQuestionHasItsAnswer()
    @Test fun aPopupOnlyFromATap() = cases.aPopupOnlyFromATap()
    @Test fun teardownLeaksNoActivity() = cases.teardownLeaksNoActivity()

    companion object {
        private lateinit var cases: PageCases

        @JvmStatic @BeforeClass fun open() {
            val phone = InstrumentationRegistry.getInstrumentation()
            val rule = OneRule()
            val factory = WebViewFactory(phone.targetContext.applicationContext, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), { rule }, secure = { null })
            cases = PageCases(phone, EngineRule(if (WebViewContractTests.hasOptional) factory else WithoutOptional(factory)) { factory.testProfile() }, rule, WebViewContractTests::asset)
            cases.prepare()
        }

        @JvmStatic @AfterClass fun close() = cases.close()
    }

    /** `-e optional missing`: no page is kept for Back. */
    private class WithoutOptional(private val factory: EngineFactory) : EngineFactory by factory {
        override fun view(events: EngineViewEvents, profile: String, isPrivate: Boolean) = factory.view(events, profile, isPrivate).also {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) WebSettingsCompat.setBackForwardCacheEnabled((it.view as WebView).settings, false)
        }
    }
}
