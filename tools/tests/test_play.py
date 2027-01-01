"""The way to Google Play: scripts/lib/play_*.py, scripts/play-*.sh and .github/workflows/play.yml. Google, GitHub and the tools that
hold keys are stand-ins; nothing here makes a key or asks the network."""
import contextlib
import datetime
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import unittest
import warnings
import zipfile
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from unittest import mock
from urllib.parse import parse_qs

import quiet_git  # noqa: F401

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
import play_bundle as bundles  # noqa: E402
import play_lint as lint  # noqa: E402
import play_rules as rules  # noqa: E402
import play_upload as up  # noqa: E402

BUNDLE, CODE = b"a signed bundle", 701011200
SHA = hashlib.sha256(BUNDLE).hexdigest()
PROVIDER = "projects/12/locations/global/workloadIdentityPools/github/providers/play"
ACCOUNT = "play-test@plain-play.iam.gserviceaccount.com"
NOTES = {"en-US": "Faster.", "es-419": "Más rápido."}


class FakeGoogle(HTTPServer):
    """GitHub's word, Google's two exchanges, and Play with its edits: one open at a time, and only a commit changes the app.
    `plan`: what to do at a step, each used once: "cut" (done, no answer), "cut before" (not done, no answer), "expire", or (status, words)."""

    def __init__(self):
        super().__init__(("127.0.0.1", 0), Handler)
        self.bundles, self.tracks = {}, {"production": [], "alpha": [], "internal": []}
        self.edit = None
        self.opened = self.sent = 0
        self.plan, self.asked, self.commits = {}, [], []
        self.draft_app = self.in_review = self.by_hand = self.strict = self.loses = False
        self.base = f"http://127.0.0.1:{self.server_address[1]}"
        thread = threading.Thread(target=self.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True)
        thread.start()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def say(self, status, body, cut=False):
        if cut:
            self.close_connection = True
            return
        raw = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def no(self, status, words):
        self.say(status, {"error": {"code": status, "message": words}})

    def do(self):
        s, path, _, query = self.server, *self.path.partition("?")
        raw = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        key = self.headers.get("Authorization", "")
        s.asked.append((self.command, self.path, key))
        if path == "/github":
            return self.say(200, {"value": "github's word"} if key == "Bearer request" and parse_qs(query).get("audience", [""])[0].startswith("https://iam.googleapis.com/" + PROVIDER) else {})
        if path == "/v1/token":
            body = json.loads(raw)
            good = body["subjectToken"] == "github's word" and body["audience"] == "//iam.googleapis.com/" + PROVIDER and not key
            return self.say(200, {"access_token": "federated"}) if good else self.no(403, "the condition says no")
        if path.startswith("/v1/projects/-/"):
            good = path.endswith(f"/{ACCOUNT}:generateAccessToken") and key == "Bearer federated" and json.loads(raw) == {"scope": [up.SCOPE], "lifetime": "900s"}
            return self.say(200, {"accessToken": "short"}) if good else self.no(403, "no such account")
        if key != "Bearer short":
            return self.no(401, "who are you?")
        if path == "/moved":
            self.send_response(302)
            self.send_header("Location", f"{s.base}/elsewhere")
            self.send_header("Content-Length", "0")
            return self.end_headers()
        m = re.fullmatch(r"(/upload)?/androidpublisher/v3/applications/com\.plainbrowser\.android/edits(?:/(\d+))?(:\w+|/\w+(?:/\w+)?)?", path)
        if not m:
            return self.no(404, "no such address")
        edit, what = m.group(2), (m.group(3) or "")
        step = {"": "open" if self.command == "POST" else "drop", ":validate": "validate", ":commit": "commit",
                "/bundles": "upload" if m.group(1) else "bundles", "/tracks": "tracks"}.get(what, "place")
        todo = s.plan.pop(step, None)
        if isinstance(todo, tuple):
            return self.no(*todo)
        if todo == "number":
            return self.say(200, {"versionCode": CODE + 2, "sha256": hashlib.sha256(raw).hexdigest()})
        if todo == "cut before":
            return self.say(0, None, cut=True)
        if todo == "expire":
            s.edit = None
        if step == "open":
            s.opened += 1
            s.edit = {"id": str(s.opened), "bundles": dict(s.bundles), "tracks": json.loads(json.dumps(s.tracks))}
            return self.say(200, {"id": s.edit["id"]})
        if not s.edit or s.edit["id"] != edit:
            return self.no(400, "This edit has expired: create a new edit.")
        cut, now = todo == "cut", s.edit
        if step == "drop":
            s.edit = None
            return self.say(200, {})
        if step == "bundles":
            return self.say(200, {"bundles": [{"versionCode": c, "sha256": h} for c, h in now["bundles"].items()]})
        if step == "tracks":
            return self.say(200, {"tracks": [{"track": t, "releases": r} for t, r in now["tracks"].items()]})
        if step == "upload":
            s.sent += 1
            now["bundles"][CODE] = hashlib.sha256(raw + b"!" * (todo == "garble")).hexdigest()
            return self.say(200, {"versionCode": CODE, "sha256": now["bundles"][CODE]}, cut)
        if step == "place":
            body = json.loads(raw)
            if s.draft_app and any(r["status"] != "draft" for r in body["releases"]):
                return self.no(400, "Only releases with status draft may be created on draft app.")
            now["valid"] = False
            now["tracks"][what.split("/")[-1]] = body["releases"][1:] if s.loses else body["releases"]
            return self.say(200, {"track": body["track"], "releases": body["releases"][1:] if s.loses else body["releases"]})
        if step == "validate":
            now["valid"] = True
            return self.say(200, {})
        if not now.get("valid"):
            return self.no(400, "nobody asked whether this is valid")
        if s.in_review:
            assert "changesInReviewBehavior=ERROR_IF_IN_REVIEW" in query
            return self.say(400, {"error": {"code": 400, "message": "Precondition check failed.", "details": [{"reason": "CHANGES_ALREADY_IN_REVIEW"}]}})
        held = "changesNotSentForReview=true" in query
        if s.by_hand and not held:
            return self.no(400, "Changes cannot be sent for review automatically. Please set the query parameter changesNotSentForReview to true.")
        if s.strict and held:
            return self.no(400, "Changes are sent for review automatically. The query parameter changesNotSentForReview must not be set.")
        s.bundles, s.tracks, s.edit = now["bundles"], now["tracks"], None
        s.commits.append(query)
        self.say(200, {"id": edit}, cut)

    do_GET = do_POST = do_PUT = do_DELETE = do


def release(status, *codes):
    return {"name": "1.0.0", "versionCodes": [str(c) for c in codes], "status": status}


