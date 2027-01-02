"""scripts/lib/avd.zsh and scripts/avd-set.sh with a fake emulator, avdmanager and adb: names, ports, choosing a set, cleaning up.

No emulator runs. The queue's slot is a real lockf with the arguments the queue gives it, on lock files of the test's own.
"""
import os
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SET = ROOT / "scripts/avd-set.sh"
PHONE, PHONE35, FOLD = "plain-phone-37.2", "plain-phone-35", "plain-fold-37.2"
# Seconds. Only for something that never ends: the tests wait for events, and a busy Mac makes each of them many times slower.
LIMIT = 180

# Writes its arguments to a log. A start from the snapshot needs one, and puts the settings (the file "disk") back. Files named after a fault
# make it fail. "squatter" holds the pid of another program, which takes the port just as this one starts.
EMULATOR = r"""#!/bin/sh
echo "emulator $*" >>"$FAKE/log"
port=$4 avd="$ANDROID_AVD_HOME/$2.avd"; clean="$avd/snapshots/plain-clean"
case "$*" in
  *-force-snapshot-load*) [ -s "$clean/ram.bin" ] && [ ! -e "$FAKE/broken" ] || { echo "no snapshot"; exit 1; }
    [ -e "$FAKE/norestore" ] || cp "$clean/disk" "$avd/disk"
    echo load >>"$clean/snapshot.pb" ;;
  *-no-snapshot*) : >"$avd/disk" ;;
esac
case "$*" in *-lowram*) echo 3040528 ;; *) echo 4008508 ;; esac >"$FAKE/memory"
[ -e "$FAKE/dies" ] && { echo "it died"; exit 3; }
trap 'rm -f "$FAKE/pid-$port" "$FAKE/pid-$((port + 1))"; mv "$FAKE/up-$port" "$FAKE/down-$port"; exit 0' TERM
[ -e "$FAKE/deaf" ] && trap '' TERM
name=$2 pid=$$
[ -e "$FAKE/squatter" ] && name=Pixel_9 pid=$(cat "$FAKE/squatter")
echo $pid >"$FAKE/pid-$port"
[ -e "$FAKE/oneport" ] || echo $pid >"$FAKE/pid-$((port + 1))"
[ -e "$FAKE/yields" ] && { echo "the port is taken"; exit 1; }
[ -e "$FAKE/hangs" ] || echo "$name" >"$FAKE/up-$port"
while :; do sleep 0.05; done
"""
ADB = r"""#!/bin/sh
echo "adb $*" >>"$FAKE/log"
[ -z "$ADB_SERVER_SOCKET$ANDROID_ADB_SERVER_ADDRESS$ANDROID_ADB_SERVER_PORT" ] || touch "$FAKE/other-server"
[ "$1" = version ] && { echo "Android Debug Bridge version 1.0.41"; echo "Version 37.0.1"; exit 0; }
[ "$1" = start-server ] && { [ ! -e "$FAKE/noserver" ]; exit $?; }
[ "$1" = -s ] || { echo "adb $*" >>"$FAKE/no-serial"; exit 1; }
port=${2#emulator-}; shift 2
[ -e "$FAKE/up-$port" ] || exit 1
avd="$ANDROID_AVD_HOME/$(cat "$FAKE/up-$port").avd"; clean="$avd/snapshots/plain-clean"
settings() {
  case "$1" in
    put) echo "$2 $3=$4" >>"$avd/disk" ;;
    get) value=$(sed -n "s/^$2 $3=//p" "$avd/disk" | tail -1); echo "${value:-null}" ;;
  esac
}
case "$*" in
  "shell getprop sys.boot_completed") echo 1 ;;
  "shell cat /proc/meminfo") echo "MemTotal: $(cat "$FAKE/memory") kB" ;;
  "shell cat /proc/stat") echo tick >>"$FAKE/ticks"; echo "cpu 5 0 5 $(wc -l <"$FAKE/ticks") 0 0 0 0 0 0" ;;
  "shell dumpsys webviewupdate")
    [ -e "$FAKE/noweb" ] || echo "  Current WebView package (name, version): (com.google.android.webview, 149.0.1)" ;;
  "shell settings "*) shift; eval "$*"; [ ! -e "$FAKE/settings-fail" ]; exit $? ;;
  "emu avd name") printf '%s\r\nOK\r\n' "$(cat "$FAKE/up-$port")" ;;
  "emu avd snapshot save plain-clean")
    [ -e "$FAKE/nosave" ] && { echo "KO: no"; exit 0; }
    mkdir -p "$clean"
    for file in ram.bin textures.bin hardware.ini snapshot.pb; do echo x >"$clean/$file"; done
    cp "$avd/disk" "$clean/disk"
    [ -e "$FAKE/free-after" ] && cp "$FAKE/free-after" "$FAKE/free"
    [ -e "$FAKE/badstamp" ] && mkdir "$avd/plain-stamp"
    echo OK ;;
esac
"""
# Like the real one: it will not make what exists without --force, deletes what the .ini names, and says nothing when it could not ("keep").
MANAGER = r"""#!/bin/sh
echo "avdmanager $*" >>"$FAKE/log"
verb=$2; shift 3
while [ $# -gt 0 ]; do [ "$1" = -n ] && name=$2; [ "$1" = --force ] && force=1; shift; done
ini="$ANDROID_AVD_HOME/$name.ini"
if [ "$verb" = create ]; then
  [ -n "$force" ] || [ ! -e "$ini" ] || exit 1
  mkdir -p "$ANDROID_AVD_HOME/$name.avd"
  echo "path=$ANDROID_AVD_HOME/$name.avd" >"$ini"
  printf 'PlayStore.enabled=no\nhw.gpu.enabled=no\nhw.ramSize=2G\nhw.lcd.width=1080\n' >"$ANDROID_AVD_HOME/$name.avd/config.ini"
elif [ ! -e "$FAKE/keep" ]; then
  mkdir -p "$FAKE/deleted/$$"
  mv "$(sed -n 's/^path=//p' "$ini")" "$ini" "$FAKE/deleted/$$/"
fi
"""
# With the file "hang-<name>" a program hangs as one does in the kernel: no signal ends it, and it keeps its output open. Here a child does that.
HANG = r"""#!/bin/sh
if [ -e "$FAKE/hang-${0##*/}" ]; then
  trap '' TERM ALRM
  (trap '' TERM ALRM; while [ -e "$FAKE/hang-${0##*/}" ]; do sleep 0.1; done)
fi
"""
# A program that hangs gets one second and every other its whole limit: on a busy Mac the real ps alone may need longer than one.
PERL = r"""#!/bin/sh
if [ "${1##*/}" = avd-limit.pl ]; then
  for file in "$FAKE"/hang-*; do
    case " $* " in *" ${file##*/hang-} "*) limiter=$1; shift 2; exec /usr/bin/perl "$limiter" 1 "$@" ;; esac
  done
fi
exec /usr/bin/perl "$@"
"""
DF = HANG +'echo "Filesystem 1G-blocks Used Available"\necho "disk 228 100 $(cat "$FAKE/free")"\n'
STAT = HANG + 'exec /usr/bin/stat "$@"\n'
# Nothing may ask lsof: on a Mac with a hanging file it never answers, and each one stays until a restart (test Mac 2, 2026-12-27).
LSOF = '#!/bin/sh\ntouch "$FAKE/lsof-asked"\nwhile [ -e "$FAKE/lsof-asked" ]; do sleep 0.1; done\n'
# Who listens, as far as they still run, among lines that must not count: a connection to such a port, and a longer port that ends the same.
NETSTAT = HANG + r"""
[ -e "$FAKE/nonetstat" ] && { echo "netstat: broken" >&2; exit 1; }
line() { printf 'tcp4       0      0  %-22s %-22s %-11s   0   0  131072  131072  %18s  00100 00000006 0000000006a1f928 00000001 00000800  1  0 000000\n' "$@"; }
echo "Active Internet connections (including servers)"
echo "Proto Recv-Q Send-Q  Local Address          Foreign Address        (state)          rxbytes      txbytes  rhiwat  shiwat          process:pid    state  options"
for port in 5554 5555 5556 5557; do
  line "127.0.0.1.$port" 127.0.0.1.60000 ESTABLISHED adb:1
  line "*.1$port" "*.*" LISTEN launchd:1
  pid=$(cat "$FAKE/pid-$port" 2>/dev/null) && kill -0 "$pid" 2>/dev/null && line "127.0.0.1.$port" "*.*" LISTEN "qemu system-aarch:$pid"
  [ -e "$FAKE/listening" ] && line "*.$port" "*.*" LISTEN "other:$(cat "$FAKE/listening")"
done
exit 0
"""
# ps pads a short pid with blanks in front, and pids start again from small numbers: here every line has them.
# "early" holds how many more times a guard that is asked for shows as what it is between fork and exec: a copy of the script that starts it.
PS = HANG + r"""
[ ! -e "$FAKE/nops" ] || exit 1
said=$(/bin/ps "$@"); code=$?
case "$*$said" in *" -p "*avd-guard.pl*)
  left=$(cat "$FAKE/early" 2>/dev/null)
  if [ "${left:-0}" -gt 0 ]; then
    echo $((left - 1)) >"$FAKE/early"
    said=$(printf '%s\n' "$said" | sed -E 's#^( *[0-9]+ +[0-9]+ ).*avd-guard\.pl.*#\1/bin/zsh avd-set.sh --run#')
  fi ;;
esac
printf '%s\n' "$said" | sed 's/^/    /'
exit $code
"""


