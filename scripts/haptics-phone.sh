#!/bin/zsh
# What Android says of Plain's vibrations, and that no page moves the phone (docs/decisions.md, "Haptics").
#
#   scripts/haptics-phone.sh <folder>     ANDROID_SERIAL names the device, which is awake and unlocked
#
# The folder holds app.apk (Plain Dev, debug) and app-test.apk; with compose-test.apk beside them it also asks what a key and a mouse make felt, and takes the
# time of a process's first haptic, in 20 processes. The phone vibrates. It refuses a device that has one of these apps and takes away what it installed; the
# menu's test turns animations on and back. About half a minute, with the times three. Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the APKs}
app=com.plainbrowser.app.dev parts=com.plainbrowser.ui.designsystemcompose.test
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh
for file in app app-test; do [[ -f $folder/$file.apk ]] || { print -u2 "refused: no $folder/$file.apk"; exit 2 }; done
# Android itself is always in the list: no answer does not mean "not there".
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
for id in $app $app.test $parts; do (( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }; done
phone_awake || exit 2
ours=()
finish() { local id; for id in $ours; do adb uninstall $id >/dev/null || print -u2 "NOT REMOVED: $id"; done }
trap finish EXIT
trap 'exit 130' INT TERM HUP
install() { phone_install $folder/$1 $2 || { print "FAILED: $1 was not installed"; exit 1 }; ours+=($2) }

print "Android $(on getprop ro.build.version.release | tr -d '\r'), API $(on getprop ro.build.version.sdk | tr -d '\r'), $(on dumpsys webviewupdate | tr -d '\r' | sed -n 's/^ *Current WebView package (name, version): /WebView /p')"
print "touch vibration: $(on settings get system haptic_feedback_enabled | tr -d '\r'), battery saver: $(on settings get global low_power | tr -d '\r')"
install app.apk $app
install app-test.apk $app.test
output=$(perl $here/lib/limit.pl 1 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w -e class com.plainbrowser.app.HapticsOnThePhoneTest $app.test/com.plainbrowser.app.JoiningRunner </dev/null 2>&1 | tr -d '\r')
print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: plainNote=/       /p' | cut -c1-300
code=0
# Android counts a test that did not apply to this device as OK. It says -4 of it, and why.
skipped=$(print -r -- $output | grep -c '^INSTRUMENTATION_STATUS_CODE: -[34]$')
if [[ $output == *"OK (5 tests)"* ]]; then
  print "passed: $((5 - skipped)), skipped: $skipped"
  print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: stack=.*AssumptionViolatedException: /       skipped: /p' | cut -c1-300
else code=1; print "FAILED"; print -r -- $output | grep -E '^INSTRUMENTATION_STATUS: (stack|test)=|^Caused by|crashed|^INSTRUMENTATION_FAILED|^Tests run' | cut -c1-600 | uniq
fi
if [[ -f $folder/compose-test.apk ]]; then
  install compose-test.apk $parts
  touch=com.plainbrowser.ui.designsystem.compose
  output=$(on am instrument -w -e class $touch.SheetOnThePhoneTest#escapeIsNeverFelt,$touch.MenuOnThePhoneTest#onlyAFingerFeelsTheRows $parts/androidx.test.runner.AndroidJUnitRunner | tr -d '\r')
  [[ $output == *"OK (2 tests)"* ]] && print "passed: key and mouse" || { code=1; print "FAILED: key and mouse"; print -r -- $output | cut -c1-300 | head -30 }
  for n in {1..10}; do for asked in whenNothingWasAskedBefore whenTheMotorWasAskedBefore; do
    on am force-stop $parts
    [[ $(on am instrument -w -e class com.plainbrowser.ui.designsystem.compose.FirstHapticTest#$asked $parts/androidx.test.runner.AndroidJUnitRunner) == *"OK (1 test)"* ]] || { code=1; print "FAILED: $asked" }
  done; done
  on cat /sdcard/Android/data/$parts/files/parts/notes.txt | tr -d '\r'
fi
exit $code
