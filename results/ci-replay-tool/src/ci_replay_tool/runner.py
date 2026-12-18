"""Replay orchestration and resume recovery."""

import random
import shutil
import string
import subprocess
from pathlib import Path

import requests

from .commits import build_commit_groups, skip_checkpoints
from .config import validate_project
from .console import console_commands_available
from .forgejo import (
    create_forgejo_repo,
    dispatch_workflow,
    repo_exists_on_forgejo,
    wait_for_actions,
)
from .git import get_commit_list, git
from .network import dns_available, wait_for_dns
from .settings import (
    ACTCACHE_CLEAN_COMMAND,
    ACTCACHE_SSH_TARGET,
    FORGEJO_TOKEN,
    FORGEJO_URL,
    FORGEJO_USER,
)
from .state import save_state
from .style import bold, cyan, dim, green, heading, yellow


def generate_suffix(length=4):
    return "".join(random.choices(string.ascii_lowercase + string.digits, k=length))


def copy_workflows(workflow_files, work_dir):
    destination = work_dir / ".forgejo" / "workflows"
    destination.mkdir(parents=True, exist_ok=True)
    for workflow_file in workflow_files:
        source = Path(workflow_file)
        shutil.copy2(source, destination / source.name)


def get_owned_work_dir(project, current):
    """Validate a state-file path before recursively deleting or changing it."""
    expected = (
        Path(project["repo_path"]).parent
        / f".replay-work-{current['forgejo_repo']}"
    ).resolve()
    actual = Path(current["work_dir"]).resolve()
    if actual != expected:
        raise ValueError(f"unsafe replay work directory in state: {actual}")
    return actual


def initialize_project(
    project, settings, state, state_path, project_number, total, current=None
):
    repo_path = Path(project["repo_path"])
    if current is None:
        source_branch = project.get("source_branch", "HEAD")
        all_commits = get_commit_list(
            repo_path, project["start_commit"], source_branch
        )
        if not all_commits:
            raise ValueError(
                f"no commits found after {project['start_commit']} "
                f"on {source_branch} in {repo_path}"
            )
        commit_groups, trailing_discarded = build_commit_groups(
            repo_path, all_commits, project["fold_commits"]
        )
        if project["commits"] is not None:
            commit_groups = commit_groups[: project["commits"]]

        forgejo_repo = f"{repo_path.name}-{generate_suffix()}"
        work_dir = repo_path.parent / f".replay-work-{forgejo_repo}"
        current = {
            "forgejo_repo": forgejo_repo,
            "work_dir": str(work_dir),
            "commit_groups": commit_groups,
            "trailing_discarded": trailing_discarded,
            "completed_index": -1,
            "phase": "setup",
        }
    else:
        # Reuse the remote name after an interrupted setup so resuming cannot
        # orphan an extra Forgejo repository
        forgejo_repo = current["forgejo_repo"]
        work_dir = get_owned_work_dir(project, current)
        commit_groups = current["commit_groups"]
    state["current"] = current
    save_state(state_path, state)

    title = f"Project {project_number}/{total}: {repo_path.name}"
    print(f"\n{heading(title)}\n{heading('=' * len(title))}")
    workflows = ", ".join(Path(f).name for f in project["workflow_files"])
    source_count = sum(len(group["source_commits"]) for group in commit_groups)
    folded_count = sum(len(group["folded_commits"]) for group in commit_groups)
    details = [
        ("Forgejo repo", f"{FORGEJO_URL}/{FORGEJO_USER}/{forgejo_repo}"),
        ("Source branch", project.get("source_branch", "HEAD")),
        ("Workflows", workflows),
        (
            "Replay checkpoints",
            f"{len(commit_groups)} ({source_count} source commits)",
        ),
    ]
    if folded_count:
        details.append(("Commits folded forward", folded_count))
    if current["trailing_discarded"]:
        details.append(
            ("Trailing commits discarded", len(current["trailing_discarded"]))
        )
    for label, value in details:
        print(dim(f"{label}:".ljust(28)) + str(value))

    if work_dir.exists():
        shutil.rmtree(work_dir)
    git(["clone", "--no-hardlinks", str(repo_path), str(work_dir)])

    if not repo_exists_on_forgejo(forgejo_repo):
        create_forgejo_repo(forgejo_repo)

    remote_url = FORGEJO_URL.replace(
        "://", f"://{FORGEJO_USER}:{FORGEJO_TOKEN}@", 1
    ) + f"/{FORGEJO_USER}/{forgejo_repo}.git"
    git(["remote", "remove", "forgejo"], cwd=work_dir, check=False)
    git(["remote", "add", "forgejo", remote_url], cwd=work_dir)
    git(["checkout", "--detach", project["start_commit"]], cwd=work_dir)
    git(["checkout", "-B", settings["branch"]], cwd=work_dir)
    copy_workflows(project["workflow_files"], work_dir)
    git(["add", ".forgejo/"], cwd=work_dir)
    git(
        [
            "commit",
            "--allow-empty",
            "-m",
            "ci: add workflow files for CI replay\n\n"
            f"[original-commit: {project['start_commit']}]",
        ],
        cwd=work_dir,
    )
    git(["push", "--force", "forgejo", settings["branch"]], cwd=work_dir)

    current["phase"] = "waiting_seed"
    current["pending_sha"] = git(["rev-parse", "HEAD"], cwd=work_dir)
    save_state(state_path, state)
    return current