@unittest.skipUnless(sys.platform == "darwin", "the queue's lockf is a macOS tool")
class Avd(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(dir="/tmp")
        self.addCleanup(folder.cleanup)
        self.fake = Path(folder.name)
        self.sdk, self.avds, self.locks = self.fake / "sdk", self.fake / "avd", self.fake / "locks"
        self.locks.mkdir()
        self.avds.mkdir()
        files = {"sdk/emulator/emulator": EMULATOR, "sdk/platform-tools/adb": ADB, "bin/df": DF, "bin/lsof": LSOF, "bin/netstat": NETSTAT, "bin/stat": STAT, "bin/ps": PS,
                 "sdk/cmdline-tools/latest/bin/avdmanager": MANAGER}
        for path, text in files.items():
            file = self.fake / path
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text(text)
            file.chmod(0o755)
        self.image("37.2", 8)
        self.image("35", 9)
        (self.sdk / "emulator/source.properties").write_text("Pkg.Revision=37.3.10\nPkg.BuildId=1\n")
        (self.fake / "free").write_text("100")
        # Port 1: nobody answers there, so no adb server runs yet.
        self.env = {**os.environ, "PLAIN_AVD_ADB_PORT": "1", "FAKE": str(self.fake), "ANDROID_HOME": str(self.sdk), "ANDROID_AVD_HOME": str(self.avds),
                    "JAVA_HOME": "/x", "ZDOTDIR": str(self.fake), "PLAIN_REMOTE_TMP": str(self.locks), "PATH": f"{self.fake}/bin:{os.environ['PATH']}",
                    "PLAIN_AVD_SETTLE_STEP": "0", "PLAIN_AVD_COLD_LIMIT": str(LIMIT), "PLAIN_AVD_LOAD_LIMIT": str(LIMIT)}
        self.addCleanup(self.stop_all)
        self.addCleanup(lambda: self.assertFalse((self.fake / "lsof-asked").exists(), "something asked lsof"))

    def image(self, api, revision):
        folder = self.sdk / f"system-images/android-{api}/google_apis_playstore/arm64-v8a"
        folder.mkdir(parents=True, exist_ok=True)
        (folder / "source.properties").write_text(f"Pkg.Revision={revision}\n")

    def running(self):
        """(pid, name, port) of each fake emulator of this test, by the test's own folder in its command. It is a shell script: each program it
        starts has the script's own command until it has become that program, so a child of a fake emulator is none."""
        lines = subprocess.run(["ps", "-ww", "-Ao", "pid=,ppid=,command="], capture_output=True, text=True, errors="replace").stdout.splitlines()
        found = [words for words in (line.split() for line in lines) if words[3:4] == [f"{self.sdk}/emulator/emulator"]]
        pids = {words[0] for words in found}
        return [(int(words[0]), words[5], words[7]) for words in found if words[1] not in pids]

    def stop_all(self):
        for pid, _, _ in self.running():
            os.kill(pid, signal.SIGKILL)

    def none_runs(self):
        """For after a job's end: its guard holds the job's output open, so whoever read that to its end has waited for the guard too."""
        self.assertEqual(self.running(), [])

    def job(self, *args, slot="sim-1", **env):
        held = []
        for name in slot.split("+"):
            held += ["/usr/bin/lockf", "-s", "-t", "0", "-k", f"{self.locks}/plain-{name}.lock"]
        return subprocess.Popen([*held, "/bin/sh", "-c", '"$@"; exit $?', "inner", *map(str, args)], env={**self.env, **env},
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)

    def done(self, *args, code=0, **more):
        job = self.job(*args, **more)
        out, err = job.communicate(timeout=LIMIT)
        self.assertEqual(job.returncode, code, out + err)
        return out + err

    def lib(self, code, said="", **env):
        """What the code prints. It must say nothing else, or, where given, `said`."""
        done = subprocess.run(["zsh", "-f", "-c", f"source {ROOT}/scripts/lib/avd.zsh; {code}"], env={**self.env, **env}, capture_output=True,
                              text=True, timeout=LIMIT)
        self.assertIn(said, done.stderr)
        self.assertTrue(said or not done.stderr, done.stderr)
        return done.stdout.splitlines()

    def log(self, word=""):
        file = self.fake / "log"
        return [line for line in file.read_text().splitlines() if word in line] if file.exists() else []

    def made(self):
        return sorted(path.stem for path in self.avds.glob("*.ini"))

    def wait_for(self, path, maker):
        """Until the file is there. When the process that makes it has ended without it, that one's words say why."""
        end = time.time() + LIMIT
        while not path.exists():
            if maker.poll() is not None and not path.exists():
                self.fail(f"ended with {maker.returncode}: {maker.communicate() if maker.stdout else ''}")
            self.assertLess(time.time(), end, path)
            time.sleep(0.02)

    def long_job(self, slot="sim-1"):
        """A job whose command lasts until its file is removed (`let_end`), once its emulator is up, and the pid of its avd-set.sh."""
        up = self.fake / f"job-{slot}"
        up.unlink(missing_ok=True)
        job = self.job(SET, "--run", "phone:37.2", "sh", "-c",
                       'echo $PPID >"$1.part"; mv "$1.part" "$1"; while [ -e "$1" ]; do sleep 0.05; done', "x", up, slot=slot)
        self.wait_for(up, job)
        return job, int(up.read_text())

    def let_end(self, job, slot="sim-1"):
        (self.fake / f"job-{slot}").unlink()
        return job.communicate(timeout=LIMIT)

    def test_names_and_ports(self):
        self.assertEqual(self.lib("avd_name phone 37.2 1; avd_name phone 35 2; avd_port 1; avd_port 2; avd_set_of plain-phone-35-2; "
                                  "avd_set_of plain-phone-37.2; avd_set_of plain-phone-37.2-3"), [PHONE, PHONE35 + "-2", "5554", "5556", "2", "1", "3"])

    def test_only_our_names_are_ours(self):
        ours = [PHONE, PHONE35, "plain-tablet-small-37.2-2", "plain-phone-37.2-3"]
        others = ["Pixel_9", "plain-", "plain-phone", "plain-phone-37.2-4", "xplain-phone-35", "plain-phone-35/../x", "plain-* 35"]
        code = "; ".join(f"avd_is_ours '{name}' && print -r -- '{name}'" for name in ours + others)
        self.assertEqual(self.lib(code), ours)

    def test_every_profile_has_a_whole_row(self):
        text = (ROOT / "scripts/lib/avd-profiles.tsv").read_text()
        rows = {line.split("\t")[0]: line.split("\t") for line in text.splitlines() if not line.startswith("#")}
        for row in rows.values():
            with self.subTest(row[0]):
                self.assertEqual(len(row), 7)
                self.assertIn(row[4], ("gesture", "buttons"))
                self.assertTrue(row[6] == "-" or set(row[6].split(",")) <= set(row[5].split(",")))
                self.assertEqual(self.lib(f"avd_is_ours plain-{row[0]}-{row[5].split(',')[0]} && print yes"), ["yes"])
        self.assertEqual(self.lib("avd_standing"), ["phone 37.2", "phone 35", "fold 37.2"])
        self.assertEqual(rows["slow"][1:4], [rows["phone"][1], "4", "3072"])

    def test_make_leaves_a_clean_set_and_a_second_run_makes_nothing(self):
        self.done(SET, "--make")
        self.assertEqual(self.made(), sorted([PHONE, PHONE35, FOLD]))
        self.none_runs()
        config = (self.avds / f"{PHONE}.avd/config.ini").read_text().splitlines()
        self.assertIn("hw.ramSize=4096", config)
        self.assertIn("hw.lcd.width=1080", config)
        self.assertNotIn("hw.ramSize=2G", config)
        self.assertIn("webview=com.google.android.webview 149.0.1", (self.avds / f"{PHONE}.avd/plain-stamp").read_text())
        self.assertEqual(self.done(SET, "--make").count("is clean"), 3)
        self.assertEqual(len(self.log("create avd")), 3)
        self.assertEqual(self.done(SET, "--list").count(" clean "), 3)

    def test_the_three_button_bar_is_part_of_the_small_profile(self):
        self.done(SET, "--make", "small", "37.2")
        self.assertEqual(len(self.log("navbar.threebutton")), 1)

    def test_less_than_4_gb_needs_a_flag_and_the_memory_is_checked(self):
        self.done(SET, "--run", "slow:37.2", "true")
        self.assertEqual([" -lowram" in start for start in self.log("emulator -avd")], [True, True])
        program = self.sdk / "emulator/emulator"
        program.write_text(EMULATOR.replace("*-lowram*", "*-other*"))
        self.done(SET, "--remove", "all")
        self.assertIn("it has 3914 MB of memory, not 3072", self.done(SET, "--make", "slow", "37.2", code=1))
        self.assertEqual(self.made(), [])
        self.done(SET, "--make", "phone", "37.2")
        self.assertNotIn("-lowram", self.log("emulator -avd")[-1])

    def test_a_job_loads_the_clean_snapshot_and_never_saves(self):
        out = self.done(SET, "--run", "phone:37.2", "sh", "-c", "echo serial $ANDROID_SERIAL; exit 7", code=7)
        self.assertIn("serial emulator-5554", out)
        self.none_runs()
        cold, warm = self.log("emulator -avd")
        self.assertIn(f"-avd {PHONE} -port 5554 ", warm)
        self.assertIn(" -snapshot plain-clean -force-snapshot-load -no-snapshot-save", warm)
        # A snapshot is only valid for the flags it was saved with.
        self.assertEqual(cold.replace(" -no-snapshot", ""), warm.split(" -snapshot")[0])
        self.assertIn(" clean ", self.done(SET, "--list"))
        self.assertFalse((self.fake / "no-serial").exists(), "an adb call without a serial")
        self.assertEqual(self.log("kill-server"), [])

    def test_two_jobs_use_two_sets(self):
        jobs = [self.long_job(), self.long_job(slot="sim-2")]
        self.assertEqual({(name, port) for _, name, port in self.running()}, {(PHONE, "5554"), (PHONE + "-2", "5556")})
        for (job, _), slot in zip(jobs, ("sim-1", "sim-2")):
            self.let_end(job, slot)
            self.assertEqual(job.returncode, 0)
        self.none_runs()
        self.assertEqual(self.made(), [PHONE, PHONE + "-2"])

    def test_one_job_with_both_slots_starts_two(self):
        out = self.done(SET, "--run", "phone:37.2,phone:37.2", "sh", "-c", "echo $PLAIN_AVD_SERIALS", slot="sim-1+sim-2")
        self.assertIn("emulator-5554 emulator-5556", out)
        self.none_runs()
        self.assertEqual(self.made(), [PHONE, PHONE + "-2"])
        self.assertIn("need 2 slots", self.done(SET, "--run", "phone:37.2,fold:37.2", "true", code=1))

    def test_a_guard_that_is_not_yet_itself_has_not_ended(self):
        """On a busy Mac ps can come between the guard's fork and its exec. Taken for an end, that failed the job or left it waiting for good."""
        self.done(SET, "--make", "phone", "37.2")
        for looks in (1, 2):
            with self.subTest(looks):
                (self.fake / "early").write_text(str(looks))
                self.done(SET, "--run", "phone:37.2", "true")
                self.assertEqual((self.fake / "early").read_text().strip(), "0")
                self.none_runs()
        self.assertEqual(len(self.log("create avd")), 1)

    def test_this_macs_slots(self):
        for slot, serial in (("local", "emulator-5554"), ("local-2", "emulator-5556")):
            self.assertIn(serial, self.done(SET, "--run", "phone:37.2", "sh", "-c", "echo $ANDROID_SERIAL", slot=slot))

    def test_outside_the_queue_and_in_a_build_job_nothing_starts(self):
        done = subprocess.run([SET, "--run", "phone:37.2", "true"], env=self.env, capture_output=True, text=True)
        self.assertEqual(done.returncode, 1)
        self.assertIn("only in a job of the shared queue", done.stderr)
        # The queue writes the pid of its own shell, a parent of the job.
        out = self.done("/bin/sh", "-c", 'echo "$$ now" >"$1"; "$2" --run phone:37.2 true; exit $?', "x",
                        self.locks / "plain-sim-1.lock.build", SET, code=1)
        self.assertIn("build job", out)
        self.assertEqual(self.log("emulator -avd"), [])

    def test_a_job_that_is_stopped_or_killed_leaves_no_emulator(self):
        for sign, code in ((signal.SIGTERM, 143), (signal.SIGINT, 130), (signal.SIGKILL, 137)):
            with self.subTest(sign.name):
                job, pid = self.long_job()
                os.kill(pid, sign)
                self.assertEqual(job.wait(LIMIT), code)
                if sign == signal.SIGKILL:      # nobody was there to stop the command
                    (self.fake / "job-sim-1").unlink()
                job.communicate(timeout=LIMIT)      # the command and the guard have ended
                self.none_runs()
                (self.fake / "job-sim-1").unlink(missing_ok=True)
                self.assertIn(" clean ", self.done(SET, "--list"))

    def test_a_job_whose_shell_or_slot_is_gone_ends_with_its_command_and_its_emulator(self):
        """The queue's lockf, or the shell that called avd-set.sh, is killed and nobody tells avd-set.sh. It must not run on beside the slot's next job."""
        def parent(pid):
            return int(subprocess.run(["/bin/ps", "-o", "ppid=", "-p", str(pid)], capture_output=True, text=True).stdout)
        for name in ("shell", "slot"):
            with self.subTest(name):
                job, pid = self.long_job()
                shell = parent(pid)
                os.kill(shell if name == "shell" else parent(shell), signal.SIGKILL)
                job.wait(30)                                # lockf is this test's child: until then it is a zombie, which still has its pid
                out, err = job.communicate(timeout=30)      # its output ends when the command and the guard have ended
                self.assertIn("the job that asked for this is gone", err)
                self.none_runs()
                (self.fake / "job-sim-1").unlink(missing_ok=True)

    def test_an_emulator_that_ignores_term_is_killed(self):
        self.done(SET, "--make", "phone", "37.2")
        (self.fake / "deaf").touch()
        self.done(SET, "--run", "phone:37.2", "true", PLAIN_AVD_KILL_AFTER="1")
        self.assertEqual(self.running(), [])

    def orphan(self, name, port):
        child = subprocess.Popen([self.sdk / "emulator/emulator", "-avd", name, "-port", port, "-x"], env=self.env)
        self.addCleanup(child.wait)
        self.addCleanup(child.kill)
        self.wait_for(self.fake / f"up-{port}", child)
        return child

    def test_the_next_job_stops_what_was_left_and_nothing_else(self):
        self.done(SET, "--make", "phone", "37.2")
        left = self.orphan(PHONE, "5554")
        others = [self.orphan("Pixel_9", "5560"), self.orphan(PHONE + "-2", "5556")]
        self.assertIn("still runs after its job", self.done(SET, "--run", "phone:37.2", "true"))
        self.assertIsNotNone(left.poll())
        for other in others:
            self.assertIsNone(other.poll())

    def test_a_running_emulator_without_our_mark_is_never_stopped(self):
        for name in (PHONE35, "plain-other-35"):
            with self.subTest(name):
                other = self.orphan(name, "5554")
                self.assertIn("nothing was touched", self.done(SET, "--run", "phone:37.2", "true", code=1))
                self.assertIsNone(other.poll())
                # The same one, when it takes the port only after the check.
                for port in ("5554", "5555"):
                    (self.fake / f"pid-{port}").unlink()
                (self.fake / "squatter").write_text(str(other.pid))
                self.assertIn("not ours", self.done(SET, "--run", "phone:37.2", "true", code=1))
                self.assertIsNone(other.poll())
                self.assertEqual([pid for pid, _, _ in self.running()], [other.pid])
                (self.fake / "squatter").unlink()
                other.kill()
                other.wait()
                (self.fake / "up-5554").unlink(missing_ok=True)

    def test_a_port_someone_else_uses_is_left_alone(self):
        self.done(SET, "--make", "phone", "37.2")
        (self.fake / "listening").write_text("4242\n")
        starts = len(self.log("emulator -avd"))
        self.assertIn("nothing was touched", self.done(SET, "--run", "phone:37.2", "true", code=1))
        self.assertEqual(len(self.log("emulator -avd")), starts)
        # That is no fault of the emulator: it is not made again.
        self.assertEqual(len(self.log("create avd")), 1)
        self.assertEqual(self.made(), [PHONE])

    def test_it_is_made_again_when_something_changed(self):
        self.done(SET, "--make", "phone", "37.2")
        folder = self.avds / f"{PHONE}.avd"
        changes = {
            "a new image": (lambda: self.image("37.2", 10), "outdated"),
            "a new emulator": (lambda: (self.sdk / "emulator/source.properties").write_text("Pkg.Revision=38\n"), "outdated"),
            "another config": (lambda: (folder / "config.ini").write_text("hw.ramSize=1\n"), "changed"),
            "a changed snapshot": (lambda: (folder / "snapshots/plain-clean/ram.bin").write_text("other"), "changed"),
            "killed while it was made": (lambda: (folder / "plain-stamp").unlink(), "unfinished"),
        }
        for number, (name, (change, state)) in enumerate(changes.items(), start=1):
            with self.subTest(name):
                change()
                self.assertIn(f" {state} ", self.done(SET, "--list"))
                self.done(SET, "--run", "phone:37.2", "true")
                self.assertEqual((len(self.log("delete avd")), len(self.log("create avd"))), (number, number + 1))
                self.assertIn(" clean ", self.done(SET, "--list"))

    def test_a_snapshot_that_does_not_load_is_made_again_once(self):
        self.done(SET, "--make", "phone", "37.2")
        (self.fake / "broken").touch()
        self.assertIn("making it again", self.done(SET, "--run", "phone:37.2", "true", code=1))
        self.assertEqual(len(self.log("create avd")), 2)
        self.none_runs()

    def test_a_failed_make_leaves_nothing(self):
        for fault, said in (("dies", "it died"), ("nosave", "KO: no"), ("hangs", "was not up after 1 s")):
            with self.subTest(fault):
                (self.fake / fault).touch()
                self.assertIn(said, self.done(SET, "--make", "phone", "37.2", code=1,
                                              PLAIN_AVD_COLD_LIMIT="1" if fault == "hangs" else str(LIMIT)))
                (self.fake / fault).unlink()
                self.none_runs()
                self.assertEqual(self.made(), [])

    def test_no_emulator_is_made_that_would_leave_less_than_24_gb(self):
        (self.fake / "free").write_text("28")
        self.assertIn("Not made", self.done(SET, "--make", "phone", "37.2", code=1))
        self.assertEqual(self.log("create avd"), [])
        (self.fake / "free").write_text("29")
        self.done(SET, "--make", "phone", "37.2")
        # One that is out of date stays when there is no room for the new one.
        self.image("37.2", 10)
        (self.fake / "free").write_text("28")
        self.assertIn("Not made", self.done(SET, "--make", "phone", "37.2", code=1))
        self.assertEqual(self.made(), [PHONE])

    def test_remove_deletes_ours_only_and_not_a_set_in_use(self):
        self.done(SET, "--make", "phone", "37.2")
        (self.avds / "Pixel_9.ini").touch()
        self.assertIn("not touched", self.done(SET, "--remove", "Pixel_9", code=1))
        job, _ = self.long_job()
        self.assertIn("in use", self.done(SET, "--remove", "all", code=1, slot="sim-2"))
        self.let_end(job)
        self.done(SET, "--remove", "all")
        self.assertEqual(self.made(), ["Pixel_9"])

    def test_an_emulator_that_is_not_marked_as_ours_is_never_touched(self):
        self.done(SET, "--make", "phone", "37.2")
        folder, ini = self.avds / f"{PHONE}.avd", self.avds / f"{PHONE}.ini"
        mark, home = (folder / "plain-owner").read_text(), self.fake / "elsewhere"
        text = ini.read_text()

        def no_mark():
            (folder / "plain-owner").unlink()

        def ini_names_another_folder():
            (folder / "plain-owner").write_text(mark)
            home.mkdir()
            (home / "plain-owner").write_text(mark)
            ini.write_text(f"path={home}\n")

        def folder_is_a_link():
            ini.write_text(text)
            home.rename(self.fake / "old")
            folder.rename(home)
            folder.symlink_to(home)

        for change in (no_mark, ini_names_another_folder, folder_is_a_link):
            with self.subTest(change.__name__):
                change()
                self.assertIn(" foreign ", self.done(SET, "--list"))
                for command in (("--remove", PHONE), ("--make", "phone", "37.2"), ("--run", "phone:37.2", "true")):
                    self.assertIn("not touched", self.done(SET, *command, code=1))
                self.assertEqual((len(self.log("delete avd")), len(self.log("create avd")), len(self.log("emulator -avd"))), (0, 1, 1))

    def test_a_port_that_is_taken_after_the_check(self):
        other = subprocess.Popen(["sleep", "60"])
        self.addCleanup(other.wait)
        self.addCleanup(other.kill)
        (self.fake / "squatter").write_text(str(other.pid))
        self.assertIn("not ours", self.done(SET, "--make", "phone", "37.2", code=1))
        self.assertEqual(self.log("-s emulator-"), [], "the other emulator was spoken to")
        self.assertIsNone(other.poll())
        self.none_runs()
        self.assertEqual(self.made(), [])
        # An emulator that gives up because of the other one is not made again: it is as good as before.
        (self.fake / "squatter").rename(self.fake / "later")
        self.done(SET, "--make", "phone", "37.2")
        (self.fake / "later").rename(self.fake / "squatter")
        (self.fake / "yields").touch()
        self.assertIn("not ours", self.done(SET, "--run", "phone:37.2", "true", code=1))
        self.assertEqual(len(self.log("create avd")), 2)
        self.assertIn(" clean ", self.done(SET, "--list"))

    def test_an_adb_server_of_another_version_is_left_alone(self):
        server = socket.create_server(("127.0.0.1", 0))
        self.addCleanup(server.close)
        self.env["PLAIN_AVD_ADB_PORT"] = str(server.getsockname()[1])

        def answer():
            while True:
                try:
                    client, _ = server.accept()
                except OSError:
                    return
                with client:
                    client.recv(100)
                    client.sendall(b"OKAY0004" + version)
        version = b"0029"
        threading.Thread(target=answer, daemon=True).start()
        self.done(SET, "--make", "phone", "37.2")
        version = b"0020"
        calls = len(self.log("adb "))
        self.assertIn("version 32", self.done(SET, "--run", "phone:37.2", "true", code=1))
        self.assertEqual([line for line in self.log("adb ")[calls:] if line != "adb version"], [])
        self.assertEqual(len(self.log("emulator -avd")), 1)

    def test_an_adb_server_that_does_not_start_is_a_failure(self):
        (self.fake / "noserver").touch()
        self.assertIn("adb server", self.done(SET, "--make", "phone", "37.2", code=1))
        self.assertEqual(self.log("emulator -avd"), [])

    def test_a_pid_that_now_belongs_to_another_process_gets_no_signal(self):
        left = self.orphan(PHONE, "5554")
        line = self.lib("avd_running")[0]
        self.assertTrue(line.startswith(f"{left.pid} {PHONE} 5554 "), line)
        self.lib(f"_avd_signal TERM '{line[:-4]}1999'")
        time.sleep(0.3)
        self.assertIsNone(left.poll())
        self.lib(f"_avd_signal TERM '{line}'")
        left.wait(LIMIT)
        other = subprocess.Popen(["sleep", "60"])
        self.addCleanup(other.wait)
        self.addCleanup(other.kill)
        self.lib(f"AVD_GUARDS[1]={other.pid}; avd_stop 1; print ${{#AVD_GUARDS}}", said="ended before")
        self.assertIsNone(other.poll())

    def test_logs_and_locks_are_in_a_folder_only_we_can_write(self):
        victim = self.fake / "victim"
        victim.write_text("mine")
        (self.locks / "plain-avdset-1.log").symlink_to(victim)
        self.done(SET, "--make", "phone", "37.2")
        self.assertEqual(victim.read_text(), "mine")
        folder = self.locks / "plain-avd"
        self.assertEqual(folder.stat().st_mode & 0o777, 0o700)
        folder.chmod(0o777)
        self.assertIn("not a folder of ours", self.done(SET, "--run", "phone:37.2", "true", code=1))
        folder.chmod(0o700)
        folder.rename(self.fake / "moved")
        folder.symlink_to(self.fake / "moved")
        self.assertIn("not a folder of ours", self.done(SET, "--run", "phone:37.2", "true", code=1))

    def test_the_folder_of_the_emulators_is_one_and_known(self):
        for home in ("", "home"):
            self.assertEqual(self.lib("avd_tools || print no", "absolute", ANDROID_AVD_HOME="", HOME=home), ["no"])
        self.assertEqual(self.lib("avd_tools && printenv ANDROID_AVD_HOME", ANDROID_AVD_HOME="", HOME=str(self.avds)),
                         [f"{self.avds.resolve()}/.android/avd"])
        self.assertEqual(self.lib("avd_make phone 37.2 1 || print no", "claim the set"), ["no"])
        self.assertEqual(self.log("create avd"), [])

    def test_a_guard_that_is_killed_leaves_no_emulator_and_fails_the_job(self):
        job, _ = self.long_job()
        os.kill(self.guard(), signal.SIGKILL)
        out, err = self.let_end(job)
        self.assertEqual(self.running(), [])
        self.assertEqual(job.returncode, 1, out + err)
        self.assertIn("ended before", err)

    def guard(self):
        lines = subprocess.run(["ps", "-ww", "-Ao", "pid=,command="], capture_output=True, text=True, errors="replace").stdout.splitlines()
        guards = [int(line.split()[0]) for line in lines if "avd-guard.pl" in line.split(" -avd ")[0] and str(self.fake) in line]
        self.assertEqual(len(guards), 1)
        return guards[0]

    def test_a_process_whose_words_are_no_utf8_hides_nothing(self):
        """Any program of the Mac may have a byte in its command line that is no UTF-8, or the text of an escape, which an `echo` would make one."""
        for words in (b"read x; : \xe6\x97", b"read x; : \\xe6\\x97"):
            odd = subprocess.Popen([b"/bin/sh", b"-c", words], stdin=subprocess.PIPE)
            self.addCleanup(odd.communicate)
        self.env["LC_ALL"] = "en_US.UTF-8"
        job, _ = self.long_job()
        self.assertEqual([name for _, name, _ in self.running()], [PHONE])
        self.guard()
        _, err = self.let_end(job)
        self.assertEqual(job.returncode, 0, err)
        self.none_runs()

    def test_a_ps_that_fails_is_not_taken_for_an_end(self):
        job, _ = self.long_job()
        os.kill(self.guard(), signal.SIGKILL)
        (self.fake / "nops").touch()
        out, err = self.let_end(job)
        self.assertEqual(job.returncode, 1, out + err)
        self.assertIn("ps does not say what runs", err)
        self.assertIn("not known to have ended", err)
        self.assertEqual(len(self.running()), 1)
        self.assertEqual(self.lib("avd_running || print failed", "ps does not say"), ["failed"])
        (self.fake / "nops").unlink()
        self.assertIn("still runs after its job", self.done(SET, "--run", "phone:37.2", "true"))
        self.none_runs()

    def test_an_emulator_that_ends_just_before_the_command_fails_the_job(self):
        self.done(SET, "--make", "phone", "37.2")
        end = "import os; os.kill(int(open(os.environ['FAKE'] + '/pid-5554').read()), 9)"
        self.assertIn("ended before", self.done(SET, "--run", "phone:37.2", sys.executable, "-S", "-c", end, code=1))
        # The guard says so with a code of its own, also when the emulator ended well.
        guard = [str(ROOT / "scripts/lib/avd-guard.pl"), str(os.getpid()), str(self.fake / "guard.log"), "1"]
        self.assertEqual(subprocess.run(["perl", *guard, "true"]).returncode, 70)

    def test_the_settings_count_only_when_adb_succeeds(self):
        self.done(SET, "--make", "phone", "37.2")
        (self.fake / "settings-fail").touch()
        said = self.done(SET, "--run", "phone:37.2", "true", code=1)
        self.assertIn("not in its clean state", said)
        self.assertIn("could not leave the setting", said)

    def test_both_ports_must_be_seen_to_be_ours(self):
        (self.fake / "nonetstat").touch()
        self.assertIn("netstat does not say", self.done(SET, "--make", "phone", "37.2", code=1))
        self.assertEqual(self.log("emulator -avd"), [])
        (self.fake / "nonetstat").unlink()
        (self.fake / "oneport").touch()
        self.assertIn("was not up", self.done(SET, "--make", "phone", "37.2", code=1, PLAIN_AVD_COLD_LIMIT="2"))
        self.assertEqual(self.log("-s emulator-"), [])

    # macOS shows some programs no connections at all: netstat then ends with 0 and says nothing. Seen with Homebrew's Python 3.15 on a test Mac, and not
    # with Apple's, 12 of 12 calls each (2026-12-28). avd.zsh misses the header then and refuses with a sentence.
    def test_the_real_netstat_names_the_listener(self):
        if subprocess.run(["netstat", "-anv", "-p", "tcp"], capture_output=True).stdout == b"":
            self.skipTest("macOS shows this Python no connections; run it with /usr/bin/python3")
        with socket.create_server(("127.0.0.1", 0)) as server:
            port = server.getsockname()[1]
            self.assertEqual(self.lib(f"_avd_listeners {port}; print $reply", PATH=os.environ["PATH"]), [str(os.getpid())])
        self.assertEqual(self.lib(f"_avd_listeners {port} && print none $reply", PATH=os.environ["PATH"]), ["none"])

    def hang(self, name):
        file = self.fake / f"hang-{name}"
        file.touch()
        self.addCleanup(file.unlink, missing_ok=True)
        return file

    def test_a_question_that_the_system_never_answers_ends_the_job_with_a_sentence(self):
        self.done(SET, "--make", "phone", "37.2")
        perl = self.fake / "bin/perl"
        perl.write_text(PERL)
        perl.chmod(0o755)
        for name, asked in (("netstat", "netstat -anv -p tcp"), ("ps", "ps -ww -o ppid="), ("df", "df -g"), ("stat", "stat -f")):
            with self.subTest(name):
                file, began = self.hang(name), time.time()
                try:
                    said = self.done(SET, "--run", "phone:37.2", "true", code=1, PLAIN_AVD_ASK_LIMIT=str(LIMIT))
                finally:
                    file.unlink()
                self.assertIn(f'"{asked}', said)
                self.assertIn("did not answer in 1 s", said)
                self.assertLess(time.time() - began, LIMIT / 2)
                self.none_runs()
        self.assertEqual(len(self.log("create avd")), 1)
        self.done(SET, "--run", "phone:37.2", "true")

    def test_a_system_that_stops_answering_beside_a_running_emulator_does_not_hold_the_job(self):
        job, _ = self.long_job()
        file = self.hang("ps")
        _, err = self.let_end(job)
        self.assertEqual(job.returncode, 1, err)
        self.assertIn("not known to have ended", err)
        file.unlink()

    def test_a_command_with_a_time_limit(self):
        limit = ["perl", str(ROOT / "scripts/lib/avd-limit.pl")]
        ask = lambda *words, **more: subprocess.run([*limit, *words], capture_output=True, text=True, timeout=LIMIT, **more)
        done = ask("60", "sh", "-c", "cat; echo no >&2; exit 7", input="yes")
        self.assertEqual((done.returncode, done.stdout, done.stderr), (7, "yes", "no\n"))
        self.assertEqual(len(ask("60", "perl", "-e", "print 'x' x 3000000").stdout), 3000000)
        self.assertEqual(ask("60", "sh", "-c", "kill -9 $$").returncode, 128 + 9)
        self.assertEqual(ask("60", "/no/such").returncode, 127)
        # A server that it leaves behind, as adb does, keeps its output open.
        began = time.time()
        self.assertEqual(ask("60", "sh", "-c", "sleep 40 & echo up").stdout, "up\n")
        self.assertLess(time.time() - began, 30)

    def test_a_lock_says_who_holds_it_and_is_free_again_after_a_kill(self):
        job, pid = self.long_job()
        file = self.locks / "plain-avd/1.lock"
        self.assertEqual(file.read_text().split(), [str(pid)])
        self.assertEqual(self.lib("_avd_lock 1 0 || print no", f"emulator set 1 is in use by process {pid}"), ["no"])
        free = ["/usr/bin/lockf", "-s", "-t", "0", "-k", str(file), "true"]
        self.assertNotEqual(subprocess.run(free).returncode, 0)
        os.kill(pid, signal.SIGKILL)
        self.let_end(job)
        self.assertEqual(subprocess.run(free).returncode, 0)
        self.done(SET, "--run", "phone:37.2", "true")

    def test_every_call_goes_to_the_adb_server_that_was_asked(self):
        self.done(SET, "--run", "phone:37.2", "sh", "-c", '"$ANDROID_HOME/platform-tools/adb" version',
                  ADB_SERVER_SOCKET="tcp:9", ANDROID_ADB_SERVER_ADDRESS="1.2.3.4", ANDROID_ADB_SERVER_PORT="9")
        self.assertFalse((self.fake / "other-server").exists())

    def test_the_log_is_a_new_file_and_never_a_link(self):
        victim, folder = self.fake / "victim", self.locks / "plain-avd"
        victim.write_text("mine")
        folder.mkdir(mode=0o700)
        (folder / "1.log").symlink_to(victim)
        self.done(SET, "--make", "phone", "37.2")
        self.assertEqual(victim.read_text(), "mine")
        self.assertFalse((folder / "1.log").is_symlink())
        self.assertTrue((folder / "1.log").is_file())

    def test_what_a_job_did_is_gone_at_the_next_start(self):
        adb = '"$ANDROID_HOME/platform-tools/adb" -s $ANDROID_SERIAL shell settings'
        self.done(SET, "--run", "phone:37.2", "sh", "-c", f"{adb} put system font_scale 2; {adb} get system font_scale; exit 5", code=5)
        self.assertIn("null", self.done(SET, "--run", "phone:37.2", "sh", "-c", f"{adb} get system font_scale"))
        self.assertEqual(len(self.log("create avd")), 1)

    def test_a_start_that_did_not_restore_the_snapshot_is_noticed(self):
        self.done(SET, "--run", "phone:37.2", "true")
        (self.fake / "norestore").touch()
        self.assertIn("not in its clean state", self.done(SET, "--run", "phone:37.2", "true"))
        self.assertEqual(len(self.log("create avd")), 2)

    def test_a_delete_that_deletes_nothing_is_a_failure(self):
        self.done(SET, "--make", "phone", "37.2")
        (self.fake / "keep").touch()
        self.assertIn("still there", self.done(SET, "--remove", PHONE, code=1))
        (self.avds / f"{PHONE}.avd/plain-stamp").unlink()
        self.assertIn("still there", self.done(SET, "--make", "phone", "37.2", code=1))
        self.assertEqual(len(self.log("create avd")), 1)

    def test_an_emulator_without_a_whole_stamp_is_not_made(self):
        for fault, said in (("badstamp", "stamp"), ("noweb", "web view")):
            with self.subTest(fault):
                (self.fake / fault).touch()
                self.assertIn(said, self.done(SET, "--make", "phone", "37.2", code=1))
                (self.fake / fault).unlink()
                self.assertEqual(self.made(), [])

    def test_the_free_space_is_checked_after_making_and_before_each_start(self):
        (self.fake / "free").write_text("40")
        (self.fake / "free-after").write_text("24")
        self.assertIn("deleting it", self.done(SET, "--make", "phone", "37.2", code=1))
        self.assertEqual(self.made(), [])
        (self.fake / "free").write_text("40")
        (self.fake / "keep").touch()
        self.assertIn("still there", self.done(SET, "--make", "phone", "37.2", code=1))
        (self.fake / "keep").unlink()
        (self.fake / "free-after").unlink()
        (self.fake / "free").write_text("40")
        self.done(SET, "--make", "phone", "37.2")
        starts = len(self.log("emulator -avd"))
        # One that is there needs room for the job alone.
        (self.fake / "free").write_text("25")
        self.done(SET, "--run", "phone:37.2", "true")
        (self.fake / "free").write_text("24")
        self.assertIn("24 GB must stay free", self.done(SET, "--run", "phone:37.2", "true", code=1))
        self.assertEqual(len(self.log("emulator -avd")), starts + 1)
        self.assertEqual(self.made(), [PHONE])

    def test_an_unknown_profile_or_level_is_refused(self):
        self.assertIn("no profile", self.done(SET, "--make", "watch", "37.2", code=1))
        self.assertIn("no API level", self.done(SET, "--make", "fold", "35", code=1))
        self.assertEqual(self.log(), [])


def load_tests(loader, tests, _):
    """All cases side by side: each has its own folder, and most of their time is waiting."""
    class Together(unittest.TestSuite):
        def run(self, result, debug=False):
            def one(case):
                own = unittest.TestResult()
                case.run(own)
                return case, own
            with ThreadPoolExecutor(6) as pool:
                for case, own in pool.map(one, [case for group in tests for case in group]):
                    result.startTest(case)
                    result.failures += own.failures
                    result.errors += own.errors
                    result.skipped += own.skipped
                    result.stopTest(case)
            return result
    return Together()


if __name__ == "__main__":
    unittest.main()
