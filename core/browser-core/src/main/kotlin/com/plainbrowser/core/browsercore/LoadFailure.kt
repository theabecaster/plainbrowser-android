package com.plainbrowser.core.browsercore

/**
 * Why a page couldn't load, in the user's terms (LoadFailure.swift). The engine modules make it of their own errors, and Plain's sentence for
 * each comes with them (docs/plan/02, WE-023, step 7.5): here only the cases, which [ControlRules.opensSavedCopy] asks about.
 */
enum class LoadFailure {
    /** No network, or the connection dropped. */
    Offline,
    /** The name doesn't resolve: a typo, or the site is gone. */
    NotFound,
    /** The host refused the connection: it is there, but nothing is serving on that port. */
    Refused,
    /** The host couldn't be reached at all. */
    NotAnswering,
    TimedOut,
    /** The secure connection failed: a bad or untrusted certificate, or a TLS failure. */
    NotPrivate,
    /** The address itself can't be loaded. */
    BadAddress,
    /** The site sends the page round in circles. */
    RedirectLoop,
    /** The server answered with something that isn't a page. */
    BadResponse,
    /** A port the engine never opens, so the request never leaves the device. */
    BlockedPort,
    /** The device's own restrictions blocked the site. */
    Restricted,
    /** Android lets Plain into the local network only with a permission, which it does not have (docs/plan/02, 2.11). The iPhone has no such case: iOS asks by itself. */
    LocalNetwork,
    /** Plain's own content blocking blocked the page. */
    BlockedByPlain,
    /** Anything else, a load that was cancelled included. */
    Other,
}
