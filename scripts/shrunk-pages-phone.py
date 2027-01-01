#!/usr/bin/env python3
"""Real pages in an app that R8 has been through (docs/plan/02, step 7.3). R8 may hide a name that a page script, the bridge or a callback is found by, and the
tests that run inside the app do not fit a shrunk one: here everything is done and seen from outside.

  scripts/shrunk-pages-phone.py <app-dev-browser-benchmark.apk>     ANDROID_SERIAL names the device, which is awake and unlocked

The page tells a server on this computer five times a second which document it is and how much of its sound has played. In order: an address from the field
opens a page, and the one of its two scripts that is in the lists is never asked for; behind another app a quiet page stands still, and one with a sound goes on, which only the bridge's word for the sound makes so; a link opens a
second page; `history.back()` of that page brings the first. Plain has no button for the page before yet. A phone that freezes an app sooner than others would
fail the part with the sound. It refuses a device that has Plain Dev, installs the app and takes it away. The pages play silence. About a minute.
Exit 1: something is not as it must be. Exit 2: refused.
"""
import http.server
import importlib.util
import re
import sys
import threading
import time
from pathlib import Path
from urllib.parse import parse_qsl, urlsplit

spec = importlib.util.spec_from_file_location("traffic_session", Path(__file__).with_name("traffic-session.py"))
session = importlib.util.module_from_spec(spec)
spec.loader.exec_module(session)

PAGE = """<!doctype html><meta name=viewport content="width=device-width"><title>NAME</title><body style="font-size:2em"><audio id=a></audio>
<p><button onclick="a.play()">play</button><p><a href="/two">second</a><p><button onclick="history.back()">before</button><script>
const born = Date.now() % 1e6, n = 8000 * 120, d = new DataView(new ArrayBuffer(44 + n));
[...'RIFF'].forEach((c, i) => d.setUint8(i, c.charCodeAt())); d.setUint32(4, 36 + n, true);
[...'WAVEfmt '].forEach((c, i) => d.setUint8(8 + i, c.charCodeAt())); d.setUint32(16, 16, true); d.setUint16(20, 1, true); d.setUint16(22, 1, true);
d.setUint32(24, 8000, true); d.setUint32(28, 8000, true); d.setUint16(32, 1, true); d.setUint16(34, 8, true);
[...'data'].forEach((c, i) => d.setUint8(36 + i, c.charCodeAt())); d.setUint32(40, n, true); new Uint8Array(d.buffer, 44).fill(128);
for (const listed of ['free', 'prebid-library']) document.head.append(Object.assign(document.createElement('script'), { src: `/${listed}.js?NAME` }));
a.src = URL.createObjectURL(new Blob([d.buffer], { type: 'audio/wav' }));
setInterval(() => fetch(`/beat?page=NAME&born=${born}&played=${Math.round(a.currentTime * 1000)}`), 200)</script>"""


class Pages(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        asked = urlsplit(self.path)
        if asked.path == "/beat":
            self.server.beats.append((time.monotonic(), dict(parse_qsl(asked.query))))
        if asked.path.endswith(".js"):
            self.server.scripts.add(self.path)
        text = PAGE.replace("NAME", asked.path[1:]).encode() if asked.path in ("/one", "/two") else b""
        self.send_response(200 if text or asked.path == "/beat" else 404)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(text)))
        self.end_headers()
        self.wfile.write(text)

    def log_message(self, *_):
        pass


class Wrong(Exception):
    pass


def tap(phone, word):
    end = time.monotonic() + 30
    while time.monotonic() < end:
        for node in re.findall(r"<node [^>]*>", phone.screen()):
            at = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
            if at and f'package="{phone.app}"' in node and (f' text="{word}"' in node or f'content-desc="{word}"' in node):
                left, top, right, bottom = map(int, at.groups())
                return phone.input("tap", str((left + right) // 2), str((top + bottom) // 2))
        time.sleep(0.5)
    raise Wrong(f"no \"{word}\" of the page on the screen")


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Pages)
    server.beats, server.scripts = [], set()
    threading.Thread(target=server.serve_forever, daemon=True).start()
    port = server.server_address[1]
    phone = session.Phone(session.APP)

    def beat(what, right, wait=20):
        """The first beat from now on that is as it must be."""
        begun = time.monotonic()
        while time.monotonic() < begun + wait:
            for at, said in list(server.beats):
                if at > begun and right(said):
                    print(f"  passed: {what}", flush=True)
                    return said
            time.sleep(0.1)
        raise Wrong(f"{what}: not within {wait} s. Last heard: {server.beats[-1:]}")

    def pid():
        return phone.shell("pidof", phone.app).strip()

    def come_back():
        phone.shell("am", "start", "-W", "-n", f"{phone.app}/{session.ENTRY}", "--es", session.EXTRA, '["-PlainInMemoryStore"]')

    try:
        phone.can_open_pages()
        phone.begin(sys.argv[1])
        phone.run("reverse", f"tcp:{port}", f"tcp:{port}")
        phone.ports.append(port)
        phone.start()
        process = pid()
        phone.tap_field()
        phone.input("text", f"http://127.0.0.1:{port}/one")
        phone.input("keyevent", "KEYCODE_ENTER")
        first = beat("an address opens its page", lambda said: said["page"] == "one")
        beat("its scripts were asked for", lambda said: "/free.js?one" in server.scripts)
        time.sleep(1)
        if "/prebid-library.js?one" in server.scripts:
            raise Wrong("a listed script went out: the blocker does not answer in this app")
        print("  passed: a listed script did not go out", flush=True)
        same = lambda said: said["page"] == "one" and said["born"] == first["born"]

        phone.input("keyevent", "KEYCODE_HOME")
        time.sleep(3)
        left = time.monotonic()
        time.sleep(6)
        late = sum(at > left for at, _ in server.beats)
        if late > 2:
            raise Wrong(f"a quiet page behind another app went on: {late} beats in 6 s")
        print("  passed: a quiet page behind another app stands still", flush=True)
        come_back()
        beat("it goes on once it is seen, the same document", same)

        tap(phone, "play")
        beat("its sound plays", lambda said: same(said) and int(said["played"]) > 500)
        phone.input("keyevent", "KEYCODE_HOME")
        time.sleep(3)
        played = int(server.beats[-1][1]["played"])
        beat("the bridge has told of the sound: the page goes on behind another app", lambda said: same(said) and int(said["played"]) > played + 5000)
        come_back()

        tap(phone, "second")
        beat("a link opens a second page", lambda said: said["page"] == "two")
        tap(phone, "before")
        beat("the page before comes back", lambda said: said["page"] == "one")
        if pid() != process:
            raise Wrong("the app's process is another one than at the start")
        print("OK")
        return 0
    except (Wrong, session.Stopped) as wrong:
        if not hasattr(phone, "since"):
            print(f"refused: {wrong}")
            return 2
        print(f"FAILED: {wrong}\nprocess at the end: {phone.run('shell', f'pidof {phone.app} || true').strip() or 'none'}")
        print("\n".join(line[:240] for line in phone.run("logcat", "-d", "-b", "crash", "-T", phone.since).splitlines()[:40]))
        return 1
    finally:
        phone.end()
        server.shutdown()


if __name__ == "__main__":
    sys.exit(main())