class Upload(unittest.TestCase):
    def setUp(self):
        self.google = FakeGoogle()
        self.addCleanup(self.google.server_close)
        self.addCleanup(self.google.shutdown)
        for name in ("PLAY", "STS", "IAM"):
            patch = mock.patch.object(up, name, self.google.base)
            patch.start()
            self.addCleanup(patch.stop)
        self.waits, self.said, self.ways = [], [], 0

    def play(self):
        def way_in():
            self.ways += 1
            return "short"
        return up.Play(way_in, self.waits.append)

    def deliver(self, track="internal", code=CODE, tags=(4, 5, 7, 8), **more):
        return up.deliver(self.play(), BUNDLE, code, track, NOTES, "1.0.0 3e56e25d4abc", {t if isinstance(t, str) else f"play/test/{t}" for t in tags}, say=self.said.append, **more)

    def stops(self, words, *args, **more):
        before = json.dumps([self.google.bundles, self.google.tracks])
        with self.assertRaisesRegex(up.Stop, words):
            self.deliver(*args, **more)
        self.assertEqual(json.dumps([self.google.bundles, self.google.tracks]), before)

    def arrived(self, track="internal", status="completed"):
        self.assertEqual(self.google.bundles, {CODE: SHA})
        mine = self.google.tracks[track][-1]
        self.assertEqual((mine["status"], mine["versionCodes"]), (status, [str(CODE)]))
        self.assertEqual(mine["releaseNotes"], [{"language": k, "text": v} for k, v in NOTES.items()])

    def test_a_test_build(self):
        self.google.tracks["internal"] = [release("completed", 5)]
        self.assertEqual(self.deliver(), "completed")
        self.arrived()
        self.assertEqual(len(self.google.tracks["internal"]), 1)
        self.assertEqual(self.google.commits, ["changesInReviewBehavior=ERROR_IF_IN_REVIEW"])

    def test_a_release_is_a_draft_beside_what_people_have(self):
        live = [release("completed", 5), release("inProgress", 7)]
        for track, name in (("production", "production"), ("closed", "alpha")):
            self.google.bundles, self.google.tracks[name] = {}, [*live, release("draft", 8)]
            self.assertEqual(self.deliver(track), "draft")
            self.arrived(name, "draft")
            self.assertEqual(self.google.tracks[name][:-1], live)
            self.assertIn("changesNotSentForReview=true", self.google.commits[-1])
            self.google.tracks["production"] = []

    def test_a_release_that_play_would_drop_stops_the_run(self):
        self.google.tracks["production"] = [release("completed", 5)]
        self.google.loses = True
        self.stops("did not take the track", "production")

    def test_no_release_goes_where_play_may_review_it(self):
        self.google.strict = True
        for track in ("production", "closed"):
            self.stops("by hand in the Play Console", track)
        self.assertEqual((self.google.commits, self.waits), ([], []))

    def test_a_review_that_runs_is_left_alone(self):
        self.google.in_review = True
        self.stops("reviews changes of this app now")
        self.assertIsNone(self.google.edit)

    def test_play_holds_everything_until_somebody_sends_it(self):
        self.google.by_hand = True
        self.deliver()
        self.arrived()
        self.assertIn("The build waits there", self.said[0])

    def test_an_app_that_is_not_set_up_takes_a_draft(self):
        self.google.draft_app = True
        self.assertEqual(self.deliver(), "draft")
        self.arrived(status="draft")
        self.assertIn("only drafts", self.said[0])

    def test_a_draft_app_is_seen_at_the_commit_too(self):
        self.google.plan = {"commit": (400, "Only releases with status draft may be created on draft app.")}
        self.assertEqual(self.deliver(), "draft")
        self.arrived(status="draft")

    def test_an_edit_that_expires_at_any_step(self):
        for step in ("bundles", "tracks", "upload", "place", "validate", "commit"):
            with self.subTest(step):
                self.google.bundles, self.google.tracks = {}, {"internal": []}
                self.google.plan = {step: "expire"}
                self.deliver()
                self.arrived()

    def test_the_network_ends_before_the_commit_arrives(self):
        self.google.plan = {"commit": "cut before"}
        self.deliver()
        self.arrived()
        self.assertEqual((len(self.google.commits), self.google.sent, self.ways), (1, 2, 2))  # each try with a new token

    def test_the_network_ends_between_the_commit_and_its_answer(self):
        self.google.plan = {"commit": "cut"}
        self.assertEqual(self.deliver(), "completed")
        self.arrived()
        self.assertEqual((len(self.google.commits), self.google.sent), (1, 1))  # not sent twice
        self.assertIsNone(self.google.edit)

    def test_the_network_ends_at_the_upload(self):
        self.google.plan = {"upload": "cut"}
        self.deliver()
        self.arrived()

    def test_play_got_other_bytes(self):
        self.google.plan = {"upload": "garble"}
        self.stops("another bundle than this one")
        self.google.plan = {"upload": "number"}
        self.stops("another bundle than this one")

    def test_the_internal_track_by_its_other_name(self):
        self.google.tracks = {"qa": [], "production": []}
        self.deliver()
        self.arrived("qa")

    def test_a_short_silence_ends_no_edit(self):
        for step in ("open", "bundles", "tracks"):
            self.google.bundles, self.google.tracks, self.google.plan, self.ways = {}, {"internal": []}, {step: (503, "later")}, 0
            self.waits.clear()
            self.deliver()
            self.assertEqual((self.ways, self.waits), (1, [2]), step)

    def test_a_way_in_that_is_silent_is_tried_again(self):
        with mock.patch.object(up, "STS", "http://127.0.0.1:1"), self.assertRaisesRegex(up.Lost, "no way in.*provider's condition"):
            self.token()
        self.assertEqual(self.waits, [2, 8])

    def test_a_conflict_without_words_begins_a_new_edit(self):
        for status in (404, 409, 410):
            self.google.bundles, self.google.tracks, self.google.plan = {}, {"internal": []}, {"place": (status, "Conflict")}
            self.deliver()
            self.arrived()

    def test_what_google_says(self):
        for details, words in ((None, "m"), (["x", {"reason": "R"}, {"a": 1}], "m [R]"), ([], "m")):
            self.assertEqual(up.reason(json.dumps({"error": {"message": "m", "details": details}}).encode()), words)
        self.assertEqual(up.reason(b"<html>"), "no reason given")

    def test_a_bundle_that_is_there_without_its_track(self):
        self.google.bundles = {CODE: SHA}
        self.deliver()
        self.arrived()
        self.assertEqual(self.google.sent, 0)

    def test_play_is_away(self):
        class Away(dict):
            def pop(self, step, default=None):
                return (503, "later") if step == "commit" else default
        self.google.plan = Away()
        self.stops(r"in 4 tries.*If it is there, set its tag and do no more: git push origin 3e56e25d4abc\^\{commit\}:refs/tags/play/test/701011200\. Only if it is not there")
        self.assertEqual([w for w in self.waits if w >= 10], [10, 30, 90])

    def test_numbers_that_cannot_go_out(self):
        self.google.bundles = {CODE: "0" * 64}
        self.stops("another bundle with the number")
        self.google.bundles, self.google.tracks["alpha"] = {}, [release("completed", CODE + 1)]
        self.stops("takes a higher number", tags={CODE + 1})
        self.google.tracks["alpha"] = []
        self.google.plan = {"upload": (403, f"Version code {CODE} has already been used.")}
        self.stops("was used before")

    def test_a_late_approval_does_not_hide_the_release_from_testers(self):
        """dev goes on while a release waits, and people on two tracks get the highest number."""
        for there in ("internal", "alpha", "production"):
            self.google.tracks = {"internal": [], "alpha": [], "production": [], there: [release("completed", CODE + 2)]}
            for track in ("production", "closed", "internal"):
                self.stops("takes a higher number", track, tags={CODE + 2})

    def test_a_build_without_its_tag_stops_every_other(self):
        """Without it nobody knows which code the testers have."""
        self.google.tracks["internal"] = [{**release("completed", 6), "name": "1.0.0 3e56e25d4abc"}]
        self.stops(r"git push origin 3e56e25d4abc\^\{commit\}:refs/tags/play/test/6", tags={4})
        self.google.tracks = {"internal": [], "production": [{**release("draft", 7), "name": "1.0.0 3e56e25d4abc"}]}
        self.stops(r"refs/tags/play/store/7", "production", tags={4})
        self.google.tracks = {"internal": []}
        self.google.bundles = {6: "x"}  # sent by hand, and on no track
        self.stops(r"git push origin <its commit>:refs/tags/play/test/6", tags=set())
        self.google.bundles = {}
        self.assertEqual(self.deliver(tags=set()), "completed")

    def test_a_release_does_not_stand_in_for_a_test_build_without_its_tag(self):
        self.google.tracks = {"internal": [release("completed", 6)], "production": [release("draft", 7)]}
        self.stops("may be setting it just now.*refs/tags/play/test/6", tags={4, "play/store/7"})
        self.stops("refs/tags/play/test/6", "production", tags={4, "play/store/7"})
        self.assertEqual(self.deliver(tags={6, "play/store/7"}), "completed")

    def test_another_no_is_told_and_leaves_nothing_open(self):
        self.google.plan = {"place": (400, "Release notes are too long\n::set-output::")}
        self.stops("Release notes are too long ::set-output::")
        self.assertIsNone(self.google.edit)

    def test_access_changes_nothing(self):
        self.google.tracks["internal"], self.google.bundles = [release("completed", 5)], {5: "x"}
        up.access(self.play(), self.said.append)
        self.assertIn("the highest is 5", self.said[0])
        self.assertIn("  internal: completed [5]", self.said)
        self.assertEqual((self.google.commits, self.google.edit), ([], None))
        self.google.plan = {"open": (404, "No application was found")}
        with self.assertRaisesRegex(up.Stop, "first bundle"):
            up.access(self.play())

    def test_the_token_follows_no_redirect(self):
        with self.assertRaises(up.Refused):
            up.ask("GET", f"{self.google.base}/moved", "short")
        self.assertFalse(any("elsewhere" in path for _, path, _ in self.google.asked))

    def test_a_no_that_will_not_change_is_not_asked_again(self):
        for answer, words in (((409, f"Version code {CODE} has already been used."), "was used before"), ((409, "You already have changes in review."), "reviews changes")):
            self.google.plan = {"commit": answer}
            self.stops(words)
        self.assertEqual(self.waits, [])

    def env(self, **more):
        return {"PLAY_PROVIDER": PROVIDER, "PLAY_ACCOUNT": ACCOUNT, "ACTIONS_ID_TOKEN_REQUEST_URL": f"{self.google.base}/github?a=1", "ACTIONS_ID_TOKEN_REQUEST_TOKEN": "request", **more}

    def token(self, **more):
        return up.token(self.env(**more), self.waits.append)

    def test_the_program(self):
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "signed.aab"
            file.write_bytes(BUNDLE)
            env = self.env(CODE=str(CODE), VERSION="1.0.0", GITHUB_SHA="3e56e25d4abc" + "0" * 28, PLAY_TRACK="production", NOTES=json.dumps(NOTES), GITHUB_OUTPUT=f"{folder}/out", GITHUB_STEP_SUMMARY=f"{folder}/sum")
            with contextlib.redirect_stdout(io.StringIO()) as out, mock.patch.object(up, "tagged", lambda: set()):
                self.assertEqual(up.main(["upload", str(file)], {**env, "PLAY_TRACK": "beta"}), 1)
                self.assertFalse(os.path.exists(f"{folder}/out"))
                self.assertEqual(up.main(["upload", str(file)], env), 0)
                self.assertEqual(up.main(["access"], env), 0)
            self.assertIn("there is no track beta", out.getvalue())
            self.arrived("production", "draft")
            self.assertEqual(self.google.tracks["production"][0]["name"], "1.0.0 3e56e25d4abc")
            self.assertEqual(Path(folder, "out").read_text(), "uploaded=true\n")
            self.assertIn("as a draft", Path(folder, "sum").read_text())

    def test_the_tags_are_github_s(self):
        with tempfile.TemporaryDirectory() as folder:
            git(folder, "init", "-q", "-b", "dev")
            git(folder, "commit", "-q", "--allow-empty", "-m", "a")
            for tag in ("play/test/6", "play/store/9", "play/9x", "play/8", "v1"):
                git(folder, "tag", tag)
            here = os.getcwd()
            self.addCleanup(os.chdir, here)
            os.chdir(folder)
            with self.assertRaisesRegex(up.Stop, "which builds have a tag"):
                up.tagged()
            git(folder, "remote", "add", "origin", folder)
            self.assertEqual(up.tagged(), {"play/test/6", "play/store/9"})
            os.chdir(here)

    def test_the_way_in(self):
        self.assertEqual(self.token(), "short")
        self.assertEqual(self.token(ACTIONS_ID_TOKEN_REQUEST_URL=f"{self.google.base}/github"), "short")
        for more, words in (({"PLAY_PROVIDER": ""}, "PLAY_PROVIDER"), ({"PLAY_ACCOUNT": "a@b.c"}, "PLAY_ACCOUNT"), ({"ACTIONS_ID_TOKEN_REQUEST_URL": ""}, "id-token: write"),
                            ({"PLAY_PROVIDER": PROVIDER + "2"}, "the provider's condition"), ({"PLAY_ACCOUNT": "x" + ACCOUNT}, "Workload Identity User"),
                            ({"ACTIONS_ID_TOKEN_REQUEST_TOKEN": "other"}, "Asked: GitHub")):
            with self.assertRaisesRegex(up.Stop, words) as e:
                self.token(**more)
            for secret in ("github's word", "federated", "short"):
                self.assertNotIn(secret, str(e.exception).replace("GitHub's word", ""))


