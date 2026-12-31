package com.plainbrowser.core.browsercore

// Link tracking parameters (docs/decisions.md, "Link tracking parameters"): the one list Plain strips from links.

/**
 * Ad click identifiers: a value made for one click, so the ad network can tie the visit to the person. No page needs them. Plain removes
 * them from links it copies and shares, from links other apps open in Plain and from addresses pasted or typed. Source: Brave's query
 * filter, the same parameters Safari's Link Tracking Protection removes. Names match exactly as written.
 */
val FixedChoices.linkAdClickIdentifiers get() = linkAdClickIdentifiersValue
private val linkAdClickIdentifiersValue = setOf(
    // Google Ads, Display & Video 360, and Google's iOS and web-to-app click ids.
    "gclid", "gclsrc", "dclid", "gbraid", "wbraid",
    // Meta: Facebook and Instagram.
    "fbclid", "igshid",
    // Microsoft Advertising, X (Twitter), TikTok, LinkedIn, Yandex.
    "msclkid", "twclid", "ttclid", "li_fat_id", "yclid", "ysclid",
)

/**
 * Email and affiliate identifiers: who opened which email, or which affiliate sent them. The same source. An unsubscribe page or a deep
 * link needs them, so a link loads with them as written; a copied or shared link goes without, since it would hand the reader's identity
 * to everyone who opens it. `mkt_tok` (Marketo) is left out even there: Brave keeps it too.
 */
val FixedChoices.linkMessageIdentifiers get() = linkMessageIdentifiersValue
private val linkMessageIdentifiersValue = setOf(
    // Mailchimp, HubSpot, MailerLite, Vero, Blueshift, Olytics.
    "mc_eid", "_hsenc", "_hsmi", "__hssc", "__hstc", "__hsfp", "hsCtaTracking",
    "ml_subscriber", "ml_subscriber_hash", "vero_conv", "vero_id", "bsft_clkid", "bsft_uid",
    "oly_anon_id", "oly_enc_id",
    // Affiliate and attribution networks: Impact, Rakuten, Wicked Reports, Branch, Openstat.
    "irclickid", "rb_clickid", "wickedid", "_branch_match_id", "_openstat",
)

/**
 * Campaign tags: which newsletter, ad or post a link came from. Not tied to the person, so a navigation keeps them; they make a copied or
 * shared link long and unreadable, so they are removed there only. Google Analytics' `utm_` names are listed one by one (a map's
 * `utm_zone` stays), then Mailchimp's, Matomo's, Piwik's, Adobe's and Google's linker (`_gl`). Source: Firefox's "Copy Clean Link" list
 * and Google Analytics' documentation.
 */
val FixedChoices.linkCampaignParameters get() = linkCampaignParametersValue
private val linkCampaignParametersValue = setOf(
    "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id", "utm_name", "utm_cid", "utm_reader", "utm_referrer",
    "utm_social", "utm_social-type", "mc_cid", "mtm_campaign", "mtm_source", "mtm_medium", "mtm_cid", "pk_campaign", "pk_source",
    "pk_medium", "pk_cid", "s_cid", "_gl",
)

/**
 * A share id that only means "who shared this" on its own sites: a generic name elsewhere, so it goes only there, from copied and shared
 * links. YouTube's and Spotify's `si` and Instagram's `igsh` name the account that pressed Share.
 */
val FixedChoices.linkShareIdentifiers get() = linkShareIdentifiersValue
private val linkShareIdentifiersValue = mapOf(
    "youtube.com" to setOf("si"), "youtu.be" to setOf("si"), "music.youtube.com" to setOf("si"), "open.spotify.com" to setOf("si"),
    "instagram.com" to setOf("igsh"),
)

/**
 * Names that mean the address is signed: a download link from cloud storage, an OAuth request, a payment or sign-in callback. The
 * signature covers the query as written, so removing anything breaks the link: Plain leaves such an address exactly as it is. Matched in
 * any case.
 */
val FixedChoices.linkSignatureParameters get() = linkSignatureParametersValue
private val linkSignatureParametersValue = setOf(
    "signature", "sig", "x-amz-signature", "x-goog-signature", "oauth_signature", "hmac", "token", "key-pair-id",
)
