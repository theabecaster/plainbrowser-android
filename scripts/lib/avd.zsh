# Sourced by the scripts that run emulators. The twin of the iOS repo's scripts/lib/sim.zsh (docs/plan/01, 2.14; docs/development.md, "Emulators").
#
# Every Mac keeps one standing set of emulators per test slot: plain-<profile>-<api> on port 5554 for slot 1, the same with "-2" on
# port 5556 for slot 2. Profiles are data: avd-profiles.tsv. Only emulators with such a name are ever stopped, changed or deleted.
#
#   avd_claim [<sets>]             takes the set of the queue slot this job runs in (2: of both slots) and stops what a killed job left on it
#   avd_start <profile> <api> [<set>]   makes the emulator when it is missing or out of date, starts it from its clean snapshot and waits;
#                                  sets AVD_NAME and AVD_SERIAL. Give every adb call that serial: adb -s $AVD_SERIAL ...
#   avd_stop [<set>]               stops it. Fails when it had ended before: what the job saw then proves nothing
# The emulators stop when the shell ends, however it ends. Call them in the script's own shell, never in $(...). A script that
# handles no signals must add:  trap 'exit 143' TERM; trap 'exit 130' INT; trap 'exit 129' HUP
#
# Clean: the snapshot "plain-clean" is saved once, after the first boot has settled. Every start loads it, which puts the disk and
# the memory back, and nothing is saved at the end. The file plain-stamp in the emulator's folder is written last. It holds what the
# emulator was made from and the size and time of its files, so a half-made, outdated or changed one is known and made again.
# On the Linux test box two emulators run side by side (each takes ten cores), of one job or of two: sets 1 and 2, on ports 5600 and 5602, where no
# other adb server looks. Each `avd-set.sh --run` takes the first sets that are free. What differs there stands under "The machine".
# A third job there has set 3 alone: scripts/linux/box.py names it in PLAIN_AVD_SET.
# Ours: the file plain-owner in the emulator's folder says so. Without it nothing is stopped, made again or deleted, whatever its name.
zmodload zsh/system zsh/datetime zsh/net/tcp
setopt nobgnice

# --- The machine: every difference between a Mac and the Linux test box ---

if [[ $OSTYPE == linux* ]]; then
  # Each job there has an adb server of its own (scripts/linux/box.py), which ends with it.
  AVD_ADB_PORT=${ANDROID_ADB_SERVER_PORT:-5137} AVD_ABI=x86_64 AVD_FIRST_PORT=5600 AVD_SETS=2 AVD_GPU=${PLAIN_AVD_GPU:-swangle}
  # No display there: with "host" the emulator hangs, and with "swiftshader" one of API 35 crashes when it goes on from a snapshot.
  export ANDROID_ADB_SERVER_PORT=$AVD_ADB_PORT
  _avd_stat() { _avd_ask sh -c 'exec stat "$@" 2>/dev/null' stat -c '%n %s %Y' "$@" }      # name, size and time of files
  _avd_mode() { _avd_ask stat -c %a $1 }
  _avd_free_of() { _avd_ask df -BG --output=avail $1 | awk 'NR == 2 { print int($1) }' }
else
  # Every adb call, a job's too, goes to the usual server.
  AVD_ADB_PORT=${PLAIN_AVD_ADB_PORT:-5037} AVD_ABI=arm64-v8a AVD_FIRST_PORT=5554 AVD_SETS=2 AVD_GPU=host      # the tests ask another port
  _avd_stat() { _avd_ask sh -c 'exec stat "$@" 2>/dev/null' stat -f '%N %z %m' "$@" }
  _avd_mode() { _avd_ask stat -f %Lp $1 }
  _avd_free_of() { _avd_ask df -g $1 | awk 'NR == 2 { print $4 }' }
fi
unset ADB_SERVER_SOCKET ANDROID_ADB_SERVER_ADDRESS
[[ $OSTYPE == linux* ]] || unset ANDROID_ADB_SERVER_PORT

