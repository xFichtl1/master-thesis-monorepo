"""Small wrappers around Git commands used by the replay."""

import subprocess


def git(args, cwd=None, check=True):
    """Run Git and return stripped stdout."""
    result = subprocess.run(
        ["git", *args], cwd=cwd, capture_output=True, text=True, check=check
    )
    return result.stdout.strip()


def get_commit_list(repo_path, start_commit, end_commit="HEAD"):
    """Return first-parent commits from start_commit (exclusive) to end_commit.

    Without start_commit, the history starts at the root commit.
    """
    revision = f"{start_commit}..{end_commit}" if start_commit else end_commit
    log = git(
        ["log", "--reverse", "--first-parent", "--format=%H", revision],
        cwd=repo_path,
    )
    return log.splitlines() if log else []
