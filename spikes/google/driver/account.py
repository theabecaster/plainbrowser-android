#!/usr/bin/env python3
"""Asks the system's provider for a passkey, a Google sign-in and a restore key, and says what comes back (docs/plan/01, F3.1).

    ANDROID_SERIAL=emulator-<port> spikes/google/driver/account.py <app.apk>

The emulator has no account. What a call opens is written down and closed with Back. The last part calls from a backup agent, in Android's restricted mode.
"""
import re
import sys
import threading
import time

import fixture
from traffic import APP, adb, log, proxy, start


def screen():
    """The window in front and the words on it."""
    front = re.search(r"mCurrentFocus=.*?\{\S+ \S+ (.*?)\}", adb("shell", "dumpsys", "window"))
    adb("shell", "uiautomator", "dump", "/data/local/tmp/sp6.xml")
    words = re.findall(r' text="([^"]+)"', adb("shell", "cat", "/data/local/tmp/sp6.xml"))
    return f"{front[1] if front else 'nothing'}: {' | '.join(words)[:400]}"


def wait(word, seconds, lines):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if any(word in line for line in log()[lines:]):
            return True
        time.sleep(0.5)
    return False


def ask(step):
    print(f"\n== {step}", flush=True)
    lines = len(log())
    start(step)
    if not wait(f"end {step}", 10, lines):
        print("   screen " + screen())
        for _ in range(3):
            adb("shell", "input", "keyevent", "KEYCODE_BACK")
            if wait(f"end {step}", 4, lines):
                break
    for line in log()[lines:]:
        print("   app    " + line[:400], flush=True)


def agent():
    print("\n== from the backup agent", flush=True)
    lines = len(log())
    for words in (("enable", "true"), ("transport", "com.android.localtransport/.LocalTransport"), ("backupnow", APP), ("restore", "1", APP)):
        print("   bmgr   " + " / ".join(adb("shell", "bmgr", *words).split("\n"))[:400], flush=True)
    wait("agent ends", 25, lines)
    for line in log()[lines:]:
        print("   app    " + line[:400], flush=True)


def unlock():
    """The prompt opens, and the PIN of this emulator answers it."""
    print("\n== the system's prompt\n   " + adb("shell", "locksettings", "set-pin", "1234").strip(), flush=True)
    lines = len(log())
    try:
        start("unlock")
        time.sleep(4)
        print("   screen " + screen())
        adb("shell", "input", "text", "1234")
        adb("shell", "input", "keyevent", "KEYCODE_ENTER")
        wait("end unlock", 10, lines)
    finally:
        print("   " + adb("shell", "locksettings", "clear", "--old", "1234").strip())
    for line in log()[lines:]:
        print("   app    " + line[:400], flush=True)


def main():
    for work in (proxy, fixture.serve):
        threading.Thread(target=work, daemon=True).start()
    print(f"API {adb('shell', 'getprop', 'ro.build.version.sdk').strip()}, Play services {(re.search(r'versionName=(.*)', adb('shell', 'dumpsys', 'package', 'com.google.android.gms')) or [0, 'none'])[1]}")
    print(adb("install", "-t", "-r", sys.argv[1]).strip())
    print("permissions " + " ".join(sorted(set(re.findall(r"android\.permission\.USE_\w+", adb("shell", "dumpsys", "package", APP))))))
    adb("logcat", "-c")
    for port in ("tcp:18080", "tcp:18081"):
        adb("reverse", port, port)
    try:
        for step in ("passkeyMake", "passkeyGet", "google", "restoreGet", "restoreMakeCloud", "restoreMake", "restoreGet"):
            ask(step)
        agent()
        unlock()
        ask("restoreClear")
        ask("restoreGet")
    finally:
        adb("reverse", "--remove-all")
        adb("uninstall", APP)
        adb("shell", "rm", "/data/local/tmp/sp6.xml")


if __name__ == "__main__":
    main()
