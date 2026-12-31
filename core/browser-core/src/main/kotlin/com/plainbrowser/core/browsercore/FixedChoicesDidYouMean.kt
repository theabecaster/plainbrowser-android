package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.milliseconds

// A typed address whose site can't be found (owner, 2026-12-07: "fix it, we just can't open"). docs/decisions.md, "An address that can't
// be found: correct, suggest or search".

/**
 * Endings people mistype for `.com`, `.org`, `.net` and `.edu`, with the one they meant. None of them is a real top-level domain, so such
 * a host can't exist; the fix keeps every other label as typed, and Plain goes there straight, as Safari and Chrome do.
 */
val FixedChoices.mistypedEndings get() = mistypedEndingsValue
private val mistypedEndingsValue = mapOf(
    // .com: a key beside one of its letters, two letters swapped, one doubled or one extra.
    "clm" to "com", "con" to "com", "cpm" to "com", "xom" to "com", "vom" to "com", "cim" to "com",
    "cmo" to "com", "ocm" to "com", "comm" to "com", "coom" to "com", "ccom" to "com", "comn" to "com",
    "conm" to "com", "cokm" to "com", "coim" to "com",
    // .org
    "ogr" to "org", "rog" to "org", "prg" to "org", "irg" to "org", "otg" to "org", "orh" to "org",
    "orgg" to "org", "oorg" to "org", "or" to "org",
    // .net
    "nte" to "net", "ent" to "net", "ner" to "net", "nwt" to "net", "nrt" to "net", "nett" to "net",
    "neet" to "net",
    // .edu
    "eud" to "edu", "edy" to "edu", "deu" to "edu",
)

/**
 * Real endings that are often `.com` cut short or mistyped: Colombia's `.co`, Cameroon's `.cm`, Oman's `.om`, Niger's `.ne`. A name under
 * one of them can exist, so a fix to `.com` is only offered on the "Did you mean" page, never taken by itself.
 */
val FixedChoices.maybeMistypedEndings get() = maybeMistypedEndingsValue
private val maybeMistypedEndingsValue = mapOf("co" to "com", "cm" to "com", "om" to "com", "ne" to "net")

/**
 * Big sites people type by name. A host one key away from one of them (`gogle.com`) is offered on the "Did you mean" page, never opened by
 * itself: Plain never decides alone that a typed name meant another. Short names (`x.com`) are left out: one key from them is too many
 * other names.
 */
val FixedChoices.wellKnownSites get() = wellKnownSitesValue
private val wellKnownSitesValue = listOf(
    "google.com", "youtube.com", "facebook.com", "instagram.com", "wikipedia.org", "amazon.com", "apple.com", "icloud.com", "twitter.com",
    "reddit.com", "netflix.com", "linkedin.com", "microsoft.com", "github.com", "yahoo.com", "duckduckgo.com", "whatsapp.com", "tiktok.com",
    "pinterest.com", "ebay.com", "nytimes.com", "theguardian.com", "twitch.tv", "spotify.com", "paypal.com", "dropbox.com", "outlook.com",
    "office.com", "imdb.com", "etsy.com", "walmart.com", "target.com", "stackoverflow.com", "medium.com", "quora.com", "craigslist.org",
    "weather.com", "booking.com", "airbnb.com", "openai.com", "chatgpt.com", "mozilla.org", "espn.com", "bbc.co.uk", "bbc.com", "cnn.com",
    "discord.com", "notion.so", "figma.com", "shopify.com", "wordpress.com", "tumblr.com", "vimeo.com", "zillow.com",
)

/**
 * A name is compared with visited and well-known sites only from this length (the host without `www.` and its ending: `ebay` in
 * `ebay.com`): one key from a three-letter name (`bbc`, `cnn`) is another real name as often as a typo.
 */
val FixedChoices.correctionMinimumLength get() = 4

/**
 * Generic endings of the public internet that a typed name may be corrected under or searched for (with every two-letter country ending).
 * A name under any other ending may be a private network's own (`build.team`): it keeps the error page and never goes to the search
 * engine.
 */
val FixedChoices.publicEndings get() = publicEndingsValue
private val publicEndingsValue = setOf(
    "com", "org", "net", "edu", "gov", "mil", "int", "info", "biz", "name", "pro", "app", "dev", "page", "xyz", "online", "site", "store",
    "shop", "tech", "blog", "news", "cloud", "design", "art", "games", "media", "live", "life", "world", "today", "space", "website",
    "agency", "studio", "digital", "email", "social", "club", "fun", "wiki", "link", "one", "top", "nyc", "london", "berlin", "paris",
    "tokyo", "travel", "museum", "aero", "coop", "jobs", "mobi", "tel", "asia", "cat", "post", "google", "apple", "amazon", "microsoft",
    "gay", "bank", "insurance", "health", "law", "music", "film", "photo", "photography", "codes", "software", "systems", "network",
    "education", "academy", "school", "university", "church", "city", "community", "company", "group", "inc", "llc", "ltd", "solutions",
    "services", "support",
)

/**
 * Endings for names on the person's own network (a printer, a NAS, a Tailscale machine) or reserved for tests. A name like these that
 * can't be found is never corrected or sent to the search engine: it is private, and a search can't find it either. The error page says
 * so.
 */
val FixedChoices.privateNameEndings get() = privateNameEndingsValue
private val privateNameEndingsValue = listOf(
    "local", "localhost", "localdomain", "internal", "intranet", "corp", "lan", "home", "home.arpa", "arpa", "test", "example", "invalid",
    "onion", "ts.net",
)

/**
 * How long the check of the suggested names may take (one lookup each, in parallel, off the main thread). A name that resolves answers in
 * tens of milliseconds, a cached one at once; past this Plain treats it as not there and moves on, so the page is never stuck waiting.
 */
val FixedChoices.correctionLookupTimeout get() = 1500.milliseconds

/** At most this many sites on the "Did you mean" page, so it stays a short choice. */
val FixedChoices.didYouMeanMaxSuggestions get() = 3

/**
 * The visited sites a typed name is compared with: the most used pages in history, read in one bounded query (the frecency index), plus
 * every favorite. The few thousand comparisons take well under a millisecond, off the main thread.
 */
val FixedChoices.correctionHistoryPages get() = 3000
