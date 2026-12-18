"""Java test enumeration and inventory rendering (surefire conventions).

Enumeration follows maven-surefire's default include patterns over test
source roots (``src/test/java/``, ``src/xdocs-examples/java/``, or ``src/test/``), read from the git object store
(works for any sha without touching the working tree). Test ids are fully-qualified class names.
On Gradle projects, classes with JUnit test methods count too, whatever their
name is.
"""

from __future__ import annotations

import re
from pathlib import Path, PurePosixPath

from llm_rts_core.git import git_show, ls_tree
from llm_rts_core.inventory import TestEntry, TestInventory

# maven-surefire default includes
_TEST_NAME_PATTERNS = ("Test*", "*Test", "*Tests", "*TestCase")

# Root markers found in test repositories
_TEST_ROOT_MARKERS = (
    "src/test/java/",
    "src/xdocs-examples/java/",
    "src/jakartaData/java/",
    "src/legacyTest/java/",
    "src/quarkusOrmPanache/java/",
    "src/quarkusHrPanache/java/",
    "src/test/",
)

_GRADLE_BUILD_FILES = ("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts")
_TEST_ANNOTATION = re.compile(
    rb"@(?:Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\b"
)


def _matches_test_name(stem: str) -> bool:
    return any(
        (stem.startswith(p[:-1]) if p.endswith("*") else stem.endswith(p[1:]))
        for p in _TEST_NAME_PATTERNS
    )


def _fqn_for(path: str) -> str | None:
    """FQN from a path under a test source root (_TEST_ROOT_MARKERS), else None."""
    for root_marker in _TEST_ROOT_MARKERS:
        marker = path.rfind(root_marker)
        if marker != -1:
            relative = path[marker + len(root_marker) :]
            if relative.startswith("resources/"):  # test input data, not tests
                return None
            return relative.removesuffix(".java").replace("/", ".")
    return None


def declares_tests(source: bytes, stem: str) -> bool:
    """A concrete class with JUnit test methods."""
    if re.search(rb"\babstract\s+class\s+" + re.escape(stem.encode()) + rb"\b", source):
        return False
    return _TEST_ANNOTATION.search(source) is not None


def enumerate_tests(repo: Path, sha: str) -> tuple[TestEntry, ...]:
    """Scan test source roots at *sha* for surefire-convention classes. For Gradle
    also classes that declare tests."""
    paths = ls_tree(repo, sha)
    gradle = any(path in _GRADLE_BUILD_FILES for path in paths)
    found: list[TestEntry] = []
    for line in paths:
        if not line.endswith(".java"):
            continue
        fqn = _fqn_for(line)
        if fqn is None:
            continue
        stem = PurePosixPath(line).stem
        if _matches_test_name(stem) or (gradle and declares_tests(git_show(repo, sha, line), stem)):
            found.append(TestEntry(test_id=fqn, path=line))
    return tuple(sorted(found, key=lambda entry: entry.test_id))


def packages(inventory: TestInventory) -> dict[str, list[str]]:
    """Simple names grouped by package, both levels sorted."""
    grouped: dict[str, list[str]] = {}
    for entry in inventory.entries:
        package, _, simple = entry.test_id.rpartition(".")
        grouped.setdefault(package, []).append(simple)
    return {pkg: sorted(names) for pkg, names in sorted(grouped.items())}


def render_inventory(inventory: TestInventory) -> str:
    """Package-grouped tree rendering."""
    lines: list[str] = []
    for package, names in packages(inventory).items():
        lines.append(f"{package}:")
        lines.append("  " + ", ".join(names))
    return "\n".join(lines)


def render_package_inventory(inventory: TestInventory) -> str:
    """packages with test-class counts only"""
    return "\n".join(
        f"{pkg} ({len(names)} test classes)" for pkg, names in packages(inventory).items()
    )
