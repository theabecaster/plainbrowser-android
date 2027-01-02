#!/usr/bin/env python3
"""The scripts that Plain puts into web pages, made from the iPhone app's (docs/plan/02, 3.7; docs/development.md, "Page scripts").

    web-scripts.py check [<root>]                                  the build check of 3.7 over every row
    web-scripts.py build --out <folder> [<root>]                   the same check, then the shipped files with their index
    web-scripts.py weigh [<root>]                                  how much each kind of document gets

The iPhone's text stays as it is but for the changes of 3.7, each of which has to find its place exactly once. TABLE says which world a script
has, when it runs and what it may call; contract/web-scripts/ says the same from the iPhone's side, and the two have to agree.
"""
import argparse
import concurrent.futures
import hashlib
import json
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
JSC = "/System/Library/Frameworks/JavaScriptCore.framework/Versions/Current/Helpers/jsc"
READER, BROWSE = "dev.abrahamgonzalez.plainbrowser.reader", "dev.abrahamgonzalez.plainbrowser.browse"
DS, DE, BODY, EVALUATE = "document start", "document end", "body", "evaluate"

# Row: its world, what its files may be, its handler. Rows 6, 18 and 22 are not installed; contract/ has no file for them.
TABLE = {
    1: ("PlainEngine", {DS}, None), 2: ("PlainEngine", {DS}, None), 3: ("PlainEngine", {DS, BODY}, "plainPress"), 4: ("PlainEngine", {BODY}, None),
    5: ("PlainEngine", {DS}, "plainMedia"), 7: ("PlainEngine", {BODY}, None), 8: ("page", {DS}, None), 9: ("PlainEngine", {DS}, "plainPasskey"),
    10: ("PlainEngine", {DS, EVALUATE}, "plainDarkPages"), 11: ("PlainEngine", {DS}, "plainDarkPages"), 12: ("PlainEngine", {BODY, EVALUATE}, None),
    13: ("PlainEngine", {DS}, None), 14: ("PlainEngine", {BODY, EVALUATE}, None), 15: ("PlainEngine", {BODY}, None),
    16: ("PlainTranslate", {DE}, "plainTranslate"), 17: ("PlainTranslate", {EVALUATE}, "plainTranslate"), 19: (READER, {DE}, "plainReaderAvailability"),
    20: (READER, {EVALUATE, BODY}, None), 21: (READER, {BODY}, None), 23: (BROWSE, {BODY}, None), 24: (BROWSE, {EVALUATE}, None),
    25: ("PlainEngine", {BODY, EVALUATE}, None), 26: ("PlainEngine", {BODY}, None), 27: ("PlainEngine", {BODY}, None),
    28: ("PlainEngine", {DS, EVALUATE}, "plainCookieBanners"), 29: ("PlainEngine", {DS}, "plainCookieBanners"),
    30: ("PlainCookieBanners", {EVALUATE}, "plainCookieBanners"), 31: ("page", {EVALUATE}, None), 32: ("PlainEmbed", {DE}, "plainEmbed"),
    33: ("PlainEmbedProbe", {DS}, "plainEmbedProbe"), 34: ("PlainEngine", {BODY}, None), 35: ("PlainEngine", {BODY}, None),
    36: ("page", {DS}, "plainPopup"), 37: ("PlainPopups", {BODY}, None), 38: ("PlainAutoFill", {DS, BODY}, "plainAutoFill"), 39: ("PlainFirstPaint", {BODY}, None),
}
# The rows that stand in another world than on the iPhone. WebKit's default world has none of its own here (2.3). Our own two scripts that look
# for a consent banner stay out of the world of the consent engine, which is somebody else's code and is there only when it is called.
MOVED = {24: "default client", 28: "PlainCookieBanners", 29: "PlainCookieBanners"}
# Checked like the others and in no app: 37, since a pop-up is not opened again from its page (2.17), and 9, the relay of 8, whose event has one name for all documents.
NOT_SHIPPED = {37, 9}
# The document scripts that Plain has only here, after the iPhone's in every tab: their world, when they run, in which frames, and their handler.
OURS = {"hide.js": ("PlainEngine", DS, "all", "plainHide"), "ground.js": ("PlainEngine", DS, "main", "plainGround"), "place.js": ("PlainEngine", DS, "main", "plainPlace")}
# iOS answers the first two (WKScriptMessageHandlerWithReply).
REPLIES = {"plainCookieBanners", "plainTranslate", "plainHide"}

