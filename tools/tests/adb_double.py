#!/usr/bin/env python3
"""A phone that is a file: stands in for adb in test_perf.py. ADB_DOUBLE names the file. It knows the commands the speed runs use and no other: an unknown
one is written down and fails, so that a new one gets its answer here first. What Macrobenchmark leaves on a phone, it leaves here too."""
import hashlib
import json
import os
import re
import sys
import time
from pathlib import Path

FILE = Path(os.environ.get("ADB_DOUBLE", "no phone"))
# Seconds that the phone was up when a run began, and the tick (100 a second) at which something of that run starts.
UP, STARTED = 500, 50900
HANG = lambda: time.sleep(60)  # noqa: E731  test_perf.py puts its own in its place
JOB_GONE = "unknown(1000/jid27873780)\nCould not find job 27873780 in package android / user 0"

LOGCAT = """12-28 21:00:00.000  1000  1200 I ActivityManager: Start proc 4001:com.plainbrowser.benchmark/u0a300 for added application
12-28 21:00:01.000  4001  4010 I TestRunner: started: sections(com.plainbrowser.benchmark.ReaderProofs)
12-28 21:00:02.000  4001  4010 D MacrobenchScope: Starting activity
12-28 21:00:03.000  6001  6001 I perfetto: Timeout waiting for all data sources to start
12-28 21:00:04.000  7001  7001 I SomebodysApp: a word of somebody's
"""


def save(phone):
    FILE.with_suffix(".new").write_text(json.dumps(phone))
    FILE.with_suffix(".new").replace(FILE)


def instrument(phone, command):
    does = phone["does"]
    tests = re.search(r"-e class '([^']*)'", command)[1].split(",")
    package = re.search(r"(\S+)/androidx\.test\.runner\.AndroidJUnitRunner", command)[1]
    if package not in phone["packages"]:
        return "INSTRUMENTATION_FAILED"
    phone["tmp"] += [name for name in ("shellWrapper.sh", "trace_processor_shell", "temporaryScript_12.sh_stderr", *does.get("litter", [])) if name not in phone["tmp"]]
    phone["trace"] = True
    phone["props"]["perf.drop_caches"] = "3"
    phone["helpers"] = {**phone["helpers"], "901": ["shell", "perfetto --background-wait -c - -o /data/misc/perfetto-traces/trace_output.pb --txt", "/system/bin/perfetto", STARTED],
                        "902": ["shell", "trace_processor_shell -D --http-port 9001", "/data/local/tmp/trace_processor_shell (deleted)", STARTED],
                        **does.get("somebody starts", {})}
    if does.get("disables"):
        phone["job"] = JOB_GONE
    if does.get("hangs"):
        print("INSTRUMENTATION_STATUS: test=half", flush=True)
        save(phone)
        HANG()
    phone["props"]["perf.drop_caches"] = does.get("drop", "0")
    phone["helpers"] = {pid: entry for pid, entry in phone["helpers"].items() if pid not in ("901", "902")}
    phone["runs"] += 1
    if phone["runs"] == does.get("web view changes after"):
        phone["web"] = "2.0"
    if phone["runs"] in does.get("fails", []):
        return "FAILURES!!!\nTests run: 1,  Failures: 1"
    entries = []
    for test in tests:
        name, method = test.rsplit(".", 1)[-1].split("#")
        said = phone["results"][method]
        if isinstance(said, list):
            said = said.pop(0)
        entries.append({"name": method, "className": test.split("#")[0], "metrics": {k: {"runs": v} for k, v in said.items() if k != "frameOverrunMs"},
                        "sampledMetrics": {"frameOverrunMs": {"runs": said["frameOverrunMs"]}} if "frameOverrunMs" in said else {}})
    phone["file"] = json.dumps({"benchmarks": entries})
    return f"Time: 1\n\nOK ({len(tests)} test{'s' if len(tests) > 1 else ''})"


