"""Import this in every test that makes a git repository.

After a commit or a fetch git may pack the repository in a process of its own, which goes on when git has ended. Two loose objects whose names begin with 17
are enough for it, so by chance it happens to a small repository too. It writes into `objects` while the test removes its folder: "Directory not empty: 'objects'".
So git does no upkeep for this process and what it starts. The machine's settings stay as they are.
"""
import os

_at = int(os.environ.get("GIT_CONFIG_COUNT") or 0)
os.environ.update({"GIT_CONFIG_COUNT": str(_at + 1), f"GIT_CONFIG_KEY_{_at}": "maintenance.auto", f"GIT_CONFIG_VALUE_{_at}": "false"})
