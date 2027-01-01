#!/bin/zsh
# Proves that no address field of Plain asks AutoFill for anything, in an ordinary window and in a private one, although Android is told to ask about fields
# that are marked as not important too (docs/decisions.md, "The start of the app"). A site's sign-in asks for that site, and in a private tab not at all.
#
#   scripts/autofill-emulator.sh <folder>     ANDROID_SERIAL names the emulator
#
# The folder holds app.apk (Plain Dev, debug), app-test.apk and uitests.apk, whose service counts. It chooses that service as the AutoFill of the device, so
# it refuses everything but an emulator. About 20 seconds. Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the three APKs}
app=com.plainbrowser.app.dev
[[ $ANDROID_SERIAL == emulator-* ]] || { print -u2 "refused: this changes who fills the device's fields, so only on an emulator"; exit 2 }
for file in app app-test uitests; do [[ -f $folder/$file.apk ]] || { print -u2 "refused: no $folder/$file.apk"; exit 2 }; done
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
was=$(on settings get secure autofill_service | tr -d '\r')
finish() {
  if [[ $was == null ]]; then on settings delete secure autofill_service; else on settings put secure autofill_service $was; fi >/dev/null
  on device_config delete autofill trigger_fill_request_on_unimportant_view >/dev/null
  for id in $app $app.test com.plainbrowser.uitests; do adb uninstall $id >/dev/null; done
}
trap finish EXIT
trap 'exit 130' INT TERM HUP
for file in app app-test uitests; do adb install -t $folder/$file.apk >/dev/null || { print "FAILED $file.apk was not installed"; exit 1 }; done
on settings put secure autofill_service com.plainbrowser.uitests/.CountingAutoFill
on device_config put autofill trigger_fill_request_on_unimportant_view true
print "Android $(on getprop ro.build.version.release | tr -d '\r'); it asks about unimportant fields: $(on device_config get autofill trigger_fill_request_on_unimportant_view | tr -d '\r'); it asks $(on settings get secure autofill_service | tr -d '\r')"
output=$(perl $here/lib/limit.pl 1 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w -e class com.plainbrowser.app.AutoFillOnAnEmulatorTest $app.test/com.plainbrowser.app.JoiningRunner </dev/null 2>&1 | tr -d '\r')
on logcat -d -v raw -s PlainAutoFill:I | tr -d '\r' | sed -n 's/^asked: /       asked: /p'
# Android counts a test that did not apply to this device as OK, and says why.
[[ $output == *"OK (2 tests)"* ]] && { print "passed"; print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: stack=.*AssumptionViolatedException: /       skipped: /p' | cut -c1-300; exit 0 }
print "FAILED"
print -r -- $output | grep -E '^INSTRUMENTATION_STATUS: stack=|^Caused by|crashed|^INSTRUMENTATION_FAILED|^Error' | cut -c1-400 | head
exit 1
