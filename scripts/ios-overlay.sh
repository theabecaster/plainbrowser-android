#!/bin/zsh
# Runs our export tests inside the private copy of the pinned iOS tree in .ios-ref/ (docs/plan/01, 2.9). A job of the queue:
#   PLAIN_REMOTE_KIND=build ~/.claude/scripts/plain-remote.zsh local android-<worktree> 'scripts/ios-overlay.sh mac'
#   scripts/ios-overlay.sh mac [<iOS commit>]      plain Swift, on macOS; no simulator
#   scripts/ios-overlay.sh compile-mac [<iOS commit>] builds what the first one needs, as a small job before it
#   scripts/ios-overlay.sh compile [<iOS commit>]  builds what the next one needs; no simulator
#   scripts/ios-overlay.sh simulator [<iOS commit>] what needs UIKit or WebKit. A simulator job: leave PLAIN_REMOTE_KIND out
#   scripts/ios-overlay.sh pages [<iOS commit>]    the pages of the iOS UI tests' server; no simulator
#   scripts/ios-overlay.sh import [--from <folder>] the pinned Swift opens what Kotlin wrote in contract-android/
#   scripts/ios-overlay.sh server [<iOS commit>]   what the pinned Go server decides; it makes a Postgres of its own
#   scripts/ios-overlay.sh agree [made]            the pinned Go server agrees with contract/vectors/ (or with what `mac` just made)
#   scripts/ios-overlay.sh mutants [<part>/<parts>|list|only "<title>" ...] breaks the pinned rules on purpose; the exported cases must show it
# scripts/contract-sync.sh goes before it (it makes the copy) and after it (it takes the files into contract/).
set -euo pipefail
cd ${0:A:h:h}
export PYTHONDONTWRITEBYTECODE=1
if [[ ${1:-} == mutants ]]; then exec python3 tools/contract/mutants.py "${@:2}"; fi
exec python3 tools/contract/overlay.py "$@"