ANDROID_AGENT = r"!/\bAndroid\b/.test(navigator.userAgent)"
CHANGES = {
    5: [
        ("WebKit's own event", """  addEventListener('webkitpresentationmodechanged', (e) => {
    const target = e.target;
    if (target.webkitPresentationMode === 'picture-in-picture') pip = target;
    else if (pip === target) pip = null;
    post();
  }, true);
""", ""),
        ("only the browser's own events", "  addEventListener('playing', (e) => { if (isMedia(e.target)) { playing.add(e.target); post(); } }, true);\n"
         "  addEventListener('volumechange', (e) => { if (isMedia(e.target)) post(); }, true);",
         "  addEventListener('playing', (e) => { if (e.isTrusted && isMedia(e.target)) { playing.add(e.target); post(); } }, true);\n"
         "  addEventListener('volumechange', (e) => { if (e.isTrusted && isMedia(e.target)) post(); }, true);"),
        ("only the browser's own events", "addEventListener(type, (e) => { if (isMedia(e.target)) {", "addEventListener(type, (e) => { if (e.isTrusted && isMedia(e.target)) {"),
        ("only the browser's own events", "(e) => { pip = e.target; post(); }", "(e) => { if (e.isTrusted) { pip = e.target; post(); } }"),
        ("only the browser's own events", "(e) => { if (pip === e.target) pip = null; post(); }", "(e) => { if (e.isTrusted) { if (pip === e.target) pip = null; post(); } }"),
        ("a look after a cache return, and the question whether anything is heard", "  addEventListener('pagehide', () => { playing.clear(); pip = null; post(); });\n",
         """  addEventListener('pagehide', (e) => { if (e.isTrusted) { playing.clear(); pip = null; post(); } });
  const inPage = () => [...document.querySelectorAll('video, audio')].filter((el) => !el.paused);
  addEventListener('pageshow', (e) => {
    if (!e.isTrusted || !e.persisted) return;
    for (const el of inPage()) playing.add(el);
    post();
  });
  globalThis.__plainMediaHeard = () => [...playing, ...inPage()].some((el) => !el.paused && heard(el));
"""),
    ],
    8: [("Plain's own sending function", "apply(dispatch, document, [new Custom('plain-passkey-{{token}}')]);", "plainPage({ type: 'passkey' });")],
    15: [("the agent says it, not the platform", "navigator.platform === 'MacIntel'", ANDROID_AGENT)],
    34: [("the agent says it, not the platform", "return navigator.platform", "return " + ANDROID_AGENT)],
    36: [
        ("Plain's own sending function", "  const handlers = window.webkit && window.webkit.messageHandlers;\n", "  const handlers = plainPage;\n"),
        ("Plain's own sending function", "(handlers || window.webkit.messageHandlers).plainPopup.postMessage({ url, features });", "handlers({ type: 'popup', url, features });"),
    ],
}
CHANGES[38] = [("a field that somebody is in already", "  Object.defineProperty(globalThis, '__plainAutoFill', { value: Object.freeze(api) });\n",
                """  Object.defineProperty(globalThis, '__plainAutoFill', { value: Object.freeze(api) });
  // This script comes only when there is a field, and somebody may be in it already.
  let now = document.activeElement;
  while (now && now.shadowRoot && now.shadowRoot.activeElement) now = now.shadowRoot.activeElement;
  if (document.hasFocus() && isField(now)) offer(now);
"""),
    ("a frame says that somebody typed in it", "    for (const entry of forms.values()) {\n      if (entry.els.includes(el)) entry.touched = true;\n    }\n",
     """    for (const entry of forms.values()) {
      if (entry.els.includes(el)) entry.touched = true;
    }
    if ([...forms.values()].some((entry) => entry.touched)) tellTyped();
"""),
    ("a frame says that somebody typed in it", "  // Typing into the field puts the suggestion away;", """  let hasTold = false;
  const tellTyped = () => {
    if (!isSub || hasTold) return;
    hasTold = true;
    post({ t: 'typed' });
  };

  // Typing into the field puts the suggestion away;"""),
    ("what a form holds as its page sets out: one that the engine keeps for Back can say nothing at its end", "  addEventListener('pagehide', (event) => {\n    if (!event.isTrusted) return;\n    for (const [key, entry] of forms)",
     """  const leaving = () => {
    const words = [];
    for (const [key, entry] of forms) {
      const vals = entry.touched && entry.marked && newest(key, entry) && (entry.held || values(entry));
      if (vals) words.push({ t: 'leaving', doc, key, how: 'hide', vals });
    }
    return words;
  };
  // A frame does not hear that the page around it sets out. Plain asks it then, if it said that somebody typed.
  if (isSub) Object.defineProperty(globalThis, '__plainLeaving', { value: () => leaving().map((word) => JSON.stringify(word)) });
  if (globalThis.navigation) {
    let out = null;
    navigation.addEventListener('navigate', (event) => {
      if (!event.isTrusted || event.destination.sameDocument || event.downloadRequest !== null) return;
      if (forms.size) { post({ t: 'setsOut' }); out = event; event.signal.addEventListener('abort', stays); }
      for (const word of leaving()) post(word);
    });
    // The page may forbid it, or go there itself without leaving. Then it holds its forms on. `navigateerror` is not told in this world: it is an error of the page's.
    const stays = (event) => {
      if (!event.isTrusted || !out || !(out.defaultPrevented || location.href === out.destination.url)) return;
      out = null;
      post({ t: 'setsOut' });
    };
    navigation.addEventListener('navigatesuccess', stays);
  }
  // Plain knows this document as a new one when the page comes back from the engine's cache.
  addEventListener('pageshow', (event) => {
    if (!event.isTrusted || !event.persisted) return;
    hasTold = false;
    if ([...forms.values()].some((entry) => entry.touched)) tellTyped();
  });
  addEventListener('pagehide', (event) => {
    if (!event.isTrusted) return;
    for (const [key, entry] of forms)""")]
