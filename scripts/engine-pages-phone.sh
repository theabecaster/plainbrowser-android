#!/bin/zsh
# Runs what only a real WebView can show of the engine module (`WebViewPageTests`, `WebViewTabStateTests`, `WebViewGroundTests`, `WebViewDecisionsTests`, `WebViewHeldPopupsTests`), and on request the contract cases of the page scripts,
# what `ground.js` costs on a page that changes its root at every frame, what a new tab takes,
# or what the cache for Back gives and loses (no pass or fail).
#
#   scripts/engine-pages-phone.sh <web-webview-debug-androidTest.apk, or a folder with web-webview.apk> [contract | ground | newtab | back | decisions | <class>[#<test>][,<class>...] [<-e pairs of the runner>]]     ANDROID_SERIAL names the device, which is awake and unlocked
#
# It installs that one test app, which has no icon and opens an empty window for each test, loads pages from the phone itself and none from the network, and takes
# the app away again. It changes no setting. It refuses a device that has the app: somebody else's run. A quarter of a minute; the contract cases take some minutes more.
# Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} apk=${1:?the test app}
[[ -d $apk ]] && apk+=/web-webview.apk
id=com.plainbrowser.engine.webwebview.test
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh

[[ -f $apk ]] || { print -u2 "refused: no $apk"; exit 2 }
# Android itself is always in the list: no answer does not mean "not there".
packages=(${(f)"$(on pm list packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print -u2 "refused: the device did not say what is installed"; exit 2 }
(( $packages[(Ie)package:$id] )) && { print -u2 "refused: this device has $id"; exit 2 }
phone_awake || exit 2
python3 -B $here/lib/web_floor.py || exit 2
isOurs=0
finish() { (( isOurs )) && { adb uninstall $id >/dev/null || print -u2 "NOT REMOVED: $id" } }
trap finish EXIT
trap 'exit 130' INT TERM HUP
isOurs=1
phone_install $apk $id || { print "FAILED: the test app was not installed"; exit 1 }

print "Android $(on getprop ro.build.version.release | tr -d '\r'), $(on dumpsys webviewupdate | tr -d '\r' | sed -n 's/^ *Current WebView package (name, version): /WebView /p')"
failures=0
classes=(WebViewPageTests WebViewTabStateTests WebViewGroundTests WebViewDecisionsTests WebViewHeldPopupsTests)
[[ ${2:-} == decisions ]] && classes=(WebViewDecisionsTests)
[[ ${2:-} == contract ]] && classes+=(EngineContractTests WebViewContractTests)
[[ ${2:-} == newtab ]] && classes=(WebViewCosts#ofANewTab)
[[ ${2:-} == back ]] && classes=(WebViewBackCosts)
[[ ${2:-} == ground ]] && classes+=(WebViewCosts#ofAGroundThatChangesAtEveryFrame)
[[ ${2:-} == (WebView|EngineContractTests)* ]] && classes=(${(s:,:)2})
for class in $classes; do
  # -r names each test as it begins and ends, so a run that is cut short says how far it came.
  output=$(perl $here/lib/limit.pl 6 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w ${@:3} -e class com.plainbrowser.engine.webwebview.$class $id/androidx.test.runner.AndroidJUnitRunner </dev/null 2>&1 | tr -d '\r')
  print -r -- $output | awk -F= '/^INSTRUMENTATION_STATUS: test=/ { name = $2 } /^INSTRUMENTATION_STATUS_CODE: / { split($0, code, ": "); if (code[2] == 1) begun = name; else if (code[2] < 1) { print (code[2] == 0 ? "  passed " : code[2] < -2 ? "  skipped " : "  FAILED ") name; begun = "" } } END { if (begun) print "  NOT ENDED " begun }'
  [[ $class == WebView*Costs* || $class == WebViewDecisionsTests* || ${2:-} == (WebView|EngineContractTests)* ]] && print -r -- $output | grep '^# '
  # A case that may try a load again says how often it did.
  [[ $class == WebViewContractTests* && ${2:-} == contract ]] && print -r -- $output | grep '^# .* tries: '
  if [[ $output == *$'\nOK ('* ]]; then
    print "ok     $class: $(print -r -- $output | grep '^OK (')"
  else
    (( failures++ ))
    print "FAILED $class: $(print -r -- $output | grep '^Tests run:' || print 'it did not end')"
    print -r -- $output | grep -E '^INSTRUMENTATION_STATUS: stack=|^Caused by|crashed|^INSTRUMENTATION_FAILED' | cut -c1-4000 | head -20
  fi
done
(( failures )) && exit 1
print "passed"
