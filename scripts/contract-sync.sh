#!/bin/zsh
# Makes contract/ and contract.lock again from the iOS repo at one commit, and prints what changed (docs/plan/01, 2.9).
#   scripts/contract-sync.sh [<iOS commit>]   default: the commit in contract.lock
#   scripts/contract-sync.sh --clean          removes the export in .ios-ref/. Do this when your lane is done with it
# The path of the iOS checkout is PLAIN_IOS_REPO, from the environment or scripts/local.env (this checkout's, then the main
# one's). It is only read, at the commit: its working tree does not matter.
set -euo pipefail
cd ${0:A:h:h}
if [[ $# -gt 1 || ${1:-} == (-h|--help) ]]; then sed -n '2,6p' $0 | sed 's/^# \{0,1\}//' >&2; exit 2; fi
[[ ${1:-} == --clean ]] && exec python3 tools/contract/contract.py clean
main=$(git rev-parse --path-format=absolute --git-common-dir) main=${main:h}
ios=${PLAIN_IOS_REPO:-}
for file in scripts/local.env $main/scripts/local.env; do
  [[ -z $ios && -f $file ]] && ios=$(source $file; print -r -- ${PLAIN_IOS_REPO:-})
done
[[ -n $ios && -d $ios ]] || { echo "contract-sync: set PLAIN_IOS_REPO in scripts/local.env (scripts/local.env.example)" >&2; exit 2 }
exec python3 tools/contract/contract.py sync --ios $ios "$@"
