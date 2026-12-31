package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.seconds

// The post frame (docs/research/messages.md §4 and §6).

/**
 * The platforms whose posts show in Post View: their own pages wall a signed-out visitor or push their app, and their official embeds do
 * not. YouTube's mobile page plays, but under "Open App" banners and its own feed; its privacy-enhanced embed is the video alone (owner,
 * 2026-12-08). Reddit, Facebook, Threads and Spotify joined the same day for the same reason. Apple Music stays its page: its links belong
 * to the Music app.
 */
val FixedChoices.postFramePlatforms get() = postFramePlatformsValue
private val postFramePlatformsValue = setOf(
    SocialLink.Platform.Instagram, SocialLink.Platform.Tiktok, SocialLink.Platform.X, SocialLink.Platform.Youtube,
    SocialLink.Platform.Reddit, SocialLink.Platform.Facebook, SocialLink.Platform.Threads, SocialLink.Platform.Spotify,
)
/**
 * Embed web views alive at once: the one on screen and one more (two panes side by side now, the next video of a conversation in phase 3).
 * A third takes the oldest one's place. Each is a web content process of 60 to 150 MB with a video in it (the memory proof).
 */
val FixedChoices.postFrameMaxLiveEmbeds get() = 2
/**
 * An embed that has shown nothing after this long is not coming: the fallback takes its place. The slowest embed measured on LTE first
 * painted in under 5 s; three times that.
 */
val FixedChoices.postFrameLoadWait get() = 15.seconds
/**
 * A post that sizes itself says its height within a second of its frame's load; Instagram's page for a post it will not show (removed,
 * private, age-gated) never does. Past this the fallback shows (the embed proof's rule, checked on 30 Instagram links).
 */
val FixedChoices.postFrameMeasureWait get() = 3.seconds
