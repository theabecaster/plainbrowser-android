#!/usr/bin/env python3
"""Who the spike's app talks to: started and never used, first use, killed and left alone, started again (docs/plan/01, F3.1).

    ANDROID_SERIAL=emulator-<port> spikes/google/driver/traffic.py <app.apk> [step,step...] [force]     force: Android runs the jobs that wait, at once
    ANDROID_SERIAL=emulator-<port> spikes/google/driver/traffic.py <app.apk> alone [step,step...]    each feature in an installation of its own
    ANDROID_SERIAL=emulator-<port> spikes/google/driver/traffic.py <app.apk> sizes <short step>,<long step>

Runs beside the emulator that scripts/avd-set.sh --run has started. The app sends its own requests through the proxy here, which sees host, time and size and
opens nothing. What Android fetches for it, the app lists itself. Its count of all bytes says whether something went another way.
"""
import os
import re
import select
import socket
import subprocess
import sys
import threading
import time

APP = "com.plainbrowser.spike.google"
ADB = [os.environ["ANDROID_HOME"] + "/platform-tools/adb", "-s", os.environ["ANDROID_SERIAL"]]
if not os.environ["ANDROID_SERIAL"].startswith("emulator-"):
    sys.exit("refused: this is no emulator")
USES = "probe,init,language,qr,text,prompt,summary,translate,downloads"
START = time.monotonic()
seen = []


def adb(*words):
    return subprocess.run([*ADB, *words], capture_output=True, text=True, stdin=subprocess.DEVNULL, timeout=60).stdout.replace("\r", "")


def carry(client):
    """One connection: CONNECT to a host, or a plain request, which is refused and written down."""
    with client:
        head = b""
        while b"\r\n\r\n" not in head:
            part = client.recv(4096)
            if not part:
                return
            head += part
        verb, target = head.split(b" ")[:2]
        row = {"at": time.monotonic() - START, "host": target.decode(), "up": 0, "down": 0, "verb": verb.decode()}
        seen.append(row)
        if verb != b"CONNECT":
            client.sendall(b"HTTP/1.1 502 no\r\ncontent-length: 0\r\n\r\n")
            return
        host, port = target.decode().rsplit(":", 1)
        try:
            server = socket.create_connection((host, int(port)), 15)
        except OSError as error:
            row["failed"] = str(error)
            client.sendall(b"HTTP/1.1 502 no\r\n\r\n")
            return
        with server:
            client.sendall(b"HTTP/1.1 200 ok\r\n\r\n")
            while True:
                for ready in select.select([client, server], [], [], 120)[0] or [None]:
                    data = ready.recv(65536) if ready else b""
                    if not data:
                        return
                    (server if ready is client else client).sendall(data)
                    row["up" if ready is client else "down"] += len(data)


def proxy():
    door = socket.create_server(("127.0.0.1", 18080))
    while True:
        threading.Thread(target=carry, args=(door.accept()[0],), daemon=True).start()


def log():
    return [line.split("SP6     : ")[-1] for line in adb("logcat", "-d", "-v", "time", "-s", "SP6:I").splitlines() if "at=" in line]


def pid():
    return adb("shell", "pidof", APP).strip() or "none"


def phase(name, seconds, begin=None, done=None, after=15):
    """Begins, waits, then says what was asked and what the app wrote since."""
    first, lines = len(seen), len(log())
    print(f"\n== {name}")
    begin and begin()
    end = time.monotonic() + seconds
    while time.monotonic() < end and not (done and any(done in line for line in log()[lines:])):
        time.sleep(1)
    if done:
        time.sleep(after)      # what follows a use
    for line in log()[lines:]:
        print("   app    " + line[:260])
    for row in seen[first:]:
        print(f"   net    {row['at']:.1f}s {row['verb']} {row['host']} up {row['up']} down {row['down']} {row.get('failed', '')}")
    if len(seen) == first:
        print("   net    nothing")
    print(f"   process {pid()}", flush=True)


def jobs():
    text = adb("shell", "dumpsys", "jobscheduler", APP)
    for line in text.splitlines():
        if re.search(r"JOB #|Minimum latency|Earliest run|Required constraints|run time: earliest", line):
            print("   job    " + line.strip()[:200])


def force():
    for job in re.findall(r"JOB #u\w+/(-?\d+)", adb("shell", "dumpsys", "jobscheduler", APP)):
        print("   job    " + " ".join(adb("shell", "cmd", "jobscheduler", "run", "-f", APP, job).split()))


def start(*steps):
    adb("shell", "am", "start", "-W", "-n", f"{APP}/.RunActivity", *(["--es", "do", ",".join(steps)] if steps else []))


def alone(apk, features):
    for feature in features:
        print(f"\n#### {feature}: {adb('install', '-t', '-r', apk).split()[-1]}")
        adb("logcat", "-c")
        try:
            phase("used once", 40, lambda: start("probe", "init", *([] if feature == "none" else [feature])), " idle", 8)
            jobs()
            start("die")
            phase("started again, not used", 8, start)
            jobs()
            start("die")
            phase("its process ended, and Android runs its jobs", 8, force)
            jobs()
        finally:
            adb("uninstall", APP)


def sizes(apk, short, long):
    """Whether the report grows with what was read: three short and three long uses in turn, each with a report of its own."""
    print(adb("install", "-t", "-r", apk).split()[-1])
    adb("logcat", "-c")
    try:
        phase("made ready", 60, lambda: start("probe", "init", short), " idle", 2)      # a model that has to come is there after this
        start("die")
        phase("the reports of that", 10, force)
        for step in (short, long) * 3:
            start("die")
            phase(step, 40, lambda: start("init", step), " idle", 1)
            jobs()
            start("die")
            phase("its report", 8, force)
    finally:
        adb("uninstall", APP)


def main():
    apk, uses = sys.argv[1], (sys.argv[2] if len(sys.argv) > 2 and sys.argv[2] != "force" else USES)
    threading.Thread(target=proxy, daemon=True).start()
    print(f"API {adb('shell', 'getprop', 'ro.build.version.sdk').strip()}, Play services {(re.search(r'versionName=(.*)', adb('shell', 'dumpsys', 'package', 'com.google.android.gms')) or [0, 'none'])[1]}")
    print(adb("install", "-t", "-r", apk).strip())
    adb("reverse", "tcp:18080", "tcp:18080")
    if uses == "sizes":
        adb("uninstall", APP)
        return sizes(apk, *sys.argv[3].split(","))
    if uses == "alone":
        adb("uninstall", APP)
        return alone(apk, sys.argv[3].split(",") if len(sys.argv) > 3 else ("none", "language", "qr", "text", "translate"))
    adb("logcat", "-c")
    try:
        phase("started, no feature used", 30, start)
        jobs()
        phase("first use", 110, lambda: start(*uses.split(",")), " idle")
        jobs()
        for line in adb("logcat", "-d", "-s", "ComponentDiscovery", "AndroidRuntime:E").splitlines():
            print("   log    " + line[:300])
        if not any("probe.example" in row["host"] for row in seen):
            sys.exit("the app's requests do not come this way: nothing above counts")
        phase("its process ended, and nobody opens it", 45, lambda: start("die"))
        jobs()
        if "force" in sys.argv:
            phase("Android runs its jobs", 20, force)
            jobs()
        start("die")
        phase("started again, no feature used", 15, start)
    finally:
        adb("reverse", "--remove-all")
        adb("uninstall", APP)


if __name__ == "__main__":
    main()
