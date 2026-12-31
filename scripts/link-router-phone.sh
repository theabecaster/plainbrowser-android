#!/bin/zsh
# Proves on a real Android what only it can show of a link's way to its window: which window comes, how many there are, what another app may do, and that a
# dead process changes none of it (docs/plan/01, 2.3 and A1.5).
#
#   scripts/link-router-phone.sh <folder>     ANDROID_SERIAL names the device, which is awake and unlocked
#
# The folder holds app.apk (Plain Dev, debug), app-test.apk and uitests.apk. It refuses a device that has one of these apps: its data is somebody's. It installs
# them, runs the tests, and takes away what it installed. Plain can be chosen as the browser while it is there: every link here names Plain Dev, no setting
# is touched, and the default browser and what opens a web link are read before and after. About 4 minutes. Exit 1: something is wrong. Exit 2: refused.
set -u
zmodload zsh/datetime
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the three APKs}
app=com.plainbrowser.app.dev
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh

ids=($app $app.test com.plainbrowser.uitests)
for file in app app-test uitests; do [[ -f $folder/$file.apk ]] || { print -u2 "refused: no $folder/$file.apk"; exit 2 }; done
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
for id in $ids; do (( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }; done
phone_awake || exit 2

browser() {
  print -r -- "role: $(on cmd role get-role-holders android.app.role.BROWSER | tr -d '\r')"
  print -r -- "a web link: $(on cmd package resolve-activity --brief -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d https://heron.example/ | tail -1 | tr -d '\r')"
}
before=$(browser)
[[ $before == *"role: "?* ]] || { print -u2 "refused: the default browser cannot be read"; exit 2 }
ours=() failures=0
finish() {
  local id
  for id in $ours; do adb uninstall $id >/dev/null || print -u2 "NOT REMOVED: $id"; done
  if [[ "$(browser)" == "$before" ]]; then print "the default browser is what it was"; else print -u2 "THE DEFAULT BROWSER IS ANOTHER ONE"; fi
}
trap finish EXIT
trap 'exit 130' INT TERM HUP
print "Android $(on getprop ro.build.version.release | tr -d '\r'), API $(on getprop ro.build.version.sdk | tr -d '\r')"
for index in 1 2 3; do
  file=(app app-test uitests)
  phone_install $folder/$file[index].apk $ids[index] || { print "FAILED $file[index].apk was not installed"; exit 1 }
  ours+=($ids[index])
done
[[ "$(browser | head -1)" == "${before%%$'\n'*}" ]] || { print "FAILED the default browser changed as Plain came"; (( failures++ )) }

fine() { if (( $1 )); then print "ok     $2"; else (( failures++ )); print "FAILED $2"; fi }
windows_of() { on dumpsys activity activities | tr -d '\r' | grep '\* Hist' | grep " $app/" }

uid=$(on pm list packages -U $app | tr -d '\r' | sed -n "s/^package:$app uid:\([0-9]*\)$/\1/p")
[[ -n $uid ]] || { print "FAILED Plain has no user id"; exit 1 }
began=$(on "date '+%m-%d %H:%M:%S.000'" | tr -d '\r')

# A link that starts Plain, five at once. The shell sends them, and names Plain.
on am force-stop $app
on "for n in 1 2 3 4 5; do am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d https://heron\$n.example/ -p $app >/dev/null 2>&1; done"
sleep 4
all=(${(f)"$(windows_of)"})
fine $(( $#all == 1 )) "five links and no Plain: one window ($#all)"
(( $#all == 1 )) || print -rl -- $all
top=$(on dumpsys activity activities | tr -d '\r' | grep -m1 'topResumedActivity')
fine $(( ${#${(M)top:#*$app/*BrowserActivity*}} > 0 )) "the window is in front"

run() { # name, component, tests, words
  local began=$EPOCHREALTIME
  local output=$(perl $here/lib/limit.pl 2 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w ${=4:-} -e class $1 $2 </dev/null 2>&1 | tr -d '\r')
  print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: plainNote=/       /p'
  # Android counts a test that did not apply to this device as OK.
  print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: stack=.*AssumptionViolatedException: /       skipped: /p' | cut -c1-300
  if [[ $output == *"OK ($3 test"* ]]; then print "ok     ${1##*.}, $(printf %.0f $(( EPOCHREALTIME - began ))) s: $3"; return; fi
  (( failures++ ))
  print "FAILED ${1##*.}"
  print "  the screen: $(on dumpsys power | tr -d '\r' | grep -m1 -o 'mWakefulness=.*')"
  print -r -- $output | awk -F= '/^INSTRUMENTATION_STATUS: test=/ { name = $2 } /^INSTRUMENTATION_STATUS_CODE: -/ { print "  FAILED " name }'
  # The whole of what the test says: Android's own lines on a start stand below the first.
  print -r -- $output | sed -n '/^INSTRUMENTATION_STATUS: stack=/,/^INSTRUMENTATION_STATUS: [^s]/p' | grep -vE '^\s+at |^INSTRUMENTATION_STATUS: [^s]' | cut -c1-500 | head -40
  print -r -- $output | grep -E '^Caused by|crashed|^INSTRUMENTATION_FAILED' | cut -c1-500 | head -20
  print -r -- $output | grep -E '^\s+at com.plainbrowser' | head -12
  # What stood in Recents when a card was missing. Never on a person's phone.
  [[ $ANDROID_SERIAL == emulator-* ]] && print -r -- $output | grep -oE '(package|content-desc|text|resource-id)="[^"]+"' | sort | uniq -c | head -40
}
# A new launcher lays a tip over the first card for some seconds, once.
[[ $ANDROID_SERIAL == emulator-* ]] && { on input keyevent KEYCODE_APP_SWITCH; sleep 12; on input keyevent KEYCODE_HOME; sleep 1 }
# The tabs of those five, in the store that stays: the person's kind, of an app that was not here before.
run com.plainbrowser.app.LinksAfterTheProcessTest#eachLinkHasOneTabInOrder $app.test/com.plainbrowser.app.JoiningRunner 1
on pm clear $app >/dev/null
# One link and five that start Plain, over another app and over the home screen, four times each. Then five starts by 40 links, 10 ms apart, and their tabs.
cold=com.plainbrowser.uitests.ColdLinkTests
run $cold#overAnotherApp,$cold#overTheHomeScreen com.plainbrowser.uitests/androidx.test.runner.AndroidJUnitRunner 2 "-e coldLinks yes"
on pm clear $app >/dev/null
run $cold#aFlood com.plainbrowser.uitests/androidx.test.runner.AndroidJUnitRunner 1 "-e coldLinks yes"
run com.plainbrowser.app.LinksAfterTheProcessTest#noLinkOfAFloodIsLost $app.test/com.plainbrowser.app.JoiningRunner 1
on pm clear $app >/dev/null
# A window's intent with a link that has run, in two processes on one store.
for test in aFirstProcess aSecondProcess; do run com.plainbrowser.app.CopyAfterTheProcessTest#$test $app.test/com.plainbrowser.app.JoiningRunner 1; done
on pm clear $app >/dev/null
run com.plainbrowser.app.CommandOnThePhoneTest $app.test/com.plainbrowser.app.JoiningRunner 13
run com.plainbrowser.uitests.RouterTests com.plainbrowser.uitests/androidx.test.runner.AndroidJUnitRunner 5 --no-hidden-api-checks
# Pinning changes a home screen, so only an emulator's.
[[ $ANDROID_SERIAL == emulator-* ]] && run com.plainbrowser.app.PinnedShortcutTest $app.test/com.plainbrowser.app.JoiningRunner 1

# A link waits at a door in front until Android says that the person is at it (`doorTopWait`). Android's event log has both moments; only the doors' lines are read.
on logcat -b events -d -v epoch -v usec -T "'$began'" 2>/dev/null | grep -E 'wm_on_(resume|top_resumed_gained)_called.*com\.plainbrowser\.app\.(Row)?RouterActivity' | python3 -c '
import re, statistics, sys
resumed, waits = None, []
for line in sys.stdin:
    time = float(re.search(r"\d{9,}\.\d+", line)[0]) * 1000
    if "wm_on_resume_called" in line: resumed = time
    elif resumed is not None: waits.append(time - resumed); resumed = None
print(f"       a door in front was the top one after {statistics.median(waits):.1f} ms, at most {max(waits):.1f} ms, {len(waits)} times" if waits else "       the event log says nothing of the doors")'

# Every line that Plain's own user id wrote since the beginning, in all buffers, whichever process it was. Android's own lines name the address and are not ours.
said() { on logcat -b all -d -v raw --uid=$uid -T "'$began'" 2>/dev/null | tr -d '\r' }
lines=$(said | wc -l | tr -d ' ') told=$(said | grep -cE '[a-z0-9]+\.example')
fine $(( lines > 0 && told == 0 )) "Plain tells the log no address ($told of $lines lines)"
(( told )) && said | grep -oE '.{0,60}[a-z0-9]+\.example' | sort | uniq -c | head -5
# The same look must notice one that Plain's user id does write.
on run-as $app log -t plain https://heron.example/
sleep 1
fine $(( $(said | grep -cE '[a-z0-9]+\.example') == told + 1 )) "and one written on purpose is noticed"
(( failures )) && { print "FAILED: $failures"; exit 1 }
print "passed"