# The change belongs to these files of its row.
ONLY_IN = {15: ("mode-probe.js",), 38: ("autofill.js", "autofill-private.js")}
# What a call finds in its world: the document script of its feature.
NEEDS = {3: "subframe-press.js", 12: "dark-pages.js", 14: "hidden-items.js", 38: "autofill.js"}
# Whether an Evaluate script is asked for its value, and which kinds it may be.
VALUES = {24: {"string"}, 25: {"string", "missing"}, 14: {"list"}, 17: {"boolean"}, 31: {"boolean"}}


class Fault(Exception):
    pass


class Script:
    def __init__(self, entry, text):
        self.entry, self.row, self.file = entry, entry["row"], entry["file"].split("/")[-1]
        self.runs, self.frames, self.handler, self.ios = entry["runs"], entry["frames"], entry.get("handler"), text
        self.world = TABLE[self.row][0] if self.row in TABLE else entry.get("world")
        self.name = self.file.removesuffix(".js")

    @property
    def is_document(self):
        return self.runs in (DS, DE)


def once(text, old, new, what):
    if text.count(old) != 1:
        raise Fault(f"{what}: its place is there {text.count(old)} times, not once")
    return text.replace(old, new)


def scripts_of(root):
    """Every file of the contract's two lists, with its text, once for each way it runs."""
    folder, found, faults = root / "contract/web-scripts", [], []
    for name in ("scripts.json", "cookie-banners.json"):
        for entry in json.loads((folder / name).read_text())["scripts"]:
            # iOS puts the autoconsent bundle into two kinds of frame: one text all the same.
            if any(entry["file"] == s.entry["file"] and entry["runs"] == s.runs for s in found):
                continue
            path = (folder / entry["file"]).resolve()
            found.append(Script(entry, path.read_text()))
    listed = {s.file for s in found}
    faults += [f"{path.name} is in no list" for path in sorted(folder.glob("*.js")) if path.name not in listed]
    faults += [f"row {row} has no file" for row in sorted(TABLE.keys() - {s.row for s in found})]
    return found, faults


