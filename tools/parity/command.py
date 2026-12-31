"""The command line and the JSON files that the three tools beside this file share."""
import json
import sys
from pathlib import Path

from source import Fault


class Faults(Exception):
    pass


def fault_list(tool, faults):
    if faults:
        raise Faults("\n".join("%s: %s" % (tool, fault) for fault in faults))


def read_json(path, default=None):
    if default is not None and not path.is_file():
        return default
    try:
        return json.loads(path.read_text())
    except (OSError, ValueError) as wrong:
        raise Fault(path.name, getattr(wrong, "lineno", 0), "cannot be read: %s" % wrong)


def write_json(path, content):
    """Sorted and without a date, so the same iOS commit always gives the same bytes."""
    path.write_text(json.dumps(content, ensure_ascii=False, indent=1, sort_keys=True, allow_nan=False) + "\n")


def command(about, write, check):
    words = sys.argv[1:]
    try:
        if len(words) == 3 and words[0] == "write":
            write(Path(words[1]), Path(words[2]))
        elif words and words[0] == "check" and len(words) < 3:
            print(check(Path(words[1]) if len(words) == 2 else Path(__file__).resolve().parents[2]))
        else:
            print(about.strip(), file=sys.stderr)
            return 2
    except (Fault, Faults) as wrong:
        print(wrong, file=sys.stderr)
        return 1
    return 0