def git(cwd, *args):
    subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false", *args], cwd=cwd, check=True, capture_output=True)
    return subprocess.run(["git", "rev-parse", "HEAD"], cwd=cwd, capture_output=True, text=True).stdout.strip()


def github(missing=(), branch=None, reviewer=True, open_to_all=False, kind="branch", also=()):
    def get(path):
        name = path.split("/environments/")[1].split("/")[0]
        if name in missing:
            return None
        if path.endswith("policies"):
            return {"branch_policies": [{"name": branch or rules.ENVIRONMENTS[name][0], "type": kind}, *also]}
        return {"deployment_branch_policy": None if open_to_all else {"custom_branch_policies": True},
                "protection_rules": [{"type": "required_reviewers", "reviewers": [{}] if reviewer else []}] if reviewer is not False else []}
    return get


class Plan(unittest.TestCase):
    NOW = datetime.datetime(2027, 1, 1, 12, 0, tzinfo=datetime.timezone.utc)

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.repo = Path(folder.name)
        git(self.repo, "init", "-q", "-b", "dev")
        self.settings()
        self.sha = self.write("docs/releases/next.md", "## Testers\n- One.\n  es: Uno.\n\n## Store\n- New.\n  es: Nuevo.\n")

    def write(self, path, text):
        file = self.repo / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text)
        git(self.repo, "add", "-A")
        return git(self.repo, "commit", "-q", "-m", path)

    def settings(self, edition="Browser", mlkit="false", version="1.0.0"):
        self.sha = self.write("gradle.properties", f"plain.mlkit={mlkit}\nplain.versionName={version}\nplain.versionCode=1\nplain.playEdition={edition}\n")
        return self.sha

    def plan(self, ref="refs/heads/dev", asked=False, uploads="test production", get=None, head="same", **more):
        return rules.plan(ref, self.sha, asked, "a/b", uploads, cwd=self.repo, get=get or github(), head=self.sha if head == "same" else head, now=self.NOW, **more)

    def stops(self, words, *args, **more):
        with self.assertRaisesRegex(rules.Stop, words):
            self.plan(*args, **more)

    def test_off_until_it_is_switched_on(self):
        for uploads in ("", "production", "off", "testing"):
            got = self.plan(uploads=uploads, get=lambda path: self.fail("nobody is asked"))
            self.assertEqual((got["action"], got["environment"]), ("off", ""))
        self.assertEqual(self.plan("refs/heads/release/1.0.0", uploads="test")["action"], "off")

    def test_ships_from_dev(self):
        got = self.plan()
        self.assertEqual({k: got[k] for k in ("action", "environment", "track", "store", "code", "edition", "version")},
                         {"action": "ship", "environment": "play-test", "track": "internal", "store": "false", "code": "701011200", "edition": "Browser", "version": "1.0.0"})
        self.assertEqual(json.loads(got["notes"]), {"en-US": "One.", "es-419": "Uno."})

    def test_a_trial_needs_neither_switch_nor_environment(self):
        got = self.plan(uploads="", mode="dry-run", get=lambda path: self.fail("nobody is asked"))
        self.assertEqual((got["action"], got["environment"]), ("dry", ""))

    def test_access_needs_the_environment_and_no_switch(self):
        self.assertEqual(self.plan(uploads="", mode="access")["action"], "access")
        self.stops("no environment", uploads="", mode="access", get=github(missing=["play-test"]))

    def test_an_environment_without_its_limits(self):
        self.stops("no environment named play-test", get=github(missing=["play-test"]))
        self.stops("not limited", get=github(open_to_all=True))
        self.stops("nothing else", get=github(branch="*"))
        self.stops("nothing else", get=github(kind="tag"))
        self.stops("nothing else", get=github(also=[{"name": "main"}]))
        self.settings("Full", "true")
        self.stops("no required reviewer", "refs/heads/release/1.0.0", get=github(reviewer=False))
        self.stops("no required reviewer", "refs/heads/release/1.0.0", get=github(reviewer=None))

    def test_other_branches(self):
        for ref in ("refs/heads/main", "refs/pull/1/merge", "refs/tags/v1", "refs/heads/dev2"):
            self.stops("ships nothing", ref)

    def test_a_release(self):
        ref = "refs/heads/release/1.0.0"
        self.stops("Browser edition is for tests", ref)
        self.assertEqual(self.plan(ref, track="closed")["track"], "closed")
        self.settings("Full", "true")
        got = self.plan(ref)
        self.assertEqual((got["action"], got["environment"], got["track"], json.loads(got["notes"])["es-419"]), ("ship", "production", "production", "Nuevo."))
        self.stops("must match", "refs/heads/release/1.1.0")
        self.stops("start a new run", ref, head="0" * 40)
        self.stops("not to internal", ref, track="internal")
        self.sha = self.write("docs/releases/next.md", "## Testers\n## Store\n")
        self.stops("no text under ## Store", ref)

    def test_settings_that_nobody_can_build(self):
        for more, words in (({"edition": "Both"}, "is Browser or Full, not Both"), ({"version": "1.0"}, "not a version"), ({"version": "1.0.0-beta"}, "not a version")):
            self.settings(**more)
            self.stops(words)
        for name in ("plain.versionName", "plain.playEdition", "plain.mlkit"):
            self.settings()
            self.sha = self.write("gradle.properties", (self.repo / "gradle.properties").read_text().replace(name, "other"))
            self.stops(f"has no {name}")

    def test_a_mode_that_is_none(self):
        self.stops("there is no mode shop", mode="shop")

    def test_what_github_answers(self):
        gh = self.repo / "gh"
        for text, words in (("echo 'gh: Not Found (HTTP 404)' >&2; exit 1", None), ("echo 'gh: HTTP 500' >&2; exit 1", "GitHub did not answer a/b: gh: HTTP 500")):
            gh.write_text("#!/bin/sh\n" + text)
            gh.chmod(0o700)
            with mock.patch.dict(os.environ, {"PATH": f"{self.repo}:/usr/bin:/bin"}):
                if words is None:
                    self.assertIsNone(rules.api("a/b?c"))
                else:
                    with self.assertRaisesRegex(rules.Stop, words):
                        rules.api("a/b?c")

    def test_full_goes_out_with_ml_kit(self):
        self.settings("Full", "false")
        self.stops("plain.mlkit=true")

    def test_nothing_to_ship(self):
        git(self.repo, "tag", "play/test/700000000")
        self.sha = self.write("docs/a.md", "x")
        self.sha = self.write("core/storage/src/test/kotlin/A.kt", "x")
        self.assertEqual(self.plan()["action"], "skip")
        self.assertEqual(self.plan(asked=True)["action"], "ship")
        self.sha = self.write("core/storage/src/main/kotlin/A.kt", "x")
        got = self.plan()
        self.assertEqual((got["action"], got["lines"], json.loads(got["notes"])["en-US"]), ("ship", "0", rules.NO_LINES[0]))

    def test_an_older_commit_does_not_go_out_after_a_newer_one(self):
        """Also without a tag, and when dev has another history now."""
        for asked in (True, False):
            got = self.plan(asked=asked, head="0" * 40)
            self.assertEqual((got["action"], got["environment"]), ("skip", ""))
            self.assertIn("newer code is there, its own run ships", got["reason"])

    def test_dev_that_was_set_back(self):
        old = self.sha
        self.write("app/src/main/A.kt", "x")
        git(self.repo, "tag", "play/test/700000000")
        self.sha = old
        self.stops("testers would go back", asked=True)

    def test_right_before_the_upload(self):
        dev, store = "refs/heads/dev", "refs/heads/release/1.0.0"
        self.assertTrue(rules.still("play-test", "test", dev, "a", "a"))
        self.assertFalse(rules.still("play-test", "test", dev, "a", "b"))
        self.assertTrue(rules.still("production", "test production", store, "a", "a"))
        for args, words in ((("production", "production", store, "a", "b"), "start a new run"), (("production", "production", store, "a", None), "start a new run"),
                            (("production", "test", store, "a", "a"), "switched off"), (("play-test", "", dev, "a", "a"), "switched off")):
            with self.assertRaisesRegex(rules.Stop, words):
                rules.still(*args)

    def program(self, *argv, **env):
        """The words of play_rules.py as the workflow calls it, with the repository here as its origin: (exit, what it said, its outputs)."""
        here, out = os.getcwd(), self.repo.parent / f"{self.repo.name}.out"
        self.addCleanup(lambda: out.exists() and out.unlink())
        out.write_text("")
        env = {"PATH": os.environ["PATH"], "GITHUB_REF": "refs/heads/dev", "GITHUB_SHA": self.sha, "GITHUB_REPOSITORY": "a/b", "GITHUB_OUTPUT": str(out), **env}
        os.chdir(self.repo)
        try:
            with mock.patch.dict(os.environ, env, clear=True), mock.patch.object(rules, "api", github()), contextlib.redirect_stdout(io.StringIO()) as said, contextlib.redirect_stderr(said):
                done = rules.main(list(argv))
        finally:
            os.chdir(here)
        return done, said.getvalue(), {k: v for k, _, v in re.findall(r"(\w+)<<(END-\w+)\n(.*)\n\2\n", out.read_text())}

    def test_the_program(self):
        git(self.repo, "remote", "add", "origin", str(self.repo))
        done, said, got = self.program("plan", PLAY_UPLOADS="")
        self.assertEqual((done, got["action"]), (0, "off"))
        done, said, got = self.program("plan", MODE="dry-run")
        self.assertEqual((done, got["action"], got["lines"]), (0, "dry", "1"))
        gate = {"PLAY_ENVIRONMENT": "play-test", "PLAY_UPLOADS": "test"}
        self.assertEqual(self.program("gate", **gate)[::2], (0, {"go": "true"}))
        self.assertEqual(self.program("gate", **{**gate, "PLAY_UPLOADS": ""})[::2], (1, {}))
        self.assertIn("One.", self.program("before")[1])
        old, self.sha = self.sha, self.write("app/src/main/A.kt", "x")
        self.assertEqual(self.program("gate", **{**gate, "GITHUB_SHA": old})[::2], (0, {"go": "false"}))
        self.assertEqual(self.program("plan", PLAY_UPLOADS="test", GITHUB_SHA=old)[2]["action"], "skip")
        git(self.repo, "tag", "play/test/700000000")
        self.assertIn("ships nothing", self.program("before")[1])
        on = {"PLAY_UPLOADS": "test"}
        self.assertEqual(self.program("plan", GITHUB_EVENT_NAME="push", **on)[2]["action"], "skip")
        for asked in ({"GITHUB_EVENT_NAME": "workflow_dispatch"}, {"GITHUB_EVENT_NAME": "push", "GITHUB_RUN_ATTEMPT": "2"}):
            done, said, got = self.program("plan", **asked, **on)
            self.assertEqual((got["action"], got["lines"]), ("ship", "0"))
            self.assertIn("::warning::This build has no note", said)
        self.assertEqual(self.program("notes")[0], 0)
        self.assertEqual(self.program("else")[0], 2)

    def test_a_draft_in_the_store_is_no_build_for_testers(self):
        self.sha = self.write("app/src/main/A.kt", "x")
        git(self.repo, "tag", "play/store/701011201")
        got = self.plan()
        self.assertEqual((got["action"], json.loads(got["notes"])["en-US"]), ("ship", "One."))
        self.assertEqual(got["code"], "701011202")  # its number counts all the same
        git(self.repo, "tag", "play/test/701011202")
        self.assertEqual(self.plan()["action"], "skip")

    def test_two_branches_in_one_minute(self):
        test, store = self.plan()["code"], self.plan("refs/heads/release/1.0.0", track="closed")["code"]
        self.assertEqual((test, store), ("701011200", "701011201"))

    def test_what_ships(self):
        for path in ("app/src/main/A.kt", "gradle/libs.versions.toml", "gradle.properties", "contract/strings/Localizable.xcstrings", "contract/web-scripts/a.js", "new/folder",
                     "tools/blocklists/raw/easylist.txt", "tools/blocklists/identity.py", "tools/web-scripts/a.py", "build-logic/src/main/kotlin/A.kt", ".github/workflows/play.yml", "core/sqlite-native/x.c"):
            self.assertTrue(rules.ships(path), path)
        for path in ("README.md", "LICENSE", ".gitignore", "docs/a.md", "tools/tests/test_play.py", "scripts/check.sh", "app/src/androidTestFull/A.kt", "build-logic/src/test/kotlin/A.kt",
                     "contract/vectors/a.json", "uitests/a", "perf/budgets.json"):
            self.assertFalse(rules.ships(path), path)

    def test_numbers_only_rise(self):
        def code(now, given):
            test, store = rules.version_code(now, given, False), rules.version_code(now, given, True)
            self.assertEqual((test % 2, store % 2), (0, 1))
            self.assertGreater(min(test, store), max(given, default=0))
            return test
        self.assertEqual(code(self.NOW, []), 701011200)
        self.assertEqual(code(self.NOW, [701011200]), 701011202)                      # two in one minute
        self.assertEqual(code(self.NOW.replace(year=2026), [701011200]), 701011202)   # a clock set back
        at, last = self.NOW, 0
        while at.year < 2041:
            got = code(at, [])
            self.assertGreater(got, last)
            at, last = at + datetime.timedelta(hours=191, minutes=7), got
        with self.assertRaisesRegex(rules.Stop, "highest that Google Play takes"):
            code(self.NOW.replace(year=2041), [])

    def test_notes(self):
        for text, words in (("## Testers\n- A.\n", "no Spanish"), ("## Testers\n- A.\n- B.\n", "Spanish one"), ("## Else\n", "the parts are"), ("## Store\nwords\n", "only"),
                            ("- A.\n  es: B.\n", "stands under"), ("## Store\n- A.\n  es: B.\n- A.\n  es: B.\n", "already"), (f"## Store\n- {'a' * 501}\n  es: B.\n", "501 characters in en-US")):
            with self.assertRaisesRegex(rules.Stop, words):
                rules.read_notes(text)
        many = [(f"Sentence {i} of this build.", f"Frase {i} de esta versión, algo más larga.") for i in range(40)]
        got = rules.words(many)
        self.assertLessEqual(max(map(len, got.values())), 500)
        self.assertEqual([t.splitlines()[-1] for t in got.values()], list(rules.MORE))
        self.assertEqual(len({t.count("\n") for t in got.values()}), 1)
        self.assertEqual(rules.words([("a" * 600, "b")])["es-419"], rules.MORE[1])


