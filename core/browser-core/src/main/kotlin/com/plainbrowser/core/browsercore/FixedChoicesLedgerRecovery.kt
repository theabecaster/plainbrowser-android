package com.plainbrowser.core.browsercore

// Messages' damaged ledger files.

/**
 * Starts in a row on which Messages' `pending-deletes.json` or `forget-joined-key` cannot be read before automatic recovery runs. A
 * damaged entry never heals on its own, three launches rule out a one-off torn read, and waiting longer would keep the user on a loading
 * screen. Owner chose recovery with a kept copy, 2026-12-13.
 */
val FixedChoices.damagedLedgerRecoveryAttempts get() = 3