def parse_skip_command(command, remaining):
    """Return the number of checkpoints to skip, or None to skip nothing."""
    parts = command.split()
    if not parts or parts[0].lower() != "s" or len(parts) > 2:
        print(f"  Unknown command {command!r}; type 's' or 's <count>'")
        return None
    if remaining == 0:
        print("  No commits left to skip")
        return None
    if len(parts) == 2:
        answer = parts[1]
    else:
        answer = input(
            f"  Skip how many of the next {remaining} commits? "
            f"({remaining - 1} = jump to the last one, Enter = none): "
        ).strip()
        if not answer:
            return None
    if not answer.isdigit() or not 1 <= int(answer) <= remaining:
        print(f"  Invalid count {answer!r}; expected 1 to {remaining}")
        return None
    return int(answer)


def make_skip_handler(current, state, state_path):
    """Handle skip commands typed while the current checkpoint's CI runs."""

    def handle(command):
        groups = current["commit_groups"]
        first_index = current.get("pending_index", -1) + 1
        count = parse_skip_command(command, len(groups) - first_index)
        if count is None:
            return
        skipped = skip_checkpoints(groups, first_index, count)
        save_state(state_path, state)
        skipped_targets = ", ".join(g["target_commit"][:10] for g in skipped)
        print(yellow(f"  Skipping {count} commit(s): {skipped_targets}"))
        if first_index < len(groups):
            print(
                f"  Next CI run: {groups[first_index]['target_commit'][:10]} "
                f"({first_index + 1}/{len(groups)})"
            )
        else:
            print("  No commits left; the project ends after the current run")
        print(dim("  Cancel the current run in the Forgejo dashboard if needed"))

    return handle


def failed_during_outage(runs):
    """Return True if a run failed while DNS (and thus the internet) is down."""
    if not runs or not any(run.get("status") == "failure" for run in runs):
        return False
    if dns_available():
        return False
    print(yellow("  CI failed and DNS does not resolve; the internet is probably down"))
    return True


def dispatch_retries(current, project, settings):
    """Start every workflow again for the pending commit. Return the run ids."""
    run_ids = []
    for workflow_file in project["workflow_files"]:
        workflow_name = Path(workflow_file).name
        try:
            run_ids.append(
                dispatch_workflow(
                    current["forgejo_repo"], workflow_name, settings["branch"]
                )
            )
        except (ValueError, requests.RequestException) as error:
            print(yellow(f"  Could not restart {workflow_name}: {error}"))
    return run_ids


