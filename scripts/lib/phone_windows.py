#!/usr/bin/env python3
"""phone_windows.py <package>: reads `dumpsys window windows` and ends with 0 only when that app has the focus and no other app has a window on the
screen (scripts/lib/phone-state.zsh). What it cannot read counts as a stranger. It never names a stranger: the phone may be a person's own.

phone_windows.py --input <package> <words of `input`>...: prints the line for the phone's shell that does it only while that app has the focus."""
import re
import shlex
import sys

# The bars and the wallpaper, and the launcher behind the gesture bar.
SYSTEM = {"android", "com.android.systemui", "com.google.android.apps.nexuslauncher", "com.android.launcher3"}
# Windows of the system that show other apps: conversations, a small video, a notification that comes down.
FOREIGN = re.compile(r"bubble|pip|headsup|heads-up", re.I)


def fault(text, package):
    focus = re.search(r"mCurrentFocus=Window\{\S+ \S+ ([^\s}]+)", text)
    if not focus or not focus[1].startswith(package + "/"):
        return "the app is not on top"
    seen = False
    for block in re.split(r"\n(?=\s*Window #\d+ Window\{)", text)[1:]:
        name = re.match(r"\s*Window #\d+ Window\{\S+ \S+ (.*?)\}", block)
        if not re.search(r"\bisOnScreen=true", block) or re.search(r"\bisVisible=false", block):
            continue
        owner = re.search(r"\bpackage=(\S+)", block)
        if not name or not owner:
            return "a window on the screen cannot be read"
        if owner[1] == package:
            seen = True
        elif owner[1] not in SYSTEM or FOREIGN.search(name[1]):
            return "a window of something else is on the screen"
    return None if seen else "the app's own window is not on the screen"


def input_line(package, words):
    """The phone looks and touches in one line of its own shell: between a look from here and the touch another app could come to the front."""
    return (f"case \"$(dumpsys window displays | grep mCurrentFocus)\" in *' {package}/'*) input {shlex.join(words)} ;; "
            f"*) echo 'phone: {package} is not in front, nothing was tapped or typed' >&2; exit 9 ;; esac")


if __name__ == "__main__":
    if sys.argv[1] == "--input":
        print(input_line(sys.argv[2], sys.argv[3:]))
        sys.exit()
    found = fault(sys.stdin.read(), sys.argv[1])
    if found:
        print(f"phone: {found}", file=sys.stderr)
    sys.exit(1 if found else 0)