# --- a bundle ------------------------------------------------------------------------------------
def number(value):
    out = bytearray()
    while True:
        value, low = value >> 7, value & 127
        out.append(low | (128 if value else 0))
        if not value:
            return bytes(out)


def field(n, value):
    if isinstance(value, int):
        return number(n << 3) + number(value)
    value = value.encode() if isinstance(value, str) else value
    return number(n << 3 | 2) + number(len(value)) + value


def element(name, attributes, *children):
    body = field(3, name)
    for key, value in attributes.items():
        space, _, plain = key.rpartition(":")
        one = (field(1, bundles.ANDROID) if space else b"") + field(2, plain)
        one += field(3, value) if isinstance(value, str) else field(6, field(7, field(8 if isinstance(value, bool) else 6, int(value))))
        body += field(4, one)
    return field(1, body + b"".join(field(5, child) for child in children))


class Bundle(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)

    def make(self, name="a.aab", app=None, top=None, edition="browser", without=(), more=None, twice=False, **composition):
        manifest = element("manifest", {"package": bundles.PACKAGE, "android:versionCode": CODE, "android:versionName": "1.0.0", **(top or {})}, element("application", app or {}))
        files = {bundles.MANIFEST: manifest, "base/assets/composition.json": json.dumps({"edition": edition, "plain.mlkit": edition == "full", **composition}), "base/assets/network.engine": "x",
                 "base/lib/arm64-v8a/libplainblocker.so": "x", "BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map": "x", **(more or {})}
        with zipfile.ZipFile(self.folder / name, "w") as z:
            for path, data in files.items():
                if path not in without:
                    z.writestr(path, data)
            if twice:
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore")
                    z.writestr("base/assets/network.engine", "y")
        return self.folder / name

    def faults(self, wanted="Browser", **more):
        return bundles.faults(self.make(**more), str(CODE), "1.0.0", wanted)

    def test_the_app(self):
        self.assertEqual(self.faults(), [])
        self.assertEqual(self.faults("Full", edition="full"), [])
        self.assertEqual(self.faults(more={"base/lib/": "", "base/lib/arm64-v8a/": ""}), [])

    def test_another_app(self):
        for more, words in (({"top": {"package": "com.plainbrowser.app.dev"}}, "the id"), ({"top": {"android:versionCode": 1}}, "the number"), ({"top": {"android:versionName": "2"}}, "the version"),
                            ({"edition": "full"}, "the edition"), ({"app": {"android:debuggable": True}}, "debuggable"), ({"app": {"android:testOnly": "true"}}, "testOnly"),
                            ({"more": {"base/lib/x86_64/a.so": "x"}}, "arm64"), ({"more": {"META-INF/UPLOAD.RSA": "x"}}, "signed already"),
                            ({"without": ["base/assets/network.engine"]}, "network.engine"), ({"without": [bundles.MANIFEST]}, "no manifest"),
                            ({"without": ["base/lib/arm64-v8a/libplainblocker.so"], "more": {"base/lib/arm64-v8a/a.so": "x"}}, "libplainblocker.so"),
                            ({"without": ["BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map"]}, "proguard.map"), ({"twice": True}, "twice"),
                            ({"wanted": "Full", "edition": "full", "plain.mlkit": False}, "without ML Kit"), ({"plain.referrerSpike": True}, "spike")):
            wrong = self.faults(**more)
            self.assertEqual(len(wrong), 1, wrong)
            self.assertIn(words, wrong[0])

    def test_signing_changes_nothing_else(self):
        signature = {name: "s" for name in bundles.SIGNATURE}
        plain = self.make()
        self.assertEqual(bundles.differences(plain, self.make("b.aab", more=signature)), [])
        self.assertEqual(len(bundles.differences(plain, self.make("c.aab"))), 3)
        for more in ({"more": {**signature, "base/dex/classes.dex": "x"}}, {"more": signature, "without": ["base/assets/network.engine"]}, {"more": signature, "app": {"android:debuggable": True}}):
            self.assertEqual(len(bundles.differences(plain, self.make("d.aab", **more))), 1)
        self.assertIn("a name stands in it twice", bundles.differences(plain, self.make("e.aab", more=signature, twice=True)))


