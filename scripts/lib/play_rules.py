#!/usr/bin/env python3
"""What a push to dev, or a run on release/<version>, does at Google Play (docs/development.md, "Google Play").

    play_rules.py plan             the workflow's first job: reads GITHUB_*, MODE, TRACK and PLAY_UPLOADS, writes the outputs
    play_rules.py gate             in the upload job, right before the key is used: are uploads on, and is the branch where it was?
    play_rules.py environment play-test|production
                                   exit 0 when GitHub has it, limited as it must be
    play_rules.py before [rev]     would a push of rev (default HEAD) to dev make a build, and with which words?
    play_rules.py notes            the lint of docs/releases/next.md

It reads git and GitHub's public API only. No secret is ever in its reach.
"""
import datetime
import json
import os
import re
import secrets
import subprocess
import sys
import urllib.parse

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
NOTES = "docs/releases/next.md"
# The environments that hold the upload key: the one branch each allows, whether a person approves every job that names it, and the word
# in the repository's variable PLAY_UPLOADS that switches its uploads on.
ENVIRONMENTS = {"play-test": ("dev", False, "test"), "production": ("release/*", True, "production")}
HIGHEST = 2_100_000_000  # Google Play takes no number above it

# --- nothing to ship -----------------------------------------------------------------------------
# Only what is listed here is known not to be in the app. Any other path ships, a new folder too.
NOT_IN_APP = ("docs/", "scripts/", "tools/", ".github/", ".claude/", "spikes/", "testing/", "uitests/", "benchmark/", "baselineprofile/", "perf/",
              "parity/", "contract-android/", "contract/docs/", "contract/vectors/", "contract/messages-fixtures/", "contract/test-pages/")
TEST_CODE = re.compile(r"(?:.*/)?src/(?:test|androidTest)\w*/")
ROOT_FILE = re.compile(r"[^/]+\.md\Z|LICENSE\Z|(?:.*/)?\.gitignore\Z")
# These lie in a folder above, and the app is made from them or by them.
IN_APP_ANYWAY = re.compile(r"tools/blocklists/(?:Cargo\.toml\Z|src/|raw/|(?:index|identity)\.py\Z)|tools/web-scripts/"
                           r"|scripts/linux/setup\.sh\Z|scripts/play-sign\.sh\Z|\.github/workflows/play\.yml\Z")


def ships(path):
    """Does a change to this file change the app people get?"""
    if IN_APP_ANYWAY.match(path):
        return True
    return not (path.startswith(NOT_IN_APP) or TEST_CODE.match(path) or ROOT_FILE.match(path))


class Stop(Exception):
    """The run must fail, with these words."""


def git(*args, cwd=None, check=True):
    r = subprocess.run(["git", *args], cwd=cwd or os.getcwd(), capture_output=True, text=True)
    if check and r.returncode:
        raise Stop(f"git {args[0]} failed: {r.stderr.strip()[:300]}")
    return r.stdout if check or not r.returncode else None


def changed(a, b, cwd=None):
    return [x for x in git("diff", "--name-only", "--no-renames", "-z", a, b, cwd=cwd).split("\0") if x]


def builds(kind, cwd=None, *limit):
    """The numbers of the tags play/<kind>/<number>, lowest first. `test` is a build that testers got, `store` a draft for the store or closed testing."""
    return sorted(int(t.split("/")[2]) for t in git("tag", "-l", f"play/{kind}/*", *limit, cwd=cwd).split() if re.fullmatch(r"play/\w+/[1-9]\d*", t))


def last_shipped(rev, cwd=None):
    """The newest test build whose commit is part of rev's history, or None."""
    return next(iter(reversed(builds("test", cwd, "--merged", rev))), None)


def newer_shipped(sha, cwd=None):
    """A test build of newer code that has sha in its history, with another app, or None."""
    return next((n for n in reversed(builds("test", cwd, "--contains", sha)) if any(ships(p) for p in changed(f"play/test/{n}", sha, cwd))), None)


