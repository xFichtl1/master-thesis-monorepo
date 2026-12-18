"""Java adapter: FQN test ids, supports Maven and Gradle."""

from __future__ import annotations

import re
from dataclasses import dataclass
from pathlib import Path, PurePosixPath
from typing import TYPE_CHECKING, Sequence

from llm_rts_core.adapter import (
    INCOMPLETE_USAGE,
    DependencyDirection,
    DependencyTree,
    DependentTest,
    FileEntityView,
)
from llm_rts_java.deps import dependency_tree as _dependency_tree
from llm_rts_java.deps import resolve_class
from llm_rts_java.entities import _collect_decls, _smallest_containing, changed_entity_views
from llm_rts_java.imports import (
    ImportGraph,
    load_import_graph,
    same_package_referencers,
)
from llm_rts_java.inventory import (
    enumerate_tests,
    render_inventory,
    render_package_inventory,
)
from llm_rts_java.skeleton import extract_skeleton
from llm_rts_core.git import GitError, git_show
from llm_rts_core.inventory import TestEntry, TestInventory, load_inventory

if TYPE_CHECKING:
    from mcp import StdioServerParameters

    from llm_rts_core.settings import ToolCaps
    from llm_rts_core.diffing import StructuredDiff

ADAPTER_NAME = "java"
TEST_ID_FORMAT = "java-fqn"  # fully-qualified test class name

# Maven <module>x</module>, Gradle settings include("a", "b") / include 'a'
_MODULE_DECLARATION = re.compile(r"<module>[^<]*</module>|include\b.*")
_BUILD_FILE_NAMES = {
    "pom.xml",
    "build.gradle",
    "build.gradle.kts",
    "settings.gradle",
    "settings.gradle.kts",
    "gradle.properties",
}

_LANGUAGE_BY_SUFFIX = {
    ".java": "java",
    ".kt": "kotlin",
    ".groovy": "groovy",
    ".xml": "xml",
    ".properties": "properties",
    ".yaml": "yaml",
    ".yml": "yaml",
    ".sh": "shell",
}

_BUILD_SUFFIXES = (".xml", ".gradle", ".kts", ".properties", ".toml")

_TEST_SUFFIXES = ("Test", "Tests", "TestCase")
_USAGE_LINE_CHARS = 160
_USAGE_LINES_PER_FILE = 2
# inherited members are called without the base's name: such lines are never complete
_INHERITS = re.compile(r"\b(?:extends|implements)\b")
_INHERITS_NOTE = "  // inherits: unnamed calls not shown"
_NON_CODE_PREFIXES = ("import ", "package ", "*", "//", "/*")

# -----------------------------------------------------------------------------
# id resolution


def _nested_class_outer(name: str) -> str:
    """Foo$Bar → Foo (also handles trailing .Bar when Bar is not a package)."""
    return name.split("$", 1)[0]


def _resolve(name: str, inventory_ids: tuple[str, ...]) -> str | None:
    """unique case/package-insensitive or nested-class match, else None."""
    exact = set(inventory_ids)
    if name in exact:
        return name

    lowered = name.lower()
    by_lower = [fqn for fqn in inventory_ids if fqn.lower() == lowered]
    if len(by_lower) == 1:
        return by_lower[0]

    # package-insensitive: unique simple-name match
    simple = name.rpartition(".")[2].lower()
    by_simple = [fqn for fqn in inventory_ids if fqn.rpartition(".")[2].lower() == simple]
    if len(by_simple) == 1:
        return by_simple[0]

    # nested class forms
    outer = _nested_class_outer(name)
    if outer != name:
        return _resolve(outer, inventory_ids)
    # package.Outer.Inner: try dropping the last segment once
    prefix = name.rpartition(".")[0]
    if "." in prefix:
        prefix_simple = prefix.rpartition(".")[2]
        if prefix_simple and prefix_simple[0].isupper():
            return _resolve(prefix, inventory_ids)
    return None


# -----------------------------------------------------------------------------
# code context


