#!/bin/zsh
# Proves on a real Android that nothing of a reply or an answer is lost or sent twice when the process ends (docs/plan/01, A1.2). The app is a debug build
# whose store, reader, sender and notices are a test's (app/src/fullDebug). Android ends its process at the place named, and a broadcast or a job starts it again.
# No window is ever opened.
#
#   scripts/app-services-phone.sh <Plain Dev's debug APK> [<group>...]     ANDROID_SERIAL names the device
#
# Groups: first (one reply, always run), starts, replies, answers, bounds, cost. Without a name: all of these.
# Five run only when they are named: deaths, which measures how long a message waits whose process died while it sent (DEATH_RUNS times, DEATH_SECONDS at most,
# in the direct send with the timed work beside it if DEATH_NET is yes, else in the urgent work alone); speed, which measures from the tap to "sent" to a dead process of an
# app that has run before, by the urgent work alone and with the direct send, SPEED_RUNS times each; loop, which lets one message end the process each time for LOOP_SECONDS (400) while Plain is started every 15 s, and counts how often it ends; offline, which turns the network off and on and so needs an emulator, and buckets, which measures how long a message of a
# dead process waits when nothing but Android starts Plain again, in each standby bucket or in those that BUCKETS names. An emulator is taken off its charger for it.
# It refuses a device that has Plain Dev: its data is somebody's. It installs the app, and takes it away again. A case that fails shows its evidence: the
# app's own log lines alone, how its processes ended, their state, its jobs. The first case ends the run when it fails, and so does the third that fails.
# Exit 1: something is not as it must be.
set -u
: ${ANDROID_SERIAL:?} ${ANDROID_HOME:?}
apk=${1:?the debug APK of Plain Dev}; shift
groups=($@); (( $# )) || groups=(starts replies answers bounds cost)
app=com.plainbrowser.app.dev
stopped=0 failures=0 cases=0 failed_cases=0 before=0 name= bucket=active limit=240
(( $groups[(Ie)buckets] )) && limit=420
(( $groups[(Ie)deaths] )) && limit=470
loop_seconds=${LOOP_SECONDS:-400} death_seconds=${DEATH_SECONDS:-140} death_runs=${DEATH_RUNS:-3} death_net=${DEATH_NET:-no}

adb() { $ANDROID_HOME/platform-tools/adb "$@" }
sh() { adb shell "$@" </dev/null }
# The list must have come, and Android itself is always in it: no answer does not mean "not there".
packages=$(sh pm list packages) || { print "refused: the device did not say what is installed"; exit 2 }
packages=(${(f)"$(print -r -- $packages | tr -d '\r')"})
(( $packages[(Ie)package:android] )) || { print "refused: the device did not say what is installed"; exit 2 }
if (( $packages[(Ie)package:$app] )); then
  print "refused: this device has Plain Dev"
  exit 2
fi
emulator=0
[[ $(sh getprop ro.hardware | tr -d '\r') == (ranchu|goldfish) ]] && emulator=1
if (( $groups[(Ie)offline] && ! emulator )); then
  print "refused: \"offline\" changes the network, so it needs an emulator"
  exit 2
fi

finish() {
  (( $groups[(Ie)offline] )) && { sh svc wifi enable; sh svc data enable }
  (( $groups[(Ie)buckets] && emulator )) && sh dumpsys battery reset
  # Only what this run has installed itself.
  (( is_ours )) && adb uninstall $app >/dev/null
  rm -f $answers
}
is_ours=0
answers=$(mktemp)
trap finish EXIT
trap 'exit 130' INT TERM HUP
adb install -t "$apk" >/dev/null || exit 1
is_ours=1
uid=$(sh pm list packages -U $app | tr -d '\r' | sed -n "s/^package:$app uid://p")

log() { sh run-as $app cat files/owed-test/log 2>/dev/null | tr -d '\r' }
count() { log | grep -c -- "$1" }
script() { print -l -- "$@" | adb shell "run-as $app sh -c 'mkdir -p files/owed-test && cat > files/owed-test/script'" }
send() { (( stopped )) || sh am broadcast --include-stopped-packages -n $app/com.plainbrowser.app.OwedTestReceiver --es do $1 --es id ${2:-x} >/dev/null }
fail() { print -r -- "FAILED $name: $1"; (( failures++ )); return 0 }
# said <text in the log> [seconds] [times]: whether it comes in time. A receiver has 8.5 s; whoever waits for a work of WorkManager gives more.
said() {
  local limit=$(( SECONDS + ${2:-10} ))
  while (( SECONDS < limit )); do (( $(count "$1") >= ${3:-1} )) && return 0; sleep 0.2; done
  return 1
}
# The same where the case makes no sense without it: it has failed, and the rest of it is left out.
until_said() {
  (( stopped )) && return 1
  said "$@" && return 0
  fail "waited ${2:-10} s for \"$1\"${3:+, $3 times}"; stopped=1
  return 1
}
# A question that the device did not answer says nothing about the process.
is_gone() {
  local limit=$(( SECONDS + 10 )) now
  while (( SECONDS < limit )); do
    now=" $(sh "pidof $app; echo answered" | tr '\r\n' '  ') "
    [[ $now == *" answered "* && $now != *" $1 "* ]] && return 0
    sleep 0.2
  done
  return 1
}
last_dead() { log | sed -n 's/^died.* in \([0-9]*\) at [0-9]*$/\1/p' | tail -1 }
# The process has ended where the script wanted it. Android may have started another by now.
dies() {
  until_said "^died" 20 || return 1
  is_gone $(last_dead) || { fail "the process outlived its end"; stopped=1; return 1 }
}
# another_process <text in the log>: it was said behind the last death, and never by the process that died there.
another_process() {
  (( stopped )) && return
  local dead=$(last_dead)
  local after=(${(f)"$(log | awk '/^died/ { n = NR } { line[NR] = $0 } END { for (i = n + 1; i <= NR; i++) print line[i] }' | grep -- "$1" | sed -n 's/.* in \([0-9]*\) at [0-9]*$/\1/p' | sort -u)"})
  [[ -n $dead ]] && (( $#after && ! $after[(Ie)$dead] )) || fail "\"$1\" did not come from another process behind the death of ${dead:-none}, but from ${after:-none}"
}
# The jobs of WorkManager that Android still holds for the app, run now. What Android answers is evidence.
force() {
  (( stopped )) && return
  local id
  for id in $(sh dumpsys jobscheduler $app | tr -d '\r' | grep -oE 'JOB [^ ]*u[0-9]+a[0-9]+/[0-9]+' | grep -oE '[0-9]+$' | sort -u); do
    sh cmd jobscheduler run -f -n androidx.work.systemjobscheduler $app $id 2>&1 | tr -d '\r' >> $answers
  done
}

# Everything of our own app, nothing of another: a phone is a person's.
evidence() {
  print -r -- "--- evidence: $name"
  print "steps (pid, ms since the phone started):"; log | sed 's/^/    /'
  print "script file:"; sh run-as $app cat files/owed-test/script 2>&1 | sed 's/^/    /'
  print "processes now: $(sh pidof $app)"
  print "how its processes ended:"
  sh dumpsys activity exit-info $app | tr -d '\r' | grep -E 'timestamp=|reason=|description=|process=' | head -24 | sed 's/^/    /'
  print "process and freezer state:"
  sh dumpsys activity processes $app | tr -d '\r' | grep -iE 'ProcessRecord\{|frozen|freez|curProcState|setProcState|curAdj|curReceivers' | grep -v ' pid 0 ' | head -20 | sed 's/^/    /'
  print "among the frozen apps: $(sh dumpsys activity | tr -d '\r' | grep -A 40 'Apps frozen:' | grep -c "$app")"
  print "standby bucket: $(sh am get-standby-bucket $app | tr -d '\r')"
  print "jobs:"
  sh dumpsys jobscheduler $app | tr -d '\r' | grep -E 'JOB .*/[0-9]+|constraints:|Ready:|Standby bucket|Enqueue time|Run time|readyNotPending|Expedited|Pending work|Stop reason' | head -30 | sed 's/^/    /'
  print "what Android said to a forced job:"; sed 's/^/    /' $answers
  print "its log:"
  sh "logcat -d -v time --uid=$uid -T '$began'" | tr -d '\r' | grep -vE '^-+ beginning' | tail -70 | cut -c1-240 | sed 's/^/    /'
  print -r -- "---"
}
# Ends a case: shows why it failed, and says whether going on is of use.
close_case() {
  (( failures > before )) || return 0
  evidence
  (( failed_cases++ ))
  (( cases > 1 && failed_cases < 3 )) && return 0
  print "stopped: $cases cases, $failures failures until here"
  exit 1
}
# No new case after a while: whoever runs this may end it from outside, and then the app would stay.
begin() {
  close_case
  name=$1 before=$failures stopped=0; shift
  (( SECONDS < limit )) || { print "FAILED: $limit s are over before \"$name\"; $cases cases, $failures failures until here"; exit 1 }
  (( cases++ )); sh pm clear $app >/dev/null
  # "Never opened" is what a cleared app is to Android, and it then holds its jobs back. Nobody gets a message who never opened Plain.
  sh am set-standby-bucket $app $bucket
  : > $answers
  began=$(sh "date '+%m-%d %H:%M:%S.000'" | tr -d '\r')
  script "$@"
}
# is <what> <how many> <text in the log>
is() {
  (( stopped )) && return
  local all=$(log) n
  [[ -n $all ]] || { fail "the log could not be read for \"$1\""; return }
  n=$(print -r -- $all | grep -c -- "$3"); [[ $n == $2 ]] || fail "$1 is $n, not $2"
}
# The case of the first reply proves that WorkManager's store is where this looks.
no_file() { [[ $(sh "run-as $app ls -d $1 2>/dev/null; echo answered" | tr -d '\r') == answered ]] || fail "$1 is there, or the device did not answer" }
windowless() { local all=$(sh dumpsys activity activities); [[ -n $all && $all != *"$app/"* ]] || fail "there is a window, or the device did not answer" }
# at <text in the log>: when it was first said, in ms since the phone started
at() { log | sed -n "s/^$1.* at \([0-9]*\)$/\1/p" | head -1 }
wants() { (( $groups[(Ie)$1] )) }
# is_started_by <id> <uptime before its broadcast>: whether that broadcast started the process that took it. Android may have started one for a work just before.
is_started_by() { local start=$(at "process of $1 started"); (( ${start:-0} >= ${2/./}0 )) }
# tap <id>: a reply. Prints the uptime right before it.
tap() { sh "cut -d' ' -f1 /proc/uptime; am broadcast -n $app/com.plainbrowser.app.OwedTestReceiver --es do reply --es id $1 >/dev/null" | tr -d '\r' | head -1 }

began=
begin "a reply from a dead process, its chat in the queue" network=yes brings=chat
send reply a; until_said "sent a" 20; sleep 1
is sends 1 "^sent a"; is reads 1 "^read"; is rows 0 "^row"; is builds 1 "^core built"; windowless
[[ -n $(sh run-as $app ls no_backup/androidx.work.workdb 2>/dev/null) ]] || fail "WorkManager's store is not where no_file looks"
close_case
print "the first reply, step by step:"; log | sed 's/^/    /'

if wants starts; then
  begin "a receiver and a worker start together" direct=no network=yes brings=chat "dieAt=in the read"
  send reply a; dies
  force & send ping & wait
  until_said "^row a" 45; sleep 1
  last=$(log | sed -n 's/^core built in \([0-9]*\) .*/\1/p' | tail -1)
  another_process "^row a"; is "builds of the last process" 1 "^core built in ${last:-none} "; is reads 1 "^read"; is rows 1 "^row a"; is sends 0 "^sent"; windowless

  begin "two receivers at the same moment" network=yes chat=known
  send reply a & send reply other & wait
  until_said "^sent a" 20; until_said "^sent other" 20; sleep 1
  is "sends of the one" 1 "^sent a"; is "sends of the other" 1 "^sent other"; is builds 1 "^core built"

  # The works' case alone. With both ways "a" is sent by the direct run, which no later work replaces: the second work waits at the lock.
  begin "a work replaced while it sends, dead right after the send" direct=no network=yes chat=known sendMs=3000 "dieAt=after the send"
  send reply a; until_said "^sending a"; send reply b; dies
  is "begun sends until the end" 1 "^sending"; is "replies kept meanwhile" 1 "^kept b"
  script network=yes chat=known
  send ping; until_said "^sent b" 20; sleep 2; send ping; sleep 1
  another_process "^sent b"; is "sends with the first id" 2 "^sent a"; is "sends with the second" 1 "^sent b"

  begin "a second reply during a slow send" network=yes chat=known sendMs=3000
  # "am broadcast" returns when the receiver has ended, and Android brings a process no other broadcast before that.
  send reply a & until_said "^sending a"; sleep 0.5
  tapped=$(tap b)
  until_said "^sent b" 20; wait; sleep 1
  is "sends of the first" 1 "^sent a"; is "sends of the second" 1 "^sent b"; is "processes" 1 "^core built"
  (( $(at "kept b") < $(at "sent a") )) || fail "the second reply was kept only after the first was sent"
  print "a second reply during a slow send: kept $(( $(at "kept b") - ${tapped/./}0 )) ms after its broadcast; its work was stored at +$(( $(at "stored OUTBOX") - $(at "kept a") )) ms for the first; the first receiver ended $(( $(at "delivered a") - $(at "kept a") )) ms after \"kept\", the second $(( $(at "delivered b") - $(at "kept b") )) ms"

  begin "a second reply after a dead one" network=yes brings=chat "dieAt=in the read"
  send reply a; dies
  send reply b; until_said "^sent b"; until_said "^row a"; sleep 1
  another_process "^sent b"; is reads 2 "^read"; is "sends of the first" 0 "^sent a"; is "sends of the second" 1 "^sent b"; is rows 1 "^row a"

  begin "a start that fails, asked again by the receiver" network=yes brings=chat fails=once
  send reply a; until_said "^too late a"
  send reply b; until_said "^sent b" 20
  is builds 2 "^core built"; is sends 1 "^sent"

  begin "a start that fails, asked again by the worker" direct=no network=yes brings=countdown "dieAt=in the read"
  send answer t; dies
  script network=yes brings=countdown fails=once
  force; until_said "^sent t" 60
  another_process "^sent t"; is sends 1 "^sent t"; is builds 3 "^core built"; windowless

  begin "a start with nothing owed" network=yes
  # Any start of the process: neither the store nor WorkManager.
  send measure; until_said "^start"; sleep 2
  is "cores built" 0 "^core built"; no_file files/Plain; no_file no_backup/androidx.work.workdb
  # One that needs the core: the store, and still no WorkManager.
  send ping; until_said "^core ready"; sleep 2
  is "cores built for a caller" 1 "^core built"; no_file no_backup/androidx.work.workdb
  [[ -n $(sh run-as $app ls files/Plain 2>/dev/null) ]] || fail "the store is not where this case looks"
fi

# place, then what must be there in the end: sends, rows, reads at most
if wants replies; then
  for row in "after the commit|1|0" "in the read|0|1" "before the row|0|1" "after the row|0|2" "before the send|1|0" "after the send|2|0"; do
    place=${row%%|*} rest=${row#*|}
    brings=chat; [[ $place == *row ]] && brings=nothing
    begin "a reply, dead $place" network=yes brings=$brings "dieAt=$place"
    send reply a; dies
    send ping; until_said "^\(sent\|row\) a" 20 $(( ${rest%%|*} + ${rest##*|} )); sleep 2; send ping; sleep 1
    another_process "^\(sent\|row\) a"; is sends ${rest%%|*} "^sent a"; is rows ${rest##*|} "^row a"; (( $(count "^read") <= 1 )) || is reads 1 "^read"
  done
fi
if wants answers; then
  for row in "after the commit|1" "in the read|1" "before the send|1" "after the send|2"; do
    begin "an answer, dead ${row%%|*}" network=yes brings=countdown "dieAt=${row%%|*}"
    send answer t; dies
    send ping; until_said "^sent t" 20 ${row##*|}; sleep 2; send ping; sleep 1
    another_process "^sent t"; is sends ${row##*|} "^sent t"
  done
fi

if wants bounds; then
  begin "the phone was started again" network=yes brings=chat enqueue=no
  send reply a; until_said "^kept a"; pid=$(sh pidof $app | tr -d '\r'); sh am kill $app; [[ -n $pid ]] && is_gone $pid || sh am force-stop $app
  script network=yes brings=chat boot=99999
  send ping; until_said "^row a" 20; sleep 1
  is reads 0 "^read"; is sends 0 "^sent"; is rows 1 "^row a"

  begin "signed out before the work" network=yes chat=known enqueue=no
  send reply a; until_said "^kept a"; sh am force-stop $app
  script account=none chat=known
  send ping; sleep 3
  is "starts after it" 2 "^core built"; is sends 0 "^sent"

  begin "a start whose store fails" network=yes chat=known enqueue=no
  send reply a; until_said "^kept a"; sh am force-stop $app
  script network=yes chat=known store=fails
  # The look at what is owed fails beside the start. Plain lives on, and a reply written now is told as not sent.
  send ping; until_said "^the store fails"; sleep 2
  process=$(log | sed -n 's/^core built in \([0-9]*\) .*/\1/p' | tail -1)
  [[ $(sh pidof $app | tr -d '\r') == $process ]] || fail "the process ended"
  send reply b; until_said "^too late b"
  is "starts since" 2 "^core built"
  # The store is well again: what was kept goes, what was told as not sent does not.
  script network=yes chat=known
  sh am force-stop $app; send ping; until_said "^sent a" 20; sleep 1
  is "sends of the kept one" 1 "^sent a"; is "sends of the other" 0 "^sent b"

  begin "a restore from a bare context"
  send restore; until_said "^restore true"
  is restores 1 "^restore true"
fi

if wants offline; then
  begin "offline, behind an outbox that waits" network=none brings=chat
  sh svc wifi disable; sh svc data disable; sleep 3
  send answer t; send reply a; until_said "^row a"
  is reads 0 "^read"
  sh am kill $app; sh svc wifi enable; sh svc data enable
  until_said "^read" 40; send ping; sleep 3
  is sends 0 "^sent a"; is rows 1 "^row a"
fi

if wants buckets; then
  (( emulator )) && sh dumpsys battery unplug
  print "power: $(sh dumpsys battery | tr -d '\r' | grep -E 'powered: true' | xargs)"
  for bucket in ${=BUCKETS:-active working_set frequent rare restricted}; do
    begin "a message whose process died before the send, in the bucket $bucket" direct=no network=yes chat=known "dieAt=before the send"
    send reply a; dies
    if said "^sent a" 60; then
      print "$bucket ($(sh am get-standby-bucket $app | tr -d '\r')): sent $(( $(at "sent a") - $(at died) )) ms after its process died"
    else
      print "$bucket ($(sh am get-standby-bucket $app | tr -d '\r')): not within 60 s:"
      sh dumpsys jobscheduler $app | tr -d '\r' | grep -E 'Unsatisfied constraints|Run time' | head -4 | sed 's/^/    /'
      send ping; until_said "^sent a" 20 && print "    and at the next start of Plain it goes"
    fi
    is sends 1 "^sent a"
  done
  bucket=active
fi

# How long a message waits whose process died while it sent, when nothing but Android starts Plain again: no broadcast, no forced job.
if wants deaths; then
  waits=()
  for n in {1..$death_runs}; do
    # With both ways the direct one is first at the message. It dies late in it, or the works would not be stored yet and the next start alone would help.
    if [[ $death_net == yes ]]; then
      begin "a message whose process died in the direct send, $n" network=yes chat=known sendMs=3000 "dieAt=late in the send"
    else
      begin "a message whose process died in the work, $n" direct=no network=yes chat=known "dieAt=before the send"
    fi
    send reply a; dies
    if [[ $death_net == yes ]]; then
      # Or the run would measure something else than it says.
      is "direct sends before the death" 1 "^directly a"
      for job in LATER OUTBOX; do
        stored=$(at "stored $job")
        (( ${stored:-0} && stored < $(at died) )) || fail "the work $job was not stored before the death"
      done
    fi
    print "run $n, a timed work beside it: $death_net; $(sh dumpsys power | tr -d '\r' | grep -m1 -oE 'mWakefulness=[A-Za-z]+'), $(sh dumpsys battery | tr -d '\r' | grep 'powered: true' | xargs)"
    if said "^sent a" $death_seconds; then
      waits+=$(( $(at "sent a") - $(at died) ))
      print "  sent $waits[-1] ms after its process died"
    else
      waits+="more than ${death_seconds}000"
      print "  not within $death_seconds s; its jobs:"
      sh dumpsys jobscheduler $app | tr -d '\r' | grep -E 'JOB .*/[0-9]+|Unsatisfied constraints|Run time|Ready:|(Next|Last) delay alarm' | head -16 | sed 's/^/    /'
      # Late is not lost: the next start of Plain sends it.
      send ping; until_said "^sent a" 20
    fi
    sleep 1; another_process "^sent a"; is sends 1 "^sent a"; is deaths 1 "^died"; windowless
  done
  print "from the death of its process until the message was sent, in ms: ${(j:, :)waits}"
fi

# In turns, so that a phone that grows warm or busy slows both. The app keeps its data: a cleared one pays for making its stores.
if wants speed; then
  begin "how long a reply takes to a dead process" network=yes chat=known
  send reply warm; until_said "^sent warm"; sleep 3
  # The control: the old process is gone, and something else has started a new one before the tap.
  pid=$(sh pidof $app | tr -d '\r'); sh am kill $app
  [[ -z $pid ]] || is_gone $pid || fail "the process lives on, so the control proves nothing"
  send ping; tapped=$(tap control); until_said "^sent control"; sleep 3
  is_started_by control $tapped && fail "a process that ran before the tap passes for one that the tap started"
  alone=() both=() behind=0
  for n in {1..${SPEED_RUNS:-9}}; do
    for way in no yes; do
      pid=$(sh pidof $app | tr -d '\r'); sh am kill $app
      if [[ -n $pid ]] && ! is_gone $pid; then fail "the process of the last sample lives on: $way$n does not count"; continue; fi
      script network=yes chat=known direct=$way
      tapped=$(tap $way$n)
      until_said "^sent $way$n in"; sleep 3
      is "sends of $way$n" 1 "^sent $way$n in"
      is_started_by $way$n $tapped || { fail "$way$n came to a process that ran already: it does not count"; continue }
      if [[ $way == no ]]; then is "sends of $way$n by its work" 1 "^by a work $way$n in"
      elif (( $(count "^by a work $way$n in") )); then (( behind++ )); fi
      took=$(( $(at "sent $way$n in") - ${tapped/./}0 ))
      [[ $way == no ]] && alone+=$took || both+=$took
    done
  done
  print "from the tap to \"sent\", in ms, the urgent work alone: ${(j:, :)${(@on)alone}}; median ${${(@on)alone}[(( ($#alone + 1) / 2 ))]}"
  print "from the tap to \"sent\", in ms, with the direct send: ${(j:, :)${(@on)both}}; median ${${(@on)both}[(( ($#both + 1) / 2 ))]}; in $behind of $#both the work was first"
fi

if wants loop; then
  begin "a message that ends the process each time" network=yes chat=known "dieAlways=in the send of a"
  send reply a; dies
  # Android alone may not start it again for a long time. So Plain is started here, far more often than a message that ends it may be tried.
  # "am kill" ends a process that lives on in the background, and unlike a force stop leaves its jobs alone.
  until=$(( SECONDS + loop_seconds )) pings=0
  while (( SECONDS < until && ! stopped )); do sh am kill $app; sleep 1; send ping; (( pings++ )); sleep 14; done
  (( $(count "^core built") >= pings / 2 )) || fail "too few starts to prove anything"
  first=$(at "core built")
  print "the process started, in s after the first start: $(log | sed -n 's/^core built.* at \([0-9]*\)$/\1/p' | while read ms; do print -n "$(( (ms - first) / 1000 )) "; done)"
  print "that is $(count '^core built') starts and $(count '^died') deaths in $loop_seconds s"
  # Fewer than three, and nobody has seen that it comes back; more than eight, and it drains the phone.
  (( $(count "^died") >= 3 )) || fail "it died $(count "^died") times, too few to prove a bound"
  (( $(count "^died") <= 8 )) || fail "it died $(count "^died") times, too often"
  send reply other; until_said "^sent other" 10
  is "sends of another chat's reply" 1 "^sent other"
fi

if wants cost; then
  begin "what a start costs"
  for n in {1..11}; do sh am force-stop $app; send measure; sleep 1; done
  costs=("${(@f)$(log | grep '^start' | cut -d' ' -f2,3)}")
  is starts 11 "^start"
  print "start of the process, debug build, median of $#costs: $(print -l $costs | cut -d' ' -f1 | sort -n | sed -n 6p) us until onCreate, $(print -l $costs | cut -d' ' -f2 | sort -n | sed -n 6p) us from there to the receiver's work"
fi

close_case
print "app services: $cases cases, $failures failures, $SECONDS s"
(( failures == 0 ))
