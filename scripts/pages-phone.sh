#!/bin/zsh
# Runs the tests of real pages in Plain's own windows (`PagesOnThePhoneTest`, `KeysOnThePhoneTest` for who gets a keyboard's keys, `KeyboardOnThePhoneTest` for what a page has beside the bar and the keyboard, `SignsOnThePhoneTest` for the clock over a page, whose pictures come into `shots/signs`, `PageAreaTest` for where they
# stand, `BarOnThePhoneTest` for the bar over them, `MenuOverAPageTest` for a page behind a menu's glass, and `FailedLoadsOnThePhoneTest` for what stands there when none came, `StoppedPagesOnThePhoneTest` for one that Plain's rules stopped, whose pictures come into `shots/stopped`, `EndedPagesOnThePhoneTest` for one whose process ended, and `HistoryInAWindowTest`, `StartPageInAWindowTest`, `FavoritesInAWindowTest`, `ReadingListInAWindowTest` and `SettingsInAWindowTest` for the way from More to a page, `DownloadsInAWindowTest` for the way to a file, `PrivacyReportInAWindowTest` for the trackers that were stopped on one, `DesktopSiteOnThePhoneTest` for the switch that brings the other page, and `ClearInAWindowTest` and `ClearAfterTheProcessTest` for Clear History and Data; docs/plan/02, step 7.3, and 03, 2.9.1),
# on an emulator also `FilesForOtherAppsTest` for what another app gets of a file, `PrivateCoverOnThePhoneTest` for what Recents shows of a private window (03, 2.7 item 1),
# `TabPicturesOnThePhoneTest` for the pictures of tabs, whose private ones are in no file, with stills in `shots/pictures` (docs/plan/02, WE-064), `DownloadsOnThePhoneTest` for a file from its page to its folder, and then of a tab that comes from the disk (`PagesAfterTheProcessTest`), and of private ones that do not (`PrivateLockAfterTheProcessTest`). `bar` is the bar that goes with the page's scroll, the pull and the turn of the phone (`BarAndScrollOnThePhoneTest`, `BarStaysAndReturnsOnThePhoneTest`, `BarAndTabPicturesOnThePhoneTest`, `TurnOnThePhoneTest`, `BarUnderTheLockOnThePhoneTest`), whose pictures come into `shots/bar`; it turns motion off and on, so it is for an emulator. `looks` alone runs `PageAppearanceOnThePhoneTest`, which changes how sites look, and `ground` alone `PageGroundOnThePhoneTest`, what stands under a page until it draws: its slow pages take minutes of their own.
#
#   scripts/pages-phone.sh <folder> [pages | pictures | beside | sheets | bar | keys | settings | clear | keyboard | signs | failed | desktop | ground | looks | downloads | links-and-neighbours | <name of one test of the first>]     ANDROID_SERIAL names the device, which is awake and unlocked
#
# The folder holds app.apk (Plain Dev, debug) and app-test.apk. It refuses a device that has one of the two apps: its data is somebody's. It installs them, runs
# the tests, the last four in a process each, and takes them away. `pages`, `pictures`, `beside` and `sheets` are the four parts of the whole, each for an emulator of its own. The pages come from the test, one plays silence, and it changes no setting. About nine minutes; `keys` alone half a one.
# Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} folder=${1:?the folder with the two APKs} app=com.plainbrowser.app.dev
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh

