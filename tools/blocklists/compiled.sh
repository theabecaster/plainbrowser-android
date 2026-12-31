#!/bin/zsh
# Puts the iPhone's compiled block lists of the pinned commit into build/compiled-lists, for the comparison in tests/parity.rs.
# They are 18 MB and never in this repo. Usage: tools/blocklists/compiled.sh <a checkout of the iOS repo>. It only reads there.
set -euo pipefail
ios=${1:?a checkout of the iOS repo}
cd ${0:A:h:h:h}
commit=$(sed -n 's/^ios //p' contract.lock)
folder=Packages/PlainKit/Sources/ContentBlocking/Resources/BlockLists
mkdir -p build/compiled-lists
for name in blocklist-{01,02,03,04,05,pages,cookies-01}; do
  git -C $ios show $commit:$folder/$name.json >build/compiled-lists/$name.json
  want=$(python3 -c 'import json, sys; print(next(l["sha256"] for l in json.load(open("contract/blocklists/manifest.json"))["lists"] if l["name"] == sys.argv[1]))' $name)
  have=$(shasum -a 256 build/compiled-lists/$name.json)
  [[ ${have%% *} == $want ]] || { print -u2 "compiled.sh: $name.json is not the pinned one"; exit 1 }
done
print "compiled.sh: the seven lists of $commit are in build/compiled-lists"
