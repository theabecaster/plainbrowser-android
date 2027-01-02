#!/bin/zsh
# Proves when a window learns of its fold, and that folding throws away neither a page's place nor typed text (docs/decisions.md, "The window's input").
# And that a popover, which only an open fold's window has, turns no sign of the status bar, and that a held card's menu there is a phone's.
#
#   scripts/folds-emulator.sh <folder>     ANDROID_SERIAL names the emulator
#
# The folder holds app.apk (Plain Dev, debug) and app-test.apk. Only an emulator's console bends a hinge, so it refuses everything else. On one without a
# hinge the cases that need one are skipped and say so, and on one with a hinge the case of a phone without. About a minute. Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the two APKs}
app=com.plainbrowser.app.dev
[[ $ANDROID_SERIAL == emulator-* ]] || { print -u2 "refused: only an emulator bends its hinge"; exit 2 }
for file in app app-test; do [[ -f $folder/$file.apk ]] || { print -u2 "refused: no $folder/$file.apk"; exit 2 }; done
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null | tr -d '\r' }
bend() { adb emu sensor set hinge-angle0 $1 </dev/null >/dev/null }
hinge=$(on pm has-feature android.hardware.sensor.hinge_angle)
[[ $hinge == (true|false) ]] || { print -u2 "refused: the device does not say whether it has a hinge"; exit 2 }
said=$(mktemp)
finish() {
  [[ $hinge == true ]] && bend 180
  adb pull /sdcard/Android/data/$app/files/gallery $folder/pictures >/dev/null 2>&1
  for id in $app $app.test; do adb uninstall $id >/dev/null; done
  rm -f $said
}
trap finish EXIT
trap 'exit 130' INT TERM HUP
for file in app app-test; do adb install -t $folder/$file.apk >/dev/null || { print "FAILED $file.apk was not installed"; exit 1 }; done
print "Android $(on getprop ro.build.version.release), a hinge: $hinge"

failures=0 arguments=
[[ $hinge == true ]] && arguments='-e hinge script'
run() {  # <whether it needs a hinge> <tests> <class or class#test>
  local state=0 word=passed
  [[ $1 == $hinge ]] || state=-4 word=skipped
  shift
  on am force-stop $app
  # A test that wants another angle says so in a note.
  perl $here/lib/limit.pl 2 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w ${=arguments} -e class com.plainbrowser.app.$2 $app.test/com.plainbrowser.app.JoiningRunner </dev/null 2>&1 | while IFS= read -r line; do
    line=${line%$'\r'}
    print -r -- $line
    [[ $line == *"plainNote=hinge "* ]] && bend ${line##*hinge }
  done >$said
  local count=$(grep -c "^INSTRUMENTATION_STATUS_CODE: $state\$" $said)
  sed -n 's/^INSTRUMENTATION_STATUS: plainNote=/       /p' $said | grep -v ' hinge '
  [[ $count == $1 ]] && { print "ok     $2: $1 $word"; return }
  (( failures++ ))
  print "FAILED $2: $count of $1 $word"
  grep -E '^INSTRUMENTATION_STATUS: (test|stack)=|^Caused by|crashed|^INSTRUMENTATION_FAILED|^Error' $said | uniq | cut -c1-400 | head -20
}
stands() {  # <angle> <Android's name of the state>
  [[ $hinge == true ]] || return
  bend $1
  for i in {1..20}; do on cmd device_state state | grep -q "Committed.*'$2'" && return; sleep 0.5; done
  (( failures++ ))
  print "FAILED the hinge does not stand at $2"
}
stands 90 HALF_OPENED
run true 1 FirstWindowFoldsTest#itStandsBesideTheFoldFromItsFirstFrame
run true 4 FoldOnAnEmulatorTest
stands 180 OPENED
run true 1 SignsOverAPopoverTest
run true 1 GalleryOnThePhoneTest#onAnOpenFoldAHeldCardsMenuIsAPhones
run false 1 FirstWindowFoldsTest#aPhoneWithoutAHingeAsksAfterItsFirstFrame
(( failures )) && exit 1
print "passed"
