#!/bin/zsh
# Both repos share one job queue, so both must count its slots the same way (docs/plan/01, 2.14).
#   scripts/lib/slot-lines.zsh [<repo root>]
# Compares the PLAIN_BUILD_HOSTS, PLAIN_LOCAL_SLOTS and PLAIN_SIM_SLOTS that the queue would use here (the environment, this
# checkout's scripts/local.env and the main one's) with the iOS repo's, when both are on this machine. It names a line that differs and never
# shows its value: they hold machine names. It also fails on a queue call of ours whose lane does not start with android-.
set -uo pipefail
root=${${1:-${0:A:h:h:h}}:A}
names=(PLAIN_BUILD_HOSTS PLAIN_LOCAL_SLOTS PLAIN_SIM_SLOTS)
bad=0

# $1 a local.env, $2 a name in it -> its value, read as the queue reads it, without this shell's own variables.
value() { env -i HOME=$HOME zsh -f -c 'source $1 >/dev/null 2>&1 || exit 1; print -r -- "${(P)2-}"' - $1 $2 }

main=""
common=$(git -C $root rev-parse --path-format=absolute --git-common-dir 2>/dev/null) && main=${common:h}
files=($root/scripts/local.env ${main:+$main/scripts/local.env})
files=(${(u)^files}(N))
broken() { print -u2 "slot lines: $1 does not load"; bad=1 }
for file in $files; do value $file PLAIN_IOS_REPO >/dev/null || { broken "a scripts/local.env of ours"; files=(${files:#$file}) }; done

# $1 a name, then local.env files -> the value of the first file that has one.
first() {
  local name=$1 file found=""
  for file in ${@[2,-1]}; do [[ -n $found ]] && break; found=$(value $file $name); done
  print -r -- $found
}

compared=0
ios=${PLAIN_IOS_REPO:-$(first PLAIN_IOS_REPO $files)}
if [[ -n $ios && -f $ios/scripts/local.env ]]; then
  compared=1
  for name in $names; do
    theirs=$(value $ios/scripts/local.env $name) || { broken "the iOS repo's scripts/local.env"; break }
    # As the queue does: the test Macs come from this checkout's file, else the main one's; the slot counts only from the main one's.
    from=($files); [[ $name == PLAIN_BUILD_HOSTS ]] || from=(${(M)files:#${main:-$root}/scripts/local.env})
    ours=("$(first $name $from)")
    # What is set in the environment wins in the queue, but only for this shell. And a line that the queue does not read must
    # not say something else either.
    [[ -n ${(P)name-} ]] && ours+=("${(P)name}")
    for file in $files; do line=$(value $file $name); [[ -n $line ]] && ours+=("$line"); done
    [[ $name == PLAIN_LOCAL_SLOTS ]] && theirs=${theirs:-1} ours[1]=${ours[1]:-1}
    for line in "${ours[@]}"; do
      [[ $line == $theirs ]] || { print -u2 "slot lines: $name in scripts/local.env is not the iOS repo's; copy its line"; bad=1; break }
    done
  done
fi
if (( ! compared )); then
  print "slot lines: not compared (no scripts/local.env of ours that leads to the iOS repo's)"
elif (( ! bad )); then
  print "slot lines: the same slot lines as the iOS repo"
fi

# <queue script> <host> <lane>: the two words after the script's name.
calls=$(cd $root && grep -rnoE --include='*.sh' --include='*.zsh' --include='*.py' --include='*.md' --exclude-dir=plan --exclude-dir=tests \
  'plain-remote\.zsh +[^ ]+ +[^ ]+' ./scripts ./tools ./docs ./AGENTS.md 2>/dev/null)
for call in ${(f)calls}; do
  lane=${${call##* }//[\"\'\`]/}
  [[ $lane == (android-*|'<lane>') ]] || { print -u2 "lane names: ${${call%:*}#./}: the lane of a queue job starts with android-"; bad=1 }
done
exit $bad
