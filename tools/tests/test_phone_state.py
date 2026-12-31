"""scripts/lib/phone-state.zsh and phone_windows.py against a phone made of files."""
import os
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
import phone_person  # noqa: E402
import phone_windows  # noqa: E402

APP = "com.plainbrowser.app.dev"


def window(number, name, package, on="true", visible="true"):
    return f"  Window #{number} Window{{a1b2c3 u0 {name}}}:\n    mOwnerUid=10001 package={package} appop=NONE\n    isOnScreen={on}\n    isVisible={visible}\n"


BARS = window(0, "StatusBar", "com.android.systemui") + window(1, "NavigationBar0", "com.android.systemui")
OURS = window(2, f"{APP}/com.plainbrowser.app.TokensActivity", APP)
FOCUS = f"  mCurrentFocus=Window{{a1b2c3 u0 {APP}/com.plainbrowser.app.TokensActivity}}\n"


class Windows(unittest.TestCase):
    def test_our_app_alone(self):
        self.assertIsNone(phone_windows.fault("WINDOWS\n" + BARS + OURS + window(3, "com.chat/.Main", "com.chat", on="false") + FOCUS, APP))
        self.assertIsNone(phone_windows.fault("WINDOWS\n" + BARS + OURS + window(3, "com.chat/.Main", "com.chat", visible="false") + FOCUS, APP))

    def test_anything_else_stops_the_run(self):
        for text in (
            BARS + OURS,                                                                          # no focus said
            BARS + OURS + FOCUS.replace(APP, "com.chat"),
            BARS + OURS + FOCUS.replace(APP + "/", APP + ".other/"),
            BARS + OURS + "  mCurrentFocus=Window{a1 u0 NotificationShade}\n",
            BARS + OURS + window(3, "a call", "com.phone") + FOCUS,
            BARS + OURS + window(3, "Bubbles!", "com.android.systemui") + FOCUS,
            BARS + OURS + window(3, "PipMenuView", "com.android.systemui") + FOCUS,
            BARS + OURS + "  Window #3 Window{a u0 x}:\n    isOnScreen=true\n" + FOCUS,
            BARS + FOCUS, "", ):
            self.assertIsNotNone(phone_windows.fault("WINDOWS\n" + text, APP), text)
        self.assertNotIn("chat", phone_windows.fault("W\n" + BARS + OURS + window(3, "com.chat/.Main", "com.chat") + FOCUS, APP))


class Person(unittest.TestCase):
    """The phone is a person's while Plain Preview is in front, and for three minutes after. A process that is only kept in memory is nobody."""
    NOW = "2026-12-29 15:15:00"
    HOME = "      topResumedActivity=ActivityRecord{1 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity t2}\n"

    def said(self, *events, now=NOW, top=HOME, package=phone_person.PREVIEW):
        return f"{now}\n" + "".join(f'    time="2026-12-29 {time}" type=ACTIVITY_{kind} package={package} class=x\n' for time, kind in events) + top

    def test_nobody(self):
        self.assertIsNone(phone_person.taken(self.said()))
        self.assertIsNone(phone_person.taken(self.said(("15:10:00", "RESUMED"), ("15:11:59", "PAUSED"), ("15:14:59", "STOPPED"))))
        self.assertIsNone(phone_person.taken(self.said(("15:14:00", "RESUMED"), package=APP)), "Plain Dev is another app")

    def test_somebody(self):
        self.assertIsNotNone(phone_person.taken(self.said(("15:12:01", "RESUMED"), ("15:12:01", "PAUSED"))))
        self.assertIsNotNone(phone_person.taken(self.said(("15:01:00", "RESUMED"), ("15:14:50", "PAUSED"))), "used for long, and just left")
        self.assertIsNotNone(phone_person.taken(self.said(top=self.HOME.replace("com.google.android.apps.nexuslauncher", phone_person.PREVIEW))))

    def test_what_cannot_be_read_is_somebody(self):
        for text in ("", self.said(now="no date"), self.said(top=""), self.said(("25:61:00", "RESUMED"))):
            self.assertIsNotNone(phone_person.taken(text), text)

    def test_since_a_visit_began(self):
        visit = self.said(("15:12:30", "PAUSED"), ("15:14:00", "RESUMED"), ("15:14:05", "PAUSED"), now="2026-12-29 15:30:00")
        self.assertIsNone(phone_person.taken(visit), "it is free again")
        self.assertIsNotNone(phone_person.taken(visit, since="2026-12-29 15:13:00"), "but it was taken in the middle")
        self.assertIsNone(phone_person.taken(visit, since="2026-12-29 15:14:06"))