def finish_wait(current, state, state_path, project, settings):
    on_command = None
    if console_commands_available():
        on_command = make_skip_handler(current, state, state_path)
    while True:
        # After a resume during a retry, wait for the retried runs only.
        run_ids = current.get("retry_run_ids")
        runs = wait_for_actions(
            current["forgejo_repo"],
            current["pending_sha"],
            len(run_ids) if run_ids else len(project["workflow_files"]),
            settings["timeout"],
            settings["poll_interval"],
            on_command,
            run_ids,
        )
        if runs is None:
            # Pushing on would queue the next run behind the unfinished one.
            raise ValueError(
                f"CI timed out on {current['pending_sha'][:10]}; check the run in "
                "Forgejo, then resume with --resume"
            )
        if not failed_during_outage(runs):
            break
        wait_for_dns()
        # The branch still points at pending_sha: the next commit is only
        # pushed after this wait, so dispatched runs test the same commit.
        run_ids = dispatch_retries(current, project, settings)
        if not run_ids:
            print(yellow("  Continuing without a retry"))
            break
        print(
            yellow(
                f"  Retrying {len(run_ids)} workflow(s) for "
                f"{current['pending_sha'][:10]}"
            )
        )
        current["retry_run_ids"] = run_ids
        save_state(state_path, state)
    current.pop("retry_run_ids", None)
    if current["phase"] == "waiting_commit":
        current["completed_index"] = current["pending_index"]
    current.pop("pending_sha", None)
    current.pop("pending_index", None)
    current["phase"] = "replay"
    save_state(state_path, state)


def apply_target_tree(target_commit, workflow_files, work_dir):
    """
    Stage the tree of target_commit plus the injected workflows.

    Replaying trees instead of cherry-picking keeps first-parent merges and
    folded commits intact and cannot produce conflicts.
    """
    git(["read-tree", "--reset", "-u", target_commit], cwd=work_dir)
    copy_workflows(workflow_files, work_dir)
    git(["add", ".forgejo/"], cwd=work_dir)
    verify_replay_tree(target_commit, work_dir)


def verify_replay_tree(target_commit, work_dir):
    """Fail if the index differs from target_commit outside the workflows."""
    result = subprocess.run(
        ["git", "diff", "--cached", "--quiet", target_commit, "--", ".", ":!.forgejo"],
        cwd=work_dir,
    )
    if result.returncode != 0:
        raise RuntimeError(
            f"replay tree does not match the tree of {target_commit}"
        )


def build_replay_message(repo_path, group):
    """Return the full original message plus the replay trailers."""
    target_commit = group["target_commit"]
    original_msg = git(["log", "-1", "--format=%B", target_commit], cwd=repo_path)
    message = f"{original_msg}\n\n[original-commit: {target_commit}]"
    if group["folded_commits"]:
        folded = ", ".join(group["folded_commits"])
        message += f"\n[folded-commits: {folded}]"
    return message


