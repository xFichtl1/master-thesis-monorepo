"""LanguageAdapter.

A ``LanguageAdapter`` encapsulates every language/build-tool specific
behavior: file classification, test-inventory enumeration (which DEFINES
the test-id format), resolution of model-emitted ids against the inventory,
and the runner command. The optional ``code_context`` capability (skeletons,
changed-entity mapping, dependency-edge neighbor expansion) feeds approaches
B and C. An adapter without it degrades context quality but never blocks selection.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
from typing import TYPE_CHECKING, Literal, Protocol, Sequence

if TYPE_CHECKING:
    from mcp import StdioServerParameters

    from llm_rts_core.settings import ToolCaps
    from llm_rts_core.diffing import StructuredDiff
    from llm_rts_core.inventory import TestEntry, TestInventory


# -----------------------------------------------------------------------------
# entity views


@dataclass(frozen=True)
class ChangedEntity:
    change: str  # added | removed | signature-changed | body-changed
    kind: str  # e.g. method | constructor | field | type
    fqn: str  # qualified entity name; format defined by the adapter
    signature: str
    new_body: str | None  # full head-side text for added/changed callables


@dataclass(frozen=True)
class FileEntityView:
    path: str
    change_type: str
    entities: tuple[ChangedEntity, ...]
    raw_fallback: tuple[str, ...] = field(default=())  # unmapped hunks, verbatim


def render_entity_views(views: tuple[FileEntityView, ...]) -> str:
    """Text rendering for the <diff> prompt section."""
    blocks: list[str] = []
    for view in views:
        lines = [f"== {view.path} ({view.change_type})"]
        if not view.entities and not view.raw_fallback:
            lines.append("  (comment/javadoc-only changes)")
        for entity in view.entities:
            lines.append(f"* {entity.change} {entity.kind}: {entity.fqn}")
            if entity.change != "removed" and entity.new_body:
                lines.append(entity.new_body)
            elif entity.signature:
                lines.append(f"  signature: {entity.signature}")
        for raw in view.raw_fallback:
            lines.append("~ unmapped hunk (raw diff):")
            lines.append(raw.rstrip("\n"))
        blocks.append("\n".join(lines))
    return "\n\n".join(blocks)


# -----------------------------------------------------------------------------
# dependency trees

DependencyDirection = Literal["dependencies", "dependents"]


@dataclass(frozen=True)
class DependencyTree:
    """One node of an entity dependency tree (children = one level deeper)."""

    id: str  # adapter-defined entity id (Java: FQN or FQN#member)
    kind: str  # e.g. class | method | field
    path: str  # repo-relative source path ("" if unknown)
    children: tuple[DependencyTree, ...] = ()


@dataclass(frozen=True)
class DependentTest:
    """One row of the approach-C ``dependency_tree(direction='tests')`` view."""

    test_id: str
    distance: int  # 0 = the entity itself is a test class
    via: tuple[str, ...]  # entity ids at distance - 1 it depends on (sorted)


# Rows up to this distance get their own line with intermediates.
# Farther rows are grouped per package
DEPENDENT_TEST_DETAIL_DISTANCE = 3
# last usage line when a file uses the classes in ways its lines cannot show
INCOMPLETE_USAGE = "… more uses"
_VIA_SHOWN = 3


def dependent_test_lines(rows: Sequence[DependentTest]) -> list[tuple[str, list[str]]]:
    """
    Prompt lines for dependent tests (sorted by distance) with the test
    ids each line names: '[d] id (via A, B, +N)' up to
    DEPENDENT_TEST_DETAIL_DISTANCE, then '[d] package: Simple, Names'.
    """
    lines: list[tuple[str, list[str]]] = []
    groups: dict[tuple[int, str], list[str]] = {}
    for row in rows:
        if row.distance > DEPENDENT_TEST_DETAIL_DISTANCE:
            package = row.test_id.rpartition(".")[0]
            groups.setdefault((row.distance, package), []).append(row.test_id)
            continue
        line = f"[{row.distance}] {row.test_id}"
        if row.distance >= 2:
            names = [v.rpartition(".")[2] or v for v in row.via[:_VIA_SHOWN]]
            if len(row.via) > _VIA_SHOWN:
                names.append(f"+{len(row.via) - _VIA_SHOWN}")
            line += f" (via {', '.join(names)})"
        lines.append((line, [row.test_id]))
    for (distance, package), ids in sorted(groups.items()):
        simple = ", ".join(sorted(i.rpartition(".")[2] for i in ids))
        lines.append((f"[{distance}] {package}: {simple}", sorted(ids)))
    return lines


# -----------------------------------------------------------------------------
# capabilities


class CodeContext(Protocol):
    """Optional capability bundle, bound to (repo, sha) by the adapter. """

    def changed_entity_views(self, diff: StructuredDiff) -> tuple[FileEntityView, ...]:
        """Map each changed file's hunks to entities (raw-diff fallback)."""
        ...

    def skeleton_of(self, path: str) -> str | None:
        """Structural skeleton of *path* at the bound sha. None if unavailable."""
        ...

    def neighbor_paths(self, changed_paths: Sequence[str]) -> list[str]:
        """1-hop dependency neighbors of the changed files, most test-relevant first."""
        ...

    def dependents_by_distance(
        self, changed_paths: Sequence[str], max_distance: int
    ) -> dict[str, tuple[int, tuple[str, ...]]]:
        """
        Reverse static-dependency closure of the changed files, up to
        *max_distance* hops.
        """
        ...

    def usage_lines(
        self, paths: Sequence[str], used_paths: Sequence[str], max_lines: int
    ) -> dict[str, tuple[str, ...]]:
        """
        Up to *max_lines* source lines per file in *paths* that use a type
        defined in *used_paths* (imports and comments excluded), stripped;
        files without such a line are left out. A file that also uses them in
        ways no line shows ends with INCOMPLETE_USAGE (one line past the cap).
        """
        ...

    def dependent_tests(
        self, entities: Sequence[str], max_distance: int
    ) -> tuple[list[DependentTest], list[str]]:
        """
        Test classes in the reverse closure of *entities* (adapter id
        format), nearest first; second element: entities not resolved.
        """
        ...

    def dependency_tree(
        self, entity: str, direction: DependencyDirection, depth: int
    ) -> DependencyTree | None:
        """
        Dependency tree rooted at *entity* (adapter-defined id format),
        *depth* levels deep. None if the entity cannot be resolved.
        """
        ...


