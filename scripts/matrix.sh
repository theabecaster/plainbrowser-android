#!/bin/zsh
# The device matrix (docs/device-matrix.md): takes the pictures of CaptureTests on every screen that Plain supports, one emulator at a time, and makes a contact
# sheet for each screen, with every row side by side. The lead reads the sheets; nothing is compared by itself.
#   scripts/matrix.sh [--quick | --full | --rows <row,row>] [--lang es] [--out <folder>] [--host <mac1|mac2>] [--no-build]
#   scripts/matrix.sh --sheets-only [--out <folder>]
#   --quick      every kind of screen (default); before a change of the interface is handed back
#   --full       large text, night, contrast, landscape and the rest too; once per release
#   --rows       these rows of scripts/lib/matrix-rows.tsv
#   --lang       the rows in this language; a row with a language of its own keeps it
#   --out        default build/matrix. It must be new, empty or an earlier run's
#   --no-build   the apps of the last run, from build/matrix-apps on the test Mac
# Output: <out>/<row>/<screen>.png, <out>/sheets/<screen>.png, <out>/<row>/test.log and <out>/summary.txt. Ends with 0 when every row asked for was captured.
# MATRIX_ROWS says how many rows share one start of an emulator, which stays under 290 s: a row takes about 10. The sheets need Python with Pillow on this Mac.
# PLAIN_BUILD_JOB and PLAIN_EMULATOR_JOB name another way into the queue: a program that is given the lane and the command.
set -euo pipefail
cd ${0:A:h:h}
usage() { sed -n '2,15p' scripts/matrix.sh | sed 's/^# \{0,1\}//' >&2; exit 2 }
which=quick language="" out=build/matrix host=${PLAIN_TEST_HOST:-mac2} build=1 only=0
while (( $# )); do
  case $1 in
    --quick|--full) which=${1#--} ;;
    --rows) (( $# > 1 )) || usage; which=$2; shift ;;
    --lang) (( $# > 1 )) || usage; language=$2; shift ;;
    --out) (( $# > 1 )) || usage; out=$2; shift ;;
    --host) (( $# > 1 )) || usage; host=$2; shift ;;
    --no-build) build=0 ;;
    --sheets-only) only=1 ;;
    *) usage ;;
  esac
  shift
done
[[ $host == (mac1|mac2) ]] || { print -u2 "matrix: --host is mac1 or mac2"; exit 2 }
[[ -z $language || $language == [a-z][a-z] ]] || { print -u2 "matrix: --lang es"; exit 2 }
if (( only )); then
  [[ -f $out/summary.txt ]] || { print -u2 "matrix: no run in $out"; exit 1 }
  exec python3 -B scripts/lib/matrix.py sheets $out
fi
rows=$(python3 -B scripts/lib/matrix.py rows $which ${language:+--lang} $language)
waits=$(python3 -B scripts/lib/matrix.py waits $which)
python3 -c 'import PIL' 2>/dev/null || { print -u2 "matrix: this Mac's python3 has no Pillow, so there would be no sheets"; exit 2 }
if [[ -d $out && -n $(ls -A $out) ]]; then
  [[ -f $out/summary.txt ]] || { print -u2 "matrix: $out holds something else; name another folder"; exit 2 }
  rm -r -- $out
fi
mkdir -p $out
print "matrix: this run did not end" >$out/summary.txt

lane=${${PLAIN_LANE:-${PWD:t}}#android-}
[[ $lane =~ '^[A-Za-z0-9._-]+$' ]] || { print -u2 "matrix: the lane is android-<worktree>"; exit 2 }
queue=~/.claude/scripts/plain-remote.zsh
ssh_host=$(zsh $queue --hosts | awk -v h=$host '$1 == h { print $2 }')
there=plain-lanes/android-$lane/build/matrix-shots
setup='export JAVA_HOME=/Library/Java/JavaVirtualMachines/zulu-17.jdk/Contents/Home ANDROID_HOME=$HOME/Library/Android/sdk GRADLE_USER_HOME=$HOME/Library/Caches/plain-android-gradle PYTHONDONTWRITEBYTECODE=1;'
build_job() { if [[ -n ${PLAIN_BUILD_JOB:-} ]]; then $PLAIN_BUILD_JOB $lane "$1"; else PLAIN_REMOTE_KIND=build zsh $queue $host android-$lane "$1"; fi }
emulator_job() { if [[ -n ${PLAIN_EMULATOR_JOB:-} ]]; then $PLAIN_EMULATOR_JOB $lane "$1"; else zsh $queue $host android-$lane "$1"; fi }

if (( build )); then
  build_job "$setup perl scripts/lib/limit.pl 14 zsh scripts/lib/matrix-build.zsh" || { print -u2 "matrix: the apps were not built"; exit 1 }
fi
isBad=0 number=0
for phone in ${(fu)"$(print -r -- $rows | cut -f2)"}; do
  names=(${(f)"$(print -r -- $rows | awk -F '\t' -v phone=$phone '$2 == phone { print $1 }')"})
  while (( $#names )); do
    some=(${names[1,${MATRIX_ROWS:-18}]})
    names=(${names[$#some+1,-1]})
    number=$(( number + 1 ))
    print "matrix: emulator $number, $phone: $some"
    # A folder of its own for each start, emptied first: an old picture cannot come back.
    shots=build/matrix-shots/$number
    emulator_job "$setup [ ! -d $shots ] || rm -r -- $shots; perl scripts/lib/limit.pl 5 scripts/avd-set.sh --run $phone zsh scripts/lib/matrix-shoot.zsh build/matrix-apps $shots ${(j:,:)some} $language" || isBad=1
    rsync -az $ssh_host:$there/$number/ $out/ || isBad=1
  done
done

for name in ${(f)"$(print -r -- $rows | cut -f1)"}; do
  if [[ -s $out/$name.txt ]]; then cat $out/$name.txt; rm -- $out/$name.txt; else print "$name: NOT captured: nothing came back"; fi
done >$out/summary.txt
[[ -z $waits ]] || print -r -- $waits | awk -F '\t' '{ print $1 ": NOT captured: it waits for " $2 }' >>$out/summary.txt
print "commit $(git rev-parse --short HEAD)$([[ -z $(git status --porcelain) ]] || print ' and uncommitted files')${language:+, in $language}" >>$out/summary.txt
python3 -B scripts/lib/matrix.py sheets $out >>$out/summary.txt || isBad=1
cat $out/summary.txt
! grep -qE ': (NOT captured|FAILED)' $out/summary.txt || isBad=1
exit $isBad
