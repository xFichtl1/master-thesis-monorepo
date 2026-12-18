"""Candidate test inventory per (project, sha)."""

from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from llm_rts_core.adapter import LanguageAdapter


@dataclass(frozen=True)
class TestEntry:
    test_id: str  # adapter-defined id (Java: fully-qualified class name)
    test_id: str  # adapter-defined id (Java: fully-qualified class name)
    path: str  # repo-relative source path (module attribution)


@dataclass(frozen=True)
class TestInventory:
    project: str
    sha: str
    entries: tuple[TestEntry, ...]  # sorted by test_id

    @property
    def test_ids(self) -> tuple[str, ...]:
        return tuple(entry.test_id for entry in self.entries)


def _cache_path(cache_dir: Path, project: str, sha: str) -> Path:
    return cache_dir.expanduser() / "inventory" / project / f"{sha}.json"


def read_cache(cache_file: Path | None) -> dict[str, Any]:
    """Parsed cache file, or {} when absent or corrupt."""
    if cache_file is None or not cache_file.is_file():
        return {}
    try:
        return json.loads(cache_file.read_text())
    except json.JSONDecodeError:
        return {}


def load_inventory(
    project: str,
    repo: Path,
    sha: str,
    adapter: LanguageAdapter,
    cache_dir: Path | None = None,
) -> TestInventory:
    """Inventory for (project, sha), served from cache when available."""
    cache_file = _cache_path(cache_dir, project, sha) if cache_dir else None
    data = read_cache(cache_file)
    if (data.get("adapter") == adapter.name):
        entries = tuple(TestEntry(**entry) for entry in data["entries"])
        return TestInventory(project=project, sha=sha, entries=entries)

    inventory = TestInventory(project=project, sha=sha, entries=adapter.enumerate_tests(repo, sha))
    if cache_file is not None:
        cache_file.parent.mkdir(parents=True, exist_ok=True)
        cache_file.write_text(
            json.dumps(
                {
                    "project": project,
                    "sha": sha,
                    "adapter": adapter.name,
                    "entries": [
                        {"test_id": entry.test_id, "path": entry.path}
                        for entry in inventory.entries
                    ],
                },
                indent=1,
            )
        )
    return inventory
