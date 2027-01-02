#!/usr/bin/env python3
"""Runs one job on the Linux test box, for the client on the Mac (docs/testing.md, "The Linux test box"). Only python3's own library.

    box.py <lane> <seconds>     stdin: one line of JSON {"command": ..., "kind": ..., "place": ...}, then a line now and then while the client lives

Up to four jobs run side by side, one or two of them on emulators, never two of one lane (scripts/linux/job.py sees to it). A job is one unit of systemd, so everything it starts ends with it: at its end, at the limit, and when the client is gone or silent. It sees no
home folder but ours, no variable of the box's desktop, and /tmp is its own. The last line says how it ended; without that line nothing is known, so it is no pass."""
import fcntl
import json
import os
import re
import selectors
import shutil
import subprocess
import sys
import time
import zipfile
import xml.etree.ElementTree as ElementTree
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]      # <root>/lanes/<lane>/tools/box.py
SILENT_S = 60                                    # the client says something every 2 s
LOW_GB = 10                                      # less than that free beside running jobs is said aloud
FULL_GB, FULL_LOAD, FULL_S = 12, 40, 60          # three emulator jobs are too many under this memory, or above this load for so many seconds
OLD_S = 1800                                     # no job is as old as this
# What a job may take: the box has other users, and a job ends before they do. The builds stay under 24 of its 32 cores.
SHARES = {
    "build": ({"MemoryMax": "16G", "CPUQuota": "800%", "CPUWeight": 30}, 7),
    "emulator": ({"MemoryMax": "30G", "CPUWeight": 60}, 8),
}
SYSTEMCTL = ["/usr/bin/systemctl", "--user"]


def quiet(*words):
    return subprocess.run([*SYSTEMCTL, *words], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True).stdout.strip()


def free_gb():
    lines = dict(line.split(":") for line in Path("/proc/meminfo").read_text().splitlines())
    return int(lines["MemAvailable"].split()[0]) / 1048576


class Full:
    """Looks whether three emulator jobs are too many."""
    since = None

    def says(self, free, load, now):
        """Why no third one is to begin any more, or None."""
        self.since = (now if self.since is None else self.since) if load > FULL_LOAD else None
        if free < FULL_GB:
            return f"{free:.0f} GB free on the box"
        return f"the load has been above {FULL_LOAD} for {FULL_S} s" if self.since is not None and now - self.since >= FULL_S else None


def say(text):
    print(f"linux-box: {text}", flush=True)


# Google's checksum of aapt2 for Linux, for a branch from before it stood in gradle/verification-metadata.xml.
AAPT2 = "aapt2-9.5.3-16666295-%s.jar"
AAPT2_LINUX = f"""         <artifact name="{AAPT2 % 'linux'}">
            <sha256 value="fa1014cb1431622d292ef55ba870e75882ea19987bec541698b912f446a2d08f" origin="Google's Maven, the .sha256 beside the file"/>
         </artifact>
"""


def add_checksum(source):
    file = source / "gradle/verification-metadata.xml"
    text = file.read_text(encoding="utf-8")
    mac = f'         <artifact name="{AAPT2 % "osx"}">\n'
    if AAPT2 % "linux" not in text and text.count(mac) == 1:
        file.write_text(text.replace(mac, AAPT2_LINUX + mac), encoding="utf-8")
        say("this branch does not know aapt2 for Linux yet: its checksum was added to gradle/verification-metadata.xml, nothing else")


def add_emulator_scripts(source, tools, place):
    """A branch from before the scripts knew this machine, or its third set, gets those that came along; the profiles stay its own."""
    if ("PLAIN_AVD_SET:" if place == 3 else "linux*") in (source / "scripts/lib/avd.zsh").read_text(encoding="utf-8"):
        return
    for name in ("avd-set.sh", "lib/avd.zsh", "lib/avd-guard.pl", "lib/avd-limit.pl"):
        shutil.copy(tools / name, source / "scripts" / name)
    say(f"this branch's emulator scripts do not know {'the third set' if place == 3 else 'this machine'}: scripts/avd-set.sh and scripts/lib/avd* were replaced by ours, nothing else")


def foreign_apps(source, paths):
    """The APKs among what came along that hold native code, but none for this processor. Android would translate it, and a green would prove little."""
    for path in paths:
        place = source / path
        for file in [place] if place.is_file() else sorted(place.rglob("*.apk")):
            if file.suffix != ".apk":
                continue
            with zipfile.ZipFile(file) as apk:
                kinds = {name.split("/")[1] for name in apk.namelist() if name.startswith("lib/") and name.count("/") == 2}
            if kinds and "x86_64" not in kinds:
                yield str(file.relative_to(source))


