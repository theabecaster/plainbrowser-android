#!/bin/zsh
# Android's own question for the camera and for the field's microphone, in Plain's own windows, and what is left when its settings took the permission away.
#
#   scripts/androids-question-phone.sh <folder>     ANDROID_SERIAL names an emulator, which is awake and unlocked
#
# The folder holds app.apk (Plain Dev, debug) and app-test.apk. No page is needed. It refuses a device that has one of the two apps, and any that is a person's.
# Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the two APKs} app=com.plainbrowser.app.dev
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh
tests=com.plainbrowser.app.AndroidsQuestionOnThePhoneTest#aNoAndThenAYesForTheCamera
for file in app app-test; do [[ -f $folder/$file.apk ]] || { print -u2 "refused: no $folder/$file.apk"; exit 2 }; done
phone_is_a_persons && { print -u2 "refused: this is no emulator"; exit 2 }
# Android itself is always in the list: no answer does not mean "not there".
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
for id in $app $app.test; do (( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }; done
phone_awake || exit 2
ours=()
finish() { local id; for id in $ours; do adb uninstall $id >/dev/null || print -u2 "NOT REMOVED: $id"; done }
trap finish EXIT
trap 'exit 130' INT TERM HUP
for file id in app $app app-test $app.test; do
  phone_install $folder/$file.apk $id || { print "FAILED: $file.apk was not installed"; exit 1 }
  ours+=($id)
done
# The tools that install the app may grant everything, and the question is asked once in an install.
on pm revoke $app android.permission.CAMERA; on pm revoke $app android.permission.RECORD_AUDIO
run() {
  output=$(perl $here/lib/limit.pl 4 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w -e class $tests $app.test/com.plainbrowser.app.JoiningRunner </dev/null 2>&1 | tr -d '\r')
  print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: plainNote=/note: /p'
  [[ $output == *"OK (1 test"* ]]
}
run; passed=$?
if (( passed == 0 )); then
  # As Android's settings leave a permission that somebody takes away. It ends the app, so this is a run of its own.
  on pm revoke $app android.permission.CAMERA; on pm set-permission-flags $app android.permission.CAMERA user-fixed; on pm clear-permission-flags $app android.permission.CAMERA user-set
  tests=com.plainbrowser.app.AndroidsQuestionOnThePhoneTest#whatTheSettingsTookAwayNeedsTheSettings
  run; passed=$?
fi
if (( passed == 0 )); then
  tests=com.plainbrowser.app.AndroidsQuestionOnThePhoneTest#theFieldsMicrophoneAsksAndListensAtOnce
  run; passed=$?
fi
if (( passed == 0 )); then
  tests=com.plainbrowser.app.AndroidsQuestionOnThePhoneTest#aLanguageThatIsMissingComesFirst
  run; passed=$?
fi
if (( passed == 0 )); then
  tests=com.plainbrowser.app.AndroidsQuestionOnThePhoneTest#aWindowMadeAnewKnowsItsMicrophone
  run; passed=$?
fi
if (( passed == 0 )); then
  tests=com.plainbrowser.app.AndroidsQuestionOnThePhoneTest#theLockEndsTheListening
  run; passed=$?
fi
if (( passed == 0 )); then print "passed: 6"; exit 0; fi
print "FAILED"
print -r -- $output | grep -E '^INSTRUMENTATION_STATUS: (stack|test)=|^Caused by|^\s+at com\.plainbrowser|crashed|^INSTRUMENTATION_FAILED|^Tests run' | cut -c1-600 | uniq
exit 1