for file in app.apk app-test.apk; do [[ -f $folder/$file ]] || { print -u2 "refused: no $folder/$file"; exit 2 }; done
# Android itself is always in the list: no answer does not mean "not there".
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
for id in $app $app.test; do (( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }; done
phone_awake || exit 2
python3 -B $here/lib/web_floor.py || exit 2
ours=()
finish() { local id; for id in $ours; do adb uninstall $id >/dev/null || print -u2 "NOT REMOVED: $id"; done }
trap finish EXIT
trap 'exit 130' INT TERM HUP
ours=($app); phone_install $folder/app.apk $app || { print "FAILED: app.apk was not installed"; exit 1 }
ours+=($app.test); phone_install $folder/app-test.apk $app.test || { print "FAILED: app-test.apk was not installed"; exit 1 }

print "Android $(on getprop ro.build.version.release | tr -d '\r'), $(on dumpsys webviewupdate | tr -d '\r' | sed -n 's/^ *Current WebView package (name, version): /WebView /p')"
run() { perl $here/lib/limit.pl $1 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w -e class $2 $app.test/com.plainbrowser.app.JoiningRunner </dev/null 2>&1 | tr -d '\r' }
# A round expects of a row what stands outside every word, so each part stands behind its own, and without a word all four run.
tests=() sheets=
if [[ ${2:-} == (|pages) ]]; then tests+=(com.plainbrowser.app.PagesOnThePhoneTest,com.plainbrowser.app.KeysOnThePhoneTest,com.plainbrowser.app.PageAreaTest,com.plainbrowser.app.BarOnThePhoneTest,com.plainbrowser.app.MenuOverAPageTest,com.plainbrowser.app.FailedLoadsOnThePhoneTest); fi
if [[ ${2:-} == (|pictures) ]]; then tests+=(com.plainbrowser.app.TabPicturesOnThePhoneTest,com.plainbrowser.app.DownloadsOnThePhoneTest); fi
# The third looks at the picture of Recents, where a person's own apps stand, the fourth tells Android which app owns a link, and the fifth has the computer for a neighbour: only on an emulator.
if [[ ${2:-} == (|beside) ]]; then tests+=(com.plainbrowser.app.KeyboardOnThePhoneTest,com.plainbrowser.app.SignsOnThePhoneTest); [[ $ANDROID_SERIAL != emulator-* ]] || tests+=(com.plainbrowser.app.PrivateCoverOnThePhoneTest,com.plainbrowser.app.AppLinksOnThePhoneTest,com.plainbrowser.app.LocalNetworkOnThePhoneTest); fi
# These have the sheet of More itself and the others a stand-in for it: launch words that one process cannot both have.
if [[ ${2:-} == (|sheets) ]]; then sheets=com.plainbrowser.app.StoppedPagesOnThePhoneTest,com.plainbrowser.app.EndedPagesOnThePhoneTest,com.plainbrowser.app.HistoryInAWindowTest,com.plainbrowser.app.StartPageInAWindowTest,com.plainbrowser.app.FavoritesInAWindowTest,com.plainbrowser.app.ReadingListInAWindowTest,com.plainbrowser.app.SettingsInAWindowTest,com.plainbrowser.app.PrivacyReportInAWindowTest,com.plainbrowser.app.ClearInAWindowTest,com.plainbrowser.app.DesktopSiteOnThePhoneTest; fi
if [[ ${2:-} == settings ]]; then tests=com.plainbrowser.app.SettingsInAWindowTest; elif [[ ${2:-} == clear ]]; then sheets=com.plainbrowser.app.ClearInAWindowTest; elif [[ ${2:-} == keys ]]; then tests=com.plainbrowser.app.KeysOnThePhoneTest; elif [[ ${2:-} == keyboard ]]; then tests=com.plainbrowser.app.KeyboardOnThePhoneTest; elif [[ ${2:-} == signs ]]; then tests=com.plainbrowser.app.SignsOnThePhoneTest; elif [[ ${2:-} == failed ]]; then tests=com.plainbrowser.app.FailedLoadsOnThePhoneTest sheets=com.plainbrowser.app.StoppedPagesOnThePhoneTest,com.plainbrowser.app.EndedPagesOnThePhoneTest; elif [[ ${2:-} == desktop ]]; then tests=() sheets=com.plainbrowser.app.DesktopSiteOnThePhoneTest; elif [[ ${2:-} == ground ]]; then tests=com.plainbrowser.app.PageGroundOnThePhoneTest; elif [[ ${2:-} == bar ]]; then tests=com.plainbrowser.app.BarAndScrollOnThePhoneTest,com.plainbrowser.app.BarStaysAndReturnsOnThePhoneTest,com.plainbrowser.app.BarAndTabPicturesOnThePhoneTest,com.plainbrowser.app.TurnOnThePhoneTest,com.plainbrowser.app.BarUnderTheLockOnThePhoneTest; elif [[ ${2:-} == looks ]]; then tests=com.plainbrowser.app.PageAppearanceOnThePhoneTest; elif [[ ${2:-} == links-and-neighbours ]]; then tests=com.plainbrowser.app.AppLinksOnThePhoneTest,com.plainbrowser.app.LocalNetworkOnThePhoneTest; elif [[ ${2:-} != (|pages|pictures|beside|sheets|downloads) ]]; then tests="com.plainbrowser.app.PagesOnThePhoneTest#$2"; fi
# Another run's crash is none of ours.
begun=$(on date +%s.000 | tr -d '\r')
isBad=0
judge() {
  print -r -- $output | awk -F= '/^INSTRUMENTATION_STATUS: test=/ { name = $2 } /^INSTRUMENTATION_STATUS_CODE: / { split($0, code, ": "); if (code[2] == 1) begun = name; else if (code[2] < 1) { print (code[2] == 0 ? "  passed " : code[2] < -2 ? "  skipped " : "  FAILED ") name; begun = "" } } END { if (begun) print "  NOT ENDED " begun }'
  print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: plainNote=/  noted: /p'
  if print -r -- $output | grep -q '^OK ('; then print "passed: $(print -r -- $output | grep '^OK (')"; return; fi
  isBad=1
  print -r -- $output | grep -A6 -E '^INSTRUMENTATION_STATUS: stack=|^Caused by|crashed|^INSTRUMENTATION_FAILED|^INSTRUMENTATION_RESULT' | cut -c1-4000 | head -60
}
(( $#tests )) && { output=$(run 10 ${(j:,:)tests}); judge }
[[ ${2:-} == looks ]] && print -r -- $output | sed -n 's/^INSTRUMENTATION_STATUS: plainNote=/       /p'
[[ -n $sheets ]] && { on am force-stop $app; output=$(run 5 $sheets); judge }
# The first download of a process, with nothing read before it: a debug app stops at a read on the main thread.
if [[ ${2:-} == (|sheets|downloads) ]]; then on am force-stop $app; output=$(run 2 com.plainbrowser.app.DownloadsInAWindowTest); judge; fi
# Its files stand in the phone's own Downloads.
if [[ $ANDROID_SERIAL == emulator-* && ${2:-} == (|sheets|downloads) ]]; then on am force-stop $app; output=$(run 2 com.plainbrowser.app.FilesForOtherAppsTest); judge; fi
[[ ${2:-} == (|beside|signs) ]] && { mkdir -p shots; adb pull /sdcard/Android/data/$app/files/signs shots/ >/dev/null }
[[ ${2:-} == (|pictures) ]] && { mkdir -p shots; adb pull /sdcard/Android/data/$app/files/pictures shots/ >/dev/null }
[[ ${2:-} == (|sheets|failed) ]] && { mkdir -p shots; adb pull /sdcard/Android/data/$app/files/stopped shots/ >/dev/null }
[[ ${2:-} == looks ]] && { mkdir -p shots; adb pull /sdcard/Android/data/$app/files/looks shots/ >/dev/null }
[[ ${2:-} == bar ]] && { mkdir -p shots; adb pull /sdcard/Android/data/$app/files/bar shots/ >/dev/null }
# The permission cannot be taken back in a running process.
if [[ $ANDROID_SERIAL == emulator-* && ${2:-} == (|beside|links-and-neighbours) ]]; then on pm revoke $app android.permission.ACCESS_LOCAL_NETWORK; on am force-stop $app; output=$(run 1 com.plainbrowser.app.LocalNetworkBesideSettingsTest); judge; fi
# Each a process of its own: each finds on the disk what the one before left.
if [[ ${2:-} == (|sheets) ]]; then for one in PagesAfterTheProcessTest#{oneTabIsLeft,itsPageIsOnTheScreenByItself} PrivateLockAfterTheProcessTest#{lockedTabsAreLeft,nothingOfThemComesBack}; do on am force-stop $app; output=$(run 1 com.plainbrowser.app.$one); judge; done; fi
if [[ ${2:-} == (|sheets|clear) ]]; then for one in aClearIsCutShort theNextStartFinishesItBeforeAPageComes thenTheFirstFrameNamesNoPage; do on am force-stop $app; output=$(run 1 com.plainbrowser.app.ClearAfterTheProcessTest#$one); judge; done; fi
(( isBad )) || exit 0
adb logcat -d -b crash -T $begun | cut -c1-240 | grep -A18 "$app" | head -40
print "FAILED"
exit 1