OURS = re.compile(r"at (\S*/)?com\.plainbrowser\.|Caused by: ")


def words_of(wrong):
    """What a failure in a report says: its message, and the first 12 lines of its stack that are ours or name a cause. An emulator's report has both in one text."""
    text = wrong.text or ""
    message = wrong.get("message") or re.split(r"\n\s*at ", text, maxsplit=1)[0]
    stack = [line.strip()[:300] for line in text.splitlines() if OURS.match(line.strip())]
    return "".join(f"\n    {line}" for line in message.strip()[:4000].splitlines() + stack[:12])


def count_cases(source, target):
    """The reports of tests in the tree, JUnit's of the JVM and of an emulator: their names for the client, and what they hold, said aloud."""
    reports, ran, skipped, failed = [], 0, 0, []
    for file in sorted(source.rglob("TEST-*.xml")):
        name = str(file.relative_to(source))
        if name.startswith("build/test/"):
            continue                             # comes back with its folder
        reports.append(name)
        try:
            cases = list(ElementTree.parse(file).getroot().iter("testcase"))
        except ElementTree.ParseError:
            failed.append(f"{file.name} cannot be read")
            continue
        for case in cases:
            kinds = {part.tag: part for part in case}
            ran += "skipped" not in kinds
            skipped += "skipped" in kinds
            wrong = kinds.get("failure", kinds.get("error"))
            if wrong is not None:
                failed.append(f"{case.get('classname', '').split('.')[-1]}/{case.get('name')}{words_of(wrong)}")
    target.write_text(json.dumps(reports), encoding="utf-8")
    if (source / "build/test/summary.txt").is_file():
        return                                   # run_tests.py has counted, and its second tries leave reports of one case
    if reports:
        say(f"CASES in {len(reports)} reports, some maybe from Gradle's cache: {ran - len(failed)} passed, {len(failed)} failed, {skipped} skipped" + "".join(f"\n  failed: {name}" for name in failed[:20]))
    else:
        say("CASES: no report of a test (TEST-*.xml) was left; if this job was to run tests with Gradle, none ran")


