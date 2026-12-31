#!/bin/zsh
# A waiting place on test Mac 2 (docs/development.md, "The engine spike"). `ticket.sh send <exported pages> '<parts>'`, here, brings the
# finished apps and the pages there; `ticket.sh`, there, in a queue job, runs them, or ends at once with 3 when nothing is ready or the sources are not the apps' own.
# `ticket.sh built <commit> '<parts>'`, there, at the end of a build job, says that the apps built there are ready.
# `ticket.sh fetch`, here, brings the apps that were built there.
# `ticket.sh run <pieces>`, there: other pieces than the note names.
# `ticket.sh database`, there: only the measurement for gate G4, from build/pixel-database.
# The queue copies the sources itself when the job starts, and takes away what is not in the worktree: only build/ is left alone.
set -uo pipefail
cd ${0:A:h:h:h}
note=build/ticket lane=plain-lanes/android-engine-spike
sources() { ( cd spikes/engine && find driver pages reference-pages.tsv */src -type f ! -name '*.pyc' ! -name .DS_Store | LC_ALL=C sort | xargs shasum | shasum | cut -c1-12 ) }

if [[ ${1:-} == send ]]; then
  set -e
  host=$(~/.claude/scripts/plain-remote.zsh --resolve mac2 | awk '{print $2}')
  ssh $host "rm -f $lane/$note; mkdir -p $lane/build"
  for part in server/build/install app/build/outputs/apk/webview/measure eye/build/outputs/apk/debug; do
    ssh $host "mkdir -p $lane/spikes/engine/$part"
    rsync -az --delete spikes/engine/$part/ $host:$lane/spikes/engine/$part/
  done
  [[ -s $2/index.json ]]
  rsync -az --delete $2/ $host:$lane/build/test-pages/
  ssh $host "echo '$(sources) $(git rev-parse --short HEAD) $3' > $lane/$note && cat $lane/$note"
  exit
fi

if [[ ${1:-} == built ]]; then
  mkdir -p build && echo "$(sources) $2 $3" > $note && cat $note
  exit
fi

if [[ ${1:-} == fetch ]]; then
  set -e
  host=$(~/.claude/scripts/plain-remote.zsh --resolve mac2 | awk '{print $2}')
  ssh $host "cat $lane/$note"
  [[ $(ssh $host "cut -d' ' -f1 $lane/$note") == $(sources) ]] || { echo "the apps there are not from these sources"; exit 3 }
  for part in spikes/engine/{server/build/install,app/build/outputs/apk/webview/measure,eye/build/outputs/apk/debug} build/test-pages; do
    mkdir -p $part && rsync -az --delete $host:$lane/$part/ $part/
  done
  exit
fi

# In avd-set.sh's hands: ANDROID_SERIAL is the emulator. `session <parts>` runs the phone's own script, `after-...` cuts it off in one way.
if [[ ${1:-} == on-the-emulator ]]; then
  shift
  phone=(python3 -B spikes/engine/driver/phone.py $ANDROID_SERIAL --pages build/test-pages --out spikes/engine/build/phone)
  adb=($ANDROID_HOME/platform-tools/adb -s $ANDROID_SERIAL)
  look() {
    echo "seen without phone.py: packages, files, setting, processes, ports, free space"
    $adb shell "pm list packages com.plainbrowser; ls -A /data/local/tmp; settings get global stay_on_while_plugged_in; ps -A -o ARGS | grep '[a]pp_process'; df -k /data | tail -1"
    $adb reverse --list
  }
  case $1 in
    session) exec $phone "${@:2}" ;;
    watched)    # the same, and what became of the space, by everything the shell may see; only for an emulator, since it names every app
      all() {
        $adb shell "pm list packages -f --show-versioncode | sort; du -sk /data/* /data/misc/* /data/system/* /sdcard /data/local/tmp 2>/dev/null; dumpsys diskstats | head -30; df -k /data | tail -1"
      }
      mkdir -p build/space; all > build/space/before.txt; $phone "${@:2}"; code=$?
      all > build/space/after.txt; sleep 40; all > build/space/later.txt
      echo "what is different after the session"; diff build/space/before.txt build/space/after.txt | cut -c1-300 | head -60
      echo "and 40 s later"; diff build/space/after.txt build/space/later.txt | cut -c1-300 | head -40
      look; exit $code ;;
    after-term)
      $phone cover & child=$!; sleep 45; kill -TERM $child; wait $child; echo "after TERM: exit $?"; look; exit ;;
    after-heat)
      $phone cover & child=$!; sleep 45; $adb shell dumpsys battery set temp 450; wait $child; echo "after 45 degrees: exit $?"
      $adb shell dumpsys battery reset; look; exit ;;
    after-error)
      python3 -B spikes/engine/driver/phone.py $ANDROID_SERIAL --pages /nowhere --out spikes/engine/build/phone cover; echo "after an error in a part: exit $?"
      look; exit ;;
    *) exec python3 -B spikes/engine/driver/run.py --build measure --pages build/test-pages --out spikes/engine/build/runs "$@" ;;
  esac
fi

if [[ ${1:-} == database ]]; then      # needs no app of ours, only the database lane's finished files
  [[ -s build/pixel-database/bench.jar.zip ]] || { echo "the database's files are not here"; exit 3 }
  parts="session --database build/pixel-database database"
else
  [[ -s $note ]] || { echo "nothing is ready"; exit 3 }
  read -r wanted commit parts < $note
  [[ ${1:-} == run ]] && parts=${*:2}
  # A build of these sources may be running in the other slot: it gets the time that it takes.
  for (( tries = 0; tries < 16; tries++ )); do
    [[ $(sources) == $wanted ]] && break
    sleep 15; read -r wanted commit parts < $note; [[ ${1:-} == run ]] && parts=${*:2}
  done
  [[ $(sources) == $wanted ]] || { echo "the sources are not those of the apps ($commit)"; exit 3 }
  [[ -s build/test-pages/index.json ]] || { echo "the pages are not here"; exit 3 }
  echo "commit $commit: $parts"
fi
export JAVA_HOME=/Library/Java/JavaVirtualMachines/zulu-17.jdk/Contents/Home ANDROID_HOME=$HOME/Library/Android/sdk
# Each piece on a clean emulator of its own, one after the other, named with commas between them.
rc=0
for piece in ${(s:,:)parts}; do
  echo "== $piece"
  # 14 minutes for all of them. avd-set.sh gets the alarm, its emulator and the scripts below it end when they see that it is gone.
  (( SECONDS < 830 )) || { echo "no time left"; rc=142; break }
  perl -e 'alarm shift; exec @ARGV' $(( 840 - SECONDS )) scripts/avd-set.sh --run phone:37.2 spikes/engine/ticket.sh on-the-emulator ${=piece}; code=$?
  (( code == 0 )) || rc=$code
  echo "== $piece: exit $code, $SECONDS s since the job began"
done
echo "RC-run $rc"
exit $rc
