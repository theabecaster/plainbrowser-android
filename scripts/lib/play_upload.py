#!/usr/bin/env python3
"""Gives Google Play one signed bundle (docs/development.md, "Google Play").

    play_upload.py upload <bundle>     in the workflow's upload job: the bundle, its track and its notes
    play_upload.py access              the same way in, and nothing changed: says what Play has

It reads PLAY_PROVIDER and PLAY_ACCOUNT (names, no secrets), and for an upload CODE, VERSION, PLAY_TRACK and NOTES.
The way in: GitHub's word for this job (OIDC), changed at Google for a token of 15 minutes. It stays in this process: it is in no file and no log.

What it never does: start a roll-out, send to review, or take a release that people have off its track. A release for the store or for
closed testing is always a draft.
"""
import hashlib
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

PACKAGE = "com.plainbrowser.android"
SCOPE = "https://www.googleapis.com/auth/androidpublisher"
PLAY, STS, IAM = "https://androidpublisher.googleapis.com", "https://sts.googleapis.com", "https://iamcredentials.googleapis.com"
# Google's documents call the internal track "qa" in one place; what the app really has is asked.
TRACKS = {"internal": ("internal", "qa"), "closed": ("alpha",), "production": ("production",)}
PROVIDER = re.compile(r"projects/\d+/locations/global/workloadIdentityPools/[a-z0-9-]+/providers/[a-z0-9-]+")
ACCOUNT = re.compile(r"[a-z0-9-]+@[a-z0-9.-]+\.iam\.gserviceaccount\.com")
TOKEN_LIFE = "900s"
TRIES, PAUSE = 4, 10


class Stop(Exception):
    """The run must fail, with these words."""


class Lost(Exception):
    """No answer, or the server's own failure: what was asked may have happened or not."""


class Refused(Exception):
    """An answer that says no."""

    def __init__(self, status, text):
        super().__init__(f"{status}: {text}")
        self.status, self.text = status, text


class NoRedirect(urllib.request.HTTPRedirectHandler):
    """A redirect would take the token to another address."""

    def redirect_request(self, *_):
        return None


OPENER = urllib.request.build_opener(NoRedirect)


def reason(raw):
    """The sentence in Google's answer, on one line."""
    try:
        found = json.loads(raw)
        error = found.get("error", found)
        text = error.get("message") if isinstance(error, dict) else found.get("error_description") or error
        for more in (error.get("details") or []) if isinstance(error, dict) else []:
            text = f"{text} [{more['reason']}]" if isinstance(more, dict) and more.get("reason") else text
    except (ValueError, AttributeError):
        text = None
    return " ".join(str(text or "no reason given").split())[:300]


