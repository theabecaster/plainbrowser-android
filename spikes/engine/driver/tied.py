"""A program of the spike ends with the one that started it: on a device nothing may run on that nobody waits for."""
import os
import signal
import subprocess
import threading
import time


def tie():
    """When this process's parent is gone, it gets a TERM and cleans up as after any other."""
    parent = os.getppid()

    def look():
        while os.getppid() == parent:
            time.sleep(0.5)
        os.kill(os.getpid(), signal.SIGTERM)

    threading.Thread(target=look, daemon=True).start()


GIVE_UP = 4         # how a part ends when the parts after it would fail in the same way


def detached(words):
    """A program that ends when its standard input does, and that nothing else knows as a child of ours: a session of its own, no parent
    but launchd, and none of the terminal app's variables. Some terminal apps ask every new local server below them for "/"."""
    words = ["/bin/sh", "-c", 'exec 3<&0; "$@" <&3 3<&- &', "sh", *map(str, words)]
    return subprocess.Popen(words, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, start_new_session=True,
                            env={k: v for k, v in os.environ.items() if not k.startswith(("REX", "TERM"))})


def let_end(process, seconds=60):
    """Ends one of `detached`. Its output ends when it does; this process is only the shell that started it."""
    process.stdin.close()
    ended = threading.Thread(target=process.stdout.read, daemon=True)
    ended.start()
    ended.join(seconds)
    process.wait()
    return not ended.is_alive()
