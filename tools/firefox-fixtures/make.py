#!/usr/bin/env python3
"""Makes the files of engine/import/src/test/resources/firefox/ with a real Firefox and made-up data (docs/development.md, "Firefox's files").

make.py <Firefox's program> <a new folder for its profile> <folder for the files>

Starts that Firefox without a window, in a new profile in the folder given, and puts everything in through Firefox's own code, so that the files are
as Firefox writes them. It opens no page. Nothing of an installed Firefox or of its profiles is read or changed.
"""
import gzip, json, os, pathlib, shutil, socket, subprocess, sys, time

# Nobody is asked, told or updated.
PREFS = {
    "app.update.enabled": False, "app.normandy.enabled": False, "datareporting.healthreport.uploadEnabled": False,
    "datareporting.policy.dataSubmissionEnabled": False, "toolkit.telemetry.enabled": False, "browser.safebrowsing.malware.enabled": False,
    "browser.safebrowsing.phishing.enabled": False, "network.proxy.type": 1, "network.proxy.http": "127.0.0.1", "network.proxy.http_port": 9,
    "network.proxy.ssl": "127.0.0.1", "network.proxy.ssl_port": 9, "browser.startup.page": 0, "browser.aboutwelcome.enabled": False,
    # Firefox makes this file 5 MB long at once otherwise.
    "places.database.growthIncrementKiB": 0,
}

SCRIPT = r"""
const [folder, done] = [arguments[0], arguments[arguments.length - 1]];
(async () => {
  const load = (name) => ChromeUtils.importESModule("resource://gre/modules/" + name + ".sys.mjs");
  const { PlacesUtils } = load("PlacesUtils");
  const { PlacesBackups } = load("PlacesBackups");
  const { BookmarkHTMLUtils } = load("BookmarkHTMLUtils");
  const { TYPE_FOLDER, TYPE_SEPARATOR } = PlacesUtils.bookmarks;
  const T = PlacesUtils.history.TRANSITIONS;
  await PlacesUtils.bookmarks.eraseEverything();
  const trees = {
    menuGuid: [
      { title: "Menu <first> & more", url: "https://menu.example/1" },
      { type: TYPE_SEPARATOR },
      { type: TYPE_FOLDER, title: "Folder", children: [
        { title: "Inside", url: "https://menu.example/inside" },
        { type: TYPE_FOLDER, title: "Deeper", children: [{ title: "Deepest", url: "https://menu.example/deepest" }] },
      ] },
      { title: "Behind the folder", url: "https://menu.example/2" },
    ],
    toolbarGuid: [
      { title: "Most visited", url: "place:sort=8&maxResults=10" },
      { title: "Toolbar \u{1F680} \u65E5\u672C", url: "https://b\u00FCcher.example/caf\u00E9?q=1#top" },
      { title: "Script", url: "javascript:alert(1)" },
      { title: "", url: "https://toolbar.example/no-title" },
    ],
    unfiledGuid: [{ title: "Other", url: "https://other.example/" }, { title: "The same page again", url: "https://menu.example/1" }],
    mobileGuid: [{ title: "Phone", url: "https://phone.example/" }],
  };
  for (const [guid, children] of Object.entries(trees)) {
    await PlacesUtils.bookmarks.insertTree({ guid: PlacesUtils.bookmarks[guid], children });
  }
  const now = Date.now();
  const visit = (days, transition = T.LINK) => ({ date: new Date(now - days * 86400000), transition });
  await PlacesUtils.history.insertMany([
    { url: "https://news.example/", title: "News <today> & more", visits: [visit(1), visit(2, T.TYPED), visit(30)] },
    { url: "https://old.example/", title: "Older than a year", visits: [visit(400), visit(20)] },
    { url: "https://gone.example/", title: "Only long ago", visits: [visit(500)] },
    { url: "https://frame.example/", title: "In a frame", visits: [visit(3, T.EMBED), visit(3, T.FRAMED_LINK)] },
    { url: "https://no-title.example/", visits: [visit(4)] },
    { url: "https://menu.example/1", title: "Menu page", visits: [visit(5, T.BOOKMARK)] },
    { url: "file:///made/up.html", title: "A file", visits: [visit(6)] },
  ]);
  await PlacesBackups.saveBookmarksToJSONFile(folder + "/bookmarks.json");
  await BookmarkHTMLUtils.exportToFile(folder + "/bookmarks.html");
  await PlacesBackups.create();
  return { made: now, version: Services.appinfo.version };
})().then((answer) => done(answer), (error) => done({ error: String(error) + "\n" + error.stack }));
"""


