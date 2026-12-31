#!/bin/zsh -f
# Proves on a real Android that a build shrunk by R8 starts at all: what native code, Android or a library finds by name may be gone from it, and no unit
# test and no debug build tells (docs/testing.md, "The smoke run").
#
#   scripts/smoke.sh <app.apk>     ANDROID_SERIAL names the phone or the emulator, which is awake and unlocked
#
# The APK is a measured build of Plain Dev (:app:assembleDevBrowserBenchmark). It starts the browser's window on a test's store, waits until the store is
# open, saves a setting, ends the app, starts it again and reads the setting. Five seconds later the same process must still be there, and Android's list of
# crashes must hold none of Plain. It refuses a device that has Plain Dev: its data is somebody's. It changes no setting of the device and takes the app away again.
# About 20 seconds. Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} apk=${1:?the APK of a measured build of Plain Dev}
app=com.plainbrowser.app.dev
adb() { perl $here/lib/limit.pl 1 $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh

[[ -f $apk ]] || { print -u2 "refused: no $apk"; exit 2 }
# The list must have come, and Android itself is always in it: no answer does not mean "not there".
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
(( $packages[(Ie)package:$app] )) && { print -u2 "refused: this device has $app"; exit 2 }
phone_awake || exit 2

ours=0
finish() { (( ours )) || return; adb uninstall $app >/dev/null || print -u2 "NOT REMOVED: $app" }
trap finish EXIT
trap 'exit 130' INT TERM HUP

# The device's own clock, so that a crash of an earlier app of this name does not count.
since=$(on date +%s | tr -d '\r')
[[ $since == <-> ]] || { print -u2 "refused: the device does not say its time"; exit 2 }
ours=1
phone_install $apk $app || { print "FAILED: the app was not installed"; exit 1 }

crashes() { on logcat -b crash -d -v epoch -T $since.000 | tr -d '\r' }
fail() {
  print "FAILED: $1"
  crashes | grep -v '^-' | cut -c1-300 | head -30
  exit 1
}
probe() { on content query --uri content://$app.probes/$1 | tr -d '\r' | sed -n 's/^Row: 0 value=//p' }
# start <arguments>: the browser's window, until its store is open.
start() {
  local end=$(( SECONDS + ${SMOKE_SECONDS:-20} ))
  on am start -W -n $app/com.plainbrowser.app.TestEntry --es plain.args "'$1'" >/dev/null
  until [[ $(probe plainTestIsolation) == *store:ready* ]]; do (( SECONDS < end )) || fail "the store was not open in time ($2)"; sleep 0.3; done
}

start '["-PlainTestStore","-PlainResetStore"]' "first start"
[[ $(probe storedRow) == Light ]] && fail "the row is there before it was written"
on content insert --uri content://$app.probes/storedRow --bind value:s:Light
[[ $(probe storedRow) == Light ]] || fail "the row was not written, or not read"
on am force-stop $app
start '["-PlainTestStore"]' "second start"
[[ $(probe storedRow) == Light ]] || fail "the row was gone after the app had ended"
process=$(on pidof $app | tr -d '\r')
sleep 5
[[ $process == <-> && $(on pidof $app | tr -d '\r') == $process ]] || fail "the app did not stay alive for 5 s"
crashes | grep -qF $app && fail "Plain crashed"
print "smoke: it starts, its store keeps a row through an end of the app, and it is alive after 5 s"
