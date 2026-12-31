#!/bin/zsh -f
# Builds the two apps that the screen matrix needs, on the test Mac, into build/matrix-apps (scripts/matrix.sh). What an earlier run shot goes.
set -eu
cd ${0:A:h:h:h}
[[ ! -d build/matrix-shots ]] || rm -r -- build/matrix-shots
[[ ! -d build/matrix-apps ]] || rm -r -- build/matrix-apps
./gradlew --no-daemon --console=plain --no-watch-fs :app:assembleDevFullDebug :uitests:assembleDevFullDebug
mkdir -p build/matrix-apps
apps=(app/build/outputs/apk/devFull/debug/*.apk(N)) tests=(uitests/build/outputs/apk/devFull/debug/*.apk(N))
(( $#apps == 1 && $#tests == 1 )) || { print "matrix: one APK of each expected: $apps $tests"; exit 1 }
cp $apps build/matrix-apps/app.apk
cp $tests build/matrix-apps/uitests.apk
