#!/bin/zsh
# What a page asks for, in Plain's own windows: a site's question, Android's own, and the pickers of a file input.
#
#   scripts/questions-phone.sh <folder> android|pages [<folder for the pictures>]     ANDROID_SERIAL names an emulator, which is awake and unlocked
#
# The folder holds app.apk (Plain Dev, debug) and app-test.apk. `android` needs no page. It refuses a device that has one of the two apps and any that is a person's: the
# pickers show their files. Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the two APKs} part=${2:?android or pages} app=com.plainbrowser.app.dev
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh
case $part in
  android) tests=com.plainbrowser.app.AndroidsQuestionOnThePhoneTest#aNoAndThenAYesForTheCamera wanted=1 ;;
  pages) tests=com.plainbrowser.app.PageQuestionsOnThePhoneTest wanted=18 ;;
  *) print -u2 "refused: android or pages, not $part"; exit 2 ;;
esac
for file in app app-test; do [[ -f $folder/$file.apk ]] || { print -u2 "refused: no $folder/$file.apk"; exit 2 }; done
phone_is_a_persons && { print -u2 "refused: this is no emulator"; exit 2 }
# Android itself is always in the list: no answer does not mean "not there".
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
for id in $app $app.test; do (( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }; done
phone_awake || exit 2
[[ $part == android ]] || python3 -B $here/lib/web_floor.py || exit 2
ours=()
finish() { local id; for id in $ours; do adb uninstall $id >/dev/null || print -u2 "NOT REMOVED: $id"; done }
trap finish EXIT
trap 'exit 130' INT TERM HUP
for file id in app $app app-test $app.test; do
  phone_install $folder/$file.apk $id || { print "FAILED: $file.apk was not installed"; exit 1 }
  ours+=($id)
done
# The tools that install the app may grant everything, and each question is asked once in an install.
for permission in CAMERA RECORD_AUDIO ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do on pm revoke $app android.permission.$permission; done
apart=aSiteWithoutAPlaceLeadsToThePhonesSwitch
run() {
  output=$(perl $here/lib/limit.pl 4 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w -e class $tests ${apart:+-e notClass com.plainbrowser.app.PageQuestionsOnThePhoneTest#$apart} $app.test/com.plainbrowser.app.JoiningRunner </dev/null 2>&1 | tr -d '\r')
  print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: plainNote=/note: /p'
  [[ $output == *"OK ($wanted test"* ]]
}
run; passed=$?
if [[ $part == android && $passed == 0 ]]; then
  # As Android's settings leave a permission that somebody takes away. It ends the app, so this is a run of its own.
  on pm revoke $app android.permission.CAMERA; on pm set-permission-flags $app android.permission.CAMERA user-fixed; on pm clear-permission-flags $app android.permission.CAMERA user-set
  tests=com.plainbrowser.app.AndroidsQuestionOnThePhoneTest#whatTheSettingsTookAwayNeedsTheSettings
  run; passed=$?
fi
if [[ $part == pages && $passed == 0 ]]; then
  # Plain may, and the phone's own switch is off.
  for permission in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do on pm grant $app android.permission.$permission; done
  place=$(on cmd location is-location-enabled | tr -d '\r'); on cmd location set-location-enabled false
  tests=com.plainbrowser.app.PageQuestionsOnThePhoneTest#$apart wanted=1 apart=
  run; passed=$?
  on cmd location set-location-enabled ${place:-true}
fi
[[ -n ${3:-} ]] && adb pull /sdcard/Android/data/$app/files/questions $3 >/dev/null 2>&1
if (( passed == 0 )); then print "passed: $wanted"; exit 0; fi
print "FAILED"
print -r -- $output | grep -E '^INSTRUMENTATION_STATUS: (stack|test)=|^Caused by|^\s+at com\.plainbrowser|crashed|^INSTRUMENTATION_FAILED|^Tests run' | cut -c1-600 | uniq
exit 1
