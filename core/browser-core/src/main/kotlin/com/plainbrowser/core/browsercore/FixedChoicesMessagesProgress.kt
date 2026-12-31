package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds

// How far a photo, video or file on its way out has come, as one number that only grows (owner, 2026-12-22).

/**
 * The share of a video's bar that making it smaller takes. The rest is sealing and the upload. A guess between a fast connection (where
 * preparing is most of the wait) and a slow one (where the upload is); the bar only has to move evenly enough and never back.
 */
val FixedChoices.messagesVideoPreparingShare get() = 0.35
/** The same for a photo: it is ready in a moment, its upload is the wait. */
val FixedChoices.messagesPhotoPreparingShare get() = 0.1
/** The share of what follows the preparing that sealing (encrypting to a file) takes. */
val FixedChoices.messagesSealingShare get() = 0.05
/** Where the bar stands once every byte is up: the last step is the server taking the message, and only then does the bar fill. */
val FixedChoices.messagesUploadedShare get() = 0.96
/** The least part of a message's bar one of its items has, so a small photo beside a large video still moves it. */
val FixedChoices.messagesItemLeastShare get() = 0.05
/**
 * How long a picked item may take to be read before anything shows for it: its bar in the tray, Send held in. A 12 MP photo on the phone
 * is here in 0.09 to 0.2 s (iPhone 17 and iPhone Duo simulators, 2026-12-23): at 0.1 s the bar flickered.
 */
val FixedChoices.messagesReadingLookDelay get() = 250.milliseconds
/** The sending bar's height. As thin as the page's load bar reads, a hair more for its track. */
val FixedChoices.messagesSendingBarHeight get() = 3.0
