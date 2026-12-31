#!/bin/zsh
# Installs a test APK on the emulator that scripts/avd-set.sh --run has started, runs its tests and takes it off again.
# Needs neither Gradle nor the NDK, so the APK may come from another Mac (docs/development.md, "Tests on an emulator").
#   scripts/apk-tests.sh <apk> [<extra arguments of am instrument>...]
# Prints the failures and the count. Fails unless every test passed and at least one ran.
set -uo pipefail
[[ $# -ge 1 && -f $1 ]] || { sed -n '2,6p' $0 | sed 's/^# \{0,1\}//' >&2; exit 2 }
: ${ANDROID_SERIAL:?run it through scripts/avd-set.sh --run} ${ANDROID_HOME:?}
adb=$ANDROID_HOME/platform-tools/adb apk=$1; shift
package=$($ANDROID_HOME/build-tools/36.0.0/aapt2 dump packagename $apk) && [[ $package == *.test ]] || { print -u2 "apk-tests: $apk is no test APK"; exit 1 }
$adb -s $ANDROID_SERIAL install -t -r $apk >/dev/null || exit 1
output=$($adb -s $ANDROID_SERIAL shell am instrument -w $@ $package/androidx.test.runner.AndroidJUnitRunner 2>&1)
$adb -s $ANDROID_SERIAL uninstall $package >/dev/null
print "API $($adb -s $ANDROID_SERIAL shell getprop ro.build.version.sdk | tr -d '\r')"
if [[ $output == *$'\n''OK ('[1-9]* ]]; then print -r -- ${${(M)${(f)output}:#OK \(*}}; exit 0; fi
print -r -- $output | grep -v '^\s*at \(org.junit\|java\|androidx.test\|android\|kotlin\)' | head -200
print -u2 "apk-tests: failed"
exit 1
