#!/bin/zsh
# One fault at a time in PageSizeMoment.kt; `PageSizeMomentTests` must see each. In a build job, from the repository's root. The file is put back however this ends.
set -uo pipefail
file=core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/PageSizeMoment.kt
keep=$(mktemp); cp $file $keep
trap 'cp $keep $file; rm $keep' EXIT
trap 'exit 143' TERM INT HUP
missed=0
try() {
  cp $keep $file; perl -0pi -e "$2" $file
  cmp -s $keep $file && { echo "NOT MADE $1"; missed=1; return }
  ./gradlew --no-daemon --max-workers=4 --console=plain :core:browser-core:test --tests '*PageSizeMomentTests*' > build/red-moment.txt 2>&1 && { echo "NOT SEEN $1"; missed=1; return }
  local first=$(grep -m1 '^PageSizeMomentTests > .* FAILED$' build/red-moment.txt)
  [[ -n $first ]] && echo "seen: $1: $first" || { echo "NOT RUN $1: $(grep -m1 '^e: ' build/red-moment.txt)"; missed=1 }
}
mkdir -p build
try "told as the snap starts" 's/coming = to\n/inset.barHeading(to)\n/'
try "going away does not wait" 's/coming\?\.let\(inset::barHeading\)/coming?.let(inset::barRested)/'
try "a turn keeps what waited" 's/(fun barHeading.*?\n)        inset\.barMoved\(\)\n        coming = .*?\n/$1        if (to < inset.rest) coming = to\n/s'
try "a caught bar still brings the size" 's/(fun barCaught\(\) \{\n)        coming = null\n/$1/'
try "a caught bar keeps what waits for the page" 's/(fun barCaught\(\) \{\n        coming = null\n)        inset\.barMoved\(\)\n/$1/'
try "a page past its edge does not wait" 's/apply\(page\)$/apply(page.copy(offset = page.offset.coerceIn(page.top, page.bottom)))/mg'
try "no rise" 's/if \(!page\.isTracking\) return Step\.SizeAndRise/if (!page.isTracking) return Step.Size/'
try "a rise from anywhere" 's/ \|\| page\.offset < page\.bottom - 1//'
try "a rise for the pill" 's/inset\.rest != ChromeRest\.Expanded \|\| //'
try "a rise under the finger" 's/!page\.isTracking/true/'
try "a rise wherever the finger went" 's/return offset >= from - 1/return true/'
try "a rise twice" 's/(\?: return false\n)        riseFrom = null\n/$1/'
try "a new finger keeps the rise" 's/(fun fingerCame\(\) \{\n)        riseFrom = null\n/$1/'
try "one frame" 's/FRAMES = 2/FRAMES = 1/'
try "three frames" 's/FRAMES = 2/FRAMES = 3/'
exit $missed
