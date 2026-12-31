#!/bin/zsh
# What Firebase set up by hand and ML Kit started late cost a cold start (SP-6, F3.1).
#
#   spikes/google/driver/start-phone.sh <runStart.apk> <its sha256> [rounds, 20]     ANDROID_SERIAL names the device, which is awake and unlocked
#
# Installs the spike under an id of its own, starts it cold 5 times in every round, once in each way, and removes it. The app has no permission for the
# network. It changes no setting, touches nothing on the screen, and stops when another app comes to the front. It cannot see the
# notification shade over the app. About 5 minutes.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
apk=${1:?the app} sum=${2:?its checksum} rounds=${3:-20}
id=com.plainbrowser.spike.google.start activity=com.plainbrowser.spike.google.StartActivity
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source ${0:A:h}/../../../scripts/lib/phone-state.zsh

[[ $(shasum -a 256 $apk | cut -d' ' -f1) == $sum ]] || { print -u2 "refused: the app is not the one with this checksum"; exit 2 }
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
(( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }
phone_awake || exit 2
phone_taken && exit 2
since=$(phone_clock)
installed=
finish() {
  [[ -n $installed ]] || return 0
  adb uninstall $id >/dev/null || print -u2 "NOT REMOVED: $id"
}
trap finish EXIT
trap 'exit 130' INT TERM HUP
installed=1
phone_install $apk $id || { print "FAILED: not installed"; exit 1 }
print "API $(on getprop ro.build.version.sdk | tr -d '\r'), app $sum, $rounds rounds"

# One cold start on the device: what the next one does is told to this one. Before each, the app in front must still be ours.
starts() {
  local next lines=
  for next in "$@"; do
    lines+="case \"\$(dumpsys activity activities | grep topResumedActivity)\" in *' $id/'*) ;; *) echo OTHER; exit;; esac; "
    lines+="am force-stop $id; sleep 0.5; am start -n $id/$activity --es next $next >/dev/null 2>&1; sleep 1.5; "
  done
  [[ "$(on "$lines echo DONE" | tr -d '\r')" == DONE ]] || { print "STOPPED: another app is in front"; exit 3 }
}
on am start -n $id/$activity --es next none >/dev/null; sleep 2
ways=(none main thread mlkit mlkitThread)
# As the marks of "Measure first" have it: three warm-ups, their profile, no profile of the app's own.
for warm in 1 2 3; do starts $ways; done
saved=$(on am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE -n $id/androidx.profileinstaller.ProfileInstallReceiver | tr -d '\r')
[[ $saved == *"result=12"* ]] || { print "FAILED: the profile was not saved: ${saved##*$'\n'}"; exit 1 }
sleep 2
print "compiled: $(on cmd package compile -m speed-profile -f $id | tr -d '\r')"
for (( round = 1; round <= rounds; round++ )); do
  # Backwards every second time, so that no way always follows the same one.
  if (( round % 2 )); then starts $ways; else starts ${(Oa)ways}; fi
done
# The app logs what it kept; the first line and the warm-ups come before the rounds.
on am force-stop $id
on am start -n $id/$activity --ez tell true >/dev/null
sleep 3
lines=(${(f)"$(on "logcat -d -T '$since.000' -v raw -s SP6:I" | tr -d '\r' | grep '^start how=')"})
phone_taken "$since" && { print "THROWN AWAY: a person had the phone"; exit 3 }
print -rl -- $lines | python3 -I ${0:A:h}/starts.py $(( 1 + 15 )) $(( rounds * 5 ))
