# How a feature is ported

Android has the same look, feel and performance as the iPhone app, and all its features. Tests come first where that helps.
This file is the method. `workflow.md` has the roles and the merge, `testing.md` the commands, `development.md` the tooling. "Plan 01, 4.2" and the like point to a working paper that is not published
(`architecture.md`, "The plan").

## The rule

**The pinned iPhone app is the judge, not the plan and not the agent's memory.** The plan says what to build and where. When its words and the pinned
code differ, the code wins and the plan is fixed.

The pin makes comparisons repeatable. iOS `dev` stays the source of truth (`AGENTS.md`): when the pin moves, the report of `contract-sync.sh` names what changed, and every
parity row it touches is open again.

A few rules of Messages' queue and of groups are Android's own or newer than the pin (`decisions.md`, "The server's rows and the commits of members" and
"What people send"). When the pin moves, compare `QueueDrain`, `ServerRows`, `StoreChains` and `FormerMemberTests` with what the iPhone does then.

## The loop, one small step at a time

1. **Read** the pinned Swift, its tests, and the plan rows of the inventory IDs. Write down the cases, with the edge cases and the error cases.
2. **Red.** Bring the tests over before the code: the shared cases first (`contract/`), then the iOS unit tests in Kotlin, then the UI test. Who writes a
   case and which side checks it is in its row of plan 01, 4.2; some start in Kotlin, and Android-only rules have no Swift case. Run them, see them fail for the right reason, and commit them alone.
3. **Green.** Write native Kotlin until they pass. Port the behavior, not the lines: coroutines, Views and Compose used the way Android uses them.
4. **Clean up,** with the tests green, then **compare** with the iPhone app (below).
5. **Review** by Codex: code and performance, and for anything visible also design. Both get the pinned Swift or the iPhone captures next to the diff.
6. **After every fix** the touched checks and captures run again. Proof belongs to the revision that is merged, never to an earlier one.

Order: from the bottom up. A module starts when the modules it needs are green. Steps stay small enough to review in one sitting.

## Which check proves what

| Part | Test first? | The judge |
|---|---|---|
| Rules, parsing, search, storage, crypto, protocol, sync | **Yes, always** | The shared cases of plan 01, 4.2, in the direction its row names. The gates there for real accounts and media stay shut until their rows pass |
| State: which control shows when, what Back does | **Yes** | The ported iOS tests and `state-rules.md` |
| Screens | The UI test for behavior first. The look is compared, not guessed | iPhone and Android captures of the same state side by side: light, dark, large text, Spanish; and the touched rows of the screen matrix, tablet and fold included. The design review lists each difference and the plan row that allows it |
| Motion | Curves and durations as numbers first, sampled from the Swift | The spring traces of plan 01, 4.2 at 60 and 120 Hz within their stated tolerance, with a new target and a new speed in mid-flight; the idle check, so every animation ends; and films side by side, frame by frame. A still picture never proves motion |
| Haptics, sound, the feel under the finger | No test can decide it | A real phone, and in the end the owner |
| Speed | The trace section comes with the feature | `perf-ab.sh perf-baseline` (plan 01, 2.13): always against the fixed tag, never only against the last merge, so small losses cannot add up. The device gate once per release. Worse or inconclusive is logged and fixed after, and does not hold a build |
| Engine quirks, vendor quirks, unknown APIs | **No.** A short spike first, then the test that keeps what it found | The spike's record |

**Same look and feel** means the same layout, palette, type sizes, spacing, icons, wording, order, motion and response. It differs only where Android itself
decides (system Back, share sheet, permissions, notifications, keyboard) or where a plan row says "adapted" with its reason.

## Keeping the tests honest

- **The one who writes the code does not weaken its tests.** `contract/` is never edited by hand; a hash check guards it. A changed or removed ported test is named in the
  hand-back with its reason and the Swift line, and Codex looks at exactly that.
- **Some cases stay hidden, where a generator with a seed exists.** The lead makes a second set with another seed, outside the repository, and runs it through the queue at the merge. A failure
  is a fault like any other: find the cause, then fix the code and add the case. Fixed files and complete tables have no second set.
- **Test the refusals.** Broken input, no network, a full disk, a killed process, a wrong key. Ports usually fail here first.
- No answer in code that only a test's input explains. No skipped test counts as passed. A crash is never flaky.
- **A test that cannot fail is not a test.** For each risky rule, break the code once on purpose and see the test go red.
- "Done" comes with the command, its result line and the revision, and with no blocking finding left in either review.

## Working fast without losing quality

- One lane, one step, one worktree. Lanes run side by side only where they share no files.
- Every fix round runs only the touched suites. The full set runs once, on the release branch.
- Two failed attempts at the same fault: stop, read the pinned Swift again, and start from a fresh brief. Not a third patch.
- Parity is counted, never felt: each inventory ID is open, built, or proven (`docs/parity/`). **Proven needs every case that applies to it:** each passes, or has a difference the plan
  or the owner accepted. One passing test proves one case. A case marked `todo` or `waits` keeps its ID open.

## Where this comes from (read 2026-12-27)

- [Shopify's native rebuild](https://shopify.engineering/shopify-app-rebuild): "a live reference beats a written spec"; their written specs "went out of date almost
  immediately"; small checkpoints instead of large changes, each checked against the original app.
- [Anthropic's C compiler](https://www.anthropic.com/engineering/building-c-compiler): a known-good compiler as the judge let agents work side by side; new features
  "frequently broke existing functionality" until every change was checked.
- [SpecBench](https://arxiv.org/html/2605.21384v1): agents can pass every visible test and still be wrong; the gap to hidden tests was largest in error handling.
- [Android to iOS with agents, a pilot study](https://arxiv.org/html/2507.16037v1): bottom up by dependency; without a building project and people's work the result did not run.
- None of them measured tests-first against tests-later for a port like this one. That part is our own judgment, built on the points above.
