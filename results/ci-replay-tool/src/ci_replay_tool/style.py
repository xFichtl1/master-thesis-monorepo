"""ANSI colors for terminal output, disabled when not writing to a terminal."""

import os
import sys


def _enabled():
    return "NO_COLOR" not in os.environ and sys.stdout.isatty()


def _style(code):
    def apply(text):
        return f"\033[{code}m{text}\033[0m" if _enabled() else str(text)

    return apply


bold = _style("1")
dim = _style("2")
red = _style("31")
green = _style("32")
yellow = _style("33")
cyan = _style("36")
heading = _style("1;36")

STATUS_COLORS = {"success": green, "failure": red, "cancelled": yellow, "skipped": dim}


def status(value):
    """Color a CI run status: success green, failure red."""
    return STATUS_COLORS.get(value, str)(value)
