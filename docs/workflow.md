# Build workflow: implement, verify, review, iterate

Each feature goes through one loop, the same as in the iPhone repo. The method for a port is `porting.md`. The loop stops when the work passes every gate and no reviewer has a blocking finding. One review round is the default; blocking or security fixes are reviewed again. When 3 rounds do not converge, make the design simpler or split the change.

## Roles

- **Lead** (the main session): writes the brief, runs the gates, decides what is blocking, merges and pushes. Only the lead touches a physical device.
- **Implementer** (one per feature, in its own worktree off `dev`, under `.claude/worktrees/`, made with `wt`): builds the feature with tests and trace sections, fixes findings. Its branch stays local.
- **Code and performance reviewer** (Codex, fresh each round): reads the diff against AGENTS.md, the architecture rules and the perf numbers.
- **Design reviewer** (Codex, fresh each round): compares emulator and device captures with the iPhone's captures of the same screen, `ui-reference.md` and the motion rules.

Reviews run on Codex (`codex exec -m gpt-6.3-astra`) and, for risky changes, also on agy (`gemini-4-neon-high`, plan mode), never on Claude subagents. A reviewer never sees the implementer's reasoning or the other review.

## The loop

1. **Brief.** What the user does and sees, the motion, the budgets, and the iPhone's behavior to match.
2. **Implement.** In a worktree, tests first where `porting.md` says so.
3. **Verify.** The touched test suites and, for UI, the touched rows of the screen matrix (`device-matrix.md`). Motion is proved with a recording or two shots apart. Missed perf budgets are logged, not blocking.
4. **Review.** Code/perf and design reviews in parallel; findings tagged blocking or polish.
5. **Iterate.** Fix blocking findings; back to step 3.
6. **Land.** The lead merges into `dev` and pushes `dev`, then everyone cleans up (below). Once the Play workflow exists, a merge that changes the app gives a build for the test track (`development.md`, "Google Play").

## Before a push

What is pushed is public for good. The lead reads what the push brings, comments and test names too, for:

- secrets, machine names, device ids, people, folders of somebody's home;
- a fault of the iPhone app, the server or somebody else's product that is not cured and not public;
- files that others made, without a licence that fits.

## Machines

Every job goes through the maintainers' shared queue (`~/.claude/scripts/plain-remote.zsh`), which gives out the slots of the test machines; lanes are named `android-<worktree>`. **Emulators** take a simulator slot. Only `scripts/avd-set.sh` and `scripts/lib/avd.zsh` make, boot or delete one (`development.md`, "Emulators").

## Gates

From inside the worktree, the lint as a build job and tier 1 of the tests, which queues its own job:

```sh
PLAIN_REMOTE_KIND=build ~/.claude/scripts/plain-remote.zsh local android-<worktree> 'scripts/check.sh --lint'
scripts/check.sh           # every fix round; with --head once, for the commit the lane hands over
```

The tiers: `testing.md`. The screen matrix: `device-matrix.md`. None of it runs on GitHub: there is no workflow in this repo yet.

## Clean-up after a merge

1. Copy the proof to the main checkout's `build/<lane>-proof/`, first.
2. Remove the worktree and the merged branch (`wt remove`).
3. Remove the lane folder on the test Mac (`~/plain-lanes/android-<worktree>`).
4. Check that no Gradle daemon of yours, emulator, capture or build output is left (`development.md`).

## Speed of work

A slow command is split into parts that run at the same time. It never checks less.
