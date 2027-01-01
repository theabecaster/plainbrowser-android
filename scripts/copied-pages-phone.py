#!/usr/bin/env python3
"""Is the picture of a tab a copy of the window in an app as it ships? In a test's run the window also holds the values that tests read, and whatever lies over a
page keeps it from being copied (`PageArea.showing`), so this one is started as a launcher does and seen from outside.

  scripts/copied-pages-phone.py <app-dev-browser-benchmark.apk> [private]     ANDROID_SERIAL names the device, which is awake and unlocked

It opens a page, then a link of another app, which opens a second tab, and reads from Android's trace how the picture of the page that left was taken. With `private` it then opens a private page and regular ones after
it in the same window: from then on no page is copied. That needs an app in which `private-tab` and `new-tab` open a tab. It refuses
a device that has Plain Dev, installs the app and takes it away. Half a minute. Exit 1: something is not as it must be. Exit 2: refused.
"""
import http.server
import importlib.util
import re
import subprocess
import sys
import threading
import time
from pathlib import Path

spec = importlib.util.spec_from_file_location("traffic_session", Path(__file__).with_name("traffic-session.py"))
session = importlib.util.module_from_spec(spec)
spec.loader.exec_module(session)

LAUNCHER, ROUTER = "com.plainbrowser.app.IconDawn", "com.plainbrowser.app.RouterActivity"
# The mark of a link that arrives (Signposts.systemCommand). Every recording has one in it: a trace without it has recorded nothing of Plain.
ARRIVED = "system.command"
PAGES = {"/one": "Heron", "/two": "Ibis", "/private": "Egret", "/four": "Stork", "/five": "Crane"}
SCHEME = "plainbrowser.dev"
TRACE = "/data/misc/perfetto-traces/plain-copied-pages"


class Pages(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        name = PAGES.get(self.path)
        text = f"<!doctype html><meta name=viewport content='width=device-width'><title>{name}</title><body style='background:linear-gradient(red,blue)'><h1>{name}</h1>".encode() if name else b""
        self.send_response(200 if name else 404)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(text)))
        self.end_headers()
        self.wfile.write(text)

    def log_message(self, *_):
        pass


def leaves(phone, act):
    """How the pictures were taken while [act] makes a page leave the screen: "copied", "drawn" or "none" for each."""
    config = f'buffers {{ size_kb: 16384 }} data_sources {{ config {{ name: "linux.ftrace" ftrace_config {{ atrace_apps: "{phone.app}" }} }} }} duration_ms: 60000'
    # It comes back with its number once it records.
    recorder = subprocess.run([phone.adb, "shell", f"perfetto --background-wait --txt -c - -o {TRACE}"], input=config, capture_output=True, text=True, timeout=30).stdout.split()[-1:]
    if not recorder or not recorder[0].isdigit():
        raise session.Stopped(f"Perfetto did not begin: {recorder}")
    try:
        act()
        time.sleep(2)  # the picture and its file
    finally:
        phone.shell("kill", "-TERM", recorder[0])
    end = time.monotonic() + 30
    while recorder[0] in phone.shell("ps", "-A", "-o", "PID").split():
        if time.monotonic() > end:
            raise session.Stopped("Perfetto did not write its file")
        time.sleep(0.2)
    marks = subprocess.run([phone.adb, "exec-out", "cat", TRACE], capture_output=True, timeout=30).stdout
    phone.shell("rm", "-f", TRACE)
    names = [name.decode() for name in re.findall(rb"B\|\d+\|([\w.]+(?:=\w+)?)", marks)]
    if ARRIVED not in names:
        raise session.Stopped(f"the trace has nothing of Plain: {len(marks)} bytes, {len(names)} marks, none of them {ARRIVED}")
    return [name.partition("=")[2] for name in names if name.startswith("tab.snapshot=")]


def main():
    if len(sys.argv) not in (2, 3) or sys.argv[2:] not in ([], ["private"]):
        sys.exit(__doc__)
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Pages)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    port = server.server_address[1]
    phone = session.Phone(session.APP)

    def sees(word):
        end = time.monotonic() + 20
        while time.monotonic() < end:
            screen = phone.screen()
            if f'text="{word}"' in screen:
                return screen
            time.sleep(0.5)
        raise session.Stopped(f"no page with {word} on the screen")

    try:
        phone.can_open_pages()
        phone.begin(sys.argv[1])
        phone.run("reverse", f"tcp:{port}", f"tcp:{port}")
        phone.ports.append(port)
        phone.since = phone.shell("date", "+%s.%N").strip()[:14]
        phone.shell("am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-n", f"{phone.app}/{LAUNCHER}")
        phone.tap_field()
        phone.input("text", f"http://127.0.0.1:{port}/one")
        phone.input("keyevent", "KEYCODE_ENTER")
        if "plainTestIsolation" in sees("Heron"):
            raise session.Stopped("the values of a test are in this window")
        time.sleep(3)  # the field and the cover have left

        def opens(link):
            phone.shell("am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", link, "-n", f"{phone.app}/{ROUTER}")

        def shows(path):
            opens(f"http://127.0.0.1:{port}{path}")
            sees(PAGES[path])
            time.sleep(2)  # its cover has left

        def leaves_as(path, *expected):
            ways = leaves(phone, lambda: shows(path))
            if tuple(ways) != expected:
                raise session.Stopped(f"how the page that left for {path} was taken: {ways or 'it was not taken'}, not {expected}")

        # The link of another app pauses the window first, and then its tab takes the page's place.
        leaves_as("/two", "copied", "copied")
        print("  passed: the page that left was copied from the window, as it paused and as the page left")
        if sys.argv[2:]:
            opens(f"{SCHEME}://private-tab")
            shows("/private")
            opens(f"{SCHEME}://new-tab")
            shows("/four")
            leaves_as("/five", "drawn")
            print("  passed: after a private page a regular one that left has drawn itself, once")
        print("OK")
        return 0
    except (session.Stopped, subprocess.TimeoutExpired) as wrong:
        if not hasattr(phone, "since"):
            print(f"refused: {wrong}")
            return 2
        print(f"FAILED: {wrong}")
        print("\n".join(line[:240] for line in phone.run("logcat", "-d", "-b", "crash", "-T", phone.since).splitlines()[:40]))
        return 1
    finally:
        phone.end()
        server.shutdown()


if __name__ == "__main__":
    sys.exit(main())
