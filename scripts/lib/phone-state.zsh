# What a picture run or a test changes on a phone, read first and put back exactly, and what may be seen while it runs. For emulators and for a
# person's own phone, which has more rules. Source it after `on`, which runs a command on the phone of ANDROID_SERIAL.
#   phone_read              reads the settings below into `phone_was`, and with PHONE_STATE=<file> also there; fails when one cannot be read
#   phone_restore           puts them back, reads them again and fails when one differs. Call it from an EXIT trap
#   phone_in_use            what the phone goes by, a line for each thing: a row can be gone or as it was while its last value still holds, and some changes
#                           have no row. No command tells the contrast: PhoneInUseTest of :ui:design-system-compose reads it
#   phone_load <file>       takes `phone_was` from an earlier run that could not put them back
#   phone_awake             fails unless the phone is awake and unlocked. Nothing here ever unlocks one
#   phone_taken [<since>]   succeeds when a person has the phone, and says why: Plain Preview is in front or was in the last 3 minutes, or at any
#                           moment since <since>, a time of phone_clock. Ask before a visit, between its steps, and at its end before a number counts
#   phone_shows <package>   fails unless this app alone is on the screen
#   phone_input <package> <words of `input`>   taps, swipes, types or presses a key, only while this app is in front; else it fails and nothing
#                           is sent. The one way for a script to touch a phone: the look belongs to each touch, not to the start of a run
#   phone_install <apk> <id>  installs it, if the file is that app; needs `adb` as `on` does
#   phone_quiet             demo mode: a still clock, no notification's sign; and none comes down over the app
zmodload zsh/datetime
phone_settings=("secure contrast_level" "system font_scale" "global sysui_demo_allowed" "global sysui_tuner_demo_on"
  "global heads_up_notifications_enabled" "global stay_on_while_plugged_in")
# Rows the command for night mode writes itself; on a phone where nobody chose one, they were not there.
phone_night_rows=("secure ui_night_mode" "secure ui_night_mode_custom_type" "secure dark_theme_custom_start_time" "secure dark_theme_custom_end_time")
typeset -gA phone_was=()
typeset -g phone_was_in_use=""
phone_is_a_persons() { [[ ${ANDROID_SERIAL:-} != emulator-* ]] }
phone_night() { on cmd uimode night | tr -d '\r' | sed -n 's/^Night mode: *//p' }
phone_dark() { if [[ $(on am get-config | tr -d '\r') == *-notnight-* ]]; then print no; else print yes; fi }

phone_in_use() {
  print "motion $(on dumpsys window -a | tr -d '\r' | grep -m1 -o 'Animation settings: .*')"
  print "size $(on wm size | tr -d '\r' | tr '\n' ' ')"
  print "density $(on wm density | tr -d '\r' | tr '\n' ' ')"
  print "font $(on dumpsys activity activities | tr -d '\r' | grep -m1 -oE 'mGlobalConfig(uration)?=.[0-9.]+')"
  print "awake $(on dumpsys power | tr -d '\r' | grep -m1 -oE 'mStayOnWhilePluggedInSetting=[0-9]+')"
  print "battery $(on dumpsys battery | grep -c 'UPDATES STOPPED') made up"
  print "heat $(on dumpsys thermalservice | tr -d '\r' | grep -m1 -i 'override')"
  print "firewall $(on cmd connectivity get-chain3-enabled | tr -d '\r')"
}

phone_read() {
  local key value
  phone_was=(night "$(phone_night)" dark "$(phone_dark)")
  [[ $phone_was[night] == (yes|no|auto|custom_schedule|custom_bedtime) ]] || { print -u2 "phone: its night mode cannot be read"; phone_was=(); return 1 }
  for key in $phone_settings $phone_night_rows; do
    value=$(on settings get ${=key} | tr -d '\r')
    [[ -n $value && $value != *$'\n'* && $value != *rror* ]] || { print -u2 "phone: '$key' cannot be read"; phone_was=(); return 1 }
    phone_was[$key]=$value
  done
  phone_was_in_use=$(phone_in_use)
  [[ -z ${PHONE_STATE:-} ]] || for key value in ${(kv)phone_was}; do print -r -- "$key=$value"; done >$PHONE_STATE
}

