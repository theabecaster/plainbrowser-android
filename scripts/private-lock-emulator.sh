#!/bin/zsh
# The lock of the private tabs in Plain's own window with Android's own question and a real PIN. It sets a PIN on the emulator that scripts/avd-set.sh --run
# has started, takes it away again, and fails when a lock is left.
#
#   scripts/private-lock-emulator.sh <folder>     ANDROID_SERIAL names the emulator
#
# The folder holds app.apk (Plain Dev, debug) and app-test.apk. About two minutes. Exit 1: something is not as it must be. Exit 2: refused.
set -uo pipefail
: ${ANDROID_SERIAL:?run it through scripts/avd-set.sh --run} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the two APKs} app=com.plainbrowser.app.dev wanted=4
[[ $ANDROID_SERIAL == emulator-* ]] || { print -u2 "refused: this is no emulator"; exit 2 }
for file in app app-test; do [[ -f $folder/$file.apk ]] || { print -u2 "refused: no $folder/$file.apk"; exit 2 }; done
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
lock() { on dumpsys lock_settings | tr -d '\r' | grep -m1 -i 'CredentialType' | xargs }
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
for id in $app $app.test; do (( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }; done
[[ ${(L)$(lock)} == *none* ]] || { print -u2 "refused: there is a screen lock already, or nobody can say"; exit 2 }
# Also when the tests die or the job is ended: the next one on this emulator must find no lock.
put_back() {
  local code=$? id left
  trap - EXIT INT TERM HUP
  on locksettings clear --old 1111 >/dev/null 2>&1
  for id in $app $app.test; do adb uninstall $id >/dev/null 2>&1; done
  left=$(lock)
  print "screen lock at the end: ${left:-unknown}"
  [[ ${left:l} == *none* ]] || { print "a screen lock is left on this emulator, or nobody can say"; code=1 }
  exit $code
}
trap put_back EXIT; trap 'exit 143' INT TERM HUP
for file in app app-test; do adb install -t $folder/$file.apk >/dev/null || { print "FAILED: $file.apk was not installed"; exit 1 }; done
output=$(perl $here/lib/limit.pl 4 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w -e lockPhone yes -e class com.plainbrowser.app.PrivateLockWithPinTest $app.test/com.plainbrowser.app.JoiningRunner </dev/null 2>&1 | tr -d '\r')
# A test that was left out says -4, and the summary calls that OK too.
passed=$(print -r -- $output | grep -c '^INSTRUMENTATION_STATUS_CODE: 0$')
print "Android $(on getprop ro.build.version.release | tr -d '\r'): $passed of $wanted passed"
[[ $passed == $wanted && $output == *"OK ($wanted tests"* ]] && exit 0
print "FAILED"
print -r -- $output | grep -E '^INSTRUMENTATION_STATUS: (stack|test)=|PrivateLock.*\.kt:|^Caused by|crashed|^INSTRUMENTATION_FAILED|^Tests run' | cut -c1-600 | uniq
exit 1
