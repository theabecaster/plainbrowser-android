#!/usr/bin/env python3
"""Whether the device of ANDROID_SERIAL can open a page of Plain (docs/plan/02, 2.2). Below the floor Plain opens none, and a run that needs one would only wait
for it in vain. Every script that opens a page asks this before it installs anything.

  scripts/lib/web_floor.py     exit 0: it can. Exit 2: it cannot, and why
"""
import os
import re
import subprocess
import sys

FLOOR = 147


def reason(said):
    """[said]: what `dumpsys webviewupdate` answers. None when a page can be opened."""
    found = re.search(r"Current WebView package.*?: \(([^,]+), ((\d+)\.[\d.]+)\)", said)
    if not found:
        return "the device does not say which WebView it has"
    return None if int(found[3]) >= FLOOR else f"the device has WebView {found[2]}, and Plain opens a page from {FLOOR} on"


def main():
    asked = subprocess.run([os.environ["ANDROID_HOME"] + "/platform-tools/adb", "shell", "dumpsys webviewupdate"], stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=60)
    why = reason(asked.stdout)
    if why:
        print(f"refused: {why}", file=sys.stderr)
    return 2 if why else 0


if __name__ == "__main__":
    sys.exit(main())
