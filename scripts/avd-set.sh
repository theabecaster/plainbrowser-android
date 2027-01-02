#!/bin/zsh
# This machine's standing emulators (scripts/lib/avd.zsh; docs/development.md, "Emulators"). --make and --run are simulator jobs of the queue.
#   scripts/avd-set.sh --list                       every emulator of the sets: port, state, size on disk, web view
#   scripts/avd-set.sh --make [<profile> <api>]     makes what is missing or out of date: the standing set of this job's slot, or one emulator
#   scripts/avd-set.sh --run <profile>:<api>[,<profile>:<api>] <command...>
#                                                   runs a command beside a clean emulator, then stops it; ends as the command ends. Two need
#                                                   both slots (the emulator job of the Linux test box has them). ANDROID_SERIAL is the first one's serial, PLAIN_AVD_SERIALS holds all
#   scripts/avd-set.sh --remove <name>... | all     deletes emulators of ours that no job uses
set -uo pipefail
source ${0:A:h}/lib/avd.zsh
usage() { sed -n '3,8p' ${(%):-%x} | sed 's/^# \{0,1\}//' >&2; exit 2 }
trap 'stop_command; exit 143' TERM; trap 'stop_command; exit 130' INT; trap 'stop_command; exit 129' HUP
command_pid=""
stop_command() { [[ -n $command_pid ]] && kill $command_pid 2>/dev/null }      # always TERM: a command in the background ignores INT
# Nobody waits for the command any more. It gets the time that an emulator gets to clean up, and then it ends too.
abandon() {
  local tries
  avd_say "the job that asked for this is gone; stopping its command and its emulators"
  stop_command
  for (( tries = AVD_KILL_AFTER * 5; tries > 0; tries-- )); do kill -0 $command_pid 2>/dev/null || exit 143; sleep 0.2; done
  kill -KILL $command_pid 2>/dev/null
  exit 143
}
ours() { local ini; for ini in $AVD_HOME/plain-*.ini(N) $AVD_HOME/plain-*.avd(N/); do avd_is_ours ${ini:t:r} && print -r -- ${ini:t:r}; done | sort -u }

list() {
  avd_tools || exit 1
  local name profile api set key state web size running
  running=$(avd_running) || exit 1
  local -aU names=($(ours) $(avd_standing | while read -r profile api; do avd_name $profile $api 1; done))
  printf '%-24s %-6s %-10s %-6s %s\n' NAME PORT STATE DISK "WEB VIEW"
  for name in ${(o)names}; do
    set=$(avd_set_of $name); profile=${${name#plain-}%-[23]}; api=${profile##*-} profile=${profile%-*} web=- size=-
    key=$(avd_key $profile $api 2>/dev/null) || key="?"
    state=$(avd_state $name $key)
    if [[ $state != missing ]]; then
      size=$(_avd_ask du -sh $AVD_HOME/$name.avd 2>/dev/null | cut -f1 | tr -d ' ')
      web=$(sed -n 's/^webview=.* //p' $AVD_HOME/$name.avd/plain-stamp 2>/dev/null)
    fi
    [[ $running == *" $name "* ]] && state+="+runs"
    printf '%-24s %-6s %-10s %-6s %s\n' $name $(avd_port $set) $state ${size:--} ${web:--}
  done
  print "free: $(_avd_free_gb) GB"
}

make() {
  local profile api set key name bad=0 wanted
  if (( $# )); then wanted="$1 $2"; avd_key $1 $2 >/dev/null || exit 1; else wanted=$(avd_standing); fi
  avd_tools && avd_slots || exit 1
  # The Linux test box makes as many sets as run side by side (docs/testing.md).
  [[ $OSTYPE == linux* ]] && reply=($reply[1,${PLAIN_AVD_SETS:-2}])
  avd_claim $#reply || exit 1
  for set in ${(kon)AVD_LOCKS}; do
    for line in ${(f)wanted}; do
      profile=${line% *} api=${line#* }
      key=$(avd_key $profile $api) || { bad=1; continue }
      name=$(avd_name $profile $api $set)
      case $(avd_state $name $key) in
        clean) avd_say "$name is clean" ;;
        unknown) bad=1 ;;
        *) avd_make $profile $api $set || bad=1 ;;
      esac
    done
  done
  exit $bad
}

run() {
  local specs=(${(s:,:)1}) serials=() i spec rc; shift
  for spec in $specs; do [[ $spec == *:* ]] || usage; done
  avd_claim $#specs || exit 1
  local sets=(${(kon)AVD_LOCKS})
  for i in {1..$#specs}; do avd_start ${specs[i]%:*} ${specs[i]#*:} $sets[i] || exit 1; serials+=($AVD_SERIAL); done
  ANDROID_SERIAL=$serials[1] PLAIN_AVD_SERIALS="$serials" "$@" & command_pid=$!
  while kill -0 $command_pid 2>/dev/null; do
    avd_is_wanted || abandon
    sleep 0.2
  done
  wait $command_pid; rc=$?
  command_pid=""
  # A command cannot have passed beside an emulator that was gone.
  for i in $sets; do avd_stop $i || (( rc )) || rc=1; done
  exit $rc
}

remove() {
  avd_tools || exit 1
  local name set bad=0; local names=("$@")
  [[ "$*" == all ]] && names=($(ours))
  for name in $names; do
    avd_is_ours $name || { avd_say "$name is not an emulator of Plain's; not touched"; bad=1; continue }
    set=$(avd_set_of $name)
    [[ -n ${AVD_LOCKS[$set]:-} ]] || _avd_lock $set 1 || { bad=1; continue }
    avd_delete $name && print "deleted $name" || bad=1
  done
  exit $bad
}

case ${1:-} in
  --list) (( $# == 1 )) || usage; list ;;
  --make) (( $# == 1 || $# == 3 )) || usage; make "${@:2}" ;;
  --run) (( $# >= 3 )) || usage; run "${@:2}" ;;
  --remove) (( $# >= 2 )) || usage; remove "${@:2}" ;;
  *) usage ;;
esac
