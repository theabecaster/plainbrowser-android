#!/bin/zsh -f
# The device gate, once per release (docs/testing.md, "Speed"; docs/plan/01, 2.13 and 2.15).
#
#   scripts/perf-gate.sh --device <folder>     ANDROID_SERIAL names the device, which is awake and unlocked
#
# The folder holds app.apk, benchmark.apk and `revision`, one line with their commit. Each built metric is measured; it fails at its `fail` in
# perf/budgets.json, or when it is worse than the best of the last five passing rows of the same system build by more than a tenth or its slack.
# A test with a wide spread runs once more. An emulator is refused. One row goes to docs/perf-log.md. Exit 0: pass. 1: a fault. 2: refused.
exec python3 -B ${0:A:h}/lib/perf.py gate "$@"