AVD_LIB=${${(%):-%x}:A:h}
AVD_TMP=${PLAIN_REMOTE_TMP:-/tmp}                       # where the queue has its locks
AVD_RUN=$AVD_TMP/plain-avd                              # our locks and logs, in a folder nobody else can write in
AVD_HOME=${ANDROID_AVD_HOME:-${HOME:+$HOME/.android/avd}}
[[ $AVD_HOME != /* ]] || { AVD_HOME=${AVD_HOME:A}; export ANDROID_AVD_HOME=$AVD_HOME }      # the SDK's tools use the same
AVD_SNAPSHOT=plain-clean
AVD_RECIPE=3                                            # raise it when avd_make changes what it makes
AVD_FLOOR_GB=24                                         # what must stay free on the disk, when an emulator is made and when it runs; the queue takes no job below 20
AVD_JOB_GB=1                                            # what a job may write
AVD_COLD_LIMIT=${PLAIN_AVD_COLD_LIMIT:-300} AVD_LOAD_LIMIT=${PLAIN_AVD_LOAD_LIMIT:-90} AVD_SETTLE_LIMIT=${PLAIN_AVD_SETTLE_LIMIT:-120}
AVD_KILL_AFTER=${PLAIN_AVD_KILL_AFTER:-20} AVD_ASK_LIMIT=${PLAIN_AVD_ASK_LIMIT:-20}
# A snapshot is only valid for the flags it was saved with: every start uses these. On a Mac its GPU draws, also with no window.
AVD_FLAGS=(-no-window -no-audio -no-boot-anim -no-metrics -gpu $AVD_GPU -crash-report-mode never)
typeset -gA AVD_LOCKS=() AVD_GUARDS=() AVD_CHILDREN=()      # by set: the lock, the guard's pid, its emulator as a line of avd_running
typeset -gA AVD_SEEN=()                                     # by set: the pid of the guard that was seen under its own name
typeset -g AVD_NAME="" AVD_SERIAL=""
typeset -ga AVD_HOLDERS=()                                  # the pids that hold this job's slots in the queue

avd_say() { print -u2 -r -- "avd: $*" }
# <seconds> <command...>: runs it, and says so and ends with 124 when it has not ended by then. A program that hangs in the kernel outlives
# even a KILL, so nobody waits for its end, and it holds no pipe of ours: avd-limit.pl hands on what it writes.
_avd_limit() { perl $AVD_LIB/avd-limit.pl "$@" }
_avd_ask() { _avd_limit $AVD_ASK_LIMIT "$@" }              # a question to the system
_avd_adb() { _avd_limit 20 $ANDROID_HOME/platform-tools/adb -s "$@" }
_avd_manager() { _avd_limit 120 $ANDROID_HOME/cmdline-tools/latest/bin/avdmanager -s "$@" }

avd_tools() {
  [[ $AVD_HOME == /* ]] || { avd_say "HOME or ANDROID_AVD_HOME must be an absolute path"; return 1 }
  [[ -n ${ANDROID_HOME:-} && -n ${JAVA_HOME:-} ]] || { avd_say "set ANDROID_HOME and JAVA_HOME (docs/development.md)"; return 1 }
  local tool; for tool in emulator/emulator platform-tools/adb cmdline-tools/latest/bin/avdmanager; do
    [[ -x $ANDROID_HOME/$tool ]] || { avd_say "this machine has no $tool"; return 1 }
  done
}

# --- Names, ports and profiles ---

avd_name() { print -r -- "plain-$1-$2${${3:#1}:+-$3}" }        # <profile> <api> <set>
avd_port() { print -r -- $(( AVD_FIRST_PORT - 2 + 2 * $1 )) }                    # <set>
avd_is_ours() { [[ $1 =~ '^plain-[a-z]+(-[a-z]+)*-[0-9]+(\.[0-9]+)?(-[23])?$' ]] }
avd_set_of() { [[ $1 == *-[23] ]] && print ${1##*-} || print 1 }  # <name>; an API level is never 2 or 3

# <profile>: sets reply to its row (profile device cores ram nav apis stands).
avd_profile() {
  local line
  while IFS= read -r line; do
    reply=("${(@s:	:)line}")
    [[ $reply[1] == $1 && $line != \#* ]] && return 0
  done <$AVD_LIB/avd-profiles.tsv
  avd_say "no profile $1 in avd-profiles.tsv"; return 1
}
# Prints "<profile> <api>" for each emulator of a standing set.
avd_standing() { awk -F '\t' '!/^#/ && $7 != "-" { n = split($7, a, ","); for (i = 1; i <= n; i++) print $1, a[i] }' $AVD_LIB/avd-profiles.tsv }

_avd_image() { print -r -- "system-images/android-$1/google_apis_playstore/$AVD_ABI" }
_avd_revision() { sed -n -e 's/^Pkg\.Revision=//p' -e 's/^Pkg\.BuildId=//p' $1/source.properties 2>/dev/null }
# What an emulator is made from, in one line: <profile> <api>.
avd_key() {
  avd_profile $1 || return 1
  [[ ,$reply[6], == *,$2,* ]] || { avd_say "profile $1 has no API level $2"; return 1 }
  local image=$ANDROID_HOME/$(_avd_image $2)
  [[ -d $image ]] || { avd_say "the image $(_avd_image $2) is not installed"; return 1 }
  print -r -- "recipe=$AVD_RECIPE device=$reply[2] cores=$reply[3] ram=$reply[4] nav=$reply[5] api=$2" \
    "image=${(j:.:)${(f)$(_avd_revision $image)}} emulator=${(j:.:)${(f)$(_avd_revision $ANDROID_HOME/emulator)}} flags=${(j:_:)AVD_FLAGS}"
}

# --- What stands on the disk ---

# Size and time of the files that a job must never change. (snapshot.pb is not one: every load writes a counter in it.)
_avd_marks() { ( cd $AVD_HOME/$1.avd && _avd_stat config.ini snapshots/$AVD_SNAPSHOT/{hardware.ini,ram.bin,textures.bin} ) }
# <name>: made by these scripts. avdmanager deletes the folder that the .ini names, so it must be this one, and no link.
avd_owned() {
  local dir=$AVD_HOME/$1.avd ini=$AVD_HOME/$1.ini at
  [[ -d $dir && ! -L $dir && -f $ini && ! -L $ini && -f $dir/plain-owner && ! -L $dir/plain-owner && $(<$dir/plain-owner) == $1 ]] || return 1
  at=$(sed -n 's/^path=//p' $ini)
  [[ $at == /* && ${at:A} == $dir ]]
}
_avd_is_there() { [[ -e $AVD_HOME/$1.avd || -L $AVD_HOME/$1.avd || -e $AVD_HOME/$1.ini || -L $AVD_HOME/$1.ini ]] }
# <name> <key>: prints missing, foreign (not marked as ours), unfinished (no stamp), outdated, changed or clean; unknown when the disk does not answer.
avd_state() {
  local dir=$AVD_HOME/$1.avd lines marks
  _avd_is_there $1 || { print missing; return }
  avd_owned $1 || { print foreign; return }
  [[ -f $dir/plain-stamp ]] || { print unfinished; return }
  lines=("${(@f)$(<$dir/plain-stamp)}")
  [[ $lines[1] == $2 ]] || { print outdated; return }
  marks=$(_avd_marks $1); (( $? == 124 )) && { print unknown; return }
  [[ ${(F)lines[4,-1]} == $marks ]] && print clean || print changed
}
_avd_free_gb() { local at=$AVD_HOME; while [[ ! -d $at ]]; do at=${at:h}; done; _avd_free_of $at }

# --- The queue slot and the claim ---

# Sets reply to the slots of this job (1, 2 or both), read from the queue's lock holders above this shell. Fails outside the queue
# and in a build job: an emulator there would run beside a simulator the queue does not know of.
avd_slots() {
  if [[ $OSTYPE == linux* ]]; then
    # Each emulator job runs there in a unit of its own (scripts/linux/box.py); the sets' locks are in a folder that all units share.
    [[ ${PLAIN_LINUX_KIND:-} != build ]] || { avd_say "this is a build job; an emulator needs scripts/linux/job.py --emulator"; return 1 }
    [[ ${PLAIN_LINUX_KIND:-} == emulator && $(</proc/self/cgroup) == */plain-android-*.service* ]] || { avd_say "emulators run only in a job of the shared queue (docs/testing.md)"; return 1 }
    AVD_HOLDERS=() reply=({1..$AVD_SETS})
    [[ -z ${PLAIN_AVD_SET:-} ]] || reply=($PLAIN_AVD_SET)
    return 0
  fi
  local at=$$ parent line lock said chain=() locks=(); typeset -aU found=(); AVD_HOLDERS=()
  while (( at > 1 )); do
    chain+=($at)
    said=$(_avd_ask ps -ww -o ppid=,command= -p $at); (( $? == 124 )) && return 1
    line=""; read -r parent line <<<$said; [[ -n $line ]] || break
    if [[ $line =~ '^/usr/bin/lockf -s -t 0 -k ([^ ]+)/plain-(sim-1|sim-2|local|local-2)\.lock ' && $match[1] == $AVD_TMP ]]; then
      locks+=($AVD_TMP/plain-$match[2].lock); AVD_HOLDERS+=($at)
      [[ $match[2] == *-2 ]] && found+=(2) || found+=(1)
    fi
    at=$parent
  done
  (( $#found )) || { avd_say "emulators run only in a job of the shared queue (docs/development.md)"; return 1 }
  for lock in $locks; do
    [[ -f $lock.build ]] || continue
    line=$(<$lock.build)
    (( ${chain[(Ie)${line%% *}]} )) && { avd_say "this is a build job (PLAIN_REMOTE_KIND=build); an emulator needs a simulator job"; return 1 }
  done
  reply=(${(on)found})
}

# Whether whoever asked for this job is still there: the shell that called this script, and the queue's holders of its slots. Without
# them the slot goes to the next job, and an emulator of ours would run beside it.
avd_is_wanted() {
  [[ $sysparams[ppid] == $PPID ]] || return 1
  local pid; for pid in $AVD_HOLDERS; do kill -0 $pid 2>/dev/null || return 1; done
}

# The emulators with our names that run now from this SDK, one per line: <pid> <name> <port> <start time>. Read from ps, so nothing is
# lost with a killed job. Fails when ps does: that never means that nothing runs.
avd_running() {
  local all; all=$(_avd_ask env LC_ALL=C ps -ww -Ao pid=,lstart=,command=) && [[ -n $all ]] || { avd_say "ps does not say what runs"; return 1 }
  print -r -- $all | sed -nE \
    's#^ *([0-9]+) +([A-Z][a-z]+ +[A-Z][a-z]+ +[0-9]+ +[0-9:]+ +[0-9]+) +([^ ]+ )?'${ANDROID_HOME//./\\.}'/emulator/[^ ]+ -avd (plain-[^ ]+) -port ([0-9]+)( .*)?$#\1 \4 \5 \2#p'
}
# <pid>: sets reply to its parent and its command. 1: there is none; 2: ps failed, seen by this shell's own line missing.
_avd_process() {
  local line words seen=0; reply=()
  for line in ${(f)"$(_avd_ask ps -ww -o pid=,ppid=,command= -p $$,$1)"}; do
    words=(${=line})
    [[ $words[1] == $$ ]] && seen=1
    [[ $words[1] == $1 ]] && reply=($words[2] "$words[3,-1]")
  done
  (( seen )) || { avd_say "ps does not say what runs"; return 2 }
  (( $#reply ))
}
# <line of avd_running>: whether exactly this process still runs; a pid alone may belong to another one by now. 1: no; 2: not known.
_avd_still() { local all; all=$(avd_running) || return 2; [[ $'\n'$all$'\n' == *$'\n'$1$'\n'* ]] }
_avd_signal() { _avd_still "$2" && kill -$1 ${2%% *} 2>/dev/null }      # <signal> <line of avd_running>
# <line of avd_running>: stops it. Succeeds only when it is seen to be gone.
_avd_end() {
  local tries signal rc
  avd_say "${${=1}[2]} still runs after its job; stopping it"
  for signal in TERM KILL; do
    _avd_signal $signal $1
    for (( tries = AVD_KILL_AFTER * 5; tries > 0; tries-- )); do
      _avd_still $1; rc=$?
      (( rc == 1 )) && return 0
      (( rc == 2 )) && return 1
      sleep 0.2
    done
  done
  avd_say "${${=1}[2]} does not stop"; return 1
}
# <port>: stops what a killed job left there: only an emulator that is marked as ours.
_avd_stop_leftovers() {
  local all line words
  all=$(avd_running) || return 1
  for line in ${(f)all}; do
    words=(${=line})
    [[ $words[3] == $1 ]] && avd_is_ours $words[2] && avd_owned $words[2] || continue
    _avd_end $line || return 1
  done
}

# <fd>: writes who holds the lock into its file, over what the last one wrote. Only through the lock's own descriptor: closing any other
# one of that file would free the lock, and so would a print, which writes through a copy of it.
_avd_sign() { local pid=$$; syswrite -o $1 -- "${(r:12:)pid}" }
_avd_holder() { local pid=${"$(head -c 12 $1 2>/dev/null)"%% *}; [[ $pid == <-> ]] && print -r -- "process $pid" || print "an unknown process" }      # <file>, never one that this shell has locked
# <set> <seconds>: the set's lock. The kernel frees it when this shell ends; no child inherits it.
_avd_lock() {
  local file=$AVD_RUN/$1.lock fd
  mkdir -m 700 $AVD_RUN 2>/dev/null
  [[ -d $AVD_RUN && ! -L $AVD_RUN && -O $AVD_RUN && $(_avd_mode $AVD_RUN) == 700 ]] || {
    avd_say "$AVD_RUN is not a folder of ours; nothing was started"; return 1 }
  : >>$file && zsystem flock -t $2 -f fd $file 2>/dev/null || {
    avd_say "emulator set $1 is in use by $(_avd_holder $file)"; return 1 }
  AVD_LOCKS[$1]=$fd
  _avd_sign $fd
}
avd_claim() {
  avd_tools && avd_slots || return 1
  local want=${1:-1} set; local mine=($reply)
  (( $#mine >= want )) || { avd_say "$want emulators need $want slots (PLAIN_REMOTE_SLOTS=2 on a Mac with two simulator slots)"; return 1 }
  if [[ $OSTYPE == linux* ]]; then
    # Other emulators, of this job or of another, may run beside these: the first sets that nobody holds.
    for set in $mine; do
      (( $#AVD_LOCKS >= want )) && return 0
      [[ -n ${AVD_LOCKS[$set]:-} ]] && continue
      _avd_lock $set 0 2>/dev/null || continue
      _avd_stop_leftovers $(avd_port $set) || return 1
    done
    (( $#AVD_LOCKS >= want )) || { avd_say "$want sets of emulators are not free"; return 1 }
    return 0
  fi
  for set in $mine[1,want]; do
    [[ -n ${AVD_LOCKS[$set]:-} ]] && continue
    _avd_lock $set 120 || return 1
    _avd_stop_leftovers $(avd_port $set) || return 1
  done
}

# --- Start and stop ---

# The adb server is shared with other projects, and adb ends a server of another version by itself. So its version is asked first.
_avd_server() {
  local mine=$(_avd_limit 20 $ANDROID_HOME/platform-tools/adb version | sed -n '1s/.*\.//p') port=$AVD_ADB_PORT fd said part
  if ! ztcp 127.0.0.1 $port 2>/dev/null; then
    _avd_limit 30 $ANDROID_HOME/platform-tools/adb start-server >/dev/null 2>&1 || { avd_say "the adb server does not start"; return 1 }
    return 0
  fi
  fd=$REPLY
  print -rn -u $fd -- 000chost:version
  while (( $#said < 12 )) && sysread -t 5 -i $fd part; do said+=$part; done
  ztcp -c $fd
  [[ $said =~ '^OKAY0004([0-9a-fA-F]{4})$' ]] || { avd_say "what listens on port $port is no adb server; nothing was touched"; return 1 }
  (( 16#$match[1] == ${mine:-0} )) || {
    avd_say "the adb server that runs has version $(( 16#$match[1] )), ours is ${mine:-unknown}; nothing was touched"; return 1 }
}
# <port>: sets reply to the pids that listen on it, maybe none. Read from netstat, which asks the kernel only for its connections. lsof looks at
# every open file, and where one of them hangs, so does lsof, for good. A line ends with <program>:<pid> and columns of hex digits.
_avd_listeners() {
  local said line words; reply=()
  if [[ $OSTYPE == linux* ]]; then
    # A listener without a name is another user's, or its process is ending: that one is gone in a moment.
    local tries; for tries in {1..25}; do
      said=$(_avd_ask ss -Hltnp "sport = :$1") || { avd_say "ss does not say who listens on port $1"; return 1 }
      reply=()
      for line in ${(f)said}; do [[ $line =~ 'pid=([0-9]+)' ]] && reply+=($match[1]) || { reply=(); sleep 0.2; continue 2 }; done
      return 0
    done
    avd_say "port $1 is held by somebody unknown: $said"; return 1
  fi
  said=$(_avd_ask netstat -anv -p tcp) && [[ $said == *process:pid* ]] || { avd_say "netstat does not say who listens on port $1"; return 1 }
  for line in ${(f)said}; do
    words=(${=line})
    [[ $words[1] == tcp* && $words[4] == *.$1 && $words[6] == LISTEN ]] || continue
    [[ $line =~ ':([0-9]+) +[0-9a-f]{5} +[0-9a-f]{8} ' ]] || { avd_say "netstat does not say who listens on port $1: $line"; return 1 }
    reply+=($match[1])
  done
}
# <port of the console>: whether nobody listens on it and on adb's port beside it.
_avd_ports_free() {
  local port reply=()
  for port in $1 $(( $1 + 1 )); do
    _avd_listeners $port && (( ! $#reply )) || { avd_say "port $port is taken by something that is not ours; nothing was touched"; return 1 }
  done
}
# <set>: whether its guard still runs, as a child of this shell. 1: no; 2: not known. Until it has once been seen under its own name, a child
# with its pid is the guard: between fork and exec it still has this script's name. Taken for an end, that stopped a healthy start, or waited for good beside its emulator.
_avd_guarded() {
  local reply=(); [[ -n ${AVD_GUARDS[$1]:-} ]] || return 1
  _avd_process $AVD_GUARDS[$1] || return
  [[ $reply[1] == $$ ]] || return 1
  [[ $reply[2] == *avd-guard.pl\ * ]] && { AVD_SEEN[$1]=$AVD_GUARDS[$1]; return 0 }
  [[ ${AVD_SEEN[$1]:-} != $AVD_GUARDS[$1] ]]
}
# <set>: keeps which process the guard started, once it is there. Only that one is ever stopped with the guard. 1: not yet; 2: not known.
_avd_child() {
  local all line rc reply=(); [[ -z ${AVD_CHILDREN[$1]:-} ]] || return 0
  all=$(avd_running) || return 2
  for line in ${(f)all}; do
    _avd_process ${line%% *}; rc=$?
    (( rc == 2 )) && return 2
    (( rc == 0 )) && [[ $reply[1] == $AVD_GUARDS[$1] ]] && { AVD_CHILDREN[$1]=$line; return 0 }
  done
  return 1
}
# <set>: whether the guard's child holds both ports. 1: not yet; 2: somebody else has one, or it is not known.
_avd_listens() {
  local port pid open=0 reply=()
  for port in $(avd_port $1) $(( $(avd_port $1) + 1 )); do
    _avd_listeners $port || return 2
    for pid in $reply; do
      [[ $pid == ${AVD_CHILDREN[$1]%% *} ]] || { avd_say "port $port went to something that is not ours; it was not touched"; return 2 }
    done
    (( $#reply )) && (( open += 1 ))
  done
  (( open == 2 ))
}

# <name> <set> <seconds> <flags...>: starts the emulator and waits until Android has booted. 2: the fault is not the emulator's, so
# making it again would not help.
_avd_launch() {
  local name=$1 set=$2 limit=$3 port=$(avd_port $2) serial=emulator-$(avd_port $2) began=$EPOCHREALTIME log=$AVD_RUN/$2.log said rc; shift 3
  _avd_ports_free $port || return 2
  # Without this flag the emulator raises any smaller memory to 4 GB and says so only in its log. Android itself is told nothing.
  (( $(sed -n 's/^hw\.ramSize=//p' $AVD_HOME/$name.avd/config.ini) < 4096 )) && set -- "$@" -lowram
  _avd_server || return 2
  # Compressed, the memory in a snapshot takes less than half the disk. Not in Google's documents; the name is in the emulator's own messages.
  ANDROID_SNAPSHOT_COMPRESS=1 perl $AVD_LIB/avd-guard.pl $$ $log $AVD_KILL_AFTER $ANDROID_HOME/emulator/emulator -avd $name -port $port $AVD_FLAGS "$@" &
  local guard=$!      # in two steps: zsh takes $! as text in an assignment to an element
  AVD_GUARDS[$set]=$guard; unset "AVD_CHILDREN[$set]"
  while (( EPOCHREALTIME - began < limit )); do
    _avd_guarded $set; rc=$?
    if (( rc == 1 )); then
      avd_say "$name ended while it started:"; tail -5 $log >&2; _avd_halt $set
      _avd_ports_free $port && return 1 || return 2
    fi
    # Another program may have taken a port since the check. The serial is used only for our own emulator.
    (( rc )) || { _avd_child $set; rc=$? }
    (( rc )) || { _avd_listens $set; rc=$? }
    if (( rc == 0 )) && [[ -z $said ]]; then
      said=$(_avd_adb $serial emu avd name 2>/dev/null); said=${${said%%$'\n'*}%$'\r'}
      [[ -z $said || $said == $name ]] || { avd_say "$serial is $said, which is not ours; it was not touched"; rc=2 }
    fi
    (( rc == 2 )) && { _avd_halt $set; return 2 }
    if (( rc == 0 )) && [[ $said == $name && $(_avd_adb $serial shell getprop sys.boot_completed 2>/dev/null) == 1 ]]; then
      printf 'avd: %s is up on %s after %.1f s\n' $name $serial $(( EPOCHREALTIME - began )) >&2
      return 0
    fi
    sleep 0.2
  done
  avd_say "$name was not up after $limit s:"; tail -5 $log >&2
  _avd_halt $set; return 1
}
# <set>: stops the guard, which stops its emulator, or the emulator alone when the guard was killed. 0: both are gone; 3: they are, but one
# had ended before; 1: that is not known, and the record stays, so that the next call looks again. Never waits without an end.
_avd_halt() {
  local set=$1 end=$(( EPOCHREALTIME + AVD_KILL_AFTER + 5 )) rc code=0
  [[ -n ${AVD_GUARDS[$set]:-} ]] || return 0
  _avd_guarded $set && kill $AVD_GUARDS[$set] 2>/dev/null
  while _avd_guarded $set; rc=$?; (( rc == 0 && EPOCHREALTIME < end )); do sleep 0.1; done
  if (( rc == 0 )); then
    kill -KILL $AVD_GUARDS[$set] 2>/dev/null; code=137
  elif (( rc == 1 )); then
    wait $AVD_GUARDS[$set] 2>/dev/null; code=$?      # 70: its emulator had ended by itself
  fi
  if (( rc != 2 )); then
    if [[ -n ${AVD_CHILDREN[$set]:-} ]]; then
      _avd_still $AVD_CHILDREN[$set]; rc=$?
      (( rc == 0 )) && { _avd_end $AVD_CHILDREN[$set] && rc=1 || rc=2 }
    elif (( code != 0 && code != 70 )); then
      avd_say "the guard of set $set ended before it was known what it had started"; rc=2
    else
      rc=1
    fi
  fi
  (( rc == 1 )) || { avd_say "the emulator of set $set is not known to have ended"; return 1 }
  unset "AVD_GUARDS[$set]" "AVD_CHILDREN[$set]"
  (( code == 0 )) || return 3
}
avd_stop() {
  local set=${1:-${AVD_SET:-1}} rc
  _avd_halt $set; rc=$?
  (( rc == 3 )) && { avd_say "the emulator of set $set or its guard ended before it was stopped:"; tail -8 $AVD_RUN/$set.log >&2 }
  return $(( rc != 0 ))
}
avd_release() {
  trap '' TERM INT HUP
  local set; for set in ${(k)AVD_GUARDS}; do avd_stop $set; done
}
typeset -ga zshexit_functions; zshexit_functions+=(avd_release)

# <name> <set>: starts it from the clean snapshot and proves that Android is in that state: the setting _avd_prepare left is there, and
# the one each job gets here is not. Returns as _avd_launch does.
_avd_load() {
  local free=$(_avd_free_gb) said
  (( free - AVD_JOB_GB >= AVD_FLOOR_GB )) || { avd_say "$AVD_FLOOR_GB GB must stay free beside a job; $free GB are. Not started"; return 2 }
  _avd_launch $1 $2 $AVD_LOAD_LIMIT -snapshot $AVD_SNAPSHOT -force-snapshot-load -no-snapshot-save || return
  said=$(_avd_adb emulator-$(avd_port $2) shell \
    "settings get global plain_avd_clean; settings get global plain_avd_job; settings put global plain_avd_job 1; settings get global plain_avd_job") &&
    [[ ${said//$'\r'} == $AVD_RECIPE$'\nnull\n1' ]] && return 0
  avd_say "$1 is not in its clean state: ${(j: :)${(f)said}}"; _avd_halt $2; return 1
}
avd_start() {
  local profile=$1 api=$2 set=${3:-${${(kon)AVD_LOCKS}[1]:-}} key name state rc
  [[ $sysparams[pid] == $$ ]] || { avd_say "avd_start must run in the script's own shell"; return 1 }
  [[ -n $set && -n ${AVD_LOCKS[$set]:-} ]] || { avd_say "claim the set first (avd_claim)"; return 1 }
  key=$(avd_key $profile $api) || return 1
  name=$(avd_name $profile $api $set)
  avd_stop $set || return 1
  state=$(avd_state $name $key)
  [[ $state != unknown ]] || return 1
  [[ $state == clean ]] || avd_make $profile $api $set || return 1
  _avd_load $name $set; rc=$?
  if (( rc )); then
    [[ $rc == 1 && $state == clean ]] || return 1
    avd_say "$name does not start from its snapshot; making it again"
    avd_make $profile $api $set && _avd_load $name $set || return 1
  fi
  AVD_SET=$set AVD_NAME=$name AVD_SERIAL=emulator-$(avd_port $set)
}

# --- Make and delete ---

# <name>, whose set this shell has locked.
avd_delete() {
  avd_is_ours $1 && avd_owned $1 || { avd_say "$1 is not marked as an emulator of Plain's in $AVD_HOME; not touched"; return 1 }
  [[ -n ${AVD_LOCKS[$(avd_set_of $1)]:-} ]] || { avd_say "claim the set of $1 first"; return 1 }
  local all; all=$(avd_running) || return 1
  [[ $all != *" $1 "* ]] || { avd_say "$1 runs; not deleted"; return 1 }
  # avdmanager says nothing when it could not delete a file.
  _avd_manager delete avd -n $1 >/dev/null && ! _avd_is_there $1 || { avd_say "avdmanager could not delete $1; it is still there"; return 1 }
}

# <serial>: waits until the first boot's work is over, less than 15% of the emulator's processors over 3 s.
_avd_settle() {
  local end=$(( EPOCHREALTIME + AVD_SETTLE_LIMIT )) pause=${PLAIN_AVD_SETTLE_STEP:-3} a b total
  while (( EPOCHREALTIME < end )); do
    a=(${=${"$(_avd_adb $1 shell cat /proc/stat)"%%$'\n'*}}); sleep $pause
    b=(${=${"$(_avd_adb $1 shell cat /proc/stat)"%%$'\n'*}})
    (( $#a >= 9 && $#b >= 9 )) || continue
    total=$(( ${(j:+:)b[2,9]} - (${(j:+:)a[2,9]}) ))
    (( total > 0 && 100 * (b[5] - a[5]) / total >= 85 )) && return 0
  done
  avd_say "still busy after $AVD_SETTLE_LIMIT s; the snapshot is saved as it is"
}

# <profile> <api> <set>: makes the emulator new, with its snapshot. One at a time per Mac, so that two never count the same free space.
avd_make() {
  local key name fd rc
  [[ -n ${AVD_LOCKS[$3]:-} ]] || { avd_say "claim the set first (avd_claim)"; return 1 }
  key=$(avd_key $1 $2) || return 1
  name=$(avd_name $1 $2 $3)
  : >>$AVD_RUN/make.lock || return 1
  zsystem flock -t 0 -f fd $AVD_RUN/make.lock 2>/dev/null || {
    avd_say "$(_avd_holder $AVD_RUN/make.lock) makes an emulator; $name waits for it, 900 s at most"
    zsystem flock -t 900 -f fd $AVD_RUN/make.lock 2>/dev/null || { avd_say "$(_avd_holder $AVD_RUN/make.lock) still makes one; $name was not made"; return 1 }
  }
  _avd_sign $fd
  avd_profile $1
  _avd_make $name $3 $2 $key; rc=$?
  zsystem flock -u $fd
  return $rc
}
_avd_make() {
  local name=$1 set=$2 api=$3 key=$4 began=$EPOCHREALTIME free need device=$reply[2] cores=$reply[3] ram=$reply[4] nav=$reply[5]
  _avd_halt $set || return 1
  need=$(( (ram + 2047) / 2048 + 2 + AVD_JOB_GB )) free=$(_avd_free_gb)      # the memory, compressed; the disk after a first boot; a job
  avd_owned $name && (( free += ${"$(_avd_ask du -sk $AVD_HOME/$name.avd | cut -f1)":-0} / 1048576 ))      # the old one goes first
  (( free - need >= AVD_FLOOR_GB )) || {
    avd_say "$name needs about $need GB and $AVD_FLOOR_GB GB must stay free; $free GB are. Not made"; return 1 }
  [[ $(avd_state $name "") == missing ]] || avd_delete $name || return 1
  avd_say "making $name"
  mkdir -p $AVD_HOME
  print no | _avd_manager create avd -n $name -k ${"$(_avd_image $api)"//\//;} -d $device >/dev/null || {
    avd_say "avdmanager could not make $name"; return 1 }
  print -r -- $name >$AVD_HOME/$name.avd/plain-owner || return 1
  _avd_fill || { _avd_halt $set; avd_delete $name; return 1 }
  printf 'avd: made %s in %.0f s, %s GB free\n' $name $(( EPOCHREALTIME - began )) $free >&2
}
# The rest of _avd_make, with its variables: the settings, the first boot, the snapshot and the stamp.
_avd_fill() {
  local dir=$AVD_HOME/$name.avd serial=emulator-$(avd_port $set) config web marks
  config=$(sed -E -e '/^(PlayStore\.enabled|hw\.(gpu\.enabled|gpu\.mode|ramSize|cpu\.ncore|keyboard)|showDeviceFrame|disk\.dataPartition\.size)=/d' $dir/config.ini) &&
    print -rl -- $config PlayStore.enabled=yes hw.gpu.enabled=yes hw.gpu.mode=$AVD_GPU hw.ramSize=$ram hw.cpu.ncore=$cores hw.keyboard=yes \
      showDeviceFrame=no disk.dataPartition.size=6G >$dir/config.ini || return 1
  _avd_launch $name $set $AVD_COLD_LIMIT -no-snapshot && _avd_prepare $serial $nav $ram && _avd_save $serial $dir || return 1
  web=$(_avd_adb $serial shell dumpsys webviewupdate | sed -n 's/.*Current WebView package.*(\(.*\), \(.*\)).*/\1 \2/p')
  [[ $web =~ '^[A-Za-z0-9._]+ [0-9.]+$' ]] || { avd_say "$name does not say which web view it has: $web"; return 1 }
  avd_stop $set || return 1
  free=$(_avd_free_gb)
  (( free - AVD_JOB_GB >= AVD_FLOOR_GB )) || { avd_say "only $free GB are free with $name; deleting it"; return 1 }
  marks=$(_avd_marks $name) && print -rl -- $key "webview=$web" "made=$(strftime %F $EPOCHSECONDS)" $marks >$dir/plain-stamp &&
    [[ $(avd_state $name $key) == clean ]] || { avd_say "could not write the stamp of $name"; return 1 }
}
_avd_prepare() {
  local said got=$(_avd_adb $1 shell cat /proc/meminfo | awk '/^MemTotal/ { print int($2 / 1024) }')
  (( got > $3 * 9 / 10 && got <= $3 )) || { avd_say "it has ${got:-no} MB of memory, not $3"; return 1 }
  if [[ $2 == buttons ]]; then
    _avd_adb $1 shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton >/dev/null || {
      avd_say "could not switch to the 3-button bar"; return 1 }
  fi
  # _avd_load looks for it after each start.
  said=$(_avd_adb $1 shell "settings put global plain_avd_clean $AVD_RECIPE; settings get global plain_avd_clean") && [[ $said == $AVD_RECIPE ]] || {
    avd_say "could not leave the setting that marks the clean state"; return 1 }
  _avd_settle $1
}
_avd_save() {
  local said
  said=$(_avd_limit 120 $ANDROID_HOME/platform-tools/adb -s $1 emu avd snapshot save $AVD_SNAPSHOT)
  [[ $said == *OK* && -s $2/snapshots/$AVD_SNAPSHOT/ram.bin ]] || { avd_say "the snapshot was not saved: $said"; return 1 }
}
