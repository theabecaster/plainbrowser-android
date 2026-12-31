package com.plainbrowser.core.browsercore

/**
 * Try Again on an error page, watched until its load ends (ShellUI/ChromeModel.swift): one that fails again gets the failure haptic, since the same
 * sentence coming back is no answer by itself. The watch is for one tab and one address: another tab on screen, a load that ends without failing,
 * or a failure of another address ends it silently.
 */
class RetryWatch {
    var tab: TabID? = null
        private set
    private var address: String? = null
    private var failures = 0
    private var started = false

    /** Try Again was tapped on [tab]'s error page, loading [address] again; [failures] is the tab's count of failed loads then. */
    fun begin(tab: TabID, address: String?, failures: Int) {
        this.tab = tab
        this.address = address
        this.failures = failures
        started = false
    }

    /**
     * The tab on screen changed ([tab] null: none; [isFailed]: an error page shows). True once, when the retried address failed again. A failure is
     * told by the count, and a success by the error page gone, not by the loading state, which one look can miss when a load ends at once.
     */
    fun update(tab: TabID?, isLoading: Boolean, isFailed: Boolean, failures: Int, failedAddress: String?): Boolean {
        val watched = this.tab ?: return false
        if (tab != watched) {
            this.tab = null
            return false
        }
        if (failures != this.failures) {
            this.tab = null
            return failedAddress == address
        }
        if (isLoading) started = true else if (started || !isFailed) this.tab = null
        return false
    }
}
