"""
Uses pygit2 andunidiff for parsing. File classification (source/test/build/language)
is delegated to the project's LanguageAdapter adapter.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path, PurePosixPath
from typing import TYPE_CHECKING, Literal

import unidiff

from llm_rts_core.git import diff_text
from llm_rts_core.settings import DiffFilters

if TYPE_CHECKING:
    from llm_rts_core.adapter import LanguageAdapter

ChangeType = Literal["added", "modified", "deleted", "renamed"]


@dataclass(frozen=True)
class Hunk:
    """One diff hunk with base/head line coordinates and its raw text."""

    source_start: int
    source_length: int
    target_start: int
    target_length: int
    text: str  # unified-diff snippet including the @@ header
    removed_lines: tuple[int, ...]  # 1-based line numbers in the base file
    added_lines: tuple[int, ...]  # 1-based line numbers in the head file


@dataclass(frozen=True)
class FileDiff:
    path: str  # head-side path (base-side path for deletions)
    old_path: str | None  # base-side path when renamed, else None
    change_type: ChangeType
    hunks: tuple[Hunk, ...]
    is_source: bool  # analyzable source file of the project's adapter
    is_test_file: bool
    is_build_file: bool
    language: str

    @property
    def base_path(self) -> str:
        return self.old_path if self.old_path is not None else self.path


@dataclass(frozen=True)
class StructuredDiff:
    base_sha: str
    head_sha: str
    files: tuple[FileDiff, ...]
    excluded_paths: tuple[str, ...] = field(default=())

    @property
    def is_empty(self) -> bool:
        return not self.files


def _matches_any(path: str, globs: tuple[str, ...]) -> bool:
    pure = PurePosixPath(path)
    return any(pure.full_match(pattern) for pattern in globs)


def _is_whitespace_only(hunk: unidiff.Hunk) -> bool:
    """Only indentation, trailing whitespace, or blank lines changed."""
    source = [line.value.strip() for line in hunk if not line.is_added and line.value.strip()]
    target = [line.value.strip() for line in hunk if not line.is_removed and line.value.strip()]
    return source == target


def _change_type(patched: unidiff.PatchedFile) -> ChangeType:
    if patched.is_added_file:
        return "added"
    if patched.is_removed_file:
        return "deleted"
    if patched.is_rename:
        return "renamed"
    return "modified"


def _strip_git_prefix(path: str) -> str:
    return path[2:] if path.startswith(("a/", "b/")) else path


def extract_diff(
    repo: Path,
    base_sha: str,
    head_sha: str,
    adapter: LanguageAdapter,
    filters: DiffFilters | None = None,
) -> StructuredDiff:
    """Structured diff for base..head with filters applied."""
    filters = filters or DiffFilters()
    patch = unidiff.PatchSet(diff_text(repo, base_sha, head_sha, context_lines=3))

    files: list[FileDiff] = []
    excluded: list[str] = []
    for patched in patch:
        path = _strip_git_prefix(
            patched.target_file if not patched.is_removed_file else patched.source_file
        )
        old_path = None
        if patched.is_rename:
            old_path = _strip_git_prefix(patched.source_file)

        if _matches_any(path, filters.exclude_globs):
            excluded.append(path)
            continue

        hunks: list[Hunk] = []
        for hunk in patched:
            if filters.drop_whitespace_only_hunks and _is_whitespace_only(hunk):
                continue
            hunks.append(
                Hunk(
                    source_start=hunk.source_start,
                    source_length=hunk.source_length,
                    target_start=hunk.target_start,
                    target_length=hunk.target_length,
                    text=str(hunk),
                    removed_lines=tuple(
                        line.source_line_no
                        for line in hunk
                        if line.is_removed and line.source_line_no is not None
                    ),
                    added_lines=tuple(
                        line.target_line_no
                        for line in hunk
                        if line.is_added and line.target_line_no is not None
                    ),
                )
            )
        is_pure_rename = patched.is_rename and not hunks
        if not hunks and not is_pure_rename and not patched.is_binary_file:
            # everything in this file was whitespace noise
            excluded.append(path)
            continue

        files.append(
            FileDiff(
                path=path,
                old_path=old_path,
                change_type=_change_type(patched),
                hunks=tuple(hunks),
                is_source=adapter.is_source_file(path),
                is_test_file=adapter.is_test_file(path),
                is_build_file=adapter.is_build_file(path),
                language=adapter.language(path),
            )
        )

    return StructuredDiff(
        base_sha=base_sha,
        head_sha=head_sha,
        files=tuple(files),
        excluded_paths=tuple(sorted(excluded)),
    )