class LanguageAdapter(Protocol):
    """One language/build-tool stack."""

    name: str  # registry key, used in config/projects.yaml
    test_id_format: str  # human-readable id-format label for run-records

    # required
    def language(self, path: str) -> str: ...

    def build_file_suffixes(self) -> tuple[str, ...]: ...

    def is_source_file(self, path: str) -> bool:
        """Is *path* a source file this adapter can analyze?"""
        ...

    def is_test_file(self, path: str) -> bool: ...

    def is_build_file(self, path: str) -> bool: ...

    def is_module_declaration(self, build_line: str) -> bool:
        """Does this build-file line only declare a submodule (adding or removing
        it does not change how other modules build)?"""
        ...

    def enumerate_tests(self, repo: Path, sha: str) -> tuple[TestEntry, ...]:
        """All candidate tests at *sha*, sorted by test_id."""
        ...

    def render_inventory(self, inventory: TestInventory) -> str:
        """Full inventory rendering for the <test_inventory> section."""
        ...

    def render_package_inventory(self, inventory: TestInventory) -> str:
        """Grouped/coarse inventory view (two-stage-mode degradation)."""
        ...

    def resolve_test_id(self, name: str, inventory_ids: tuple[str, ...]) -> str | None:
        """Resolve a model-emitted id against the inventory, or None."""
        ...

    # optional
    def code_context(
        self, project: str, repo: Path, sha: str, cache_dir: Path | None
    ) -> CodeContext | None: ...

    def dependency_server(
        self,
        project: str,
        repo: Path,
        sha: str,
        caps: ToolCaps,
        cache_dir: Path | None,
    ) -> StdioServerParameters | None:
        """Command spec for an MCP stdio server exposing the capped fs
        tools PLUS ``dependency_tree``"""
        ...
