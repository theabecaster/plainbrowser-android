# Which control shows when: where the rules are today

Every control earns its place in the current state. The page itself is the iPhone's. The rules are:

1. **The pinned iOS app** (the commit in `contract.lock`): its `docs/state-rules.md`, with `BrowserCore/ControlRules.swift` and `ControlRulesTests`.
   The page is in the [iPhone repo](https://github.com/theabecaster/plainbrowser) at that commit, and copied to `contract/docs/state-rules.md`.
2. **Where Android differs:** `decisions.md`, and `BackRules` for system Back.

In code, `ControlRules`, `GalleryRules` and `BackRules` are pure functions in `:core:browser-core`, with `IntroRules`, `DarkPagesRules.kt`,
`PrivateLockRules` and `KeyShortcuts.kt` beside them. They hold no state. The view describes the state (`ChromeState`, `GalleryState`, `BackState`) and applies the answer; it
decides nothing itself. A change of a rule starts with its test. `scripts/control-rules-mutants.py` breaks each rule in a copy and names every one that no test notices.

Where the answers differ from the iPhone's, and why: `decisions.md`, "Control rules (C1.3)".