def shipped(script):
    """The text as the app gets it: the changes of the table and nothing else, and what stands around it."""
    text = script.ios
    if script.row in CHANGES and script.file in ONLY_IN.get(script.row, (script.file,)):
        for what, old, new in CHANGES[script.row]:
            text = once(text, old, new, f"{script.file}, {what}")
    return text


def row_faults(script):
    """What the contract says of a script against the table."""
    if script.row not in TABLE:
        return [f"{script.file}: row {script.row} is not in the table"]
    world, runs, handler = TABLE[script.row]
    faults = []
    if script.entry["world"] != MOVED.get(script.row, world):
        faults.append(f"{script.file}: its world on the iPhone is {script.entry['world']}, the table says {world}")
    if script.runs not in runs:
        faults.append(f"{script.file}: runs at {script.runs}, the table says {' or '.join(sorted(runs))}")
    if script.handler and script.handler != handler:
        faults.append(f"{script.file}: its handler is {script.handler}, the table says {handler}")
    if script.entry.get("sha256") and script.entry["sha256"] != digest(script.ios):
        faults.append(f"{script.file}: another file than the list names")
    return faults


def handlers_of(world):
    all_ = [(w, handler) for w, _, handler in TABLE.values()] + [(w, handler) for w, _, _, handler in OURS.values()]
    return {handler: handler in REPLIES for w, handler in all_ if w == world and handler}


def ours(root):
    values = numbers(root)
    return [Script({"row": None, "file": file, "world": world, "runs": runs, "frames": frames, "handler": handler}, fill((HERE / file).read_text(), values))
            for file, (world, runs, frames, handler) in OURS.items()]


def bridge_faults(name, world, text):
    """Rule 2 of the build check: WebKit's names stand only where our bridge answers to them."""
    faults = []
    if world == "page" and "webkit" in text:
        faults.append(f"{name}: a script of the page's world says webkit")
    used = set(re.findall(r"messageHandlers\s*(?:\?\.|\.)\s*(\w+)|messageHandlers\)\s*\.\s*(\w+)", text))
    used = {a or b for a, b in used}
    faults += [f"{name}: {world} has no handler {handler}" for handler in sorted(used - handlers_of(world).keys())]
    if "messageHandlers[" in text:
        faults.append(f"{name}: a handler is named by a value")
    for word in ("webkitPresentationMode", "webkitpresentationmodechanged", "MacIntel", "navigator.platform"):
        if word in text:
            faults.append(f"{name}: {word} is still there")
    return faults


def digest(text):
    return hashlib.sha256(text.encode()).hexdigest()


def javascript():
    for command in ([JSC], [shutil.which("node")]):
        if command[0] and Path(command[0]).exists():
            return command
    raise Fault("no JavaScript engine: neither the system's jsc nor node is here")


