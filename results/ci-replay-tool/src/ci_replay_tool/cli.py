"""Command-line interface for the CI replay tool."""

import argparse
import json
import signal
import subprocess
import sys
from pathlib import Path

import requests

from .commits import calculate_seed_commit, normalize_fold_rules
from .config import (
    load_projects,
    resolve_path,
    resolve_source_branch,
    validate_project,
)
from .runner import run_projects
from .settings import DEFAULT_POLL_INTERVAL, DEFAULT_TIMEOUT, STATE_FILE
from .state import load_state, save_state
from .style import red, yellow


def build_parser():
    parser = argparse.ArgumentParser(
        description="Replay repository commits onto Forgejo with CI workflows"
    )
    parser.add_argument("repo_path", nargs="?", help="local Git repository")
    parser.add_argument("start_commit", nargs="?", help="seed commit")
    parser.add_argument("workflow_file", nargs="?", help="workflow YAML (legacy mode)")
    parser.add_argument("--config", help="JSON batch configuration file")
    parser.add_argument("--commits", type=int, help="maximum commits per project")
    parser.add_argument("--timeout", type=int, default=DEFAULT_TIMEOUT)
    parser.add_argument("--poll-interval", type=int, default=DEFAULT_POLL_INTERVAL)
    parser.add_argument("--resume", action="store_true")
    parser.add_argument("--branch", default="main")
    parser.add_argument(
        "--clean-actcache",
        action="store_true",
        help="delete the runner's actcache over SSH after each project",
    )
    parser.add_argument(
        "--source-branch",
        default="HEAD",
        help="source branch to replay up to (default: HEAD)",
    )
    return parser


def build_seed_commit_parser():
    parser = argparse.ArgumentParser(
        prog="ci-replay seed-commit",
        description="Calculate a replay seed commit for a range ending at a branch",
    )
    parser.add_argument("repo_path", help="local Git repository")
    parser.add_argument(
        "commits", type=int, help="number of replay checkpoints to select"
    )
    parser.add_argument(
        "--fold-commits",
        metavar="JSON",
        help="""folding rule as JSON, e.g. '{"not_touching": ["*.java"]}'""",
    )
    parser.add_argument(
        "--source-branch",
        default="HEAD",
        help="source branch the range ends at (default: HEAD)",
    )
    return parser


def run_seed_commit(argv):
    args = build_seed_commit_parser().parse_args(argv)
    raw_rules = json.loads(args.fold_commits) if args.fold_commits else None
    rules = normalize_fold_rules(raw_rules)
    repo_path = resolve_path(args.repo_path, Path.cwd())
    if not repo_path.is_dir() or not (repo_path / ".git").exists():
        raise ValueError(f"{repo_path} is not a Git repository")
    resolve_source_branch(repo_path, args.source_branch)

    seed = calculate_seed_commit(repo_path, args.commits, rules, args.source_branch)
    print(seed)


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    if argv and argv[0] == "seed-commit":
        return run_seed_commit(argv[1:])
    args = build_parser().parse_args(argv)
    state_path = Path(STATE_FILE).resolve()

    if args.resume:
        state = load_state(state_path)
        if not state:
            raise ValueError(f"no resume state found at {state_path}")
        if state.get("version") != 4:
            raise ValueError("resume state is from an unsupported replay.py version")
        projects = state["projects"]
        settings = state["settings"]
        print(
            f"Resuming project {state['project_index'] + 1}/{len(projects)} "
            f"from {state_path}"
        )
    else:
        if state_path.exists():
            raise ValueError(
                f"{state_path} already exists; use --resume or move/delete it first"
            )
        if args.config and any((args.repo_path, args.start_commit, args.workflow_file)):
            raise ValueError("do not combine --config with positional arguments")
        if args.config and args.commits is not None:
            raise ValueError(
                "--commits cannot be used with --config; set 'commits' per project"
            )
        projects = load_projects(args)
        for project in projects:
            validate_project(project)
        settings = {
            "timeout": args.timeout,
            "poll_interval": args.poll_interval,
            "branch": args.branch,
            "clean_actcache": args.clean_actcache,
        }
        state = {
            "version": 4,
            "projects": projects,
            "settings": settings,
            "project_index": 0,
            "current": None,
            "completed_repos": [],
        }
        save_state(state_path, state)

    run_projects(projects, settings, state, state_path)


def _raise_keyboard_interrupt(_signum, _frame):
    raise KeyboardInterrupt


def run(argv=None):
    signal.signal(signal.SIGTERM, _raise_keyboard_interrupt)
    try:
        main(argv)
    except KeyboardInterrupt:
        print(
            yellow(
                f"\nPaused. Resume later with: {Path(sys.executable).name} "
                "replay.py --resume"
            )
        )
        return 130
    except (
        ValueError,
        json.JSONDecodeError,
        subprocess.CalledProcessError,
        requests.RequestException,
    ) as error:
        print(red(f"Error: {error}"), file=sys.stderr)
        return 1
    return 0