class Scripts(unittest.TestCase):
    """The two scripts that touch the key, with stand-ins for every tool that would make, keep or send one."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.home = Path(folder.name).resolve()
        self.bin = self.home / "java/bin"
        self.bin.mkdir(parents=True)
        self.env = {"HOME": str(self.home), "PATH": f"{self.bin}:{Path(sys.executable).parent}:/usr/bin:/bin", "JAVA_HOME": str(self.bin.parent), "RUNNER_TEMP": str(self.home), "LOG": str(self.home / "log")}

    def tool(self, name, text):
        (self.bin / name).write_text("#!/bin/bash\nprintf '%s\\n' \"" + name + " $*\" >> \"$LOG\"\n" + text)
        (self.bin / name).chmod(0o700)

    def run_it(self, *command, **more):
        return subprocess.run(command, env={**self.env, **more}, cwd=ROOT, capture_output=True, text=True)

    def test_signing_that_changes_the_app(self):
        self.signer(also="z.writestr('base/b', 'x')")
        done = self.sign(PLAY_UPLOAD_KEY="a2V5", PLAY_UPLOAD_PASSWORD="hunter")
        self.assertEqual((done.returncode, (self.home / "out.aab").exists()), (1, False))
        self.assertIn("base/b is another than before", done.stdout)

    def signer(self, works=True, also="pass", verify="echo 'jar verified.'"):
        self.tool("jarsigner", f"""