def run_script(command, script, text, folder, before=""):
    """Rules 3 and 4: the script parses as what it is, runs with the stand-in page, and says or gives what the app expects.
    [before] is what a call finds in its world."""
    names = script.entry.get("arguments", [])
    if script.runs == BODY:
        text = f"globalThis.__result = (async ({', '.join(names)}) => {{\n{text}\n}})(...standIn.arguments({json.dumps(names)}));"
    elif script.world == "page" and script.is_document:
        text = "((plainPage) => {\n" + text + "\n})(standIn.page);"
    text = text.replace("{{token}}", "abc").replace("{{code}}", "1 < 2")
    case = {"file": script.file, "row": script.row, "runs": script.runs, "frames": script.frames, "handlers": handlers_of(script.world)}
    if script.runs == EVALUATE:
        # The value of the whole text, as the engine reads it.
        text = f"globalThis.__result = (0, eval)({json.dumps(text)});"
    path = folder / f"{script.name}-{script.runs.replace(' ', '-')}-{digest(text)[:8]}.js"
    path.write_text(f"globalThis.standInCase = {json.dumps(case)};\n{(HERE / 'stand-in.js').read_text()}\n{before}\n{text}\nstandIn.after();\n")
    try:
        done = subprocess.run([*command, str(path)], capture_output=True, text=True, timeout=30)
    except subprocess.TimeoutExpired:
        return [f"{script.file} ({script.runs}): it did not end in 30 s"]
    lines = [line for line in done.stdout.splitlines() if line.startswith("{")]
    if done.returncode or not lines:
        return [f"{script.file} ({script.runs}): it does not run: {(done.stderr or done.stdout).strip()[:300]}"]
    said = json.loads(lines[-1])
    faults = [f"{script.file} ({script.runs}): {fault}" for fault in said["faults"]]
    kinds = VALUES.get(script.row)
    if script.runs == EVALUATE and script.entry.get("answer") and kinds and said["value"] not in kinds:
        faults.append(f"{script.file}: its value is a {said['value']}, not a {' or '.join(sorted(kinds))}")
    return faults


def orders_of(root, scripts):
    """The document scripts of each kind of tab, in the iPhone's order. Rows without a file are not used here."""
    kinds = {}
    for order in json.loads((root / "contract/web-scripts/install-order.json").read_text())["orders"]:
        names = [entry["file"].removesuffix(".js") for entry in order["scripts"] if entry["file"]]
        unknown = set(names) - {s.name for s in scripts if s.is_document}
        if unknown:
            raise Fault(f"{order['when']}: {sorted(unknown)} is no document script")
        kinds[order["when"]] = names
    return kinds


def check(root):
    scripts, faults = scripts_of(root)
    try:
        orders_of(root, scripts)
    except Fault as fault:
        faults.append(str(fault))
    jobs = []
    for script in scripts:
        faults += row_faults(script)
        if script.row not in TABLE:
            continue
        try:
            text = shipped(script)
            # Listed for each way it runs, and there once.
            needed = "".join(dict.fromkeys(shipped(s) for s in scripts if s.file == NEEDS.get(script.row) and script.runs != DS))
        except Fault as fault:
            faults.append(str(fault))
            continue
        faults += bridge_faults(script.file, script.world, text) if script.row != 37 else []
        jobs.append((script, text, needed))
    try:
        for script in ours(root):
            faults += bridge_faults(script.file, script.world, script.ios)
            jobs.append((script, script.ios, ""))
    except Fault as fault:
        faults.append(str(fault))
    command = javascript()
    with tempfile.TemporaryDirectory() as folder, concurrent.futures.ThreadPoolExecutor(6) as pool:
        for result in pool.map(lambda job: run_script(command, job[0], job[1], Path(folder), job[2]), jobs):
            faults += result
        try:
            faults += own_faults(command, root, Path(folder))
        except Fault as fault:
            faults.append(str(fault))
    return scripts, sorted(set(faults)), len(jobs)


def own_faults(command, root, folder):
    """Our own scripts parse as they are shipped. The slots that the app fills get a value here."""
    texts = {name: re.sub(r"\{\{\w+\}\}", "{}", text) for name, text in own_files(root).items()}
    path = folder / "own.js"
    path.write_text(f"""const texts = {json.dumps(texts)}, faults = [], Body = (async () => {{}}).constructor;
for (const [name, text] of Object.entries(texts)) try {{ new Body(text); }} catch (error) {{ faults.push(name + ': it does not parse: ' + error); }}
(globalThis.print || console.log)(JSON.stringify(faults));\n""")
    done = subprocess.run([*command, str(path)], capture_output=True, text=True, timeout=30)
    return json.loads(done.stdout) if done.returncode == 0 else [f"our own scripts: {done.stderr.strip()[:300]}"]


