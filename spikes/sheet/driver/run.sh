#!/bin/zsh
# SP-11 on a phone: run.sh <apk>, from the repository's root, with ANDROID_SERIAL and ANDROID_HOME set. Installs our spike app, drives it, takes it
# off again and puts back every setting. Under 5 minutes. Prints one line for each kind of opening and each kind of motion, and ends with 1 when
# a phase drew no frame, the keyboard was not where it had to be, or the sheet was gone.
set -uo pipefail
apk=${1:-carry/sheet-spike.apk}
[[ -f $apk && -n ${ANDROID_SERIAL:-} && -n ${ANDROID_HOME:-} ]] || { sed -n '2,3p' ${0:A} | sed 's/^# //' >&2; exit 2 }
adb=$ANDROID_HOME/platform-tools/adb app=com.plainbrowser.spike.sheet
on() { $adb -s $ANDROID_SERIAL shell "$@" </dev/null }
source scripts/lib/phone-state.zsh
phone_awake || exit 1
log=build/sheets-proof/sp11-log.txt; mkdir -p ${log:h}; : > $log
scale=$(on settings get global animator_duration_scale | tr -d '\r')
own() {
  local r=$?
  if [[ $scale == null ]]; then on settings delete global animator_duration_scale >/dev/null; else on settings put global animator_duration_scale $scale; fi
  $adb -s $ANDROID_SERIAL uninstall $app >/dev/null
  phone_restore || r=1
  exit $r
}
trap own EXIT; trap 'exit 143' TERM; trap 'exit 130' INT; trap 'exit 129' HUP
phone_read || exit 1
on settings put global stay_on_while_plugged_in 7
on settings put global animator_duration_scale 1.0
on settings put system font_scale 1.0
on cmd uimode night no >/dev/null
phone_quiet
$adb -s $ANDROID_SERIAL install -r $apk >/dev/null || exit 1
size=$(on wm size | tail -1 | grep -oE '[0-9]+x[0-9]+' ); W=${size%x*} H=${size#*x}
print "API $(on getprop ro.build.version.sdk | tr -d '\r'), $W x $H, navigation mode $(on settings get secure navigation_mode | tr -d '\r') (2 is gestures)"

# Each start has a name of its own, also against an earlier run of this script.
run=0 now=$(date +%s)
begin() { on am force-stop $app; (( ++run )); on am start -W -n $app/.SheetActivity --es id run$now-$run --es kind $1 --ez warm $2 --ez tall $3 >/dev/null; sleep 1.7; phone_shows $app || exit 1 }
# What the app said since this start, and nothing of the ones before.
said() { on "logcat -d -v raw -s SP11:I" | tr -d '\r' | sed -n "s/^run$now-$run //p" }
keep() { said | sed "s/^/$1 /" >> $log }
tap() { on input tap $1 $2 }
mark() { on am broadcast -a sp11.mark -p $app --es name $1 >/dev/null; sleep 0.2 }
field() { local place=$(said | grep '^field' | tail -1); tap ${${place#*x=}%% *} ${place#*y=} }
opened() { begin $2 $3 $4; tap $((W / 2)) $((H / 5)); sleep 1.1; keep $1 }

on cmd package compile -m speed -f $app >/dev/null
for round in 1 2 3; do
  for kind in ours late views material; do opened compiled $kind false true; done
  for kind in ours material; do opened compiled $kind true true; done
  opened compiled ours true false
done
print "openings: ${SECONDS} s"

for kind in ours material; do
  begin $kind true true; tap $((W / 2)) $((H / 5)); sleep 1.2; mark opening
  x=$((W / 4))
  # The head of the sheet: half way down at its middle stop, near the top at its large one.
  for turn in 1 2 3; do
    on input swipe $x $((H * 53 / 100)) $x $((H * 9 / 100)) 450; sleep 0.6
    (( turn == 3 )) || { on input swipe $x $((H * 9 / 100)) $x $((H * 50 / 100)) 450; sleep 0.6 }
  done
  mark drag
  field; sleep 1.3; mark keyboard-up
  on input swipe $x $((H * 9 / 100)) $x $((H * 16 / 100)) 400; sleep 0.7; mark keyboard-drag
  on input keyevent 4; sleep 1; mark keyboard-down
  # Once more from the middle stop: the sheet has to rise with the keyboard.
  on input swipe $x $((H * 9 / 100)) $x $((H * 50 / 100)) 450; sleep 0.7; mark half
  field; sleep 1.3; mark keyboard-rise
  on input keyevent 4; sleep 1; mark keyboard-fall
  for turn in 1 2 3; do on input swipe $x $((H * 75 / 100)) $x $((H * 35 / 100)) 120; sleep 0.9; done; mark list
  on "input motionevent DOWN 2 $((H / 2)); input motionevent MOVE 120 $((H / 2)); input motionevent MOVE 320 $((H / 2)); input motionevent MOVE 520 $((H / 2)); input motionevent MOVE 200 $((H / 2)); input motionevent MOVE 20 $((H / 2)); input motionevent MOVE 4 $((H / 2)); input motionevent UP 4 $((H / 2))"; sleep 0.8; mark back-cancel
  on input swipe 2 $((H / 2)) 700 $((H / 2)) 350; sleep 1; mark back
  keep $kind
done
print "motions: ${SECONDS} s"

# As a phone has it that never saw a profile of the app.
on cmd package compile -m verify -f $app >/dev/null
for round in 1 2 3; do
  for kind in ours late views material; do opened uncompiled $kind false true; done
  opened uncompiled ours true true
done
print "end: ${SECONDS} s"
python3 -B spikes/sheet/driver/judge.py $log