def replay_project(project, current, settings, state, state_path):
    repo_path = Path(project["repo_path"])
    work_dir = get_owned_work_dir(project, current)
    commit_groups = current["commit_groups"]

    if current["phase"] in {"waiting_seed", "waiting_commit"}:
        finish_wait(current, state, state_path, project, settings)

    # skip commands typed while waiting can shorten the list
    while current["completed_index"] + 1 < len(commit_groups):
        index = current["completed_index"] + 1
        group = commit_groups[index]
        target_commit = group["target_commit"]
        subject = git(["log", "-1", "--format=%s", target_commit], cwd=repo_path)
        print(
            f"\n{bold(f'[{index + 1}/{len(commit_groups)}]')} "
            f"Replaying {cyan(target_commit[:10])}: {subject}"
        )
        if group["folded_commits"]:
            folded = ", ".join(commit[:10] for commit in group["folded_commits"])
            print(
                dim(f"  Folding {len(group['folded_commits'])} commit(s): {folded}")
            )

        current["phase"] = "applying_commit"
        current["pending_index"] = index
        save_state(state_path, state)

        apply_target_tree(target_commit, project["workflow_files"], work_dir)
        if not git(["status", "--porcelain"], cwd=work_dir):
            print(dim("  No changes for this checkpoint, skipping"))
            current["completed_index"] = index
            current["phase"] = "replay"
            current.pop("pending_index", None)
            save_state(state_path, state)
            continue

        message = build_replay_message(repo_path, group)
        git(["commit", "-m", message], cwd=work_dir)
        git(["push", "forgejo", settings["branch"]], cwd=work_dir)

        current["phase"] = "waiting_commit"
        current["pending_sha"] = git(["rev-parse", "HEAD"], cwd=work_dir)
        save_state(state_path, state)
        finish_wait(current, state, state_path, project, settings)


def recover_interrupted_commit(project, current, state, state_path, settings):
    """Make a Ctrl+C while applying a tree or committing safe to resume."""
    if current.get("phase") != "applying_commit":
        return
    work_dir = get_owned_work_dir(project, current)
    index = current["pending_index"]
    target = current["commit_groups"][index]["target_commit"]
    message = git(["log", "-1", "--format=%B"], cwd=work_dir)

    # commit or push may have completed just before state was saved
    if f"[original-commit: {target}]" in message:
        git(["push", "forgejo", settings["branch"]], cwd=work_dir)
        current["phase"] = "waiting_commit"
        current["pending_sha"] = git(["rev-parse", "HEAD"], cwd=work_dir)
    else:
        git(["reset", "--hard", "HEAD"], cwd=work_dir)
        current["phase"] = "replay"
        current.pop("pending_index", None)
    save_state(state_path, state)


def clean_up_completed_project(project, state, state_path, settings):
    """Finish a checkpointed cleanup, including after an interruption."""
    current = state["current"]
    work_dir = get_owned_work_dir(project, current)
    if work_dir.exists():
        shutil.rmtree(work_dir)
        print(dim(f"Removed local replay clone: {work_dir}"))
    # before the project counts as done, if SSH fails, --resume retries the cleanup
    if settings.get("clean_actcache"):
        subprocess.run(
            ["ssh", "-o", "BatchMode=yes", ACTCACHE_SSH_TARGET, ACTCACHE_CLEAN_COMMAND], check=True
        )
        print(dim(f"Cleaned the actcache on {ACTCACHE_SSH_TARGET}"))
    forgejo_repo = current["forgejo_repo"]
    if forgejo_repo not in state["completed_repos"]:
        state["completed_repos"].append(forgejo_repo)
    state["project_index"] += 1
    state["current"] = None
    save_state(state_path, state)


def run_projects(projects, settings, state, state_path):
    """Run or resume all projects represented by state."""
    while state["project_index"] < len(projects):
        project_index = state["project_index"]
        project = projects[project_index]
        validate_project(project)
        current = state.get("current")
        if current and current.get("phase") == "cleanup":
            clean_up_completed_project(project, state, state_path, settings)
            continue
        if current is None or current.get("phase") == "setup":
            current = initialize_project(
                project,
                settings,
                state,
                state_path,
                project_index + 1,
                len(projects),
                current,
            )
        else:
            recover_interrupted_commit(project, current, state, state_path, settings)

        replay_project(project, current, settings, state, state_path)
        current["phase"] = "cleanup"
        save_state(state_path, state)
        clean_up_completed_project(project, state, state_path, settings)

    completed_repos = state["completed_repos"]
    state_path.unlink()
    print(green(bold(f"\nDone! Completed {len(completed_repos)} project(s):")))
    for repo_name in completed_repos:
        print(f"  {FORGEJO_URL}/{FORGEJO_USER}/{repo_name}")
    print(dim("Local replay clones and state file cleaned up."))