class Install(unittest.TestCase):
    """A file is installed only under the id by which its script takes it away again."""
    def test_only_the_app_that_is_named(self):
        with tempfile.TemporaryDirectory() as folder:
            for version in ("9.0.0", "36.0.0"):
                tool = Path(folder) / "build-tools" / version / "aapt2"
                tool.parent.mkdir(parents=True)
                tool.write_text(f"#!/bin/sh\n[ {version} = 36.0.0 ] && echo com.plain.parts.test\n")
                tool.chmod(0o755)
            def install(name):
                return subprocess.run(["zsh", "-fc", f"adb() {{ print said $* >&2 }}; source {ROOT}/scripts/lib/phone-state.zsh; phone_install parts.apk {name}"],
                                      env={**os.environ, "ANDROID_HOME": folder}, capture_output=True, text=True)
            right, wrong = install("com.plain.parts.test"), install("com.plain.part.s.test")
            self.assertEqual((right.returncode, right.stderr), (0, "said install -t parts.apk\n"))
            self.assertEqual(wrong.returncode, 1)
            self.assertNotIn("said", wrong.stderr)


# A phone: settings are files, and it writes down what it was told.
PHONE = r'''
on() {
  local all="$*"
  print -r -- "$all" >>$FAKE/said
  case $all in
    "settings get "*) cat "$FAKE/$3.$4" 2>/dev/null || print null ;;
    "settings put "*) [[ -e $FAKE/stuck && $4 == font_scale ]] || print -r -- "${5//\'/}" >"$FAKE/$3.$4" ;;
    "settings delete "*) rm -f "$FAKE/$3.$4" ;;
    "cmd uimode night") print "Night mode: $(cat $FAKE/night)" ;;
    "cmd uimode night "*) print -r -- "$4" >$FAKE/night; print -r -- "of $4" >$FAKE/secure.ui_night_mode; print 79 >$FAKE/secure.dark_theme_custom_start_time; [[ $4 == yes || $4 == no ]] && print -r -- "$4" >$FAKE/dark ;;
    "dumpsys window -a") print "  Animation settings: disabled=false animator=$(cat $FAKE/held 2>/dev/null || print 1.0)" ;;
    "am get-config") [[ $(cat $FAKE/dark) == yes ]] && print "config: en-port-night-420dpi" || print "config: en-port-notnight-420dpi" ;;
  esac
  return 0
}
source $ROOT/scripts/lib/phone-state.zsh
'''