def own_files(root):
    """What we wrote ourselves, filled: the bridges, the look for a field, what a page gets back, and the reader of a page's own files."""
    values = numbers(root)
    return {name: fill((HERE / name).read_text(), values) for name in ("bridge.js", "page.js", "fields.js", "kept.js", "blob.js", "wide.js")}


def numbers(root):
    """The numbers that stand in our own scripts, from where Plain decides them."""
    fixed = json.loads((root / "contract/generated/fixed-choices.json").read_text())["values"]
    choices = (root / "core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/FixedChoicesAndroid.kt").read_text()
    seconds = re.search(r"FixedChoices\.bridgeReplyTimeout get\(\) = (\d+)\.seconds", choices)
    ground = re.search(r"FixedChoices\.pageGroundWait get\(\) = (\d+)\.milliseconds", choices)
    blur = re.search(r"FixedChoices\.pageBlurWait get\(\) = (\d+)\.milliseconds", choices)
    popup = (root / "engine/web/src/main/kotlin/com/plainbrowser/engine/web/scripts/HeldPopup.kt").read_text()
    features = re.search(r"FEATURES_READ_LIMIT = ([\d_]+)", popup)
    place = re.search(r"FixedChoices\.pageStorageLimit get\(\) = ([\d_]+)", choices)
    kept = re.search(r"FixedChoices\.keptPlaceWait get\(\) = (\d+)\.seconds", choices)
    desktop = re.search(r"FixedChoices\.desktopPageWidth get\(\) = (\d+)", choices)
    scale = re.search(r"FixedChoices\.desktopScaleWait get\(\) = (\d+)\.seconds", choices)
    named, links, letters = (re.search(rf"FixedChoices\.{name} get\(\) = ([\d_]+)", choices) for name in ("downloadNameWait", "downloadNamesKept", "downloadNameLetters"))
    made = re.search(r"FixedChoices\.downloadMadeBytes get\(\) = (\d+)L shl 20", choices)
    names = re.search(r"FixedChoices\.hideNamesPerQuestion get\(\) = (\d+)", choices)
    most = re.search(r"FixedChoices\.hideNamesPerPage get\(\) = ([\d_]+)", choices)
    longest = re.search(r"FixedChoices\.hideNameLength get\(\) = (\d+)", choices)
    returns = re.search(r"FixedChoices\.hideSheetReturns get\(\) = (\d+)", choices)
    if not (seconds and ground and blur and features and place and kept and desktop and scale and named and links and letters and made and names and most and longest and returns):
        raise Fault("downloadNameWait, downloadNamesKept, downloadNameLetters, downloadMadeBytes, bridgeReplyTimeout, pageGroundWait, pageBlurWait, pageStorageLimit, keptPlaceWait, desktopPageWidth, desktopScaleWait, hideNamesPerQuestion, hideNamesPerPage, hideNameLength, hideSheetReturns or FEATURES_READ_LIMIT is not where the script tool reads it")
    fill = (root / "contract/web-scripts/autofill.js").read_text()
    skipped = re.search(r"const SKIP = new Set\(\[([^\]]*)\]\);", fill)
    if not skipped:
        raise Fault("autofill.js: the kinds of field it leaves out are not where fields.js reads them")
    return {"skipped": re.findall(r"'([\w-]+)'", skipped[1]), "wait": int(seconds[1]) * 1000, "ground_wait": int(ground[1]), "blur_wait": int(blur[1]), "place_limit": int(place[1].replace("_", "")), "kept_wait": int(kept[1]) * 1000, "desktop_width": int(desktop[1]), "scale_wait": int(scale[1]) * 1000,
            "name_wait": int(named[1]) * 1000, "names_kept": int(links[1]), "made_bytes": int(made[1]) << 20, "name_limit": int(letters[1].replace("_", "")), "url_limit": fixed["popupMaxURLLength"]["value"],
            "hide_names": int(names[1]), "hide_most": int(most[1].replace("_", "")), "hide_longest": int(longest[1]), "hide_returns": int(returns[1]), "features_limit": int(features[1].replace("_", "")),
            "windows": fixed["popupsCountedPerPage"]["value"], "notice_limit": 6 * (fixed["popupMaxURLLength"]["value"] + int(features[1].replace("_", ""))) + 6}


