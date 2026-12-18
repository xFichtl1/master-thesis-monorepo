"""Shared interface implemented by every RTS technique (LLM and baseline)."""

import re
import time
from collections.abc import Callable
from dataclasses import dataclass, field
from pathlib import Path, PurePosixPath
from typing import Protocol

from llm_rts_core.adapter import LanguageAdapter
from llm_rts_core.diffing import FileDiff, StructuredDiff, extract_diff
from llm_rts_core.git import iter_blobs
from llm_rts_core.inventory import TestInventory, load_inventory
from llm_rts_core.runrecord import RunRecord
from llm_rts_core.selection import Selection
from llm_rts_core.settings import ExperimentConfig

EMPTY_DIFF_NOTES = "Empty diff after noise filters. Selected without inference."
BUILD_SELECT_ALL_NOTES = "A root or shared build file changed. Selected without inference."

_WORD_RE = re.compile(r"[\w.-]+")


def _changed_lines(file: FileDiff) -> list[str]:
    return [
        line[1:]
        for hunk in file.hunks
        for line in hunk.text.splitlines()[1:]  # [0] is the @@ header
        if line[:1] in "+-" and line[1:].strip()
    ]


def build_affected_tests(
    repo: Path, sha: str, diff: StructuredDiff, inventory: TestInventory, adapter: LanguageAdapter
) -> set[str] | None:
    """Tests whose module build configuration changed. None = all of them."""
    # a deleted build file's module is gone. a build file that only adds or
    # removes submodule declarations (Maven <module>) changes no other module
    changed = {
        PurePosixPath(f.path).parent.as_posix()
        for f in diff.files
        if f.is_build_file
        and f.change_type != "deleted"
        and not all(adapter.is_module_declaration(line) for line in _changed_lines(f))
    }
    if not changed:
        return set()

    def tests_under(module: str) -> set[str]:
        return {e.test_id for e in inventory.entries if e.path.startswith(module + "/")}

    if "." in changed:
        return None
    texts = {
        path: blob.decode("utf-8", "replace")
        for suffix in adapter.build_file_suffixes()
        for path, blob in iter_blobs(repo, sha, suffix=suffix)
        if adapter.is_build_file(path)
    }
    words = {
        PurePosixPath(path).parent.as_posix(): set(_WORD_RE.findall(text))
        for path, text in texts.items()
    }
    declared = {
        word
        for text in texts.values()
        for line in text.splitlines()
        if adapter.is_module_declaration(line)
        for word in _WORD_RE.findall(line)
    }
    # a build directory without tests is a declared module (examples) or shared
    # build logic every module may use (gradle/ scripts, buildSrc)
    if any(not tests_under(m) and PurePosixPath(m).name not in declared for m in changed):
        return None
    affected, queue = set(changed), list(changed)
    while queue:
        name = PurePosixPath(queue.pop()).name
        for module, module_words in words.items():
            if module not in affected and module != "." and name in module_words:
                affected.add(module)
                queue.append(module)
    forced: set[str] = set().union(*(tests_under(module) for module in affected))

    return None if 2 * len(forced) > len(inventory.entries) else forced


@dataclass(frozen=True)
class CommitPairCtx:
    """Everything a technique needs about one selection run."""

    project: str
    repo_path: Path
    base_sha: str
    head_sha: str
    adapter: LanguageAdapter | None = field(default=None, kw_only=True)
    build_tool: str = field(default="", kw_only=True)
    test_framework: str = field(default="", kw_only=True)
    # test ids that always run (project config)
    always_run: tuple[str, ...] = field(default=(), kw_only=True)
    # build_affected_tests on (CLI --build-rule), off = ignore build files
    build_rule: bool = field(default=False, kw_only=True)

    def require_adapter(self) -> LanguageAdapter:
        if self.adapter is None:
            raise ValueError(f"No LanguageAdapter provided for project {self.project!r}!")
        return self.adapter


class Approach(Protocol):
    """A technique that selects tests for a commit pair."""

    name: str

    def select_with_record(self, ctx: CommitPairCtx) -> tuple[Selection, RunRecord]:
        """Selection plus the full run-record."""
        ...


def run_recorded(
    record: RunRecord, run: Callable[[RunRecord], Selection]
) -> tuple[Selection, RunRecord]:
    """Run *run*, finishing *record* with the outcome and end time."""
    try:
        selection = run(record)
        record.selection = selection
        record.outcome = "ok"
    except Exception as exc:
        record.outcome = "error"
        record.error = f"{type(exc).__name__}: {exc}"
        selection = Selection()
    finally:
        record.t_end = time.time()
    return selection, record


def load_change(
    ctx: CommitPairCtx, experiment: ExperimentConfig, record: RunRecord
) -> tuple[LanguageAdapter, StructuredDiff, TestInventory]:
    """The adapter, filtered diff, and test inventory every LLM approach starts from."""
    adapter = ctx.require_adapter()
    record.adapter = adapter.name
    record.test_id_format = adapter.test_id_format
    record.build_rule = ctx.build_rule
    diff = extract_diff(ctx.repo_path, ctx.base_sha, ctx.head_sha, adapter, experiment.diff_filters)
    inventory = load_inventory(
        ctx.project, ctx.repo_path, ctx.head_sha, adapter, experiment.cache_dir
    )
    return adapter, diff, inventory