@dataclass(frozen=True)
class JavaCodeContext:
    """
    Optional-capability bundle bound to (repo, sha): import graph +
    project-internal package prefixes feeding skeletons/entities/neighbors.
    """

    repo: Path
    sha: str
    graph: ImportGraph
    internal_prefixes: tuple[str, ...]
    test_paths: frozenset[str] = frozenset()

    def changed_entity_views(self, diff: StructuredDiff) -> tuple[FileEntityView, ...]:
        return changed_entity_views(self.repo, diff, self.internal_prefixes)

    def skeleton_of(self, path: str) -> str | None:
        try:
            source = git_show(self.repo, self.sha, path)
        except GitError:
            return None
        return extract_skeleton(source, self.internal_prefixes)

    def _derived_test_paths(self, changed_path: str) -> list[str]:
        """FooTest/TestFoo/FooTests/FooTestCase for a changed file, if they exist."""
        java_file = self.graph.files.get(changed_path)
        if java_file is None:
            return []
        stem = java_file.simple_name
        candidates = [f"{stem}{suffix}" for suffix in _TEST_SUFFIXES] + [f"Test{stem}"]
        found: list[str] = []
        for name in candidates:
            fqn = f"{java_file.package}.{name}" if java_file.package else name
            path = self.graph.path_of(fqn)
            if path is not None:
                found.append(path)
        return found

    def dependency_tree(
        self,
        entity: str,
        direction: DependencyDirection,
        depth: int,
        max_nodes: int | None = None,
    ) -> DependencyTree | None:
        """Entity-level tree via import graph + tree-sitter."""
        return _dependency_tree(
            self.repo, self.sha, self.graph, self.test_paths, entity, direction, depth, max_nodes
        )

    def dependents_by_distance(
        self, changed_paths: Sequence[str], max_distance: int
    ) -> dict[str, tuple[int, tuple[str, ...]]]:
        """BFS over import + same-package edges."""
        found: dict[str, tuple[int, tuple[str, ...]]] = {
            path: (0, ()) for path in changed_paths if path in self.graph.files
        }
        frontier = sorted(found)
        for distance in range(1, max_distance + 1):
            via: dict[str, set[str]] = {}
            for path in frontier:
                for dependent in self.graph.referencers_of(path):
                    if dependent not in found:
                        via.setdefault(dependent, set()).add(path)
            for dependent, predecessors in via.items():
                found[dependent] = (distance, tuple(sorted(predecessors)))
            frontier = sorted(via)
        return found

    def usage_lines(
        self, paths: Sequence[str], used_paths: Sequence[str], max_lines: int
    ) -> dict[str, tuple[str, ...]]:
        """
        A line counts when it mentions a used class's simple name.
        It is prefixed with its enclosing member, e.g. 'hashCode(Object): ...'.
        """
        names = [self.graph.files[p].simple_name for p in used_paths if p in self.graph.files]
        if not names:
            return {}
        mention = re.compile(r"\b(?:" + "|".join(map(re.escape, names)) + r")\b")
        found: dict[str, tuple[str, ...]] = {}
        for path in paths:
            try:
                blob = git_show(self.repo, self.sha, path)
            except GitError:
                continue
            decls = _collect_decls(blob)[1]
            hits: list[str] = []
            inherits = False
            for number, line in enumerate(blob.decode("utf-8", "replace").splitlines(), 1):
                if not mention.search(line) or line.lstrip().startswith(_NON_CODE_PREFIXES):
                    continue
                member = _smallest_containing(decls, number)
                prefix = suffix = ""
                if member is not None and member.kind in ("method", "constructor"):
                    head, _, params = member.fqn.partition("(")
                    prefix = f"{head.rpartition('.')[2]}({params}: "
                elif member is not None and member.kind == "type" and _INHERITS.search(line):
                    suffix = _INHERITS_NOTE
                    inherits = True
                hits.append((prefix + line.strip())[:_USAGE_LINE_CHARS] + suffix)
            if hits:
                found[path] = tuple(hits[:max_lines]) + ((INCOMPLETE_USAGE,) if inherits else ())
        return found

    def entity_usage_lines(
        self, intermediates: Sequence[str], entities: Sequence[str]
    ) -> dict[str, tuple[str, ...]]:
        """usage_lines keyed by FQN"""
        used = [
            resolved[0]
            for entity in entities
            if (resolved := resolve_class(self.graph, entity.partition("#")[0].strip()))
        ]
        paths = {self.graph.path_of(fqn): fqn for fqn in intermediates}
        paths.pop(None, None)
        found = self.usage_lines([p for p in paths if p], used, _USAGE_LINES_PER_FILE)
        return {paths[p]: found[p] for p in paths if p in found}

    def dependent_tests(
        self, entities: Sequence[str], max_distance: int
    ) -> tuple[list[DependentTest], list[str]]:
        roots: list[str] = []
        unknown: list[str] = []
        for entity in entities:
            resolved = resolve_class(self.graph, entity.partition("#")[0].strip())
            if resolved is None:
                unknown.append(entity)
            else:
                roots.append(resolved[0])
        rows = [
            DependentTest(
                test_id=self.graph.files[path].fqn,
                distance=distance,
                via=tuple(self.graph.files[p].fqn for p in via),
            )
            for path, (distance, via) in self.dependents_by_distance(roots, max_distance).items()
            if path in self.test_paths
        ]
        return sorted(rows, key=lambda row: (row.distance, row.test_id)), unknown

    def neighbor_paths(self, changed_paths: Sequence[str]) -> list[str]:
        """1-hop neighbors of the changed files, most test-relevant first."""
        ordered: list[str] = []
        seen: set[str] = set(changed_paths)

        def push(paths: tuple[str, ...] | list[str]) -> None:
            for path in paths:
                if path not in seen:
                    seen.add(path)
                    ordered.append(path)

        for changed in changed_paths:
            push(self._derived_test_paths(changed))
        for changed in changed_paths:
            push(same_package_referencers(self.repo, self.sha, self.graph, changed))
        for changed in changed_paths:
            push(self.graph.importers_of(changed))
        for changed in changed_paths:
            push(self.graph.imports_of(changed))
        return ordered