class State(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.fake = Path(folder.name)
        self.now(night="auto", dark="yes", **{"secure.contrast_level": "0.33", "secure.ui_night_mode": "of auto", "secure.dark_theme_custom_start_time": "79", "global.stay_on_while_plugged_in": "0"})

    def now(self, **files):
        for name, value in files.items():
            (self.fake / name).write_text(value + "\n")

    def settings(self):
        return {file.name: file.read_text() for file in self.fake.iterdir() if file.name not in ("said", "kept", "stuck")}

    def zsh(self, script):
        env = {**os.environ, "FAKE": str(self.fake), "ROOT": str(ROOT), "PHONE_STATE": str(self.fake / "kept"), "ANDROID_SERIAL": "emulator-1", "ZDOTDIR": "/x"}
        return subprocess.run(["zsh", "-c", "set -uo pipefail\n" + PHONE + script], env=env, capture_output=True, text=True, timeout=30)

    CHANGE = """on cmd uimode night no; on settings put secure contrast_level 1.0; on settings put system font_scale 2.0
on settings put global stay_on_while_plugged_in 2; phone_quiet
"""

    def test_everything_comes_back_the_schedule_and_what_was_never_set_too(self):
        before = self.settings()
        done = self.zsh("phone_read && " + self.CHANGE + "phone_restore")
        self.assertEqual((done.returncode, self.settings()), (0, before), done.stderr)
        self.assertFalse((self.fake / "kept").exists())
        self.assertIn("command exit", (self.fake / "said").read_text())

    def test_a_night_mode_that_was_never_chosen(self):
        self.now(night="yes")
        for row in ("ui_night_mode", "dark_theme_custom_start_time"):
            (self.fake / f"secure.{row}").unlink()
        before = self.settings()
        self.assertEqual(self.zsh("phone_read && " + self.CHANGE + "phone_restore").returncode, 0)
        self.assertEqual(self.settings(), before)

    def test_it_comes_back_after_a_failure_and_a_signal(self):
        for end in ("exit 3", "kill -TERM $$; sleep 5"):
            before = self.settings()
            self.zsh("trap phone_restore EXIT; trap 'exit 143' TERM; phone_read\n" + self.CHANGE + end)
            self.assertEqual(self.settings(), before, end)

    def test_a_later_run_can_put_it_back(self):
        before = self.settings()
        self.zsh("phone_read\n" + self.CHANGE)
        self.assertNotEqual(self.settings(), before)
        self.assertEqual(self.zsh('phone_load "$PHONE_STATE" && phone_restore').returncode, 0)
        self.assertEqual(self.settings(), before)

    def test_what_does_not_come_back_is_said(self):
        self.now(**{"system.font_scale": "1.15"})
        done = self.zsh("phone_read\n" + self.CHANGE + "touch $FAKE/stuck\nphone_restore")
        self.assertEqual(done.returncode, 1)
        self.assertIn("NOT PUT BACK: system font_scale", done.stderr)
        self.assertTrue((self.fake / "kept").exists())

    def test_a_value_that_holds_without_its_row_is_said(self):
        done = self.zsh("phone_read\nprint 0.0 >$FAKE/held\nphone_restore")
        self.assertEqual(done.returncode, 1)
        self.assertIn("NOT PUT BACK, whatever its rows say:\n< motion Animation settings: disabled=false animator=1.0\n> motion Animation settings: disabled=false animator=0.0\n", done.stderr)

    def test_a_phone_that_does_not_answer_is_not_changed(self):
        self.now(night="something new")
        self.assertEqual(self.zsh("phone_read").returncode, 1)
        self.assertNotIn("put", (self.fake / "said").read_text())


class Touches(unittest.TestCase):
    """A script taps and types into Plain or into nothing: on a person's phone another app may come to the front at any moment."""

    def ask(self, focus, *words):
        """What `input` on the phone was told, and how the call ended."""
        with tempfile.TemporaryDirectory() as folder:
            tools = Path(folder)
            (tools / "dumpsys").write_text(f"#!/bin/sh\n[ \"$*\" = 'window displays' ] && printf '%s\\n' 'x' '{focus}' 'mFocusedApp=y'\n")
            (tools / "input").write_text(f"#!/bin/sh\nprintf '%s|' \"$@\" >>{tools}/told\n")
            for tool in ("dumpsys", "input"):
                (tools / tool).chmod(0o755)
            script = 'on() { sh -c "$*" }\nsource $ROOT/scripts/lib/phone-state.zsh\nphone_input "$@"'
            done = subprocess.run(["zsh", "-c", script, "zsh", *words], env={**os.environ, "ROOT": str(ROOT), "PATH": f"{tools}:{os.environ['PATH']}"}, capture_output=True, text=True, timeout=30)
            told = tools / "told"
            return done, told.read_text() if told.exists() else None

    def test_it_reaches_the_app_in_front(self):
        done, told = self.ask(FOCUS.strip(), APP, "tap", "160", "380")
        self.assertEqual((done.returncode, told), (0, "tap|160|380|"), done.stderr)
        self.assertEqual(self.ask(FOCUS.strip(), APP, "text", "http://a.example/?b=1&c='$HOME'")[1], "text|http://a.example/?b=1&c='$HOME'|")

    def test_it_reaches_nothing_else(self):
        for focus in ("mCurrentFocus=Window{a1 u0 com.weather/com.weather.Main}", f"mCurrentFocus=Window{{a1 u0 {APP}.preview/com.plainbrowser.app.BrowserActivity}}",
                      "mCurrentFocus=Window{a1 u0 NotificationShade}", "mCurrentFocus=null", ""):
            done, told = self.ask(focus, APP, "tap", "160", "380")
            self.assertNotEqual(done.returncode, 0, focus)
            self.assertIsNone(told, focus)
            self.assertIn("nothing was tapped or typed", done.stderr)
            self.assertNotIn("weather", done.stderr)

    def test_no_script_goes_round_it(self):
        # What wakes an emulator reaches no app, and a line that asks for an emulator reaches no person's phone.
        plain = re.compile(r"""\b(?:on|shell)["',( ]+(?:["'])?input\b(?!["', ]+keyevent["', ]+WAKEUP)""")
        for file in sorted([*ROOT.glob("scripts/*.sh"), *ROOT.glob("scripts/*.py"), *ROOT.glob("scripts/lib/*")]):
            if file.is_file() and file.name != "phone-state.zsh":
                for number, line in enumerate(file.read_text().splitlines(), 1):
                    if line.startswith("[[ $ANDROID_SERIAL == emulator-* ]] && "):
                        continue
                    self.assertIsNone(plain.search(line), f"{file.name}:{number} sends a touch without phone_input or Phone.input")


if __name__ == "__main__":
    unittest.main()
