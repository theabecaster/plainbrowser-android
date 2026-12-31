#!/bin/zsh
# One fault at a time in ToldLate.kt; `ToldLateTest` must see each. In a build job, from the repository's root. The file is put back however this ends.
set -uo pipefail
file=spikes/engine/seam/src/main/kotlin/ToldLate.kt
keep=$(mktemp); cp $file $keep
trap 'cp $keep $file; rm $keep' EXIT
trap 'exit 143' TERM INT HUP
missed=0
try() {
  cp $keep $file; perl -0pi -e "$2" $file
  cmp -s $keep $file && { echo "NOT MADE $1"; missed=1; return }
  ./gradlew -p spikes/engine -Pspike.blocker=off --no-daemon --max-workers=4 --console=plain :seam:testDebugUnitTest --tests '*ToldLateTest*' > build/red-told.txt 2>&1 && { echo "NOT SEEN $1"; missed=1; return }
  local first=$(grep -m1 '^ToldLateTest > .* FAILED$' build/red-told.txt)
  [[ -n $first ]] && echo "seen: $1: $first" || { echo "NOT RUN $1: $(grep -m1 '^e: ' build/red-told.txt)"; missed=1 }
}
mkdir -p build
try "told at once" 's/waiting\.size > frames/true/'
try "the last motion comes back" 's/        waiting\.clear\(\)\n//'
try "nothing after the rest" 's/waiting\.removeFirstOrNull\(\)\?\.let\(room::place\)/null/'
exit $missed