def version_code(now, given, store):
    """Years since 2020, month, day, hour and minute in UTC, or more than the highest number given out. So it rises also with a clock that is
    wrong; that Google Play has nothing higher is asked before the upload. A test build is even and a release odd: two runs of one minute differ."""
    clock = (now.year - 2020) * 10 ** 8 + int(now.strftime("%m%d%H%M"))
    code = max([clock, *(n + 1 for n in given)])
    code += code % 2 != int(store)
    if code > HIGHEST:
        raise Stop(f"the number {code} is above {HIGHEST}, the highest that Google Play takes")
    return code


# --- GitHub --------------------------------------------------------------------------------------
def api(path):
    """GitHub's answer, or None for 404. The token is gh's own (GH_TOKEN, read-only in the workflow)."""
    r = subprocess.run(["gh", "api", path], capture_output=True, text=True)
    if r.returncode:
        if "HTTP 404" in r.stderr:
            return None
        raise Stop(f"GitHub did not answer {path.split('?')[0]}: {r.stderr.strip()[:200]}")
    return json.loads(r.stdout)


def environment_state(repo, name, get=None):
    """"ready", "missing", or the reason it is not safe to use. A job that names an environment which does not exist makes GitHub create it
    with no limits, so nothing names it before this said ready."""
    get = get or api
    branch, reviewer, _ = ENVIRONMENTS[name]
    where = f"repos/{repo}/environments/{urllib.parse.quote(name, safe='')}"
    env = get(where)
    if env is None:
        return "missing"
    if not (env.get("deployment_branch_policy") or {}).get("custom_branch_policies"):
        return f"the environment {name} is not limited to selected branches"
    rules = (get(f"{where}/deployment-branch-policies") or {}).get("branch_policies", [])
    if sorted((r.get("type", "branch"), r["name"]) for r in rules) != [("branch", branch)]:
        return f"the environment {name} must allow the branch {branch} and nothing else"
    if reviewer and not any(r.get("type") == "required_reviewers" and r.get("reviewers") for r in env.get("protection_rules", [])):
        return f"the environment {name} has no required reviewer"
    return "ready"


def is_on(environment, uploads):
    return ENVIRONMENTS[environment][2] in uploads.split()


def still(environment, uploads, ref, sha, head):
    """Right before the upload. False: dev has newer code, and its own run ships it. A release that moved stops, for a person waits for it."""
    if not is_on(environment, uploads):
        raise Stop("uploads were switched off since this run began")
    if head != sha and environment == "production":
        raise Stop(f"{ref[11:]} moved after this run started: start a new run")
    return head == sha


def head_of(ref):
    return (git("ls-remote", "origin", ref).split() or [None])[0]


# --- notes ---------------------------------------------------------------------------------------
LANGUAGES = ("en-US", "es-419")
LONGEST = 500  # of Google Play, for each language
MORE = ("And more small changes.", "Y más cambios pequeños.")
NO_LINES = ("Small changes under the hood.", "Pequeños cambios internos.")


def read_notes(text, where=NOTES):
    """{"Testers": [(English, Spanish)], "Store": [...]}"""
    out, part, waits = {"Testers": [], "Store": []}, None, None
    for number, line in enumerate(text.splitlines(), 1):
        def fault(words):
            raise Stop(f"{where}, line {number}: {words}")
        if waits is not None:
            if not line.startswith("  es: ") or not line[6:].strip():
                fault("the line under an English sentence is its Spanish one, \"  es: …\"")
            pair = (waits, line[6:].strip())
            if part is None:
                fault("a sentence stands under ## Testers or ## Store")
            if pair in out[part]:
                fault("this stands there already")
            out[part].append(pair)
            waits = None
        elif line.startswith("## "):
            part = line[3:].strip()
            if part not in out:
                fault("the parts are ## Testers and ## Store")
        elif line.startswith("- "):
            waits = line[2:].strip() or fault("an empty sentence")
        elif part and line.strip():
            fault("only \"- …\" and \"  es: …\" stand here")
    if waits is not None:
        raise Stop(f"{where}: the last sentence has no Spanish line")
    for i, language in enumerate(LANGUAGES):
        size = len("\n".join(pair[i] for pair in out["Store"]))
        if size > LONGEST:
            raise Stop(f"{where}: the store's text has {size} characters in {language}, and Google Play takes {LONGEST}")
    return out


def notes_at(rev, cwd=None):
    text = git("show", f"{rev}:{NOTES}", cwd=cwd, check=False)
    return None if text is None else read_notes(text)


