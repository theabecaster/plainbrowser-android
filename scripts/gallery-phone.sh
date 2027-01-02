#!/bin/zsh
# The tab gallery over a real window: every way in and out, closing and Reopen, 200 tabs without a layout while they scroll, TalkBack.
#
#   scripts/gallery-phone.sh <folder> [lock|<class>#<case>,...]     ANDROID_SERIAL names the device, which is awake and unlocked. lock: the private lock, without a real PIN
#
# The folder holds app.apk (Plain Dev, debug) and app-test.apk. It refuses a device that has one of these apps and takes away what it installed; it changes no setting of a phone.
# On an emulator it also turns motion off and a screen reader's way of touching on, puts both back, and leaves pictures in <folder>/pictures. About two minutes. Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the APKs}
app=com.plainbrowser.app.dev
if [[ ${2:-} == (|gallery) ]]; then cases=GalleryOnThePhoneTest
elif [[ ${2:-} == lock ]]; then cases=PrivateLockOnThePhoneTest
else cases=$2; fi
cases=com.plainbrowser.app.$cases
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh
for file in app app-test; do [[ -f $folder/$file.apk ]] || { print -u2 "refused: no $folder/$file.apk"; exit 2 }; done
# Android itself is always in the list: no answer does not mean "not there".
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
for id in $app $app.test; do (( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }; done
phone_awake || exit 2
ours=()
finish() { local id; for id in $ours; do adb uninstall $id >/dev/null || print -u2 "NOT REMOVED: $id"; done }
trap finish EXIT
trap 'exit 130' INT TERM HUP
install() { phone_install $folder/$1 $2 || { print "FAILED: $1 was not installed"; exit 1 }; ours+=($2) }

print "Android $(on getprop ro.build.version.release | tr -d '\r'), API $(on getprop ro.build.version.sdk | tr -d '\r')"
install app.apk $app
install app-test.apk $app.test
output=$(perl $here/lib/limit.pl 4 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w -e class $cases $app.test/com.plainbrowser.app.JoiningRunner </dev/null 2>&1 | tr -d '\r')
print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: plainNote=/       /p' | cut -c1-300
[[ $(on getprop ro.kernel.qemu | tr -d '\r') == 1 ]] && adb pull /sdcard/Android/data/$app/files/gallery $folder/pictures >/dev/null 2>&1
# Android counts a case that skipped itself among those that passed.
skipped=(${(f)"$(print -r -- $output | awk -F= '/^INSTRUMENTATION_STATUS: test=/ { name = $2 } /^INSTRUMENTATION_STATUS_CODE: -[34]$/ { print name }')"})
if [[ $output =~ 'OK \(([0-9]+) tests?\)' ]]; then print "passed: $(( match[1] - $#skipped ))"; for name in $skipped; do print "  skipped $name"; done; exit 0; fi
print "FAILED"
print -r -- $output | grep -E '^INSTRUMENTATION_STATUS: (stack|test)=|OnThePhoneTest\.kt:|^Caused by|crashed|^INSTRUMENTATION_FAILED|^Tests run' | cut -c1-600 | uniq
exit 1
