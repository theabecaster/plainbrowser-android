#!/bin/zsh -f
# Shoots rows of the screen matrix on one emulator, one after the other (scripts/matrix.sh starts it, inside scripts/avd-set.sh --run).
#
#   scripts/lib/matrix-shoot.zsh <folder with app.apk and uitests.apk> <out> <row>[,<row>...] [<language>]
#
# <out>/<row>/ gets the pictures and test.log, <out>/<row>.txt one line: passed, or why there is no picture. A row that no time is left for says so.
# Every row sets every setting, so none keeps something of the one before. The emulator goes back to its clean state by itself; a person's phone is refused.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
folder=${1:?the folder with the two APKs} out=${2:?} names=${3:?the rows} language=${4:-}
here=${0:A:h}
[[ $ANDROID_SERIAL == emulator-* ]] || { print -u2 "refused: the matrix changes the size of the screen, and only an emulator's"; exit 2 }
adb() { $ANDROID_HOME/platform-tools/adb "$@" }
on() { adb shell "$@" </dev/null | tr -d '\r' }
source $here/phone-state.zsh
zmodload zsh/datetime
app=com.plainbrowser.app.dev seconds=${MATRIX_SECONDS:-230} isBad=0
aapt=($ANDROID_HOME/build-tools/*/aapt2(Nn))
tests=$($aapt[-1] dump packagename $folder/uitests.apk) || exit 2
rows=$(python3 -B $here/matrix.py rows $names ${language:+--lang} $language) || exit 2
began=$EPOCHREALTIME
mkdir -p $out
on input keyevent WAKEUP
on wm dismiss-keyguard
phone_awake || exit 1
# SystemUI hears a moment later that its demo is allowed: said only with the first row, that one kept the real clock.
phone_quiet
phone_install $folder/app.apk $app && phone_install $folder/uitests.apk $tests || { print "matrix: the apps were not installed"; exit 1 }
pages=no
python3 -B $here/web_floor.py >/dev/null 2>&1 && pages=yes

# <settings> <word>: whether the row has it; `value` for font and lang.
has() { [[ ,$1, == *,$2,* ]] }
value() { local one; for one in ${(s:,:)1}; do [[ $one != $2=* ]] || print -r -- ${one#*=}; done }
dress() {
  local pixels=$1 dpi=$2 settings=$3 bar=gestural scale=1 night=no contrast=0.0 mirrored=false hinge=180 name
  local spoken=$(value $settings lang) font=$(value $settings font)
  has $settings buttons && bar=threebutton
  has $settings still && scale=0
  has $settings half && hinge=90
  has $settings night && night=yes
  has $settings contrast && contrast=1.0
  on wm size $pixels
  on wm density $dpi
  on cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.$bar
  on cmd uimode night $night
  # Only an emulator that folds has a hinge; any other says so in settings.log.
  adb emu sensor set hinge-angle0 $hinge </dev/null
  on settings put secure contrast_level $contrast
  on settings put system font_scale ${font:-1.0}
  for name in window_animation_scale transition_animation_scale animator_duration_scale; do on settings put global $name $scale; done
  has $settings mirrored && mirrored=true
  on setprop debug.force_rtl $mirrored
  on cmd locale set-app-locales $app --user current ${spoken:+--locales} $spoken
  phone_quiet
}

for row in ${(f)rows}; do
  parts=("${(@ps:\t:)row}")
  name=$parts[1] pixels=$parts[3] dpi=$parts[4] settings=$parts[5] start=$EPOCHREALTIME
  if (( start - began > seconds )); then
    print "$name: NOT captured: no time was left on this emulator" | tee $out/$name.txt
    isBad=1
    continue
  fi
  mkdir -p $out/$name
  dress $pixels $dpi $settings >$out/$name/settings.log 2>&1
  shown=$pixels
  has $settings turned && shown=${pixels#*x}x${pixels%x*}
  # What a failed run of this row left would count as a picture of this one.
  on rm -rf /sdcard/Android/data/$tests/files/matrix/$name
  perl $here/limit.pl 2 $ANDROID_HOME/platform-tools/adb shell am instrument -r -w -e class com.plainbrowser.uitests.CaptureTests -e matrixRow $name -e matrixPixels $shown \
    -e matrixDpi $dpi -e matrixSettings $settings -e matrixPages $pages $tests/androidx.test.runner.AndroidJUnitRunner </dev/null 2>&1 | tr -d '\r' >$out/$name/test.log
  took=$(printf '%.0f' $(( EPOCHREALTIME - start )))
  adb pull /sdcard/Android/data/$tests/files/matrix/$name/. $out/$name/ >/dev/null 2>&1
  said=$(grep -c 'plainNote=picture ' $out/$name/test.log)
  files=($out/$name/*.png(N))
  if grep -qE '^OK \(' $out/$name/test.log && (( said > 0 && said == $#files )); then
    print "$name: passed, $said pictures, $took s" | tee $out/$name.txt
  else
    # A picture of a row that failed proves nothing: it must not stand on a sheet beside good ones.
    mkdir -p $out/$name/failed
    (( ! $#files )) || mv $files $out/$name/failed/
    why=$(grep -m1 -E '^INSTRUMENTATION_STATUS: stack=|^INSTRUMENTATION_FAILED|shortMsg=' $out/$name/test.log | cut -c1-300)
    print -r -- "$name: FAILED, $said pictures said and $#files there, $took s: ${why:-see test.log}" | tee $out/$name.txt
    isBad=1
  fi
done
exit $isBad
