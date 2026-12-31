#!/bin/zsh
# One number for the sources that the spike's apps, eye, server and driver come from. From the repository's root. A build writes it down beside what it made, and a run asks for it again.
set -eu
find spikes/engine core engine contract/test-pages gradle/libs.versions.toml \( -name build -o -name .gradle -o -name .kotlin -o -name target -o -name __pycache__ -o -name .cxx \) -prune -o -type f \
  \( -name '*.kt' -o -name '*.kts' -o -name '*.toml' -o -name '*.xml' -o -name '*.pro' -o -name '*.py' -o -name '*.html' -o -name '*.json' -o -name '*.js' -o -name '*.tsv' -o -name '*.rs' -o -name '*.java' -o -name '*.c' -o -name '*.h' \) -print \
  | LC_ALL=C sort | tr '\n' '\0' | xargs -0 shasum -a 256 | shasum -a 256 | cut -c1-16
