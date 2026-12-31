#!/bin/zsh
# Pictures of every design token: the screen that Plain Dev's debug build opens with, from top to end (docs/plan/03, step P3-01).
# Runs beside an emulator, in a simulator job, after a job that built the app:
#   scripts/avd-set.sh --run phone:37.2 scripts/token-shots.sh <folder> day night day-contrast night-contrast
# A look is day or night, and after it any of -contrast, -private, -mirrored (as for a language read from the right) and -large (text at 200 percent).
# One activity stays open through all of them but the last, which is a new start by nature: the run fails if the phone made it again.
# --pages <number>, before the folder, takes the first pages of each look alone. The clock and the signs beside it stand still for the pictures.
# --window <width>x<height>@<density>, before the folder, gives the phone's screen another size for the run: the layout of a wide window, not a fold.
# On a person's own phone it changes less: no --window, no posture, nothing woken or unlocked, and the status bar is cut off each picture. On any
# phone its settings are read first and put back at the end, and the run stops when anything but our own screen shows (scripts/lib/phone-state.zsh).
# TOKENS_APK=<file> takes a copy, so that a build beside it changes nothing.
# On a phone that folds each picture is taken open and closed. The pictures are <folder>/<posture>-<look>-<number>.png.
set -euo pipefail
cd ${0:A:h:h}
window="" pages=60
[[ ${1:-} == --pages ]] && { pages=${2:-}; shift 2; [[ $pages == <1-> ]] || { print -u2 "token-shots: --pages 5"; exit 2 } }
[[ ${1:-} == --window ]] && { window=${2:-}; shift 2; [[ $window == <->x<->@<-> ]] || { print -u2 "token-shots: --window 2076x2152@390"; exit 2 } }
[[ $# -ge 2 && -n ${ANDROID_SERIAL:-} ]] || { sed -n '2,13p' ${0:A} | sed 's/^# \{0,1\}//' >&2; exit 2 }
out=$1; shift
apk=${TOKENS_APK:-app/build/outputs/apk/devFull/debug/app-dev-full-debug.apk}
[[ -f $apk ]] || { print -u2 "token-shots: $apk is not built"; exit 1 }
adb=$ANDROID_HOME/platform-tools/adb app=com.plainbrowser.app.dev
on() { $adb -s $ANDROID_SERIAL shell "$@" </dev/null }
mkdir -p $out
source scripts/lib/phone-state.zsh
if phone_is_a_persons; then
  [[ -z $window ]] || { print -u2 "token-shots: --window is for an emulator"; exit 2 }
else
  on input keyevent WAKEUP; on wm dismiss-keyguard; sleep 1
fi
phone_awake
own() { local r=$?; [[ -z $window ]] || { on wm size reset; on wm density reset }; phone_restore || r=1; exit $r }
trap own EXIT
trap 'exit 143' TERM; trap 'exit 130' INT; trap 'exit 129' HUP
phone_read
if [[ -n $window ]]; then
  on wm size ${window%@*}; on wm density ${window#*@}
  sleep 2
fi
# The height of the status bar, for what is cut off.
bar=0
if phone_is_a_persons; then
  bar=$(on dumpsys window | sed -n 's/.*type=statusBars frame=\[0,0\]\[[0-9]*,\([0-9]*\)\].*/\1/p' | sort -n | tail -1)
  [[ $bar == <1-> ]] || { print -u2 "token-shots: the status bar's height cannot be read"; exit 1 }
fi
# Only our own screen gets into a picture or under a finger: looked at before and after, and a picture that fails is not kept.
ours() { phone_shows $app || { print -u2 "token-shots: stopped"; exit 1 } }
picture() {
  ours
  $adb -s $ANDROID_SERIAL exec-out screencap -p </dev/null | python3 -B -c '
import io, sys
from pathlib import Path
data, bar = sys.stdin.buffer.read(), int(sys.argv[2])
if bar:
    from PIL import Image
    whole = Image.open(io.BytesIO(data)); out = io.BytesIO()
    whole.crop((0, bar, whole.width, whole.height)).save(out, "PNG"); data = out.getvalue()
Path(sys.argv[1]).write_bytes(data)' $1.part $bar
  phone_shows $app || { rm -f -- $1.part; print -u2 "token-shots: stopped"; exit 1 }
  mv -- $1.part $1
}
$adb -s $ANDROID_SERIAL install -r $apk >/dev/null
show() { on am start -W -n $app/com.plainbrowser.app.TokensActivity --ez private $1 --ez mirrored $2 | grep -E "Error|TotalTime" || true }
# The phone's log is read from a moment on and never emptied.
moment() { on "date '+%m-%d %H:%M:%S.%N'" | cut -c1-18 }
made_again() { on "logcat -b events -d -T '$since' -s wm_on_create_called" | grep -c TokensActivity || true }
postures=(phone:); [[ -n $window ]] && postures=(wide:)
states=""; phone_is_a_persons || states=$(on cmd device_state print-states 2>/dev/null || true)
opened=$(print -r -- $states | sed -n "s/.*identifier=\([0-9]*\), name='[A-Z_]*OPENED*'.*/\1/p" | tail -1)
closed=$(print -r -- $states | sed -n "s/.*identifier=\([0-9]*\), name='[A-Z_]*CLOSED*'.*/\1/p" | head -1)
[[ -n $opened && -n $closed ]] && postures=(open:$opened closed:$closed)
started=$(moment)
on settings put global stay_on_while_plugged_in 7
on cmd uimode night no >/dev/null; on settings put secure contrast_level 0.0; on settings put system font_scale 1.0
phone_quiet
on am force-stop $app
show false false
sleep 2
result=0 fresh=""
for posture in $postures; do
  [[ -n ${posture#*:} ]] && { on cmd device_state state ${posture#*:} >/dev/null; sleep 2 }
  since=$(moment)
  for look in "$@"; do
    on cmd uimode night ${${${look%%-*}/day/no}/night/yes} >/dev/null
    on settings put secure contrast_level $([[ $look == *-contrast* ]] && print 1.0 || print 0.0)
    now=""
    [[ $look == *-large* ]] && now=large
    [[ $now == $fresh ]] || on settings put system font_scale ${${now:+2.0}:-1.0}
    sleep 2
    [[ $now == $fresh ]] || since=$(moment)
    fresh=$now
    show $([[ $look == *-private* ]] && print true || print false) $([[ $look == *-mirrored* ]] && print true || print false)
    sleep 1
    [[ $(made_again) == 0 ]] || { print "FAILED: the activity was made again for $look"; result=1; since=$(moment) }
    size=(${(s:x:)$(on wm size | tail -1 | sed 's/.*: //')})
    last=""
    for number in {1..$pages}; do
      shot=$out/${posture%%:*}-$look-${(l:2::0:)number}.png
      picture $shot
      sum=$(shasum $shot | cut -d' ' -f1)
      [[ $sum == $last ]] && { rm -- $shot; break }
      last=$sum
      ours
      phone_input $app swipe $((size[1] / 2)) $((size[2] * 4 / 5)) $((size[1] / 2)) $((size[2] / 5)) 900
      sleep 0.6
    done
  done
done
on "logcat -b crash -d -T '$started'" | grep -A12 "Process: $app" && result=1
print "token-shots: $(ls $out | wc -l | tr -d ' ') pictures in $out"
exit $result
