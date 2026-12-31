#!/bin/zsh -f
# Is the candidate slower than the base? The iPhone's scripts/perf-ab.sh for Android (docs/testing.md, "Speed"). It never holds a build.
#
#   scripts/perf-ab.sh <base> [<candidate>] [--host mac1|mac2|local] [--metrics a,b] [--rounds N] [--max-rounds N] [--force] [--dry-run] [--no-log]
#       two commits (HEAD if one is named), built and measured on an emulator of one Mac, through the job queue. It measures what the change can move
#   scripts/perf-ab.sh --device <base folder> [<candidate folder>] [--metrics a,b] [--rounds N] [--steps N] [--out <folder>]
#       two builds on the device of ANDROID_SERIAL. Each folder holds app.apk and benchmark.apk. One folder, or twice the same: an A/A.
#       --steps ends after so many runs of one test; call it again until it does not end with 5
#
# Rounds of both builds, their order turned after each round that counts; contract/tools/perf_ab.py, the iPhone's own, decides.
# Exit 0: nothing worse. 1: worse, or a test failed. 2: cannot start. 3: the Mac is busy, or the time is over. 4: inconclusive. 5: not finished.
exec python3 -B ${0:A:h}/lib/perf.py ab "$@"
