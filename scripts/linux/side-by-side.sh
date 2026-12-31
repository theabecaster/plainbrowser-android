#!/bin/zsh
# Runs commands at the same time inside one job of the Linux test box, for example one emulator each (docs/testing.md, "The Linux test box").
#   $PLAIN_TOOLS/side-by-side.sh '<command>' '<command>'...
# Each line of output begins with the number of its command. Ends with 0 only when every command did, and names each end. At most four.
set -uo pipefail
(( $# >= 1 && $# <= 4 )) || { sed -n '3,4p' $0 | sed 's/^# \{0,1\}//' >&2; exit 2 }
pids=() bad=0 number=0
trap 'kill $pids 2>/dev/null; wait; exit 143' TERM INT HUP
for command in "$@"; do
  (( ++number ))
  # The end is the command's own: the reader of its output is no part of it.
  zsh -fc "$command" > >(sed -u "s/^/[$number] /") 2>&1 &
  pids+=($!)
done
for number in {1..$#pids}; do
  wait $pids[number]; code=$?
  print "side-by-side: [$number] ended with $code: ${argv[number]}"
  (( code )) && bad=1
done
exit $bad
