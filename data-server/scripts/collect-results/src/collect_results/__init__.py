"""Collect CI run metrics and send them to the data server."""

import argparse
import json
import os
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.request import Request, urlopen
from xml.etree.ElementTree import parse as parse_xml


def parse_surefire_file(path: Path) -> dict[str, bool]:
    tree = parse_xml(path)
    class_results: dict[str, bool] = {}

    for tc in tree.iter("testcase"):
        if tc.find("skipped") is not None:
            continue

        classname = tc.get("classname")
        if not classname:
            continue

        is_success = tc.find("failure") is None and tc.find("error") is None

        # if classname already exists, success stays True ONLY IF the new test also passed
        if classname in class_results:
            class_results[classname] = class_results[classname] and is_success
        else:
            class_results[classname] = is_success

    return class_results


UNIT = "unit"
INTEGRATION = "integration"


def _has_reports(directory: Path) -> bool:
    return any(directory.glob("TEST-*.xml"))


def discover_report_dirs(project_root: Path) -> list[tuple[Path, str]]:
    """Recursively find every test-report directory under ``project_root``.

    Each result is ``(directory, test_type)`` where ``test_type`` is ``"unit"``
    or ``"integration"``. Both single- and multi-module projects are handled,
    since a reactor/multi-project build simply produces one report directory per
    module. The script figures out the kind of test from where the build system
    wrote the reports:

    * Maven Surefire writes unit tests to ``<module>/target/surefire-reports/``
      and Maven Failsafe writes integration tests to
      ``<module>/target/failsafe-reports/``.
    * Gradle writes to ``<module>/build/test-results/<task>/``. The ``test`` task
      holds the unit tests (``./gradlew test``), while any other test task
      (``integrationTest``, ``intTest``, ...) holds integration tests.
    """
    discovered: dict[Path, str] = {}

    # Maven Surefire (unit) and Failsafe (integration)
    for name, test_type in (("surefire-reports", UNIT), ("failsafe-reports", INTEGRATION)):
        for d in project_root.rglob(name):
            if d.is_dir() and d.parent.name == "target" and _has_reports(d):
                discovered[d] = test_type

    # Gradle
    for d in project_root.rglob("test-results"):
        if d.is_dir() and d.parent.name == "build":
            for task_dir in d.iterdir():
                if task_dir.is_dir() and _has_reports(task_dir):
                    discovered[task_dir] = UNIT if task_dir.name == "test" else INTEGRATION

    return sorted(discovered.items())


def parse_report_dirs(report_dirs: list[tuple[Path, str]]) -> list[dict]:
    """Aggregate JUnit ``TEST-*.xml`` results across the given report dirs"""

    tagged_files: list[tuple[Path, str]] = []
    for reports_path, test_type in report_dirs:
        for xml_file in sorted(reports_path.glob("TEST-*.xml")):
            tagged_files.append((xml_file, test_type))

    if not tagged_files:
        dirs_desc = ", ".join(str(d) for d, _ in report_dirs) or "(none)"
        print(f"Warning: no TEST-*.xml files found in {dirs_desc}")
        return []

    # (classname, test_type) -> success
    combined_results: dict[tuple[str, str], bool] = {}

    with ThreadPoolExecutor() as pool:
        file_results_list = pool.map(parse_surefire_file, [f for f, _ in tagged_files])
        for (_, test_type), file_results in zip(tagged_files, file_results_list):
            for classname, success in file_results.items():
                # class may appear in several modules
                # only counts as a pass when it passed everywhere it ran
                key = (classname, test_type)
                if key in combined_results:
                    combined_results[key] = combined_results[key] and success
                else:
                    combined_results[key] = success

    return [
        {"classname": classname, "success": success, "test_type": test_type}
        for (classname, test_type), success in combined_results.items()
    ]


def parse_surefire_reports(reports_path: Path) -> list[dict]:
    return parse_report_dirs([(reports_path, UNIT)])


def main():
    parser = argparse.ArgumentParser(description="Collect CI metrics and report to data server")
    parser.add_argument("--repo-name", required=True)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--forgejo-commit", required=True)
    parser.add_argument("--original-commit", required=True)
    parser.add_argument("--ci-status", required=True, choices=["GREEN", "RED"])
    parser.add_argument("--time-seconds", required=True, type=float)
    parser.add_argument("--energy-joules", required=True)
    parser.add_argument(
        "--selection-time-seconds",
        required=False,
        type=float,
        help="Time the RTS method spent selecting tests (optional).",
    )
    parser.add_argument(
        "--project-root",
        required=False,
        help=("Path to the project root."),
    )
    parser.add_argument(
        "--reports-path",
        required=False,
        help=(
            "Path to a single report directory (e.g. surefire-reports). "
            "Use --project-root instead for multi-module or Gradle projects."
        ),
    )
    args = parser.parse_args()

    server = os.environ.get("DATA_SERVER")
    if not server:
        print("Error: DATA_SERVER environment variable not set", file=sys.stderr)
        sys.exit(1)

    method = os.environ.get("METHOD")
    if not method:
        print("Error: METHOD environment variable not set", file=sys.stderr)
        sys.exit(1)

    try:
        energy_joules = float(args.energy_joules)
    except (ValueError, TypeError):
        print(f"Warning: could not parse energy_joules '{args.energy_joules}', defaulting to 0.0")
        energy_joules = 0.0

    report_dirs: list[tuple[Path, str]] = []
    if args.project_root:
        project_root = Path(args.project_root)
        if project_root.is_dir():
            report_dirs = discover_report_dirs(project_root)
            print(f"Discovered {len(report_dirs)} report directory(ies) under {project_root}:")
            for d, test_type in report_dirs:
                print(f"  [{test_type}] {d}")
        else:
            print(f"Warning: project root '{project_root}' is not a directory")
    elif args.reports_path:
        reports_path = Path(args.reports_path)
        if reports_path.is_dir():
            report_dirs = [(reports_path, UNIT)]
        else:
            print(f"Warning: reports path '{reports_path}' is not a directory")

    test_results = parse_report_dirs(report_dirs) if report_dirs else []
    unit_count = sum(1 for r in test_results if r["test_type"] == UNIT)
    integration_count = len(test_results) - unit_count

    payload = {
        "repo_name": args.repo_name,
        "run_id": args.run_id,
        "forgejo_commit": args.forgejo_commit,
        "original_commit": args.original_commit,
        "success": args.ci_status == "GREEN",
        "method": method,
        "time_seconds": args.time_seconds,
        "energy_joules": energy_joules,
        "selection_time_seconds": args.selection_time_seconds,
        "test_results": test_results,
    }

    url = f"http://{server}/runs"
    data = json.dumps(payload).encode()
    req = Request(url, data=data, headers={"Content-Type": "application/json"})

    print(
        f"Sending {len(test_results)} test results "
        f"({unit_count} unit, {integration_count} integration) to {url}"
    )
    with urlopen(req, timeout=30) as resp:
        body = json.loads(resp.read())
        print(f"Reported successfully - server run id: {body.get('id')}")
