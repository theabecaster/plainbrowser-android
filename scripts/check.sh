#!/bin/zsh
# Tests this worktree (docs/testing.md). It picks what a change needs and runs it on a test Mac, as one job of the shared queue.
#   scripts/check.sh              tier 1, every fix round: the tests of the modules and features the change touches
#   scripts/check.sh --merge      tier 2, a merge the lead judges risky: every module, the Check plan and the suites on a phone (37.2 and 35),
#                                 the Check plan on a closed fold, and the Wide tests the change touches on an open one
#   scripts/check.sh --all        tier 3, once per release: everything, slow and quarantined tests too
#   scripts/check.sh --phone      behind every batch of merges: the scripts of the tests inside Plain on phone 37.2 and 35, in jobs of about five minutes, each to its end.
#                                 Red, a skip without a reason and a case that did not run are red. One try, no FLAKY. A job that finds
#                                 the disk too full is asked again for half an hour; then the end is NOT RUN, exit 3, if nothing is red. --kit <folder>: with these apps
#   --wide                        tier 1 also runs the Wide tests the change touches
#   --head                        tier 1 for a lane's head: with the Android 15 set on phone 35, when the change can reach it
#   --dry-run                     says what would run, and why; runs nothing
#   --host <mac1|mac2|local|linux>   default PLAIN_TEST_HOST, else mac2. linux: the Linux test box, two emulators side by side
#   --base <ref>                  compares with this instead of dev
#   --status [<rev>]              whether that revision has a green tier 2 or 3
#   scripts/check.sh --lint       every lint, run here and now: it is itself the command of a build job (docs/development.md)
# Results: build/check/<time>/ (summary.txt, logs), flaky tests also in build/flaky.log. Ends with 0 when every test passed; FLAKY counts
# as passed and is named. Tier 3 fails while a case of uitests/plans/suites.tsv waits for its step.
set -euo pipefail
cd ${0:A:h:h}
export PYTHONDONTWRITEBYTECODE=1
usage() { sed -n '2,18p' scripts/check.sh | sed 's/^# \{0,1\}//' >&2; exit 2 }