if [[ $1 == -verify ]]; then {verify}; exit; fi
[[ $PLAY_UPLOAD_PASSWORD == hunter && {int(works)} == 1 ]] || {{ echo 'CN=Somebody'; exit 1; }}
[[ $(cat "$2") == key ]] || exit 1
[[ -z ${{PLAY_UPLOAD_KEY:-}} ]] || exit 1
while [[ $1 != -signedjar ]]; do shift; done
cp "$3" "$2"
python3 -I -c 'import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a") as z:
    for n in ("MANIFEST.MF", "UPLOAD.SF", "UPLOAD.RSA"): z.writestr("META-INF/" + n, "s")
    {also.replace("'", chr(34))}' "$2"
""")
        with zipfile.ZipFile(self.home / "in.aab", "w") as z:
            z.writestr("base/a", "x")

    def sign(self, **more):
        return self.run_it("bash", "scripts/play-sign.sh", str(self.home / "in.aab"), str(self.home / "out.aab"), **more)

    def test_signing(self):
        self.signer()
        done = self.sign(PLAY_UPLOAD_KEY="a2V5", PLAY_UPLOAD_PASSWORD="hunter")
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
        self.assertEqual(bundles.differences(self.home / "in.aab", self.home / "out.aab"), [])
        self.assertNotIn("hunter", (self.home / "log").read_text() + done.stdout + done.stderr)
        self.assertEqual([p.name for p in self.home.glob("play-sign.*")], [])

    def test_a_signature_is_looked_at(self):
        keys = {"PLAY_UPLOAD_KEY": "a2V5", "PLAY_UPLOAD_PASSWORD": "hunter"}
        for verify, words in (("false", "does not hold"), ("echo 'jar is unsigned.'", "came out unsigned")):
            self.signer(verify=verify)
            done = self.sign(**keys)
            self.assertEqual((done.returncode, (self.home / "out.aab").exists()), (1, False))
            self.assertIn(words, done.stdout)
        self.signer()
        (self.home / "out.aab").write_text("old")
        self.assertIn("is there already", self.sign(**keys).stdout)
        self.assertEqual((self.home / "out.aab").read_text(), "old")

    def test_signing_on_the_mac_that_has_the_key(self):
        self.signer()
        self.tool("security", "echo hunter\n")
        command = ("bash", "scripts/play-sign.sh", "--keychain", str(self.home / "in.aab"), str(self.home / "out.aab"))
        self.assertIn("there is no upload key on this Mac", self.run_it(*command).stdout)
        key = self.home / "Library/Application Support/Plain/play-upload.p12"
        key.parent.mkdir(parents=True)
        key.write_text("key")
        done = self.run_it(*command)
        self.assertEqual((done.returncode, (self.home / "out.aab").exists(), key.read_text()), (0, True, "key"), done.stdout + done.stderr)

    def test_signing_fails_without_a_word_about_the_key(self):
        self.signer(works=False)
        for more, words in (({}, "PLAY_UPLOAD_KEY is missing"), ({"PLAY_UPLOAD_KEY": "a2V5"}, "PLAY_UPLOAD_PASSWORD is missing"), ({"PLAY_UPLOAD_KEY": "a2V5", "PLAY_UPLOAD_PASSWORD": "hunter"}, "could not be signed")):
            done = self.sign(**more)
            self.assertEqual(done.returncode, 1)
            self.assertIn(words, done.stdout)
            self.assertNotIn("Somebody", done.stdout + done.stderr)
            self.assertFalse((self.home / "out.aab").exists())
            self.assertEqual([p.name for p in self.home.glob("play-sign.*")], [])

    @unittest.skipUnless(shutil.which("zsh"), "the owner's script is for a Mac")
    def test_the_owners_step(self):
        chain, sent = self.home / "chain", self.home / "sent"
        sent.mkdir()
        self.tool("security", f"""