class Marionette:
    def __init__(self, firefox, port):
        for _ in range(120):
            # Whoever answers must be the one that was started here.
            if firefox.poll() is not None:
                sys.exit(f"Firefox ended at once ({firefox.returncode})")
            try:
                self.socket = socket.create_connection(("127.0.0.1", port), timeout=60)
                break
            except OSError:
                time.sleep(0.5)
        else:
            sys.exit("Firefox did not answer")
        self.id = 0
        self.receive()

    def read(self, most):
        data = self.socket.recv(most)
        if not data:
            sys.exit("Firefox hung up")
        return data

    def receive(self):
        head = b""
        while not head.endswith(b":"):
            head += self.read(1)
        left, parts = int(head[:-1]), []
        while left:
            parts.append(self.read(left))
            left -= len(parts[-1])
        return json.loads(b"".join(parts))

    def ask(self, command, **parameters):
        self.id += 1
        text = json.dumps([0, self.id, command, parameters]).encode()
        self.socket.sendall(b"%d:%s" % (len(text), text))
        _, _, error, value = self.receive()
        if error:
            sys.exit(f"{command}: {error}")
        return value


def main(program, work, target):
    work, target = pathlib.Path(work), pathlib.Path(target)
    profile, out = work / "profile", work / "out"
    # One that is there already may be somebody's.
    work.mkdir()
    profile.mkdir()
    out.mkdir()
    target.mkdir()
    # A free one, so that no other Firefox ever listens there.
    with socket.create_server(("127.0.0.1", 0)) as free:
        port = free.getsockname()[1]
    prefs = {**PREFS, "marionette.port": port}
    (profile / "user.js").write_text("".join(f"user_pref({json.dumps(k)}, {json.dumps(v)});\n" for k, v in prefs.items()))
    firefox = subprocess.Popen(
        [program, "-no-remote", "-profile", str(profile), "--headless", "--marionette", "--remote-allow-system-access"],
        env={**os.environ, "HOME": str(work), "MOZ_CRASHREPORTER_DISABLE": "1", "MOZ_REMOTE_ALLOW_SYSTEM_ACCESS": "1"}, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
    )
    try:
        browser = Marionette(firefox, port)
        browser.ask("WebDriver:NewSession", capabilities={"alwaysMatch": {}})
        browser.ask("Marionette:SetContext", value="chrome")
        # Before anything is changed: it is the profile that was made here.
        found = browser.ask("WebDriver:ExecuteScript", script="return Services.dirsvc.get('ProfD', Ci.nsIFile).path;", args=[])["value"]
        if pathlib.Path(found).resolve() != profile.resolve():
            sys.exit("another Firefox answered: nothing was changed in it")
        browser.ask("WebDriver:SetTimeouts", script=60_000)
        answer = browser.ask("WebDriver:ExecuteAsyncScript", script=SCRIPT, args=[str(out)])["value"]
        if "error" in answer:
            sys.exit(answer["error"])
        browser.ask("Marionette:Quit", flags=["eAttemptQuit"])
        firefox.wait(60)
    finally:
        # Only the one that was started here.
        if firefox.poll() is None:
            firefox.kill()
            firefox.wait()
    # After it has ended by itself: then nothing is left in the log beside the database.
    if firefox.returncode != 0 or (profile / "places.sqlite-wal").exists():
        sys.exit(f"Firefox did not end in order ({firefox.returncode})")
    for file in ("bookmarks.json", "bookmarks.html"):
        shutil.copy(out / file, target / file)
    # Mostly empty pages.
    (target / "places.sqlite.gz").write_bytes(gzip.compress((profile / "places.sqlite").read_bytes(), mtime=0))
    [backup] = (profile / "bookmarkbackups").glob("*.jsonlz4")
    shutil.copy(backup, target / "bookmarks.jsonlz4")
    (target / "made.json").write_text(json.dumps(answer) + "\n")
    print(f"Firefox {answer['version']}:", *(f"{f.name} {f.stat().st_size}" for f in sorted(target.iterdir())))


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    main(*sys.argv[1:])
