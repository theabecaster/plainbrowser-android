#!/bin/zsh
# Records Plain's Baseline Profile and its startup profile (docs/plan/01, 2.13; docs/development.md, "The Baseline Profile").
#
#   scripts/profile.sh <folder>     ANDROID_SERIAL names a clean emulator with API 33 or newer
#
# The folder holds app.apk (devBrowserBenchmark, built with -Pplain.profile=true, so with the names of the source) and drives.apk (:baselineprofile). It runs the drives of
# baselineprofile/drives.tsv whose step is done, each in a new process, and writes startup-prof.txt and baseline-prof.txt into the folder. Which code runs is
# recorded, never how fast. Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the APKs}
app=com.plainbrowser.app.dev tests=com.plainbrowser.baselineprofile
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh
[[ $ANDROID_SERIAL == emulator-* ]] || { print -u2 "refused: the drives start Plain with its ordinary store, so on an emulator alone"; exit 2 }
for file in app drives; do [[ -f $folder/$file.apk ]] || { print -u2 "refused: no $folder/$file.apk"; exit 2 }; done
python3 -B $here/lib/web_floor.py || exit 2
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
for id in $app $tests; do (( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }; done
drives=$(python3 -B $here/lib/profile_drives.py $here/..) || exit 2
ours=()
finish() { local id; for id in $ours; do adb uninstall $id >/dev/null || print -u2 "NOT REMOVED: $id"; done }
trap finish EXIT
trap 'exit 130' INT TERM HUP
print "Android $(on getprop ro.build.version.release | tr -d '\r'), API $(on getprop ro.build.version.sdk | tr -d '\r')"
for pair in "app $app" "drives $tests"; do
  phone_install $folder/${pair% *}.apk ${pair#* } || { print "FAILED: ${pair% *}.apk was not installed"; exit 1 }
  ours+=(${pair#* })
done
# What an earlier run or the installer wrote down is not from these drives.
on cmd package compile --reset $app >/dev/null

# Android gave the sign of a hot method (H) to 20 of 4,566 that two starts ran. Android 17 compiles those of a start (S) as well; whether 15 does is not known, so every one gets it here.
# Everything recorded so far. Only lines about Plain's own APK are in it; the sorted file changes only where the code does.
dump() {
  on pm dump-profiles --dump-classes-and-methods $app >/dev/null
  on cat /data/misc/profman/$app-primary.prof.txt | tr -d '\r' | sed -E '/->/s/^H?(S?P?)L/H\1L/' | LC_ALL=C sort -u >$folder/$1
  grep -q 'Lcom/plainbrowser/app/PlainApplication;-><init>()V' $folder/$1 || { print "FAILED: $1 does not hold the start of Plain"; head -3 $folder/$1; exit 1 }
  print "$1: $(wc -l <$folder/$1 | tr -d ' ') lines"
}
for kind in start use; do
  for drive in $(print -r -- $drives | awk -v kind=$kind '$1 == kind { print $2 }'); do
    said=$(on am instrument -w -e class $tests.Drives#$drive $tests/androidx.test.runner.AndroidJUnitRunner | tr -d '\r')
    [[ $said == *"OK (1 test)"* ]] || { print "FAILED: $drive"; print -r -- $said | cut -c1-500 | head -20; exit 1 }
    print "drive: $drive"
  done
  [[ $kind == start ]] && dump startup-prof.txt
done
dump baseline-prof.txt
