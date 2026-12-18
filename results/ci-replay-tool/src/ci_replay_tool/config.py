"""Command-line and JSON project configuration."""

import json
import subprocess
from pathlib import Path

from .commits import normalize_fold_rules
from .git import git


def resolve_path(value, base_dir):
    path = Path(value).expanduser()
    if not path.is_absolute():
        path = base_dir / path
    return path.resolve()


def normalize_project(raw_project, base_dir):
    try:
        repo_path = resolve_path(raw_project["repo_path"], base_dir)
        start_commit = raw_project["start_commit"]
        workflow_values = raw_project["workflow_files"]
    except KeyError as error:
        raise ValueError(
            f"project is missing required field {error.args[0]!r}"
        ) from error

    if isinstance(workflow_values, str):
        workflow_values = [workflow_values]
    if not workflow_values:
        raise ValueError("each project needs at least one workflow file")

    workflow_files = [str(resolve_path(value, base_dir)) for value in workflow_values]
    workflow_names = [Path(value).name for value in workflow_files]
    if len(workflow_names) != len(set(workflow_names)):
        raise ValueError(
            f"workflow filenames must be unique for {repo_path}; got {workflow_names}"
        )

    commits = raw_project.get("commits")
    if commits is not None and (not isinstance(commits, int) or commits < 1):
        raise ValueError("commits must be a positive integer")

    source_branch = raw_project.get("source_branch") or "HEAD"
    if not isinstance(source_branch, str):
        raise ValueError("source_branch must be a string")

    return {
        "repo_path": str(repo_path),
        "start_commit": str(start_commit),
        "source_branch": source_branch,
        "workflow_files": workflow_files,
        "commits": commits,
        "fold_commits": normalize_fold_rules(raw_project.get("fold_commits")),
    }


def load_projects(args):
    if args.config:
        config_path = Path(args.config).resolve()
        with config_path.open(encoding="utf-8") as config_file:
            config = json.load(config_file)
        if isinstance(config, list):
            raw_projects = config
        elif isinstance(config, dict):
            raw_projects = config.get("projects")
        else:
            raise ValueError("config must be a JSON object or list")
        if not isinstance(raw_projects, list) or not raw_projects:
            raise ValueError("config must contain a non-empty 'projects' list")
        return [
            normalize_project(project, config_path.parent)
            for project in raw_projects
        ]

    positional = (args.repo_path, args.start_commit, args.workflow_file)
    if not all(positional):
        raise ValueError(
            "provide repo_path, start_commit, and workflow_file, or use --config"
        )
    return [
        normalize_project(
            {
                "repo_path": args.repo_path,
                "start_commit": args.start_commit,
                "workflow_files": [args.workflow_file],
                "source_branch": args.source_branch,
                "commits": args.commits,
            },
            Path.cwd(),
        )
    ]


def resolve_source_branch(repo_path, source_branch):
    """Return the commit source_branch points to, or fail with a clear error."""
    source_commit = git(
        ["rev-parse", "--verify", "--quiet", f"{source_branch}^{{commit}}"],
        cwd=repo_path,
        check=False,
    )
    if not source_commit:
        raise ValueError(
            f"source_branch {source_branch!r} not found in {repo_path}"
        )
    return source_commit


def validate_project(project):
    repo_path = Path(project["repo_path"])
    if not repo_path.is_dir() or not (repo_path / ".git").exists():
        raise ValueError(f"{repo_path} is not a Git repository")
    for workflow_file in project["workflow_files"]:
        if not Path(workflow_file).is_file():
            raise ValueError(f"workflow file {workflow_file} not found")
    git(
        ["rev-parse", "--verify", f"{project['start_commit']}^{{commit}}"],
        cwd=repo_path,
    )
    # Projects from resume states written before source_branch existed
    # replay up to HEAD, as they did before.
    source_branch = project.get("source_branch", "HEAD")
    source_commit = resolve_source_branch(repo_path, source_branch)
    is_ancestor = subprocess.run(
        ["git", "merge-base", "--is-ancestor", project["start_commit"], source_commit],
        cwd=repo_path,
    )
    if is_ancestor.returncode != 0:
        raise ValueError(
            f"start_commit {project['start_commit']} is not an ancestor of "
            f"source_branch {source_branch!r} in {repo_path}"
        )