def ask(method, url, token=None, body=None, data=None, timeout=60):
    headers = {"Accept": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if body is not None:
        data, headers["Content-Type"] = json.dumps(body).encode(), "application/json"
    elif data is not None:
        headers["Content-Type"] = "application/octet-stream"
    elif method in ("POST", "PUT"):
        data = b""
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with OPENER.open(request, timeout=timeout) as answer:
            raw = answer.read()
    except urllib.error.HTTPError as e:
        with e:
            try:
                raw = e.read()
            except OSError:
                raw = b""
        if e.code >= 500 or e.code == 429:
            raise Lost(f"{e.code}: {reason(raw)}") from None
        raise Refused(e.code, reason(raw)) from None
    except OSError as e:  # also a timeout, and a connection that ends before the answer
        raise Lost(type(e).__name__) from None
    except Exception as e:  # http.client has faults of its own, as for an answer that ends too soon
        raise Lost(type(e).__name__) from None
    try:
        return json.loads(raw) if raw.strip() else {}
    except ValueError:
        raise Lost("an answer that nobody can read") from None


def patiently(call, pause=time.sleep):
    """For what may be asked twice."""
    for wait in (2, 8, None):
        try:
            return call()
        except Lost:
            if wait is None:
                raise
            pause(wait)


# --- the way in ----------------------------------------------------------------------------------
def token(env, pause=time.sleep):
    provider, account = env.get("PLAY_PROVIDER", ""), env.get("PLAY_ACCOUNT", "")
    if not PROVIDER.fullmatch(provider) or not ACCOUNT.fullmatch(account):
        raise Stop("this environment does not say PLAY_PROVIDER and PLAY_ACCOUNT as they must be (docs/development.md, \"Google Play\")")
    url, key = env.get("ACTIONS_ID_TOKEN_REQUEST_URL"), env.get("ACTIONS_ID_TOKEN_REQUEST_TOKEN")
    if not url or not key:
        raise Stop("GitHub gives this job no word for who it is: it needs id-token: write")
    audience = urllib.parse.quote(f"https://iam.googleapis.com/{provider}", safe="")
    step = "GitHub"
    try:
        word = patiently(lambda: ask("GET", f"{url}{'&' if '?' in url else '?'}audience={audience}", key), pause)["value"]
        step = "Google, which did not take GitHub's word (the provider's condition)"
        short = patiently(lambda: ask("POST", f"{STS}/v1/token", body={
            "grantType": "urn:ietf:params:oauth:grant-type:token-exchange", "audience": f"//iam.googleapis.com/{provider}",
            "scope": "https://www.googleapis.com/auth/cloud-platform", "requestedTokenType": "urn:ietf:params:oauth:token-type:access_token",
            "subjectTokenType": "urn:ietf:params:oauth:token-type:jwt", "subjectToken": word}), pause)["access_token"]
        step = "Google, which did not give a token of the service account (its role Workload Identity User)"
        return patiently(lambda: ask("POST", f"{IAM}/v1/projects/-/serviceAccounts/{account}:generateAccessToken", short,
                                     {"scope": [SCOPE], "lifetime": TOKEN_LIFE}), pause)["accessToken"]
    except Lost as e:
        raise Lost(f"no way in to Google Play. Asked: {step}. Answer: {e}") from None
    except Refused as e:
        raise Stop(f"No way in to Google Play. Asked: {step}. Answer: {e}") from None
    except KeyError as e:
        raise Stop(f"No way in to Google Play. Asked: {step}. The answer has no {e}") from None


# --- Play ----------------------------------------------------------------------------------------
class Again(Exception):
    """This edit is over: begin a new one, which first looks at what has arrived."""


# What Play says of an edit that ended: too old, or another one was opened, or somebody changed the app in the Console.
EDIT_OVER = re.compile(r"\bedit\b.*(expired|deleted|invalid|not found|no longer|already been committed)|(expired|invalid|deleted).*\bedit\b", re.I)
DRAFT_APP = re.compile(r"status draft.*draft app", re.I)
USED = re.compile(r"version code.*already been used", re.I)
IN_REVIEW = re.compile(r"already have changes in review|CHANGES_ALREADY_IN_REVIEW", re.I)
NOT_BY_ITSELF = re.compile(r"cannot be sent for review automatically", re.I)
MUST_NOT_BE_SET = re.compile(r"changesNotSentForReview must not be set", re.I)


class Play:
    """`way_in` gives a token. Every edit takes a new one: an upload that hangs, and its tries, could outlast the 15 minutes of the first."""

    def __init__(self, way_in, pause=time.sleep):
        self.way_in, self.key, self.pause = way_in, None, pause
        self.edits = f"{PLAY}/androidpublisher/v3/applications/{PACKAGE}/edits"
        self.uploads = f"{PLAY}/upload/androidpublisher/v3/applications/{PACKAGE}/edits"

    def call(self, method, path, **more):
        return ask(method, self.edits + path, self.key, **more)

    def look(self, path):
        return patiently(lambda: self.call("GET", path), self.pause)

    def open(self):
        self.key = self.way_in()
        return patiently(lambda: self.call("POST", "", body={}), self.pause)["id"]

    def drop(self, edit):
        try:
            self.call("DELETE", f"/{edit}")
        except (Lost, Refused):
            pass  # Play forgets it by itself


def codes(release):
    return {int(code) for code in release.get("versionCodes", [])}


class Delivery:
    """One bundle on its way. `track` is a key of TRACKS, `name` the version and the commit, `tags` the tags play/<kind>/<number>."""

    def __init__(self, play, bundle, code, track, notes, name, tags, say=print):
        self.play, self.bundle, self.code, self.track, self.notes, self.name = play, bundle, code, track, notes, name
        self.tags, self.say = tags, say
        self.sha256 = hashlib.sha256(bundle).hexdigest()
        self.status = "completed" if track == "internal" else "draft"
        self.held = track != "internal"  # the commit asks Play to send nothing to review

    def run(self):
        last = None
        for turn in range(TRIES):
            if turn:
                self.play.pause(PAUSE * 3 ** (turn - 1))
            try:
                return self.turn()
            except (Again, Lost) as e:
                last = e
                self.say(f"Play: {e}. Looking at what has arrived, then again.")
        raise Stop(f"Google Play did not take build {self.code} in {TRIES} tries: {last}. It may have arrived with the last one: look in the Play "
                   f"Console. If it is there, set its tag and do no more: git push origin {self.name.split()[-1]}^{{commit}}:refs/tags/{self.tag(self.code)}. Only if it "
                   "is not there, Re-run all jobs")

    def turn(self):
        edit, done = None, False
        try:
            edit = self.play.open()
            done = self.within(edit)
            return self.status
        except Refused as e:
            if IN_REVIEW.search(e.text):
                raise Stop("Google reviews changes of this app now, and a build would take them out of the review. Re-run all jobs when it is over") from None
            if USED.search(e.text):
                raise Stop(f"Google Play says that the number {self.code} was used before. Re-run all jobs: that takes a new one") from None
            if edit and (e.status in (404, 409, 410) or EDIT_OVER.search(e.text)):
                raise Again(str(e)) from None
            raise Stop(f"Google Play said no: {e}") from None
        finally:
            if edit and not done:
                self.play.drop(edit)

    def within(self, edit):
        """True when the edit is gone, by the commit."""
        there = {int(b["versionCode"]): b.get("sha256", "").lower() for b in self.play.look(f"/{edit}/bundles").get("bundles", [])}
        tracks = {t["track"]: t.get("releases", []) for t in self.play.look(f"/{edit}/tracks").get("tracks", [])}
        name = next((n for n in TRACKS[self.track] if n in tracks), TRACKS[self.track][0])
        if self.code in there:
            if there[self.code] != self.sha256:
                raise Stop(f"Google Play has another bundle with the number {self.code}. Re-run all jobs: that takes a new number")
            arrived = next((r for r in tracks.get(name, []) if self.code in codes(r)), None)
            if arrived:
                self.status = arrived.get("status", self.status)
                self.say(f"Build {self.code} has arrived already.")
                return False
        self.not_back(there, tracks)
        if self.code not in there:
            self.send(edit)
        self.place(edit, name, tracks.get(name, []))
        self.commit(edit, name, tracks.get(name, []))
        return True

    def not_back(self, there, tracks):
        """People get the highest number of all the tracks they are on, so a lower one would reach nobody, or take them back. And a build without its
        tag is code that nobody here knows: the next plan would compare with an older one."""
        names = {c: r.get("name", "") for releases in tracks.values() for r in releases for c in codes(r)}
        highest = max((c for c in {*there, *names} if c != self.code), default=0)
        # What testers have needs the tag of a test build: a release with a higher number does not stand in for it.
        testers = max((c for t in TRACKS["internal"] for r in tracks.get(t, []) for c in codes(r) if c != self.code), default=0)
        missing = None
        if testers and f"play/test/{testers}" not in self.tags:
            missing = testers, f"play/test/{testers}"
        elif highest and not {f"play/test/{highest}", f"play/store/{highest}"} & self.tags:
            missing = highest, self.tag(highest)
        if missing:
            commit = re.search(r" ([0-9a-f]{12})$", names.get(missing[0], ""))
            raise Stop(f"Google Play has build {missing[0]}, and its tag is missing. A run of the other branch may be setting it just now: look again in a minute. If "
                       f"it stays away, set it, then Re-run all jobs: git push origin {commit.group(1) + '^{commit}' if commit else '<its commit>'}:refs/tags/{missing[1]}")
        if highest >= self.code:
            raise Stop(f"Google Play has build {highest} already, and this one is {self.code}. Re-run all jobs: that takes a higher number")

    @staticmethod
    def tag(code):
        return f"play/{'store' if code % 2 else 'test'}/{code}"

    def send(self, edit):
        got = ask("POST", f"{self.play.uploads}/{edit}/bundles?uploadType=media", self.play.key, data=self.bundle, timeout=300)
        if int(got.get("versionCode", 0)) != self.code or got.get("sha256", "").lower() != self.sha256:
            raise Stop("Google Play read another bundle than this one")

    def place(self, edit, name, before):
        """The track as it was, with this build. Play takes the list as the whole truth: a release that is left out is off the track."""
        kept = [] if self.status == "completed" else [r for r in before if r.get("status") != "draft"]
        mine = {"name": self.name, "versionCodes": [str(self.code)], "status": self.status,
                "releaseNotes": [{"language": language, "text": text} for language, text in self.notes.items()]}
        try:
            got = self.play.call("PUT", f"/{edit}/tracks/{name}", body={"track": name, "releases": [*kept, mine]})
        except Refused as e:
            if not self.only_draft(e):
                raise
            return self.place(edit, name, before)
        have = [(r.get("status"), codes(r)) for r in got.get("releases", [])]
        if any((r.get("status"), codes(r)) not in have for r in [*kept, mine]):
            raise Stop("Google Play did not take the track as it was sent. Nothing was changed")

    def only_draft(self, refused):
        """An app whose set-up in the Console is not finished takes drafts alone."""
        if self.status == "draft" or not DRAFT_APP.search(refused.text):
            return False
        self.status = "draft"
        self.say("::warning::Google Play takes only drafts until the app's set-up is finished. The build goes up as a draft: start it in the Play Console")
        return True

    def commit(self, edit, name, before):
        try:
            self.play.call("POST", f"/{edit}:validate")
            self.play.call("POST", f"/{edit}:commit?" + urllib.parse.urlencode(
                {"changesInReviewBehavior": "ERROR_IF_IN_REVIEW", **({"changesNotSentForReview": "true"} if self.held else {})}))
        except Refused as e:
            if self.only_draft(e):
                self.place(edit, name, before)
                return self.commit(edit, name, before)
            if NOT_BY_ITSELF.search(e.text) and not self.held:
                self.held = True
                self.say("::warning::Google Play holds this app's changes until somebody sends them for review in the Play Console. The build waits there")
                return self.commit(edit, name, before)
            if MUST_NOT_BE_SET.search(e.text):
                raise Stop("Google Play would send this release to its review by itself, so nothing was changed. Make the release by hand in the Play "
                           "Console (docs/development.md, \"When it does not go through\")") from None
            raise


def deliver(*args, **more):
    return Delivery(*args, **more).run()


def access(play, say=print):
    """Opens an edit, looks, and drops it: nothing changes."""
    edit = None
    try:
        edit = play.open()
        bundles = play.look(f"/{edit}/bundles").get("bundles", [])
        tracks = play.look(f"/{edit}/tracks").get("tracks", [])
    except Refused as e:
        raise Stop(f"The way in works, and Google Play said no: {e}. Is the service account invited in the Play Console? Was a first bundle "
                   "uploaded there by hand?") from None
    except Lost as e:
        raise Stop(f"Google Play did not answer: {e}") from None
    finally:
        if edit:
            play.drop(edit)
    say(f"Google Play lets this job in. Bundles: {len(bundles)}, the highest is {max((int(b['versionCode']) for b in bundles), default='none')}")
    for track in tracks:
        say(f"  {track['track']}: " + (", ".join(f"{r.get('status')} {sorted(codes(r))}" for r in track.get("releases", [])) or "empty"))


def tagged():
    """The tags of builds on GitHub now: this checkout may be days old."""
    done = subprocess.run(["git", "ls-remote", "--tags", "origin"], capture_output=True, text=True)
    if done.returncode:
        raise Stop("GitHub did not say which builds have a tag. Re-run all jobs")
    return set(re.findall(r"\trefs/tags/(play/(?:test|store)/[1-9]\d*)$", done.stdout, re.M))


def main(argv, env=os.environ):
    try:
        play = Play(lambda: token(env))
        if argv == ["access"]:
            access(play)
        elif argv[:1] == ["upload"] and len(argv) == 2:
            with open(argv[1], "rb") as f:
                bundle = f.read()
            code, track = int(env["CODE"]), env["PLAY_TRACK"]
            if track not in TRACKS:
                raise Stop(f"there is no track {track}")
            status = deliver(play, bundle, code, track, json.loads(env["NOTES"]), f"{env['VERSION']} {env['GITHUB_SHA'][:12]}", tagged())
            with open(env["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
                f.write("uploaded=true\n")
            words = f"Build {code} is at Google Play, {track}, as {'a draft: the Play Console starts it' if status == 'draft' else status}."
            print(f"::notice::{words}")
            with open(env["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as f:
                f.write(words + "\n")
        else:
            print(__doc__, file=sys.stderr)
            return 2
    except Stop as e:
        print(f"::error::{e}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
