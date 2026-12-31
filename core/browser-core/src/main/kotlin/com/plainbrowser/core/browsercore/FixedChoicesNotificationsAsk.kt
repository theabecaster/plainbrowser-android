package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds

// When Messages asks for notifications (docs/research/notification-permission.md).

/**
 * Messages asks for full notifications, never provisional ones: a provisional grant delivers quietly to Notification Center with no
 * banner, sound or Lock Screen alert, so a friend's message would sit unseen. That fits an app whose notifications can wait; a message
 * cannot.
 */
val FixedChoices.notificationsProvisional get() = false
/**
 * Plain's own Turn On card shows at most once per device, after a sign-up or a sign-in: the moment Messages becomes real. Not Now is an
 * answer and is never asked again on a timer.
 */
val FixedChoices.notificationsStepOffers get() = 1
/**
 * The quiet line in a conversation (the second chance) shows at most once per device, after a message the person sent has left, while iOS
 * has not asked yet.
 */
val FixedChoices.notificationsLineOffers get() = 1
/**
 * The preview banner on the Turn On card drops in this long after the card appears: the card is read first, then the banner shows what
 * Turn On gives.
 */
val FixedChoices.notificationsBannerDelay get() = 350.milliseconds
