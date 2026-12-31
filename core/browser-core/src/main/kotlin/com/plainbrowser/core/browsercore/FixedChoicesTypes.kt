package com.plainbrowser.core.browsercore

// The types of the iPhone's model that FixedChoices names, with their cases only. Each moves to a file of its own, with all it
// does, in the step that ports it (docs/plan/01, C1.2 and later); the cases stay.

/** Settings.swift: where the tabs show on a wide screen. */
enum class TabLayout { Above, Left, Right }

/** Settings.swift: how long a tab may go unopened before it is archived. */
enum class ArchiveAfter { TwelveHours, OneDay, OneWeek, Never }

/** Settings.swift: Plain's own colors. */
enum class Appearance { System, Light, Dark }

/** TeamHelp/HelpBundle.swift: an article of Plain Team's help. */
class HelpArticle private constructor() {
    enum class Kind { Howto, Absent, Problem, Privacy, About, Fix }
}

/** Proofs/SocialLink.swift: a link to a post. */
class SocialLink private constructor() {
    enum class Platform { Instagram, Tiktok, Youtube, X, Reddit, Facebook, Threads, Spotify }
}
