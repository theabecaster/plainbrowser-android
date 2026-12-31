#!/bin/zsh
# Runs Gradle tasks of the spike and leaves no daemon: one job of the shared queue, 14 minutes at most.
# The whole output goes to build/run.log, and what matters of it to the terminal.
set -u
cd "${0:A:h}"
mkdir -p build
perl -e 'alarm shift; exec @ARGV' 840 ../../gradlew --no-daemon -q -p . "$@" >build/run.log 2>&1
code=$?
grep -vE '^$|^\s+at |^> Run with|^\* Try|^-- |^\[[0-9]+/' build/run.log | awk '!seen[$0]++' | head -150
exit $code
