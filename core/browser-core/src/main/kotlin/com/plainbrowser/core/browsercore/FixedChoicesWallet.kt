package com.plainbrowser.core.browsercore

// Wallet passes a page sends (docs/decisions.md, "Wallet passes from pages").

/**
 * The largest pass or bundle Plain reads into memory for the Add to Wallet sheet. A real pass is tens to hundreds of KB. A bigger file is
 * saved as a normal download instead, so a hostile server can't make Plain hold a huge file in memory.
 */
val FixedChoices.walletMaxBytes get() = 50L * 1024 * 1024
/**
 * Passes read from one `.pkpasses` bundle at most: Wallet's own limit for a bundle, as developers report it (Apple Developer Forums
 * 712743). A bundle with more is saved as a download.
 */
val FixedChoices.walletMaxPassesPerBundle get() = 10
