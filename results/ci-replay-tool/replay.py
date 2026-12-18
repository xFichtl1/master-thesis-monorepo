#!/usr/bin/env python3
"""Executable entry point for the CI replay tool."""

import sys

from ci_replay_tool.cli import run


if __name__ == "__main__":
    sys.exit(run())
