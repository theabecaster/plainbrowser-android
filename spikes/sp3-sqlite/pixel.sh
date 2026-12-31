#!/bin/zsh
# The phone half of gate G4: builds the measurements for arm64, runs them on the connected phone from
# a new folder of their own with app_process, and removes that folder. It installs no app and changes no setting.
#
#   pixel.sh --build-only                 needs no phone
#   pixel.sh [-s <serial>] [search|rows|cache|hooks ...]
#
# A build job of the shared queue on this Mac, and only while the phone may be used.
set -eu
spike="${0:A:h}"
sdk="${ANDROID_HOME:?}"
only_build=
device=()
while [[ $# -gt 0 ]]; do
    case "$1" in
        --build-only) only_build=1; shift ;;
        -s) device=(-s "${2:?a serial}"); shift 2 ;;
        *) break ;;
    esac
done
# They become part of a command on the phone, so nothing but these.
for name in "$@"; do
    [[ "$name" == (search|rows|cache|hooks) ]] || { print -u2 "pixel.sh: not a measurement: $name"; exit 64; }
done

"$spike/run.sh" :bench:phoneFiles
phone="$spike/bench/build/phone"
"$sdk/build-tools/36.0.0/d8" --release --min-api 35 --lib "$sdk/platforms/android-37.2/android.jar" \
    --output "$phone/bench.jar.zip" "$phone"/*.jar
ls -l "$phone/bench.jar.zip" "$phone"/*.so | awk '{print $5, $NF}' | sed "s|$phone/||"
[[ -z "$only_build" ]] || exit 0

adb=("$sdk/platform-tools/adb" $device)
there=$($adb shell mktemp -d /data/local/tmp/plain-sp3.XXXXXX | tr -d '\r')
[[ "$there" =~ '^/data/local/tmp/plain-sp3\.[A-Za-z0-9]+$' ]] || { print -u2 "pixel.sh: no folder on the phone"; exit 1; }
# Only now, and only this folder: it did not exist before this run.
trap '$adb shell rm -rf "$there"' EXIT
$adb push "$phone/bench.jar.zip" "$there/bench.jar" >/dev/null
for library in "$phone"/*.so; do $adb push "$library" "$there/" >/dev/null; done
# ART refuses a dex file that its own user can write to.
$adb shell chmod 444 "$there/bench.jar"
$adb shell getprop ro.product.model
$adb shell dumpsys battery | grep -E "level|temperature|powered"
$adb shell "cd $there && LD_LIBRARY_PATH=$there CLASSPATH=$there/bench.jar timeout 780 app_process -Djava.library.path=$there $there com.plainbrowser.bench.sqlite.MainKt $there/data $*"
$adb shell dumpsys battery | grep -E "level|temperature"
