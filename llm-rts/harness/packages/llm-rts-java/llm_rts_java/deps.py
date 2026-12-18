"""Entity-level ``dependency_tree`` tool.

Entity ids: a fully-qualified class name (``com.acme.Foo``) or
``FQN#member`` for a single method/constructor/field.

Directions:
- ``dependencies``: what the entity references
- ``dependents``: files that import or same-package-reference the entity's
  class
"""

from __future__ import annotations

import sys
from pathlib import Path

from llm_rts_core.adapter import DependencyDirection, DependencyTree
from llm_rts_core.git import GitError, git_show

from llm_rts_java.entities import Decl, _collect_decls
from llm_rts_java.imports import ImportGraph
from llm_rts_java.skeleton import _text, parse_java

_IDENTIFIER_NODE_TYPES = ("type_identifier", "identifier")


def resolve_class(graph: ImportGraph, name: str) -> tuple[str, str] | None:
    """Class name -> (path, fqn). Accepts an FQN or a unique simple name."""
    path = graph.path_of(name)
    if path is not None:
        return path, graph.files[path].fqn
    if "." not in name:
        matches = [p for p, jf in graph.files.items() if jf.simple_name == name]
        if len(matches) == 1:
            return matches[0], graph.files[matches[0]].fqn
    return None


def _reference_map(graph: ImportGraph, path: str) -> dict[str, str]:
    """Simple name -> target path visible inside *path*, with Java's
    precedence: explicit import > same package > wildcard import."""
    java_file = graph.files[path]
    mapping: dict[str, str] = {}
    for other in graph.package_files(java_file.package):
        if other != path:
            mapping[graph.files[other].simple_name] = other
    for name in java_file.imports:
        if name.endswith(".*"):
            for other in graph.package_files(name[:-2]):
                mapping.setdefault(graph.files[other].simple_name, other)
    for name in java_file.imports:
        if name.endswith(".*"):
            continue
        target = graph.path_of(name) or graph.path_of(name.rpartition(".")[0])
        if target is not None and target != path:
            mapping[graph.files[target].simple_name] = target
    return mapping


def _identifiers(source: bytes, node) -> set[str]:
    """All identifier tokens under *node* """
    names: set[str] = set()
    stack = [node]
    while stack:
        current = stack.pop()
        if current.type in _IDENTIFIER_NODE_TYPES:
            names.add(_text(source, current))
        stack.extend(current.children)
    return names


def _source_at(repo: Path, sha: str, path: str) -> bytes | None:
    try:
        return git_show(repo, sha, path)
    except GitError:
        return None


def _member_decls(source: bytes, class_fqn: str, member: str) -> list[Decl]:
    """Declarations named *member* directly inside *class_fqn*"""
    _, decls = _collect_decls(source)
    found: list[Decl] = []
    for decl in decls:
        if decl.kind == "type":
            continue
        head = decl.fqn.split("(", 1)[0]  # callables: Container.name(params)
        container, _, name = head.rpartition(".")
        if container == class_fqn and name == member:
            found.append(decl)
    return found