phone_load() {
  local line
  phone_was=()
  while IFS= read -r line; do phone_was[${line%%=*}]=${line#*=}; done <$1
  [[ -n ${phone_was[night]:-} ]]
}

phone_restore() {
  (( ${#phone_was} )) || return 0
  local key value wrong=0
  phone_demo exit || true
  for key in $phone_settings; do
    value=$phone_was[$key]
    if [[ $value == null ]]; then on settings delete ${=key} >/dev/null || true; else on settings put ${=key} "'$value'" || true; fi
  done
  # On a schedule Android would wait for the next dark screen before it changes: first what it showed, then the schedule.
  on cmd uimode night $phone_was[dark] >/dev/null || true
  [[ $phone_was[night] == $phone_was[dark] ]] || on cmd uimode night $phone_was[night] >/dev/null || true
  sleep 1
  for key in $phone_night_rows; do [[ $phone_was[$key] != null ]] || on settings delete ${=key} >/dev/null || true; done
  [[ "$(phone_night)" == $phone_was[night] ]] || { print -u2 "phone: NOT PUT BACK: night mode, it was $phone_was[night]"; wrong=1 }
  for key in $phone_settings $phone_night_rows; do
    [[ "$(on settings get ${=key} | tr -d '\r')" == "$phone_was[$key]" ]] || { print -u2 "phone: NOT PUT BACK: $key, it was $phone_was[$key]"; wrong=1 }
  done
  # Not known after phone_load.
  if [[ -n $phone_was_in_use ]]; then
    value=$(phone_in_use)
    [[ $value == $phone_was_in_use ]] || { print -u2 "phone: NOT PUT BACK, whatever its rows say:"; diff <(print -r -- $phone_was_in_use) <(print -r -- $value) | grep '^[<>]' >&2; wrong=1 }
  fi
  (( wrong )) && return 1
  phone_was=() phone_was_in_use=""
  [[ -z ${PHONE_STATE:-} ]] || rm -f -- $PHONE_STATE
  print "phone: its settings are as they were"
}

phone_awake() {
  local locked
  on dumpsys power | grep -q 'mWakefulness=Awake' || { print -u2 "phone: it is not awake"; return 1 }
  locked=$( { on dumpsys window; on dumpsys activity activities } | grep -oE '(KeyguardShowing|DreamingLockscreen)=(true|false)' | sort -u)
  [[ -n $locked ]] || { print -u2 "phone: it does not say whether it is locked"; return 1 }
  [[ $locked != *true* ]] || { print -u2 "phone: it is locked"; return 1 }
}

phone_clock() { on "date '+%Y-%m-%d %H:%M:%S'" | tr -d '\r' }
phone_taken() {
  { phone_clock
    on dumpsys usagestats | tr -d '\r' | grep 'package=com.plainbrowser.app.dev.preview '
    on dumpsys activity activities | tr -d '\r' | grep -m1 topResumedActivity
  } | python3 -B ${${(%):-%x}:A:h}/phone_person.py "$@"
}

phone_shows() {
  local windows
  # The focus stands in the first of the two, the list of windows in the second.
  windows=$(on dumpsys window displays && on dumpsys window windows) || return 1
  print -r -- "$windows" | python3 -B ${${(%):-%x}:A:h}/phone_windows.py $1
}

phone_input() { on "$(python3 -B ${${(%):-%x}:A:h}/phone_windows.py --input "$@")" }

phone_demo() { on am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null }
phone_quiet() {
  on settings put global heads_up_notifications_enabled 0
  on settings put global sysui_demo_allowed 1
  phone_demo enter && phone_demo clock -e hhmm 0900 && phone_demo battery -e level 100 -e plugged false &&
    phone_demo network -e wifi show -e level 4 && phone_demo notifications -e visible false
}

# A script checks for an app before and takes it away after by its id. Were the file another app, that one would stay on a person's phone.
phone_install() {
  local -a tools=($ANDROID_HOME/build-tools/*/aapt2(Nn))
  local id=$($tools[-1] dump packagename $1)
  [[ $id == $2 ]] || { print -u2 "refused: ${1:t} is '$id' and not '$2'"; return 1 }
  adb install -t $1 >/dev/null
}