tier=1 phone=0 kit="" dry=0 lint=0 ask=0 rev=HEAD base="" host=${PLAIN_TEST_HOST:-mac2} picks=()
while (( $# )); do
  case $1 in
    --merge) tier=2 ;;
    --all) tier=3 ;;
    --wide) picks+=(--wide) ;;
    --head) picks+=(--head) ;;
    --phone) phone=1 ;;
    --kit) (( $# > 1 )) || usage; kit=$2; shift ;;
    --dry-run) dry=1 ;;
    --lint) lint=1 ;;
    --status) ask=1; if [[ -n ${2:-} && $2 != -* ]]; then rev=$2; shift; fi ;;
    --host) (( $# > 1 )) || usage; host=$2; shift ;;
    --base) (( $# > 1 )) || usage; base=$2; shift ;;
    *) usage ;;
  esac
  shift
done

if (( lint )); then
  [[ -n ${JAVA_HOME:-} && -n ${ANDROID_HOME:-} ]] || { echo "check: set JAVA_HOME and ANDROID_HOME (docs/development.md)" >&2; exit 2; }
  # Each part runs, whatever the one before says: one failure must not hide the others.
  failed=()
  scripts/lint-contract.sh || failed+=(lint-contract.sh)
  python3 tools/strings/compiled.py || failed+=(compiled.py)
  # The app is compiled with one engine: without one, code that names the engine's module could not compile (until gate G1).
  # What each release build holds is checked here too: a build for tests asks no such question.
  ./gradlew --console=plain --continue plainLint :app:verifyComposition :build-logic:test :build-logic:appTest || failed+=(gradle)
  (( ! $#failed )) || { print -u2 "check: the lint failed in: $failed"; exit 1 }
  print "check: the lint is green, all three parts"
  exit 0
fi

# One line per tier 2 or 3 of a committed tree: time, lane, tier, tree, commit, result. All worktrees share it.
record=${$(git rev-parse --git-common-dir):A}/plain-check.log
if (( ask )); then
  sha=$(git rev-parse --verify "$rev^{commit}") tree=$(git rev-parse "$rev^{tree}")
  if [[ -f $record ]] && awk -v t=$tree '$3 >= 2 && $4 == t { last = $6 } END { exit !(last == "pass" || last == "flaky") }' $record; then
    print "check: ${sha:0:10} has a green tier 2 or 3"
    exit 0
  fi
  print -u2 "check: ${sha:0:10} has no green tier 2 or 3 (scripts/check.sh --merge)"
  exit 1
fi

[[ $host == (mac1|mac2|local|linux) ]] || { print -u2 "check: --host is mac1, mac2, local or linux"; exit 2; }
python3 scripts/lib/select_tests.py --lint || { print -u2 "check: fix these first"; exit 2; }
python3 scripts/lib/test_sleeps.py || exit 2

worktree=${${PLAIN_LANE:-${PWD:t}}#android-}
[[ $worktree =~ '^[A-Za-z0-9._-]+$' ]] || { print -u2 "check: the lane is android-<worktree>"; exit 2; }
# Apple's Python: what Homebrew's starts sees no connections (tools/tests/test_avd.py), and then no emulator starts.
there="export JAVA_HOME=/Library/Java/JavaVirtualMachines/zulu-17.jdk/Contents/Home ANDROID_HOME=\$HOME/Library/Android/sdk GRADLE_USER_HOME=\$HOME/Library/Caches/plain-android-gradle PYTHONDONTWRITEBYTECODE=1
mkdir -p build"
queue=~/.claude/scripts/plain-remote.zsh

if (( phone )); then
  # The queue's host linux starts its command on this Mac (scripts/linux/job.py takes it over there), so these jobs would run here.
  [[ $host != linux ]] || { print -u2 "check: --phone runs on a Mac"; exit 2 }
  plan=$(python3 scripts/lib/select_tests.py --phone)
  tickets=(${(f)"$(python3 -c 'import json,sys
for t in json.load(sys.stdin)["tickets"]: print(t["profile"], *(e["script"] for e in t["scripts"]))' <<<$plan)"})
  if (( dry )); then print -rl -- "check: phones, ${#tickets} jobs on $host" "  "$^tickets; exit 0; fi
  # A folder named build does not travel to the test Mac.
  if [[ -n $kit ]]; then for app in app app-test uitests; do [[ $kit != /* && $kit != (|*/)build(|/*) && -f $kit/$app.apk ]] || { print -u2 "check: --kit is a folder of this worktree outside build/, with $app.apk"; exit 2 }; done; fi
  # What the apps were made of: this commit, or what the kit says of itself. HEAD can move while the phones run.
  if [[ -z $kit ]]; then made=$(git rev-parse --short HEAD)
  elif [[ -s $kit/commit ]]; then made="a kit of $(head -1 $kit/commit)"
  else made="a kit that does not name its commit"; fi
  out=build/check/$(date +%Y%m%d-%H%M%S)-phone start=$SECONDS
  mkdir -p $out; print -r -- $plan > $out/plan.json
  built=0
  if [[ -z $kit ]]; then
    kit=build/phone/kit
    PLAIN_REMOTE_KIND=build zsh $queue $host android-$worktree "$there; rm -rf build/phone; perl scripts/lib/limit.pl 14 /usr/bin/python3 scripts/lib/run_tests.py kit $kit" || built=$?
    (( ! built )) || print -u2 "check: the apps were not built"
  fi
  # Each goes on whatever the one before said. What it does not bring back did not run.
  left=({1..$#tickets}) until=0
  (( built )) || while (( $#left )); do
    number=$left[1]; shift left
    profile=${tickets[number]%% *} folder=build/phone/ticket-$number
    ticket=$(python3 -c 'import json,sys; print(json.dumps({"install": [], "apks": sys.argv[1], **json.load(sys.stdin)["tickets"][int(sys.argv[2]) - 1]}))' $kit $number <<<$plan)
    zsh $queue $host android-$worktree "$there; rm -rf $folder; mkdir -p $folder; print -r -- ${(qq)ticket} > $folder/run.json
perl scripts/lib/limit.pl 5 scripts/avd-set.sh --run $profile /usr/bin/python3 scripts/lib/run_tests.py emulator $folder/run.json $folder '${profile/:/ }'" 2>&1 | tee $out/said || true
    if grep -q '^avd: .* must stay free.* Not \(started\|made\)$' $out/said; then
      (( until )) || until=$(( SECONDS + 1800 ))
      if (( SECONDS < until )); then
        print "check: job $number not started: disk. Again later"
        left+=($number); sleep 60
      else mkdir -p $out/ticket-$number; : > $out/ticket-$number/no-disk; fi
      continue
    fi
    if [[ $host == local ]]; then rsync -a $folder $out/ || true
    else rsync -az $(zsh $queue --hosts | awk -v h=$host '$1 == h { print $2 }'):plain-lanes/android-$worktree/$folder $out/ || true; fi
  done
  print
  cat $out/ticket-*/summary.txt(N) /dev/null
  print "check: the phones took $(( (SECONDS - start) / 60 ))m $(( (SECONDS - start) % 60 ))s, $made, results: $out"
  rc=0; python3 scripts/lib/run_tests.py tally $out/plan.json $out || rc=$?
  exit $rc
fi

[[ -n $base ]] && picks+=(--base $base)
plan=$(python3 scripts/lib/select_tests.py --tier $tier $picks)
say() { python3 -c 'import json,sys; plan = json.load(sys.stdin); print("\n".join("  " + line for line in eval(sys.argv[1])))' "$1" <<<$plan }
print "check: tier $tier"
say 'plan["what"] or ["nothing to test for this change"]'
say '["skipped, quarantined: " + " ".join(plan["quarantined"])] if plan["quarantined"] else []' | sed '/^ *$/d'
size=$(python3 -c 'import json,sys; plan = json.load(sys.stdin); print(len(plan["jvm"]), len(plan["phone"]) + len(plan["inside"]) + len(plan["ui"]))' <<<$plan)
kind=build
(( ${size#* } )) && kind=sim
if (( dry )); then
  print "why:"; say 'plan["reasons"]'; print "tasks:"; say 'plan["jvm"] + plan["phone"] + [json.dumps(run) for run in plan["inside"] + plan["ui"]]'
  print "job: $kind, on $host"
  exit 0
fi
[[ $size == "0 0" ]] && exit 0
waits=$(python3 -c 'import json,sys; print(len(json.load(sys.stdin)["waits"]))' <<<$plan)
if (( tier == 3 && waits )); then
  print -u2 "check: FAIL (tier 3): $waits cases of uitests/plans/suites.tsv still wait for their step; nothing was run"
  exit 1
fi

# The tree that is tested, uncommitted files and all. The test Mac gets the same files; its own git folder does not know them.
tree_now() {
  local index=$(mktemp -t plain-check-index) tree
  cp "$(git rev-parse --git-dir)/index" $index
  GIT_INDEX_FILE=$index git add -A . 2>/dev/null
  tree=$(GIT_INDEX_FILE=$index git write-tree)
  rm $index
  print $tree
}
before=$(tree_now)
limit=(0 15 60 240)
command="$there; print -r -- ${(qq)plan} > build/check-plan.json
perl scripts/lib/limit.pl $limit[$(( tier + 1 ))] /usr/bin/python3 scripts/lib/run_tests.py job build/check-plan.json build/test"
start=$SECONDS rc=0
[[ $kind == build ]] && export PLAIN_REMOTE_KIND=build
out=build/check/$(date +%Y%m%d-%H%M%S)
if [[ $host == linux ]]; then
  # The box is shared: no job holds it longer than 19 minutes, so a tier that needs more goes to a Mac.
  (( tier < 3 )) || { print -u2 "check: tier 3 takes longer than the Linux test box may be held; use a Mac"; exit 2 }
  python3 -B scripts/linux/job.py ${${(M)kind:#sim}:+--emulator} --tree $before --limit $(( size[(w)2] ? 1140 : 840 )) --to $out android-$worktree "mkdir -p build; print -r -- ${(qq)plan} > build/check-plan.json
PLAIN_EMULATORS=2 python3 scripts/lib/run_tests.py job build/check-plan.json build/test" || rc=$?
else
  zsh $queue $host android-$worktree "$command" || rc=$?
fi
after=$(tree_now)

mkdir -p $out
if [[ $host == linux ]]; then
  # job.py brought the folder back as it lay there.
  [[ -d $out/build/test ]] && { mv $out/build/test/*(DN) $out/; rmdir $out/build/test $out/build }
elif [[ $host == local ]]; then
  rsync -a build/test/ $out/ 2>/dev/null || true
else
  ssh_host=$(zsh $queue --hosts | awk -v h=$host '$1 == h { print $2 }')
  rsync -az $ssh_host:plain-lanes/android-$worktree/build/test/ $out/ 2>/dev/null || true
fi
summary=$out/summary.txt
# Without a summary of this run nothing is known, so it is no pass.
if [[ ! -s $summary ]]; then print -u2 "check: no summary came back from $host"; (( rc )) || rc=1; fi
result=pass
if (( rc )); then result=fail
elif [[ -s $out/flaky.txt ]]; then result=flaky
elif ! grep -q '^PASS' $summary; then result=skipped; fi
if [[ -s $out/flaky.txt ]]; then sed "s/^/$(date +%Y-%m-%dT%H:%M) android-$worktree $(git rev-parse --short HEAD) /" $out/flaky.txt >> build/flaky.log; fi
if (( tier >= 2 )); then
  if [[ $before == $after && $after == $(git rev-parse 'HEAD^{tree}') ]]; then
    print -r -- "$(date +%Y-%m-%dT%H:%M) android-$worktree $tier $after $(git rev-parse HEAD) $result" >> $record
  else
    print "  not recorded for --status: the tested files are no commit"
  fi
fi
print
[[ -s $summary ]] && cat $summary
print "check: ${(U)result} (tier $tier) in $(( (SECONDS - start) / 60 ))m $(( (SECONDS - start) % 60 ))s on $host, $(git rev-parse --short HEAD)$([[ -n $(git status --porcelain) ]] && print ' and uncommitted files')"
print "  results: $out"
[[ $result == flaky ]] && print "  a test that flakes twice in a week goes to uitests/quarantine.txt"
exit $rc