# -----------------------------------------------------------------------------
# the adapter


class JavaAdapter:
    """LanguageAdapter implementation for Java projects (Maven or Gradle)."""

    name = ADAPTER_NAME
    test_id_format = TEST_ID_FORMAT

    def language(self, path: str) -> str:
        suffix = PurePosixPath(path).suffix
        return _LANGUAGE_BY_SUFFIX.get(suffix, suffix.lstrip(".") or "unknown")

    def build_file_suffixes(self) -> tuple[str, ...]:
        return _BUILD_SUFFIXES

    def is_source_file(self, path: str) -> bool:
        return path.endswith(".java")

    def is_test_file(self, path: str) -> bool:
        return "src/test/" in path or path.startswith("test/")

    def is_build_file(self, path: str) -> bool:
        name = PurePosixPath(path).name
        # *.versions.toml: Gradle version catalogs
        return name in _BUILD_FILE_NAMES or name.endswith((".gradle", ".versions.toml"))

    def is_module_declaration(self, build_line: str) -> bool:
        return bool(_MODULE_DECLARATION.fullmatch(build_line.strip()))

    def enumerate_tests(self, repo: Path, sha: str) -> tuple[TestEntry, ...]:
        return enumerate_tests(repo, sha)

    def render_inventory(self, inventory: TestInventory) -> str:
        return render_inventory(inventory)

    def render_package_inventory(self, inventory: TestInventory) -> str:
        return render_package_inventory(inventory)

    def resolve_test_id(self, name: str, inventory_ids: tuple[str, ...]) -> str | None:
        return _resolve(name, inventory_ids)

    def code_context(
        self, project: str, repo: Path, sha: str, cache_dir: Path | None
    ) -> JavaCodeContext:
        graph = load_import_graph(project, repo, sha, cache_dir)
        prefixes = tuple(sorted({jf.package for jf in graph.files.values() if jf.package}))
        inventory = load_inventory(project, repo, sha, self, cache_dir)
        return JavaCodeContext(
            repo=repo,
            sha=sha,
            graph=graph,
            internal_prefixes=prefixes,
            test_paths=frozenset(entry.path for entry in inventory.entries),
        )

    def dependency_server(
        self, project: str, repo: Path, sha: str, caps: ToolCaps, cache_dir: Path | None
    ) -> StdioServerParameters:
        """fs tools + dependency_tree (mcp_server.py)."""
        import sys

        from mcp import StdioServerParameters

        from llm_rts_core.approaches.tools.mcp_bridge import caps_cli_flags

        args = [
            "-m",
            "llm_rts_java.mcp_server",
            "--root",
            str(repo),
            "--sha",
            sha,
            "--project",
            project,
        ]
        if cache_dir is not None:
            args += ["--cache-dir", str(cache_dir)]
        args += caps_cli_flags(caps)
        return StdioServerParameters(command=sys.executable, args=args)
