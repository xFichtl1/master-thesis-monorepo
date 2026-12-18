"""Forgejo repository and Actions API operations."""

import time

import requests

from .console import wait_for_command
from .settings import FORGEJO_TOKEN, FORGEJO_URL, FORGEJO_USER, TERMINAL_STATUSES
from .style import dim, red, status, yellow


def api(method, path, json_body=None, params=None):
    """Call the Forgejo API. Return parsed JSON, or None for a 204."""
    url = f"{FORGEJO_URL}/api/v1{path}"
    headers = {"Authorization": f"token {FORGEJO_TOKEN}"}
    response = requests.request(
        method, url, headers=headers, json=json_body, params=params, timeout=30
    )
    if response.status_code == 204:
        return None
    response.raise_for_status()
    return response.json()


def create_forgejo_repo(repo_name):
    print(f"Creating Forgejo repo: {FORGEJO_USER}/{repo_name}")
    return api(
        "POST",
        "/user/repos",
        json_body={"name": repo_name, "auto_init": False, "private": False},
    )


def repo_exists_on_forgejo(repo_name):
    url = f"{FORGEJO_URL}/api/v1/repos/{FORGEJO_USER}/{repo_name}"
    headers = {"Authorization": f"token {FORGEJO_TOKEN}"}
    return requests.get(url, headers=headers, timeout=30).status_code == 200


def wait_for_actions(
    repo_name,
    commit_sha,
    expected_runs,
    timeout,
    poll_interval,
    on_command=None,
    run_ids=None,
):
    """
    Wait until every configured workflow run for commit_sha is terminal.

    Return the finished runs ([] if none appeared), or None on timeout. With
    run_ids, only those runs count (e.g. retries of already failed runs).
    """
    plural = "s" if expected_runs != 1 else ""
    hint = dim(" (type 's' + Enter to skip commits)") if on_command else ""
    print(
        f"  Waiting for {expected_runs} CI workflow{plural} on "
        f"{commit_sha[:10]}{hint}...",
        end="",
        flush=True,
    )
    start = time.time()

    while time.time() - start < timeout:
        try:
            runs = api("GET", f"/repos/{FORGEJO_USER}/{repo_name}/actions/runs")
        except requests.RequestException:
            # A failed poll (outage, Forgejo restart) must not end the batch.
            print(red("x"), end="", flush=True)
            time.sleep(poll_interval)
            continue
        commit_runs = [
            run
            for run in runs.get("workflow_runs", [])
            if run.get("commit_sha", "") == commit_sha
            and (run_ids is None or run.get("id") in run_ids)
        ]
        statuses = [run.get("status") for run in commit_runs]

        if len(commit_runs) >= expected_runs and all(
            status in TERMINAL_STATUSES for status in statuses
        ):
            elapsed = round(time.time() - start)
            print(
                f" done after {elapsed // 60}m {elapsed % 60:02d}s "
                f"({', '.join(status(value) for value in statuses)})"
            )
            return commit_runs

        if not commit_runs and time.time() - start > 120:
            print(yellow(" no runs detected after 2min, continuing"))
            return []

        print(dim("."), end="", flush=True)
        if on_command is None:
            time.sleep(poll_interval)
            continue
        command = wait_for_command(poll_interval)
        if command is not None:
            on_command(command)
            print("  Still waiting...", end="", flush=True)

    print(red(f" TIMEOUT after {timeout}s"))
    return None


def dispatch_workflow(repo_name, workflow_name, ref):
    """Start a workflow_dispatch run on ref and return its run id."""
    response = api(
        "POST",
        f"/repos/{FORGEJO_USER}/{repo_name}/actions/workflows/"
        f"{workflow_name}/dispatches",
        json_body={"ref": ref, "return_run_info": True},
    )
    if not response or "id" not in response:
        raise ValueError(f"Forgejo returned no run id for {workflow_name}")
    return response["id"]