def shell(phone, command):
    """What the phone says, or None for a command it does not know."""
    if found := re.fullmatch(r"getprop (\S+)", command):
        return phone["props"].get(found[1], "")
    if found := re.fullmatch(r"setprop (\S+) (\S+)", command):
        phone["props"][found[1]] = found[2]
        return ""
    if found := re.fullmatch(r"kill ([\d ]+)", command):
        slow = phone["does"].get("slow to end")
        if slow and "killed" not in phone:
            phone["killed"] = time.time()
            return ""
        if phone["does"].pop("one more recording", False):
            phone["helpers"]["905"] = phone["helpers"]["901"]
        if not phone["does"].get("deaf"):
            phone["helpers"] = {pid: entry for pid, entry in phone["helpers"].items() if pid not in found[1].split()}
        return ""
    if found := re.fullmatch(r"for p in ([\d ]+); do echo .* /proc/\$p/exe\)\"; done", command):
        rows = [(pid, [*phone["helpers"][pid], "", 100][2:4]) for pid in found[1].split() if pid in phone["helpers"]]
        return "\n".join(f"{pid} {start} {exe}" for pid, (exe, start) in rows)
    if found := re.fullmatch(r"rm -f (.+)", command):
        if phone["does"].pop("a late recording", False):
            phone["helpers"]["905"] = ["shell", "perfetto --background-wait -c - -o /data/misc/perfetto-traces/trace_output.pb --txt", "/system/bin/perfetto", STARTED]
        if phone["does"].get("keeps files"):
            return ""
        for path in found[1].split():
            phone["tmp"] = [name for name in phone["tmp"] if path != f"/data/local/tmp/{name}"]
            phone["trace"] = phone["trace"] and path != "/data/misc/perfetto-traces/trace_output.pb"
        return ""
    if re.fullmatch(r"cat /sdcard/Android/media/(\S+)/\1-benchmarkData\.json", command):
        return phone["file"]
    if found := re.fullmatch(r"pm path (\S+)", command):
        return f"package:/data/app/{found[1]}/base.apk" if found[1] in phone["packages"] else ""
    if found := re.fullmatch(r"sha256sum /data/app/(\S+)/base\.apk", command):
        return f"{phone['apks'].get(found[1], 'a' * 64)}  /data/app/{found[1]}/base.apk"
    if command == "date +%s":
        return "1798510000"
    if re.fullmatch(r"ls -lR /sdcard/Android/media/\S+ 2>/dev/null", command):
        return "half.perfetto-trace" if "com.plainbrowser.benchmark" in phone["packages"] else ""
    if command == "ls -l /data/misc/perfetto-traces/trace_output.pb 2>/dev/null":
        return "trace_output.pb" if phone["trace"] else ""
    if command.startswith("am instrument -w -r "):
        return instrument(phone, command)
    if re.fullmatch(r"am force-stop \S+", command):
        return ""
    if command == "cmd package bg-dexopt-job --enable":
        if not phone["does"].get("stays disabled"):
            phone["job"] = "waiting"
        return "Background dexopt job enabled"
    return {
        "pm list packages": "\n".join(f"package:{name}" for name in phone["packages"]),
        "cmd jobscheduler get-job-state android 27873780": phone["job"],
        "ps -A -w -o PID,USER,ARGS": "\n".join(["  PID USER ARGS", *(f"{pid} {user} {words}" for pid, (user, words, *_) in phone["helpers"].items())]),
        "cat /proc/uptime": f"{UP}.25 1000.00",
        "ls -A /data/local/tmp": "\n".join(phone["tmp"]),
        "[ -e /data/misc/perfetto-traces/trace_output.pb ] && echo there || echo absent": "there" if phone["trace"] else "absent",
        "dumpsys webviewupdate": f"  Current WebView package (name, version): (com.google.android.webview, {phone['web']})",
        "dumpsys power": f"  mWakefulness={phone['wakefulness']}",
        "dumpsys window": "  KeyguardShowing=false",
        "dumpsys activity activities": "",
    }.get(command)


def main(words):
    phone = json.loads(FILE.read_text())
    if words[:1] == ["-s"]:
        words = words[2:]
    command = " ".join(words[1:])
    phone["log"].append(" ".join(words))
    if phone.get("gone") or any(silent in command for silent in phone["does"].get("silent", []) if words[0] == "shell"):
        save(phone)
        print("error: no answer" if phone.get("gone") else "")
        return 1
    if "killed" in phone and time.time() - phone["killed"] > phone["does"]["slow to end"]:
        phone["helpers"] = {pid: entry for pid, entry in phone["helpers"].items() if pid not in ("901", "902")}
    if "coming" in phone and command.startswith("ls -A"):
        phone["packages"].append(phone.pop("coming"))
    code, said = 0, ""
    if words[0] == "shell":
        said = shell(phone, command)
        if said is None:
            phone["unknown"].append(command)
            code, said = 1, "inaccessible or not found"
    elif words[:1] == ["logcat"] and words[1:-1] == ["-d", "-v", "threadtime", "-T"]:
        said = LOGCAT
    elif words[0] == "pull" and re.fullmatch(r"/sdcard/Android/media/\S+", words[1]) and "com.plainbrowser.benchmark" in phone["packages"]:
        Path(words[2]).mkdir()
        (Path(words[2]) / "half.perfetto-trace").write_text("a trace")
    elif words[0] == "install":
        package = Path(words[-1]).read_text().split()[0]
        if package in phone["packages"]:
            code, said = 1, "INSTALL_FAILED"
        else:
            phone["apks"][package] = hashlib.sha256(Path(words[-1]).read_bytes()).hexdigest()
            if phone["does"].pop("hangs at the install", False):
                try:
                    HANG()
                except SystemExit:
                    # The phone goes on with it without adb.
                    save({**phone, "coming": package})
                    raise
            phone["packages"].append(package)
    elif words[0] == "uninstall":
        if not phone["does"].get("keeps apps"):
            phone["packages"].remove(words[1])
    else:
        phone["unknown"].append(" ".join(words))
        code = 1
    save(phone)
    print(said)
    return code


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