def main():
    lane, limit = sys.argv[1], int(sys.argv[2])
    here = ROOT / "lanes" / lane
    job = json.loads(sys.stdin.buffer.raw.readline())
    command, kind = job["command"], job["kind"]
    share, workers = SHARES[kind]
    place = int(job.get("place", 1))
    unit = f"plain-{lane}.service"               # a lane begins with "android-"
    lock = open(ROOT / f"run/{lane}.lock", "a")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        say("NOT RUN: another job of this lane runs")
        return 3
    quiet("reset-failed", unit)
    # What a job left whose client and connection both died. Another lane's folder may be in the making, so only an old one goes.
    for old in (ROOT / "lanes").iterdir():
        if old.name != lane and time.time() - old.stat().st_mtime > OLD_S:
            shutil.rmtree(old, ignore_errors=True)
    source = here / "src"
    add_checksum(source)
    only_mac = []
    if kind == "emulator":
        add_emulator_scripts(source, here / "tools", place)
        foreign = list(foreign_apps(source, job["with"]))
        for path in foreign:
            (source / path).unlink()
        if foreign:
            say(f"left out, for they hold no code for x86_64 (debug builds only here, others on a Mac): {', '.join(foreign)}")
        only_mac = [line.split("\t")[0] for line in next((here / "tools").rglob("mac-only.txt")).read_text(encoding="utf-8").splitlines() if line and line[0] != "#"]
    git = ["/usr/bin/git", "-c", "user.name=lane", "-c", "user.email=lane@localhost", "-c", "core.hooksPath=/dev/null"]
    for words in (["init", "-q", "-b", "lane"], ["add", "-Af"], ["commit", "-q", "-m", "the tested tree"]):
        subprocess.run([*git, *words], cwd=source, check=True, env={"PATH": "/usr/bin", "HOME": str(ROOT / "home")})
    # A home for each job: Kotlin finds a running compiler through it, and one of another job would end with that job.
    home = here / "home"
    home.mkdir()
    # But the same key of adb: an emulator's snapshot answers only to the key that it was made with.
    (home / ".android").symlink_to(ROOT / "home/.android")
    environment = {
        "HOME": home, "USER": os.environ.get("USER", "lane"), "SHELL": "/usr/bin/zsh", "LANG": "en_US.UTF-8", "LC_ALL": "en_US.UTF-8",
        "RUSTUP_HOME": ROOT / "rust/rustup", "CARGO_HOME": ROOT / "rust/cargo",
        "PATH": f"{ROOT}/jdk-17/bin:{ROOT}/rust/cargo/bin:{ROOT}/sdk/platform-tools:/usr/bin:/bin:/usr/bin/core_perl", "TMPDIR": "/tmp", "JAVA_HOME": ROOT / "jdk-17", "ANDROID_HOME": ROOT / "sdk",
        "ANDROID_USER_HOME": ROOT / "home/.android", "ANDROID_AVD_HOME": ROOT / "avd", "GRADLE_USER_HOME": ROOT / "gradle",
        # The locks of the emulator sets are for all jobs: each has a /tmp of its own, and would take the first set and stop what runs on it.
        "PLAIN_REMOTE_TMP": ROOT / "run",
        "PYTHONDONTWRITEBYTECODE": "1", "PLAIN_LINUX_KIND": kind, "PLAIN_LANE": lane, "PLAIN_TOOLS": here / "tools",
        # The caches are shared, a running Gradle is not.
        "GRADLE_OPTS": f"-Dorg.gradle.workers.max={workers} -Dorg.gradle.daemon.registry.base=/tmp/gradle-daemon",
        # An adb server for each of the emulator jobs, which looks for no emulator of anybody else; ours have ports that no other server looks at.
        "ANDROID_ADB_SERVER_PORT": str(5136 + place), "ADB_LOCAL_TRANSPORT_MAX_PORT": "5553", "ADB_MDNS_AUTO_CONNECT": "0",
        # The third takes that set alone, and the two others never do: a branch of theirs may not know it.
        **({"PLAIN_AVD_SET": "3"} if place == 3 else {}),
    }
    properties = {
        **share,
        "RuntimeMaxSec": limit, "KillMode": "control-group", "TimeoutStopSec": 15, "MemorySwapMax": 0, "TasksMax": 12000,
        "IOWeight": 50, "Nice": 5, "ProtectHome": "tmpfs", "BindPaths": ROOT,
        # In memory: the box's disk takes milliseconds for each fsync, and the tests of the stores ask for thousands.
        "TemporaryFileSystem": "/tmp:rw,size=16G,mode=1777", "WorkingDirectory": source,
        "LimitNOFILE": 65536, "LimitCORE": 0,
    }
    words = ["/usr/bin/systemd-run", "--user", "--wait", "--pipe", "--collect", "--quiet", f"--unit={unit}", "--service-type=exec"]
    words += [f"--property={name}={value}" for name, value in properties.items()]
    # From a file: systemd would replace what looks like a variable of its own in the words of a command.
    (here / "command.zsh").write_text(command + "\n", encoding="utf-8")
    began = time.monotonic()
    job = subprocess.Popen([*words, "/usr/bin/env", "-i", *(f"{name}={value}" for name, value in environment.items()), "/usr/bin/zsh", "-f", here / "command.zsh"], stdin=subprocess.DEVNULL)
    heard, gone, low = time.monotonic(), "", False
    full = Full() if place == 3 else None
    look = selectors.DefaultSelector()
    look.register(sys.stdin.buffer.raw, selectors.EVENT_READ)
    while job.poll() is None:
        if look.select(0.5):
            if not sys.stdin.buffer.raw.read(4096):
                gone = "its client is gone"
            heard = time.monotonic()
        if time.monotonic() - heard > SILENT_S:
            gone = f"no word from its client for {SILENT_S} s"
        if not low and free_gb() < LOW_GB:
            low = True
            say(f"LOW MEMORY: {free_gb():.0f} GB free on the box")
        why = full and full.says(free_gb(), os.getloadavg()[0], time.monotonic())
        if why:
            full = None
            say(f"TOO FULL FOR THREE: {why}")
        if gone:
            quiet("stop", unit)
            job.wait()
    took = time.monotonic() - began
    code = job.returncode if job.returncode >= 0 else 128 - job.returncode
    if gone:
        code = 143
        shutil.rmtree(here, ignore_errors=True)
    elif took >= limit:
        code = 124
        say(f"over {limit} s, ended")
    if not gone:
        count_cases(source, here / "reports.json")
    if only_mac:
        say(f"NOT COUNTED here, whatever was said above; only a Mac's result counts for: {', '.join(only_mac)}")
    say(f"END {lane} exit={code} after {took:.0f} s{': ' + gone if gone else ''}")
    return code


if __name__ == "__main__":
    try:
        sys.exit(main())
    except BrokenPipeError:
        sys.exit(143)
