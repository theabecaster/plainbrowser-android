#!/bin/zsh
# The engine's profiles over ends and starts of the process: each person's profile is found again, a wipe takes what it says, and a private session leaves nothing
# (docs/plan/02, 2.5). It runs again with each new WebView (docs/testing.md).
#
#   scripts/engine-profiles-phone.sh <web-webview-debug-androidTest.apk, or a folder with web-webview.apk> gate | wipe | private | blocking [<letters>]     ANDROID_SERIAL names the device, awake and unlocked
#
# Each case is a process of its own that ends itself, in the order of the names, with the app's data kept between them. That order is part of the cases: each stands on what the one before left, so never sort them anew. `private abcd` runs those whose names begin so.
# In `gate` the letters after e are costs, which count on a phone alone.
# It installs that one test app, loads pages from the phone itself, and takes the app away again. It changes no setting, and refuses a device that has the app.
# Exit 1: something is not as it must be. Exit 2: refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
here=${0:A:h} apk=${1:?the test app} part=${2:?gate, wipe, private or blocking}
[[ -d $apk ]] && apk+=/web-webview.apk
id=com.plainbrowser.engine.webwebview.test
typeset -A classes=(gate WebViewProfileGateTests wipe WebViewWipeTests private WebViewPrivateSessionTests blocking WebViewBlockingTests)
class=${classes[$part]:?gate, wipe, private or blocking} letters=${3:-a-z}
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null }
source $here/lib/phone-state.zsh

cases=(${(fo)"$(sed -n "s/.*@Test fun \([$letters][0-9][A-Za-z0-9]*\)(.*/\1/p" $here/../engine/web-webview/src/androidTest/kotlin/com/plainbrowser/engine/webwebview/$class.kt)"})
# What sessions cost is a measurement, with a word of its own.
[[ $part == private ]] && cases=(${cases:#m[0-9]*})
(( $#cases )) || { print -u2 "refused: $class has no case for $letters"; exit 2 }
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
for name in $cases; do
  output=$(perl $here/lib/limit.pl 3 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w -e probe $part -e class com.plainbrowser.engine.webwebview.$class#$name $id/androidx.test.runner.AndroidJUnitRunner </dev/null 2>&1 | tr -d '\r')
  # A case that passed ends its process and says so just before.
  if [[ $output == *DIES* && $output != *'FAILURES!!!'* && $output != *'STATUS: stack='* ]]; then
    print "  passed $name"
  else
    (( failures++ ))
    print "  FAILED $name"
    print -r -- $output | grep -E '^INSTRUMENTATION_STATUS: stack=|^Caused by|crashed|^INSTRUMENTATION_FAILED' | cut -c1-2000 | head -8
  fi
  print -r -- $output | grep -E '^# (GONE|LEFT|LISTED|a worker|the workers?)' | cut -c1-600
done
print "$(( $#cases - failures )) of $#cases passed"
(( failures )) && exit 1
print "passed"
