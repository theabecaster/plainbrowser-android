#!/bin/zsh
# The phone half of gate G4 without its build: database.sh <folder> <search|rows|cache|hooks>..., for the phone in ANDROID_SERIAL.
# The folder is what the database lane's `pixel.sh --build-only` leaves in bench/build/phone; this is the end of that script, and phone.py
# takes away what is still on the phone when this is cut off.
set -eu
files=$1; shift
for name in "$@"; do [[ $name == (search|rows|cache|hooks) ]] || { print -u2 "database.sh: not a measurement: $name"; exit 64 }; done
adb=${ANDROID_HOME:?}/platform-tools/adb
: ${ANDROID_SERIAL:?}
there=$($adb shell mktemp -d /data/local/tmp/plain-sp3.XXXXXX | tr -d '\r')
[[ $there =~ '^/data/local/tmp/plain-sp3\.[A-Za-z0-9]+$' ]] || { print -u2 "database.sh: no folder on the phone"; exit 1 }
trap '$adb shell rm -rf "$there"' EXIT
$adb push $files/bench.jar.zip $there/bench.jar >/dev/null
for library in $files/*.so; do $adb push $library $there/ >/dev/null; done
# ART refuses a dex file that its own user can write to.
$adb shell chmod 444 $there/bench.jar
$adb shell "cd $there && LD_LIBRARY_PATH=$there CLASSPATH=$there/bench.jar timeout 780 app_process -Djava.library.path=$there $there com.plainbrowser.bench.sqlite.MainKt $there/data $*"
