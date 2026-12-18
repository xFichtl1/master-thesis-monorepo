"""Non-blocking console commands typed while the replay waits for CI."""

import select
import sys
import time


def console_commands_available():
    return sys.stdin is not None and sys.stdin.isatty()


def wait_for_command(timeout):
    """Sleep up to timeout seconds, return a typed line, or None if none arrived."""
    if not console_commands_available():
        time.sleep(timeout)
        return None
    readable, _, _ = select.select([sys.stdin], [], [], timeout)
    if not readable:
        return None
    return sys.stdin.readline().strip()
