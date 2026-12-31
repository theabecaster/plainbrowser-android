#!/bin/zsh
# One fault at a time in Bars.kt; `BarsTest` must see each. In a build job, from the repository's root.
set -uo pipefail
file=spikes/engine/seam/src/main/kotlin/Bars.kt
keep=$(mktemp); cp $file $keep
missed=0
run() { ./gradlew -p spikes/engine -Pspike.blocker=off --no-daemon --max-workers=4 --console=plain :seam:testDebugUnitTest --tests '*BarsTest*' > build/red-bars.txt 2>&1 }
try() {
  cp $keep $file; perl -0pi -e "$2" $file
  cmp -s $keep $file && { echo "NOT MADE $1"; missed=1; return }
  run && { echo "NOT SEEN $1"; missed=1; return }
  # A build that breaks proves nothing: a test of ours has to name the fault.
  local failed=$(grep -c '^BarsTest > .* FAILED$' build/red-bars.txt)
  (( failed )) && echo "seen: $1: $failed, first $(grep -m1 '^BarsTest > .* FAILED$' build/red-bars.txt)" || { echo "NOT RUN $1: $(grep -m1 '^e: ' build/red-bars.txt)"; missed=1 }
}
mkdir -p build
run || { echo "the tests fail without a fault"; tail -30 build/red-bars.txt; rm $keep; exit 1 }
try "a size for each frame" 's/if \(bars\.isResting\)/if (true)/'
try "it shrinks under a bar that comes back" 's/ +height >= free - open -> height\n//'
try "the pill is passed over" 's/growth == Growth\.NextRest && //'
try "the strip under the pill is left empty" 's/ && bars\.bottom >= room\.bottomPill//'
try "no snap at the end" 's/room\.travel - given <= ALMOST/room.travel - given <= 0/'
try "no slop" 's/up - slop\)/up)/'
try "a wrong speed is kept" 's/if \(\(to - from\) \* speed > 0\) speed else 0f/speed/'
try "past its end" 's/ \|\| \(place - to\) \* away < 0//'
try "the size of where the bar is" 's/room\.height - bars\.restTop - bars\.restBottom/free/'
try "a caught bar takes the rest back" 's/free - open -> height/free -> height/'
try "the open pixel is kept for good" 's/open = maxOf\(0, free - height\)/open = 1/'
try "a spring that runs through its end is at rest" 's/return turn <= 0 \|\| .*/return true/'
try "a pixel off is no matter" 's/if \(abs\(away\) >= by\) return false\n//'
try "the rest at the exact end" 's/return isOver\(after\) \|\| .*/return isOver(after)/'
try "always within one pixel" 's/staysWithin\(by, place,/staysWithin(1f, place,/'
try "a quick finger waits as long" 's/ \|\| speed >= 0\.3f && pulled >= 8//'
try "caught on the way, the page grows" 's/open = maxOf\(0, free - height\)/open = minOf(1, maxOf(0, free - height))/'
cp $keep $file; rm $keep
exit $missed
