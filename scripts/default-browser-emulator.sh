#!/bin/zsh
# Proves Android's own question for the default browser: what a yes, a no and "Don't ask again" do, what the reminder's row does with them, and that it shows nothing of a private page
# (docs/decisions.md, "Plain as the default browser").
#
#   scripts/default-browser-emulator.sh <folder>     ANDROID_SERIAL names the emulator
#
# The folder holds app.apk (Plain Dev, debug) and app-test.apk. Who the browser is counts for the whole device, so it refuses everything but an emulator, and
# gives the role back. Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the two APKs}
app=com.plainbrowser.app.dev role=android.app.role.BROWSER tests=7
[[ $ANDROID_SERIAL == emulator-* ]] || { print -u2 "refused: this changes the device's browser, so only on an emulator"; exit 2 }
for file in app app-test; do [[ -f $folder/$file.apk ]] || { print -u2 "refused: no $folder/$file.apk"; exit 2 }; done
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null | tr -d '\r' }
was=$(on cmd role get-role-holders $role)
said=$(mktemp)
finish() {
  for id in $app $app.test; do adb uninstall $id >/dev/null; done
  [[ -n $was ]] && on cmd role add-role-holder $role $was
  [[ $(on cmd role get-role-holders $role) == $was ]] || print -u2 "NOT PUT BACK: the browser was ${was:-nobody}"
  rm -f $said
}
trap finish EXIT
trap 'exit 130' INT TERM HUP
for file in app app-test; do adb install -t $folder/$file.apk >/dev/null || { print "FAILED $file.apk was not installed"; exit 1 }; done
print "Android $(on getprop ro.build.version.release), its browser: ${was:-nobody}"
perl $here/lib/limit.pl 2 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w -e class com.plainbrowser.app.DefaultBrowserOnAnEmulatorTest $app.test/com.plainbrowser.app.JoiningRunner </dev/null 2>&1 | tr -d '\r' >$said
sed -n 's/^INSTRUMENTATION_STATUS: plainNote=/       /p' $said
count=$(grep -c '^INSTRUMENTATION_STATUS_CODE: 0$' $said)
[[ $count == $tests ]] && { print "passed: $tests tests"; exit 0 }
print "FAILED: $count of $tests passed"
grep -E '^INSTRUMENTATION_STATUS: (test|stack)=|^Caused by|crashed|^INSTRUMENTATION_FAILED|^Error' $said | uniq | cut -c1-400 | head -20
exit 1
