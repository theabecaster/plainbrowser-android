#!/bin/zsh
# What of the secrets of Messages opens on a locked phone, and after a restart before the first unlock (docs/plan/05, 2.3). It sets a screen lock, restarts the
# emulator that scripts/avd-set.sh --run has started, and takes the lock away again.
#   scripts/locked-secrets-emulator.sh <test APK of :platform:android>
set -uo pipefail
: ${ANDROID_SERIAL:?run it through scripts/avd-set.sh --run} ${ANDROID_HOME:?}
apk=${1:?the test APK of :platform:android}
[[ $ANDROID_SERIAL == emulator-* ]] || { print -u2 "refused: this is no emulator"; exit 2 }
adb() { $ANDROID_HOME/platform-tools/adb -s $ANDROID_SERIAL "$@" }
package=com.plainbrowser.platform.android.test
bad=0
part() {
  local output
  adb logcat -c </dev/null
  output=$(perl -e 'alarm shift; exec @ARGV' 60 $ANDROID_HOME/platform-tools/adb -s $ANDROID_SERIAL shell am instrument -w -r -e class com.plainbrowser.platform.android.SecretsAcrossARestartTests#$1 -e part $1 $package/androidx.test.runner.AndroidJUnitRunner </dev/null 2>&1)
  # 0: it passed. A test that was left out says -4, and the summary calls that OK too.
  if [[ $output == *'INSTRUMENTATION_STATUS_CODE: 0'* && $output == *'OK (1 test)'* ]]; then print "$1: passed"; return; fi
  print -r -- "$1: failed"; print -r -- $output | head -40; adb logcat -d </dev/null | grep -e "$package" -e AndroidRuntime | tail -25; bad=1
}
started() { local end=$(( SECONDS + 90 )); until [[ $(adb shell getprop sys.boot_completed 2>/dev/null </dev/null | tr -d '\r') == 1 ]]; do (( SECONDS < end )) || return 1; sleep 1; done }
adb install -t -r $apk >/dev/null || exit 1
part store
(( bad )) || {
  adb shell reboot </dev/null
  adb wait-for-disconnect
  adb wait-for-device && started || { print "the emulator did not come back"; bad=1 }
  (( bad )) || { print "state of the person's storage: $(adb shell dumpsys user </dev/null | grep -m1 'State:' | tr -d '\r' | xargs)"; part restarted; }
}
# Also after a failure: it takes the screen lock away.
part unlocked
adb uninstall $package >/dev/null
print "API $(adb shell getprop ro.build.version.sdk </dev/null | tr -d '\r')"
exit $bad
