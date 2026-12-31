package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/** Try Again that fails again: the warning once, when the retried load ends (haptics plan, §4.7). */
class RetryWatchTests {
    private val tab = newID()
    private val page = "http://127.0.0.1:9/nothing"

    @Test fun warnsOnceWhenTheRetriedLoadFailsAgain() {
        val watch = RetryWatch()
        expect(!watch.update(tab = tab, isLoading = false, isFailed = true, failures = 1, failedAddress = page), "no Try Again yet")
        watch.begin(tab, address = page, failures = 1)
        expect(!watch.update(tab = tab, isLoading = false, isFailed = true, failures = 1, failedAddress = page),
                "the old failure, before the load starts")
        expect(!watch.update(tab = tab, isLoading = true, isFailed = false, failures = 1, failedAddress = null))
        expect(watch.update(tab = tab, isLoading = false, isFailed = true, failures = 2, failedAddress = page))
        expect(watch.tab == null)
        expect(!watch.update(tab = tab, isLoading = false, isFailed = true, failures = 3, failedAddress = page), "once")
    }

    @Test fun aFailureSeenWithoutItsLoadStillCounts() {
        val watch = RetryWatch()
        watch.begin(tab, address = page, failures = 1)
        expect(watch.update(tab = tab, isLoading = false, isFailed = true, failures = 2, failedAddress = page))
    }

    @Test fun aRetryThatLoadsIsSilent() {
        val watch = RetryWatch()
        watch.begin(tab, address = page, failures = 1)
        watch.update(tab = tab, isLoading = true, isFailed = false, failures = 1, failedAddress = null)
        expect(!watch.update(tab = tab, isLoading = false, isFailed = false, failures = 1, failedAddress = null))
        expect(watch.tab == null, "the load ended: the watch with it")
        expect(!watch.update(tab = tab, isLoading = false, isFailed = true, failures = 2, failedAddress = page), "a later failure")
    }

    @Test fun aSuccessSeenWithoutItsLoadEndsTheWatch() {
        val watch = RetryWatch()
        watch.begin(tab, address = page, failures = 1)
        expect(!watch.update(tab = tab, isLoading = false, isFailed = false, failures = 1, failedAddress = null))
        expect(watch.tab == null, "the error page went: it loaded")
        expect(!watch.update(tab = tab, isLoading = false, isFailed = true, failures = 2, failedAddress = page),
                "a later failure")
    }

    @Test fun anotherAddressFailingIsNotTheRetry() {
        val watch = RetryWatch()
        watch.begin(tab, address = page, failures = 1)
        val typed = "http://127.0.0.1:9/other"
        expect(!watch.update(tab = tab, isLoading = false, isFailed = true, failures = 2, failedAddress = typed))
        expect(watch.tab == null)
    }

    @Test fun anotherTabOnScreenEndsTheWatch() {
        val watch = RetryWatch()
        watch.begin(tab, address = page, failures = 1)
        watch.update(tab = tab, isLoading = true, isFailed = false, failures = 1, failedAddress = null)
        expect(!watch.update(tab = newID(), isLoading = false, isFailed = false, failures = 0, failedAddress = null))
        expect(!watch.update(tab = tab, isLoading = false, isFailed = true, failures = 2, failedAddress = page),
                "back on the tab: the watch is gone")
    }
}
