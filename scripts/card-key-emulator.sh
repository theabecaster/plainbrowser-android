#!/bin/zsh
# The cards' key with a real screen lock and Android's own prompt (docs/plan/04, SP-49). It sets a PIN on the emulator that scripts/avd-set.sh --run has started,
# takes it away again, and fails when a lock is left.
#   <kit>/card-key-emulator.sh [rules | many | owner | <one test>]
# <kit> is the folder that scripts/card-key-kit.sh made: it says which commit is tested, and nothing else is run.
# owner: the same question for the private tabs, alone. rules: the key and the prompt. many: 40 questions that are cancelled, then a yes, which takes a minute or two. Without a part it runs both.
set -uo pipefail
: ${ANDROID_SERIAL:?run it through scripts/avd-set.sh --run} ${ANDROID_HOME:?}
[[ $ANDROID_SERIAL == emulator-* ]] || { print -u2 "refused: this is no emulator"; exit 2 }
cd ${0:A:h}
[[ -f sums ]] && grep -q '^commit [0-9a-f]\{40\}$' source 2>/dev/null && shasum -a 256 -c sums || { print -u2 "refused: this folder is no whole kit of scripts/card-key-kit.sh"; exit 2 }
cat source
adb() { $ANDROID_HOME/platform-tools/adb -s $ANDROID_SERIAL "$@" </dev/null }
package=com.plainbrowser.platform.android.test
part=${1:-both}
cards=com.plainbrowser.platform.android.CardKeyOnTheEmulatorTests
many=$cards#manyQuestionsThatAreCancelledLeaveRoomForAYes
lock() { adb shell dumpsys lock_settings | tr -d '\r' | grep -m1 -i 'CredentialType' | xargs }
# Also when the tests die or the job is ended: the next one on this emulator must find no lock.
put_back() {
  local code=$?
  trap - EXIT INT TERM HUP
  adb shell locksettings clear --old 1111 >/dev/null 2>&1
  adb uninstall $package >/dev/null 2>&1
  local left=$(lock)
  print "screen lock at the end: ${left:-unknown}"
  [[ ${left:l} == *none* ]] || { print "a screen lock is left on this emulator, or nobody can say"; code=1 }
  exit $code
}
trap put_back EXIT; trap 'exit 143' INT TERM HUP
print "screen lock before: $(lock)"
adb install -t -r tests.apk >/dev/null || exit 1
adb logcat -c
# <how many must pass> <arguments of am instrument...>
run() {
  local tests=$1 output passed
  shift
  output=$(perl -e 'alarm shift; exec @ARGV' 200 $ANDROID_HOME/platform-tools/adb -s $ANDROID_SERIAL shell am instrument -w -r "$@" -e lockPhone yes $package/androidx.test.runner.AndroidJUnitRunner </dev/null 2>&1)
  passed=$(print -r -- $output | grep -c 'INSTRUMENTATION_STATUS_CODE: 0')
  print "API $(adb shell getprop ro.build.version.sdk | tr -d '\r'): $passed of $tests passed"
  # A test that was left out says -4, and the summary calls that OK too.
  [[ $passed == $tests && $output == *"OK ($tests test"* ]] || { print -r -- $output | grep -vE 'STATUS: (class|current|id|numtests|stream)' | head -60; return 1 }
}
code=0
[[ $part != (rules|both) ]] || run 11 -e class $cards,com.plainbrowser.platform.android.SystemCardPromptTests -e notClass $many || code=1
[[ $part != (many|both) ]] || run 1 -e class $many || code=1
owner=com.plainbrowser.platform.android.OwnerCheckOnTheEmulatorTests
# The wrong PINs last and alone: Android takes no PIN for a while after them.
[[ $part != owner ]] || run 5 -e class $owner -e notClass $owner#wrongPinsNeverOpen || code=1
[[ $part != owner ]] || run 1 -e class $owner#wrongPinsNeverOpen || code=1
[[ $part == (rules|many|owner|both) ]] || run 1 -e class $cards#$part || code=1
adb logcat -d | grep -oE '(SP-49|OWNER) .*'
exit $code
