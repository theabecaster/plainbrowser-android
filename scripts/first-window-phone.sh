#!/bin/zsh
# Proves on a real Android what only it can show of a window: what it saves, how it comes back, who gets its keys, that Compose waits for the first frame,
# and that two processes name the same start of the phone (docs/plan/01, A1.3).
#
#   scripts/first-window-phone.sh <folder> [app [name]]     ANDROID_SERIAL names the device, which is awake and unlocked
#
# With "app" only the tests inside Plain, and of those the ones with [name] in them: check.sh runs the other two with their modules, and needs no APK of theirs.
# The folder holds app.apk (Plain Dev, debug), app-test.apk, platform-test.apk and compose-test.apk. It refuses a device that has one of these apps: its data
# is somebody's. It installs them, runs the tests in a process for each line of `runs`, and takes away what it installed. It opens nothing else and changes no setting,
# but for the length of animations on an emulator, which it puts back.
# About 2 to 3 minutes; each process ends after 2 minutes, and one whose first frame came before its record was read is tried three times. Exit 1: something is not as it must be. Exit 2: refused.
set -u
zmodload zsh/datetime
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the four APKs}
app=com.plainbrowser.app.dev app_runner=com.plainbrowser.app.JoiningRunner
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh

# file, application id, classes, tests. The tests of WindowAfterTheProcessTest, of LaunchOnThePhoneTest and of WindowThroughRecentsTest are a process each, and
# the next finds what the first left. Those of the last pair join a running Plain, and the first of them
# ends the process itself while its windows are in the background: Android then keeps the tasks with what they saved.
runs=(
  "app-test.apk $app.test com.plainbrowser.app.WindowOnThePhoneTest 17"
  "app-test.apk $app.test com.plainbrowser.app.OutsideIntentTests 5"
  "app-test.apk $app.test com.plainbrowser.app.ShareOnThePhoneTest 13"
  "app-test.apk $app.test com.plainbrowser.app.WindowAfterTheProcessTest#aWindowOfAnotherProfileIsLeft 1"
  "app-test.apk $app.test com.plainbrowser.app.WindowAfterTheProcessTest#itsHistoryComesBackAndNoOther 1"
  "app-test.apk $app.test com.plainbrowser.app.WindowAfterTheProcessTest#oneWindowIsLeftWithTwoTabs 1"
  "app-test.apk $app.test com.plainbrowser.app.WindowAfterTheProcessTest#aLateDatabaseHoldsNothingUpAndBothTabsComeBack 1"
  "app-test.apk $app.test com.plainbrowser.app.WindowThroughRecentsTest#threeWindowsAreLeft 1"
  "app-test.apk $app.test com.plainbrowser.app.WindowThroughRecentsTest#allComeBack 1"
  "app-test.apk $app.test com.plainbrowser.app.FirstFrameOnThePhoneTest 1"
  "app-test.apk $app.test com.plainbrowser.app.StartPictureOnThePhoneTest 4"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#aFirstStartDrawsThem 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenItPlaysAndTheKeyboardComesAsItOpens 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenATouchEndsItAndDoesNothingElse 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenALetterEndsItAndIsTyped 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenAnotherKeyEndsItAndDoesNothingElse 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenBackEndsItAndNothingElse 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenASecondWindowHasNone 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenALinkBeforeTheFirstFrameLeavesNone 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenACommandEndsItAndBringsNoKeyboard 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenOneThatGoesBeforeItsFirstFrameLeavesNone 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenWithAScreenReaderThereIsNone 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenAStartByALinkMeasuresNothingBeforeItsFirstFrame 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenWithoutAnimationsItFades 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenAPageIsLeft 1"
  "app-test.apk $app.test com.plainbrowser.app.SplashOnThePhoneTest#thenOverThePageBackEndsItAndPlainStays 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#firstItOpensToSearch 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#thenThePageIsInTheBarFromTheFirstFrame 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#thenItsPictureIsOnTheFirstFrame 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#thenWhatIsEnteredBeforeTheTabsAreReadLeadsBackToThePage 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#thenAfterFourHoursTheSearchLiesOverThePage 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#thenOneThatWasPrivateIsBareCoal 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#thenThePrivateWordCountsOverOlderTabs 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#thenWithoutItsTabTheOneSeenLastIsThere 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#thenWithoutAnyTabItOpensToSearch 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#thenTheReminderComesWithThePagesInOneStep 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#thenItStandsUnderTheFavoritesFromTheStart 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#aPictureOfAnotherPageIsInNoFrame 1"
  "app-test.apk $app.test com.plainbrowser.app.LaunchOnThePhoneTest#aTaskThatNamesAnOpenWindowShowsNothingOfIt 1"
  "app-test.apk $app.test com.plainbrowser.app.DailyUpkeepTest 1"
  "platform-test.apk com.plainbrowser.platform.android.test com.plainbrowser.platform.android.WhileStartedTests,com.plainbrowser.platform.android.PhoneStartOnThePhoneTests 2"
  "compose-test.apk com.plainbrowser.ui.designsystemcompose.test com.plainbrowser.ui.designsystem.compose.HostOnThePhoneTest 6"
)
[[ ${2:-} == app ]] && runs=(${(M)runs:#app-test.apk *})
[[ -n ${3:-} ]] && runs=(${(M)runs:#*$3*})
(( $#runs )) || { print -u2 "refused: no run is named like ${3:-}"; exit 2 }
[[ -f $folder/app.apk ]] || { print -u2 "refused: no $folder/app.apk"; exit 2 }
for run in $runs; do [[ -f $folder/${run%% *} ]] || { print -u2 "refused: no $folder/${run%% *}"; exit 2 }; done
# The list must have come, and Android itself is always in it: no answer does not mean "not there".
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
for id in $app ${${(@)runs#* }%% *}; do
  (( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }
done
phone_awake || exit 2

ours=()
finish() {
  local id
  for id in $ours; do adb uninstall $id >/dev/null || print -u2 "NOT REMOVED: $id"; done
  for id in $ours; do on dumpsys activity recents | tr -d '\r' | grep '^ *\* Recent #' | grep -qE ":${id}[}/ ]" && print -u2 "STILL IN RECENTS: $id"; done
}
trap finish EXIT
trap 'exit 130' INT TERM HUP
install() { (( $ours[(Ie)$2] )) && return; phone_install $folder/$1 $2 || { print "FAILED $1 was not installed"; exit 1 }; ours+=($2) }

print "Android $(on getprop ro.build.version.release | tr -d '\r'), API $(on getprop ro.build.version.sdk | tr -d '\r')"
install app.apk $app
failures=0
for run in $runs; do
  parts=(${=run})
  install $parts[1] $parts[2]
  keep=() runner=androidx.test.runner.AndroidJUnitRunner
  [[ $parts[1] == app-test.apk ]] && runner=$app_runner
  [[ $parts[3] == *ThroughRecents* ]] && keep=(--no-restart)
  [[ $parts[3] == *allComeBack ]] || on am force-stop $app
  if (( $#keep )); then
    [[ -z $(on pidof $app | tr -d '\r') ]] || print "       the process did not end"
    # In a task of its own, beside those of the test.
    on am start -W -f 0x18080000 -n $app/com.plainbrowser.app.TestEntry --es plain.args "'[\"-PlainTestStore\", \"-PlainFieldSheet\"]'" >/dev/null
  fi
  began=$EPOCHREALTIME
  # -r names each test as it begins and ends, so a run that is cut short says how far it came.
  for try in 1 2 3; do
    output=$(perl $here/lib/limit.pl 2 $ANDROID_HOME/platform-tools/adb shell am instrument $keep -r -w -e class $parts[3] $parts[2]/$runner </dev/null 2>&1 | tr -d '\r')
    [[ $output == *"read too late for the first frame"* ]] || break
    (( try < 3 )) && print "       again: read too late for the first frame" || print "       skipped: read too late for the first frame, three times"
    on am force-stop $app
  done
  [[ $output == *"the case before left no word"* ]] && print "       skipped: the case before left no word"
  what="$parts[1] ${parts[3]##*[.#]}, $(printf %.0f $(( EPOCHREALTIME - began ))) s"
  if (( parts[4] == 1 )) && [[ $output == *"OK (1 test)"* ]] || [[ $output == *"OK ($parts[4] tests)"* ]] ||
    [[ $parts[3] == *threeWindowsAreLeft && $output == *"all windows are left, and the process ends"* ]]; then
    print "ok     $what: $parts[4]"
  else
    (( failures++ ))
    print "FAILED $what: $(print -r -- $output | grep '^Tests run:' || print 'it did not end')"
    # A status code is the end of a test, or 1 as it begins.
    print -r -- $output | awk -F= '/^INSTRUMENTATION_STATUS: test=/ { name = $2 } /^INSTRUMENTATION_STATUS_CODE: / { split($0, code, ": "); if (code[2] == 1) begun = name; else if (code[2] < 1) { print (code[2] == 0 ? "  passed " : code[2] < -2 ? "  skipped " : "  FAILED ") name; begun = "" } } END { if (begun) print "  NOT ENDED " begun }'
    print -r -- $output | grep -E '^INSTRUMENTATION_STATUS: stack=|^Caused by|crashed|^INSTRUMENTATION_FAILED' | cut -c1-400 | head -20
  fi
  print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: plainNote=/       /p'
done
(( failures )) && { print "FAILED: $failures of ${#runs}"; exit 1 }
print "passed: ${#runs} of ${#runs}"
