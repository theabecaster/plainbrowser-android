#!/bin/zsh
# The lints around contract/ and the job queue: a part of scripts/check.sh --lint. Python and shell only, no Gradle, no iOS repo.
# All parts run at the same time; each prints its own lines, in this order.
set -uo pipefail
cd ${0:A:h:h}
export PYTHONDONTWRITEBYTECODE=1
parts=(
  "scripts/lib/slot-lines.zsh"
  "scripts/lib/merge-leftovers.zsh"
  "python3 tools/contract/contract.py lint"
  "python3 tools/parity/signposts.py check"
  "python3 tools/parity/fixed-choices.py check"
  "python3 tools/parity/palette.py check"
  "python3 tools/parity/motion.py check"
  "python3 tools/parity/ui-tests.py check"
  "python3 tools/strings/strings.py check"
  "python3 tools/help/help.py check"
  "python3 tools/web-scripts/web-scripts.py check"
  "python3 tools/blocklists/snapshot.py check"
  "python3 tools/blocklists/crates.py check"
  "python3 tools/licences/licences.py check"
  "python3 scripts/lib/select_tests.py --lint"
  "python3 scripts/lib/layout_bans.py"
  "python3 scripts/lib/test_sleeps.py"
  "python3 scripts/lib/profile_drives.py ."
  "python3 scripts/lib/play_lint.py"
  "python3 scripts/lib/play_rules.py notes"
)
for test in tools/tests/test_*.py; do parts+=("python3 $test"); done
out=$(mktemp -d) || exit 1
trap 'rm -r -- "$out"' EXIT
pids=()
for i in {1..$#parts}; do ${=parts[i]} >$out/$i 2>&1 & pids+=($!); done
bad=0
for i in {1..$#parts}; do
  if wait $pids[i]; then
    # A test that was left out says so: the plan is not published (scripts/lib/papers.py).
    left=$(sed -nE 's/^OK \((.*)\)$/, \1/p' $out/$i)
    [[ $parts[i] == */test_* ]] && print "tests: ${parts[i]##*/} passed$left" || cat $out/$i
  else
    bad=1
    cat $out/$i >&2
    print -u2 "lint-contract: failed: $parts[i]"
  fi
done
exit $bad
