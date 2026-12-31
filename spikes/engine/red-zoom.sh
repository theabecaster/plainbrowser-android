#!/bin/zsh
# One fault at a time in Zoom.kt; `ZoomTest` must see each. In a build job, from the repository's root.
set -uo pipefail
file=spikes/engine/seam/src/main/kotlin/Zoom.kt
keep=$(mktemp); cp $file $keep
trap 'cp $keep $file; rm $keep' EXIT
trap 'exit 143' TERM INT HUP
missed=0
run() { ./gradlew -p spikes/engine -Pspike.blocker=off --no-daemon --max-workers=4 --console=plain :seam:testDebugUnitTest --tests '*Zoom*' > build/red-zoom.txt 2>&1 }
try() {
  cp $keep $file; perl -0pi -e "$2" $file
  cmp -s $keep $file && { echo "NOT MADE $1"; missed=1; return }
  run && { echo "NOT SEEN $1"; missed=1; return }
  # A build that breaks proves nothing: a test of ours has to name the fault.
  local failed=$(grep -c '^Zoom[A-Za-z]*Test > .* FAILED$' build/red-zoom.txt)
  (( failed )) && echo "seen: $1: $failed, first $(grep -m1 '^Zoom[A-Za-z]*Test > .* FAILED$' build/red-zoom.txt)" || { echo "NOT RUN $1: $(grep -m1 '^e: ' build/red-zoom.txt)"; missed=1 }
}
mkdir -p build
run || { echo "the tests fail without a fault"; tail -30 build/red-zoom.txt; exit 1 }
try "the card's own pixels" 's/height \/ scale\)/height)/'
try "corners as seen, not as cut" 's/radius \/ scale\)/radius)/'
try "corners below nothing" 's/maxOf\(0f, between\(radius, to\.radius\)\)/between(radius, to.radius)/'
try "no bounce at all" 's/damping = 1 - bounce/damping = 1f/'
try "more rows than the view has" 's/minOf\(viewHeight, height \/ scale\)/height \/ scale/'
try "over while it still moves" 's/< 0\.5f\n/< 20f\n/'
try "over at the first crossing" 's/abs\(pixels\) \* most \* exp\(-damping \* stiffness \* after\)/abs(pixels) * abs(1 - at(after))/'
try "no guard for a size of none" 's/    if \(viewWidth <= 0 \|\| width <= 0\) return .*\n//'
try "a plan before the layout" 's/if \(width > 0 && height > 0\) (MovePlan\(.*?\)) else null/$1/'
try "the way back starts at the pane" 's/if \(isBack\) far to whole else whole to far/whole to far/'
exit $missed
