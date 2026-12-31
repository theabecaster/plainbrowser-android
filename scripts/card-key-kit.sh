#!/bin/zsh
# Builds what scripts/card-key-emulator.sh runs: the test APK of :platform:android from the last commit, and which source it is.
#   scripts/card-key-kit.sh <new folder> [<file> <a text in it> <what stands there instead>]
# With a file it is a red build: that one place is broken. Every build is made in a copy, so no break ever stands in the tree, and a tree with changes that are
# not committed is refused. Runs in the job queue.
set -uo pipefail
cd ${0:A:h:h}
[[ $# == 1 || $# == 4 ]] || { sed -n '3,5p' ${0:A} >&2; exit 2 }
kit=${1:a}
[[ -z $(git status --porcelain) ]] || { print -u2 "card-key-kit: this tree has changes that are not committed"; git status --short >&2; exit 2 }
mkdir $kit || exit 2
commit=$(git rev-parse HEAD) || exit 2
copy=$(mktemp -d) || exit 2
trap 'rm -r -- "$copy"' EXIT
trap 'exit 143' INT TERM HUP
git archive $commit | tar -x -C $copy || exit 2
vault=platform/android/src/main/kotlin/com/plainbrowser/platform/android/KeystoreCards.kt
broken=nothing
if [[ $# == 4 ]]; then
  python3 - $copy/$2 $3 $4 <<'P' || exit 2
import pathlib, sys
file, old, new = pathlib.Path(sys.argv[1]), *sys.argv[2:]
text = file.read_text()
if text.count(old) != 1:
    sys.exit("card-key-kit: that text does not stand there once")
file.write_text(text.replace(old, new))
P
  broken="$2: $3 -> $4"
fi
(cd $copy && ./gradlew --console=plain -q --no-watch-fs :platform:android:assembleDebugAndroidTest) || exit 1
cp $copy/platform/android/build/outputs/apk/androidTest/debug/android-debug-androidTest.apk $kit/tests.apk || exit 1
cp $copy/scripts/card-key-emulator.sh $kit/ || exit 1
print -r -- "commit $commit
KeystoreCards.kt $(shasum -a 256 < $copy/$vault | cut -d' ' -f1)
broken: $broken" > $kit/source
cd $kit && shasum -a 256 tests.apk card-key-emulator.sh source > sums && cat source