def tester_lines(sha, last, cwd=None):
    """What a build of sha is the first to tell: its lines without those that the last build had."""
    mine = notes_at(sha, cwd)
    if mine is None:
        raise Stop(f"{NOTES} is missing")
    told = (notes_at(f"play/test/{last}", cwd) or {"Testers": []})["Testers"] if last else []
    return [x for x in mine["Testers"] if x not in told]


def words(pairs):
    """{language: text}, never over Google Play's limit, and in both languages with the same sentences."""
    pairs = pairs or [NO_LINES]
    for count in range(len(pairs), -1, -1):
        some = pairs if count == len(pairs) else [*pairs[:count], MORE]
        out = {language: "\n".join(pair[i] for pair in some) for i, language in enumerate(LANGUAGES)}
        if max(map(len, out.values())) <= LONGEST:
            return out


# --- the plan ------------------------------------------------------------------------------------
def settings(rev, cwd=None):
    found = dict(re.findall(r"^(plain\.\w+) *= *(\S+) *$", git("show", f"{rev}:gradle.properties", cwd=cwd), re.M))
    for name in ("plain.versionName", "plain.playEdition", "plain.mlkit"):
        if name not in found:
            raise Stop(f"gradle.properties has no {name}")
    if not re.fullmatch(r"\d+\.\d+\.\d+", found["plain.versionName"]):
        raise Stop(f"plain.versionName is {found['plain.versionName']}, not a version as 1.2.3")
    edition = found["plain.playEdition"]
    if edition not in ("Browser", "Full"):
        raise Stop(f"plain.playEdition is Browser or Full, not {edition}")
    if edition == "Full" and found["plain.mlkit"] != "true":
        raise Stop("the Full edition goes out with plain.mlkit=true alone: without it nobody can scan a code")
    return found["plain.versionName"], edition


def plan(ref, sha, asked, repo, uploads, mode="ship", track="", cwd=None, get=None, head=None, now=None):
    """{action, environment, reason, ...}: ship, dry (built and checked only), access (Google Play is asked, nothing is built), skip (the same
    app), off (not switched on). Raises Stop when the run must fail. `asked`: a person started or re-ran it."""
    store = ref.startswith("refs/heads/release/")
    if not store and ref != "refs/heads/dev":
        raise Stop(f"{ref} ships nothing: builds come from dev and release/<version>")
    if mode not in ("ship", "dry-run", "access"):
        raise Stop(f"there is no mode {mode}")
    environment = "production" if store else "play-test"
    track = (track or "production") if store else "internal"
    if store and track not in ("production", "closed"):
        raise Stop(f"a release goes to production or closed, not to {track}")
    version, edition = settings(sha, cwd)
    out = {"environment": environment, "version": version, "edition": edition, "store": "true" if store else "false", "track": track}
    if mode == "ship" and not is_on(environment, uploads):
        return {**out, "environment": "", "action": "off", "reason": f"Uploads to Google Play are off for {ref[11:]}. Nothing was built "
                "(docs/development.md, \"Google Play\", \"The switch\")."}
    if mode == "ship" and not store and head != sha:
        return {**out, "environment": "", "action": "skip", "reason": f"{sha[:9]} is not dev's head: newer code is there, its own run ships."}
    if store and ref != f"refs/heads/release/{version}":
        raise Stop(f"{ref[11:]} holds version {version}: the branch and plain.versionName must match")
    if store and head != sha:
        raise Stop(f"this run is of {sha[:9]}, and {ref[11:]} is at {str(head)[:9]}: start a new run")
    last = None if store else last_shipped(sha, cwd)
    if store:
        pairs = (notes_at(sha, cwd) or {"Store": []})["Store"]
    else:
        pairs = tester_lines(sha, last, cwd)
    code = version_code(now or datetime.datetime.now(datetime.timezone.utc), builds("test", cwd) + builds("store", cwd), store)
    out = {**out, "code": str(code), "notes": json.dumps(words(pairs), ensure_ascii=False), "lines": str(len(pairs))}
    if mode == "dry-run":
        return {**out, "environment": "", "action": "dry", "reason": f"A trial: version {version}, {edition}, is built and checked. Nothing is signed or sent."}
    state = environment_state(repo, environment, get)
    if state != "ready":
        raise Stop(f"Not safe to go on: GitHub has no environment named {environment}." if state == "missing" else f"Not safe to go on: {state}.")
    if mode == "access":
        return {**out, "action": "access", "reason": "Google Play is asked whether it lets this workflow in. Nothing is built or changed."}
    if track == "production" and edition != "Full":
        raise Stop("the Browser edition is for tests: production gets the Full one (plain.playEdition)")
    if store and not pairs:
        raise Stop(f"{NOTES} has no text under ## Store")
    newer = None if store else newer_shipped(sha, cwd)
    if newer:
        raise Stop(f"build {newer} already has newer code than {sha[:9]}: testers would go back. Run dev's head instead (gh workflow run play.yml --ref dev)")
    if last and not asked and not any(ships(p) for p in changed(f"play/test/{last}", sha, cwd)):
        return {**out, "action": "skip", "reason": f"Nothing to ship: the app is the same as in build {last}. Only docs, tools or tests changed. "
                "To send it anyway, re-run this run."}
    return {**out, "action": "ship", "reason": f"Version {version}, {edition}, build {code}, {len(pairs)} lines for people" + (f", last build {last}." if last else ".")}