if [[ $1 == -i ]]; then [[ ! -e {self.home}/locked ]] || exit 1; sed -n 's/.* -w //p' > {chain}; exit 0; fi
[[ -s {chain} ]] && cat {chain}
""")
        self.tool("keytool", """
args=("$@"); while [[ $1 != -keystore ]]; do shift; done
if [[ ${args[0]} == -genkeypair ]]; then printf 'key of %s' "$PLAY_PASSWORD" > "$2"; else [[ $(cat "$2") == "key of $PLAY_PASSWORD" ]]; fi
""")
        self.tool("gh", f"""
case "$1 $2" in
  'auth status') ;;
  'repo view') echo a/b ;;
  'api '*) [[ ! -e {self.home}/away ]] || {{ echo 'HTTP 404' >&2; exit 1; }}
    case $2 in
      *play-test/*) echo '{{"branch_policies":[{{"name":"dev","type":"branch"}}]}}' ;;
      *production/*) echo '{{"branch_policies":[{{"name":"release/*","type":"branch"}}]}}' ;;
      *) echo '{{"deployment_branch_policy":{{"custom_branch_policies":true}},"protection_rules":[{{"type":"required_reviewers","reviewers":[1]}}]}}' ;;
    esac ;;
  'secret set') [[ ! -e {self.home}/refuses ]] || exit 1; [[ -e {self.home}/forgets ]] && cat > /dev/null || cat > "{sent}/$5.$3" ;;
  'secret list') [[ ! -e {self.home}/deaf ]] || exit 1
    for f in "{sent}/$4."*; do [[ ! -e $f ]] || echo "${{f##*.}}"; done ;;
esac
""")
        script = ("zsh", "-f", "scripts/play-secrets-setup.sh")
        (self.home / "away").touch()
        done = self.run_it(*script)
        self.assertEqual((done.returncode, chain.exists(), list(sent.iterdir())), (1, False, []), done.stdout + done.stderr)
        (self.home / "away").unlink()

        (self.home / "deaf").touch()  # what GitHub holds is not known
        self.assertEqual((self.run_it(*script).returncode, chain.exists()), (1, False))
        (self.home / "deaf").unlink()
        for name in ("play-test.PLAY_UPLOAD_KEY", "production.PLAY_UPLOAD_PASSWORD"):  # another Mac has the key
            (sent / name).write_text("the first")
            done = self.run_it(*script)
            self.assertEqual((done.returncode, chain.exists(), [(p.name, p.read_text()) for p in sent.iterdir()]), (1, False, [(name, "the first")]))
            self.assertIn("GitHub holds an upload key already", done.stderr)
            (sent / name).unlink()

        key = self.home / "Library/Application Support/Plain/play-upload.p12"
        backup = self.home / "Documents/Plain upload key (backup)/play-upload.p12"

        def stops(words, flag=None):
            if flag:
                (self.home / flag).touch()
            done = self.run_it(*script)
            self.assertEqual(done.returncode, 1, done.stdout)
            self.assertIn(words, done.stderr)
            if flag:
                (self.home / flag).unlink()

        stops("the keychain did not take the password", "locked")
        self.assertEqual((key.exists(), list(sent.iterdir())), (False, []))
        for folder in (key.parent, backup.parent):  # of a run that was killed
            folder.mkdir(parents=True)
            (folder / ".new-1.p12").write_text("old")
        done = self.run_it(*script)
        self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
        self.assertEqual([p.name for folder in (key.parent, backup.parent) for p in folder.iterdir()], [key.name] * 2)
        password = chain.read_text().strip()
        self.assertRegex(password, r"\A[0-9a-f]{64}\Z")
        self.assertEqual((key.read_bytes(), key.stat().st_mode & 0o77, backup.stat().st_mode & 0o77), (backup.read_bytes(), 0, 0))
        self.assertEqual({p.name for p in sent.iterdir()}, {f"{e}.{n}" for e in ("play-test", "production") for n in ("PLAY_UPLOAD_KEY", "PLAY_UPLOAD_PASSWORD")})
        self.assertEqual((sent / "production.PLAY_UPLOAD_PASSWORD").read_text(), password)
        self.assertNotIn(password, done.stdout + done.stderr + (self.home / "log").read_text())

        stops("GitHub did not take the key for play-test", "refuses")
        before = {p: p.read_text() for p in sent.iterdir()}
        for p in before:
            p.unlink()
        stops("play-test has no PLAY_UPLOAD_KEY", "forgets")
        for p, text in before.items():
            p.write_text(text)
        chain.write_text("")
        stops("the keychain has no password for it")
        chain.write_text("another")
        stops("does not open the key")
        chain.write_text(password)
        backup.write_text("another key")
        stops("is another key. Nothing was sent")
        self.assertEqual((backup.read_text(), {p: p.read_text() for p in sent.iterdir()}), ("another key", before))

        backup.unlink()
        self.tool("cp", 'for last; do :; done; printf half > "$last"; exit 1\n')  # cut off half way
        self.assertEqual((self.run_it(*script).returncode, backup.exists()), (1, False))
        (self.bin / "cp").unlink()
        self.assertEqual(self.run_it(*script).returncode, 0)  # again: the same key
        self.assertEqual(([p.name for p in backup.parent.iterdir()], backup.read_bytes()), ([backup.name], key.read_bytes()))
        self.assertEqual(key.read_text(), f"key of {password}")
        key.unlink()
        lost = self.run_it(*script)
        self.assertIn("its backup is there", lost.stderr)
        self.assertFalse(key.exists())


class Workflow(unittest.TestCase):
    TEXT = (ROOT / ".github/workflows/play.yml").read_text()

    def test_it_keeps_its_rules(self):
        self.assertEqual(lint.rules(self.TEXT, True), [])

    def test_each_rule_is_noticed(self):
        tools, key = "      - name: Tools\n", "PLAY_UPLOAD_KEY: ${{ secrets.PLAY_UPLOAD_KEY }}\n"
        for old, new, words in (
            ("  push:\n", "  pull_request_target:\n  push:\n", "no pull request"), ("  push:\n", "  workflow_run:\n  push:\n", "no pull request"), ("@3d3c42e5aac5ba805825da76410c181273ba90b1", "@v7", "pinned"),
            (tools, tools + "        env:\n          " + key, "step Sign"), ("    env:\n      CODE", "    env:\n      " + key + "      CODE", "step Sign"), ("${{ github.token }}", "${{ toJSON(Secrets) }}", "step Sign"),
            ("      - name: Upload\n", "      - name: Upload\n        env:\n          " + key, "step Sign"), ("      contents: read\n    env:", "      id-token: write\n    env:", "word about itself"),
            ("      contents: read\n      actions: read", "      contents: write\n", "may write"), ("permissions: {}\n", "permissions: write-all\n", "may write"),
        ):
            with self.subTest(new):
                self.assertIn(old, self.TEXT)
                found = lint.rules(self.TEXT.replace(old, new, 1), True)
                self.assertTrue(any(words in one for one in found), found)

    def test_a_changed_file_is_read_again(self):
        with tempfile.TemporaryDirectory() as name:
            folder = Path(name)
            (folder / "play.yml").write_text(self.TEXT)
            self.assertEqual(lint.check(folder)[1], [])
            (folder / "play.yml").write_text(self.TEXT + "# one word more\n")
            bad = lint.check(folder)[1]
            self.assertEqual(len(bad), 1)
            new = re.search(r"set SUM in scripts/lib/play_lint\.py to ([0-9a-f]{64})$", bad[0]).group(1)
            self.assertEqual(lint.check(folder, new)[1], [])

            (folder / "play.yml").write_text(self.TEXT)
            good = "on:\n  push:\n    branches: [dev]\njobs:\n  a:\n    steps:\n      - run: make all\n"
            (folder / "ci.yaml").write_text(good)
            self.assertEqual(lint.check(folder)[1], [])
            for more in ("environment: play-test", "env: ${{ secrets.A }}", "permissions: write-all", "x:\n      id-token: write"):
                (folder / "ci.yaml").write_text(good.replace("    steps", f"    {more}\n    steps"))
                self.assertEqual([one[:8] for one in lint.check(folder)[1]], ["ci.yaml,"], more)
            (folder / "ci.yaml").unlink()
            (folder / "play.yml").unlink()
            self.assertIn("play.yml is gone", lint.check(folder)[1][-1])

    def test_a_run_that_ships_nothing_throws_no_build_out(self):
        """GitHub keeps one run waiting in a group, the newest."""
        self.assertIn("\n  group: play-${{ github.ref }}-${{ inputs.mode || 'ship' }}\n", self.TEXT)

    def test_every_script_it_runs_is_there(self):
        for path in re.findall(r"(?:scripts|engine)/[\w./-]+\.(?:py|sh)", self.TEXT):
            self.assertTrue((ROOT / path).is_file(), path)

    def test_the_lint_as_a_program(self):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            lint.main()
        self.assertIn("every action pinned", out.getvalue())


if __name__ == "__main__":
    unittest.main()
