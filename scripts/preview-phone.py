#!/usr/bin/env python3
"""Does Plain Preview run on this phone, and beside a test of Plain Dev (docs/development.md, "Preview")? It has no probes, so everything is seen from outside.

  scripts/preview-phone.py <app-dev-browser-preview.apk> [<another phone script> <its arguments> ...]     ANDROID_SERIAL names the device, awake and unlocked

It refuses a device that has the preview: that one is the owner's. It installs it, starts it as the launcher does, types the address of a page on this computer,
sees that the server is asked for it, and that the same process is there five seconds later and nothing crashed. Then it runs the other script, which must pass,
and leave this app as it was. It takes the preview away. Exit 1: something is not as it must be. Exit 2: refused.
"""
import http.server
import importlib.util
import subprocess
import sys
import threading
import time
from pathlib import Path

spec = importlib.util.spec_from_file_location("traffic_session", Path(__file__).with_name("traffic-session.py"))
session = importlib.util.module_from_spec(spec)
spec.loader.exec_module(session)

APP, LAUNCHER = "com.plainbrowser.app.dev.preview", "com.plainbrowser.app.IconDawn"


class Pages(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        text = b"<!doctype html><title>Heron</title><h1>Heron</h1>"
        self.server.asked.append(self.path)
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(text)))
        self.end_headers()
        self.wfile.write(text)

    def log_message(self, *_):
        pass


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Pages)
    server.asked = []
    threading.Thread(target=server.serve_forever, daemon=True).start()
    port = server.server_address[1]
    phone = session.Phone(APP)

    def passed(what, isTrue):
        if not isTrue:
            raise session.Stopped(what)
        print(f"  passed: {what}", flush=True)

    def pid():
        return phone.run("shell", f"pidof {APP} || true").strip()

    def installed():
        """Where it lies: another place would mean that somebody installed it again. And its data's age."""
        return phone.shell("pm", "path", APP), [line.strip() for line in phone.shell("dumpsys", "package", APP).splitlines() if "InstallTime=" in line or "lastUpdateTime=" in line]

    try:
        phone.begin(sys.argv[1])
        phone.run("reverse", f"tcp:{port}", f"tcp:{port}")
        phone.ports.append(port)
        phone.since = phone.shell("date", "+%s.%N").strip()[:14]
        phone.shell("am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-n", f"{APP}/{LAUNCHER}")
        phone.tap_field()
        process = pid()
        phone.input("text", f"http://127.0.0.1:{port}/page")
        phone.input("keyevent", "KEYCODE_ENTER")
        end = time.monotonic() + 20
        while time.monotonic() < end and "/page" not in server.asked:
            time.sleep(0.2)
        passed("it opens a page", "/page" in server.asked)
        time.sleep(5)
        passed("the page is on the screen", 'text="Heron"' in phone.screen())
        passed("the same process is there after five seconds", process and pid() == process)
        if sys.argv[2:]:
            before = installed()
            code = subprocess.run(["python3", "-B", *sys.argv[2:]] if sys.argv[2].endswith(".py") else ["zsh", *sys.argv[2:]]).returncode
            passed(f"the other script passes beside it (exit {code})", code == 0)
            passed("and leaves it as it was", installed() == before)
        crashes = phone.run("logcat", "-d", "-b", "crash", "-T", phone.since)
        passed("no crash", APP not in crashes)
        print("OK")
        return 0
    except session.Stopped as wrong:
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
