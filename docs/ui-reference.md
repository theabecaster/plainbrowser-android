# Interface rules: where they are today

Android has no rules of its own on this page yet. The rules are these, in this order:

1. **The pinned iOS app** (the commit in `contract.lock`): its `docs/ui-reference.md` (settings, menus, chrome, wording) and `docs/ui-motion.md` (glyphs, motion, transitions).
   They are in the [iPhone repo](https://github.com/theabecaster/plainbrowser) at that commit, and copied to `contract/docs/`.
2. **Where Android differs:** `decisions.md`.

Android decides only its own system parts: system Back, share sheet, permissions, notifications, keyboard. Every other difference needs a decision with its reason.
When the plan's words and the pinned code differ, the code wins and the plan is fixed (`porting.md`).

Settled rules move to this page as their screens are built.