class _TreeBuilder:
    def __init__(
        self,
        repo: Path,
        sha: str,
        graph: ImportGraph,
        test_paths: frozenset[str],
        max_nodes: int | None = None,
    ) -> None:
        self.repo = repo
        self.sha = sha
        self.graph = graph
        self.test_paths = test_paths
        self._identifier_cache: dict[str, set[str]] = {}
        self._room = sys.maxsize if max_nodes is None else max_nodes

    # -------------------------------------------------------------------------
    # helpers

    def _file_identifiers(self, path: str) -> set[str]:
        if path not in self._identifier_cache:
            source = _source_at(self.repo, self.sha, path)
            self._identifier_cache[path] = (
                _identifiers(source, parse_java(source)) if source is not None else set()
            )
        return self._identifier_cache[path]

    def _resolve_references(self, path: str, names: set[str]) -> list[str]:
        mapping = _reference_map(self.graph, path)
        return sorted({mapping[name] for name in names if name in mapping})

    # -------------------------------------------------------------------------
    # class-level (recursion)

    def class_dependencies(self, path: str) -> list[str]:
        return self._resolve_references(path, self._file_identifiers(path))

    def class_dependents(self, path: str, required_name: str) -> list[str]:
        candidates = self.graph.referencers_of(path)
        return sorted(
            c for c in candidates if required_name in self._file_identifiers(c) and c != path
        )

    # -------------------------------------------------------------------------
    # assembly

    def _kind(self, path: str) -> str:
        return "test" if path in self.test_paths else "class"

    def _order(self, path: str) -> tuple[bool, str]:
        """Test classes first, so the node cap cuts main classes before tests."""
        return (path not in self.test_paths, self.graph.files[path].fqn)

    def _node(self, path: str, direction: DependencyDirection, levels_left: int) -> DependencyTree:
        java_file = self.graph.files[path]
        children: tuple[DependencyTree, ...] = ()
        if levels_left > 0:
            if direction == "dependencies":
                targets = self.class_dependencies(path)
            else:
                targets = self.class_dependents(path, java_file.simple_name)
            children = self._children(targets, direction, levels_left, seen={path})
        return DependencyTree(id=java_file.fqn, kind=self._kind(path), path=path, children=children)

    def _children(
        self,
        targets: list[str],
        direction: DependencyDirection,
        levels_left: int,
        seen: set[str],
    ) -> tuple[DependencyTree, ...]:
        nodes: list[DependencyTree] = []
        for target in sorted(targets, key=self._order):
            if target in seen:
                continue
            if self._room == 0:
                break
            self._room -= 1 # pre-order
            branch_seen = seen | {target}
            java_file = self.graph.files[target]
            grandchildren: tuple[DependencyTree, ...] = ()
            if levels_left > 1:
                if direction == "dependencies":
                    next_targets = self.class_dependencies(target)
                else:
                    next_targets = self.class_dependents(target, java_file.simple_name)
                grandchildren = self._children(
                    [t for t in next_targets if t not in branch_seen],
                    direction,
                    levels_left - 1,
                    branch_seen,
                )
            nodes.append(
                DependencyTree(
                    id=java_file.fqn, kind=self._kind(target), path=target, children=grandchildren
                )
            )
        return tuple(nodes)


def dependency_tree(
    repo: Path,
    sha: str,
    graph: ImportGraph,
    test_paths: frozenset[str],
    entity: str,
    direction: DependencyDirection,
    depth: int,
    max_nodes: int | None = None,
) -> DependencyTree | None:
    """Tree rooted at *entity*, *depth* levels deep. None if unresolvable."""
    class_name, _, member = entity.partition("#")
    resolved = resolve_class(graph, class_name.strip())
    if resolved is None:
        return None
    path, fqn = resolved
    builder = _TreeBuilder(repo, sha, graph, test_paths, max_nodes)

    if not member:
        return builder._node(path, direction, depth)

    source = _source_at(repo, sha, path)
    if source is None:
        return None
    decls = _member_decls(source, fqn, member.strip())
    if not decls:
        return None
    kind = decls[0].kind

    if direction == "dependencies":
        # first level: only what the member itself references (all overloads)
        names: set[str] = set()
        for decl in decls:
            names |= _identifiers(source, decl.node)
        targets = [t for t in builder._resolve_references(path, names) if t != path]
    else:
        # dependents of the class, narrowed to files mentioning the member
        targets = [
            t
            for t in builder.class_dependents(path, builder.graph.files[path].simple_name)
            if member in builder._file_identifiers(t)
        ]
    children = builder._children(targets, direction, depth, seen={path})
    return DependencyTree(id=f"{fqn}#{member}", kind=kind, path=path, children=children)