def write_outputs(values):
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
        for k, v in values.items():
            mark = "END-" + secrets.token_hex(12)  # a value can never end its own block
            f.write(f"{k}<<{mark}\n{v}\n{mark}\n")


def tell(kind, text):
    """A line on the run's page and in its summary."""
    flat = text.replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print(f"::{kind}::{flat}")
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as f:
            f.write(text + "\n\n")


def main(argv):
    env = os.environ
    try:
        if argv == ["plan"]:
            ref = env["GITHUB_REF"]
            asked = env.get("GITHUB_EVENT_NAME") == "workflow_dispatch" or int(env.get("GITHUB_RUN_ATTEMPT", "1")) > 1
            got = plan(ref, env["GITHUB_SHA"], asked, env["GITHUB_REPOSITORY"], env.get("PLAY_UPLOADS", ""), env.get("MODE") or "ship", env.get("TRACK", ""), head=head_of(ref))
            write_outputs(got)
            tell("notice", got["reason"])
            if got["action"] == "ship" and got["lines"] == "0":
                tell("warning", f"This build has no note: {NOTES} has no new line. Testers read: {NO_LINES[0]}")
        elif argv == ["gate"]:
            ref = env["GITHUB_REF"]
            go = still(env["PLAY_ENVIRONMENT"], env.get("PLAY_UPLOADS", ""), ref, env["GITHUB_SHA"], head_of(ref))
            write_outputs({"go": "true" if go else "false"})
            if not go:
                tell("notice", "Nothing was uploaded: newer code is there, its own run ships.")
        elif argv[:1] == ["environment"] and argv[1:2] and argv[1] in ENVIRONMENTS:
            state = environment_state(env.get("GITHUB_REPOSITORY", "{owner}/{repo}"), argv[1])
            if state != "ready":
                raise Stop(f"GitHub has no environment named {argv[1]}" if state == "missing" else state)
            print(f"{argv[1]}: ready, only for the branch {ENVIRONMENTS[argv[1]][0]}")
        elif argv[:1] == ["before"] and len(argv) < 3:
            rev = argv[1] if argv[1:] else "HEAD"
            last = last_shipped(rev)
            if last and not any(ships(p) for p in changed(f"play/test/{last}", rev)):
                print(f"ships nothing: the app is the same as in build {last}")
            else:
                version, edition = settings(rev)
                print(f"ships version {version}, {edition}, when uploads are on. Testers read:")
                for language, text in words(tester_lines(rev, last)).items():
                    print(f"[{language}]\n{text}")
        elif argv == ["notes"]:
            with open(os.path.join(ROOT, NOTES), encoding="utf-8") as f:
                found = read_notes(f.read())
            print(f"notes: {len(found['Testers'])} lines for testers, {len(found['Store'])} for the store, each in both languages")
        else:
            print(__doc__, file=sys.stderr)
            return 2
    except Stop as e:
        if env.get("GITHUB_ACTIONS"):
            tell("error", str(e))
        else:
            print(f"play: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