def fill(text, values):
    for name, value in values.items():
        text = text.replace("{{%s}}" % name, value if isinstance(value, str) else json.dumps(value))
    return text


def weight(root):
    """What every document gets, for the decision between ways to do it: a count, which no clock blurs."""
    lines = []
    with tempfile.TemporaryDirectory() as folder:
        out = Path(folder)
        if faults := build(root, out):
            raise Fault(faults[0])
        index = {name: (world, runs, frames) for name, world, runs, frames, *_ in (line.split("\t") for line in (out / "index.tsv").read_text().splitlines()) if runs in (DS, DE)}
        names = next(line.split("\t")[1].split(",") for line in (out / "orders.tsv").read_text().splitlines() if line.startswith("regular tab\t"))
        for kind in ("the page", "a frame", "AutoFill, where a field is"):
            fill_ = kind.startswith("AutoFill")
            got = [n for n in names if (index[n][0] == "PlainAutoFill") == fill_ and (kind != "a frame" or index[n][2] != "main")]
            size = sum((out / f"scripts/{n}.js").stat().st_size for n in got) + (0 if fill_ else sum((out / n).stat().st_size for n in ("bridge.js", "page.js", "fields.js")))
            lines.append(f"{kind}: {len(got)} scripts, {size / 1024:.0f} KB")
    return lines


def build(root, out):
    scripts, faults, _ = check(root)
    if faults:
        return faults
    out.mkdir(parents=True, exist_ok=True)
    files = {}
    own = ours(root)
    used = [s for s in scripts if s.row not in NOT_SHIPPED] + own
    for script in used:
        files[f"scripts/{script.file}"] = shipped(script)
    index = [[s.name, s.world, s.runs, s.frames, s.handler or "-", digest(files[f"scripts/{s.file}"])] for s in used]
    files["index.tsv"] = "".join("\t".join(line) + "\n" for line in index)
    names = {s.name for s in used}
    orders = {kind: [n for n in order if n in names] + [s.name for s in own] for kind, order in orders_of(root, scripts).items()}
    files["orders.tsv"] = "".join(f"{kind}\t{','.join(names)}\n" for kind, names in orders.items())
    worlds = sorted({world for world, _, _ in TABLE.values()})
    files["handlers.tsv"] = "".join(f"{world}\t{name}\t{'replies' if replies else '-'}\n" for world in worlds for name, replies in handlers_of(world).items())
    files |= own_files(root)
    for name, text in files.items():
        path = out / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)
    return []


def main():
    parser = argparse.ArgumentParser(usage=__doc__)
    parser.add_argument("what", choices=("check", "build", "weigh"))
    parser.add_argument("--out", type=Path)
    parser.add_argument("root", nargs="?", type=Path, default=HERE.parents[1])
    asked = parser.parse_intermixed_args()
    try:
        if asked.what == "build":
            if not asked.out:
                parser.error("build needs --out")
            faults, count = build(asked.root, asked.out), None
        elif asked.what == "weigh":
            print("\n".join(weight(asked.root)))
            return 0
        else:
            scripts, faults, count = check(asked.root)
    except Fault as fault:
        faults = [str(fault)]
    if faults:
        print("web-scripts:\n" + "\n".join(f"  - {fault}" for fault in faults), file=sys.stderr)
        return 1
    if asked.what == "check":
        print(f"web-scripts: {len({s.row for s in scripts})} rows, {len(scripts)} scripts, {count} runs in a JavaScript engine")
    return 0


if __name__ == "__main__":
    sys.exit(main())
