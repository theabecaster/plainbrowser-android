#!/bin/zsh -f
# Proves on a real Android that the speed readers read right and that a build is as fast as itself (docs/plan/01, F5.2 and F5.3).
#
#   scripts/perf-phone.sh <folder> <part>     ANDROID_SERIAL names the device, which is awake and unlocked
#
# The folder holds app.apk (Plain Dev, the measured build) and benchmark.apk. Parts, each at most 4 minutes, in this order:
#   trial                                                  sections with one start to warm up and one that is measured: the whole chain, as short as it gets
#   sections, display, displayLate, motion, motionHeld     one reader each on work of a known length; displayLate and motionHeld judge both halves
#   window                                                 every way of the harness on the browser's own window
#   scroll                                                 one budget of the browser itself: a page under a flick
#   search, searchHeld                                     the search's own motions with ten rows and the keyboard; searchHeld judges the reader
#   typing                                                 the field's two budgets: the tap to the keyboard at rest, and a letter to its rows
#   linkPaint                                              another: a tapped link until the next page's first paint, and the same with a text that comes late
#   same                                                   one run of the A/A; again until it does not end with 5: six runs for each built metric, more if it cannot tell
# It refuses a device that has one of the two apps: their data is somebody's. It changes no setting. Afterwards, also when it is stopped, both apps are
# gone, and Android's compile job, perf.drop_caches and /data/local/tmp are as before; what had to be put back is named (scripts/lib/perf_phone.py).
# What each run said and made is in kept/ beside its result, also when it was cut off: the instrument output, the logcat of our apps and the tool, the files.
# Exit 0: as it must be. 1: not. 2: refused. 4: the A/A cannot tell. 5: the A/A goes on.
[[ $# == 2 ]] || { sed -n '4,17p' $0 | sed 's/^# \{0,1\}//' >&2; exit 2 }
if [[ $2 == same ]]; then exec python3 -B ${0:A:h}/lib/perf.py ab --device $1 --steps 1; fi
exec python3 -B ${0:A:h}/lib/perf.py prove $1 $2
