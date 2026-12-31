#!/usr/bin/env python3
"""phone_person.py [<since>]: has a person taken the phone? Plain Preview is the owner's app. While it is in front, and for three minutes after, the phone is
his; a process that Android only keeps in memory is nobody. Reads what `phone_taken` asks of the phone (scripts/lib/phone-state.zsh): its own clock, the times
at which Plain Preview came and went, and the app on top. Ends with 0 when it is taken, and says why; with 1 when it is free. What it cannot read counts as taken.

<since>, a time of the phone's clock: also taken when Plain Preview was in front at any moment from then on. For the end of a visit."""
import re
import sys
from datetime import datetime, timedelta

PREVIEW = "com.plainbrowser.app.dev.preview"
STAYS = timedelta(minutes=3)


def taken(text, since=None):
    try:
        now = datetime.fromisoformat(text.split("\n", 1)[0].strip())
        # It is in front from RESUMED to PAUSED. STOPPED comes later, and nobody was there.
        events = [datetime.fromisoformat(time) for time in re.findall(
            rf'time="([^"]+)" type=ACTIVITY_(?:RESUMED|PAUSED) package={re.escape(PREVIEW)} ', text)]
        begin = datetime.fromisoformat(since) if since else None
    except ValueError:
        return "the phone's clock cannot be read"
    top = re.search(r"topResumedActivity=(.*)", text)
    if not top:
        return "the app in front cannot be read"
    if f" {PREVIEW}/" in top[1]:
        return "Plain Preview is in front"
    if events and max(events) > now - STAYS:
        return "Plain Preview was in front in the last 3 minutes"
    if begin and events and max(events) >= begin:
        return "Plain Preview was in front during this visit"
    return None


if __name__ == "__main__":
    why = taken(sys.stdin.read(), *sys.argv[1:2])
    if why:
        print(f"phone: {why}")
    sys.exit(0 if why else 1)
