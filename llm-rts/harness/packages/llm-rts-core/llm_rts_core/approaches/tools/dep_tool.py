"""Approach C's ``dependency_tree`` tool.

The tool's name, argument schema, model-visible description, output
rendering, and caps are language-agnostic. The tree itself
comes from the adapter's ``CodeContext.dependency_tree``. Adapter MCP
servers (e.g. ``llm_rts_java.mcp_server``) register the tool on the
MCPServer built by ``fs_server.build_server`` via a provider callback.
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Callable, cast

from llm_rts_core.adapter import (
    DependencyDirection,
    DependencyTree,
    DependentTest,
    dependent_test_lines,
)
from llm_rts_core.approaches.tools.fs_tools import TRUNCATION_MARKER
from llm_rts_core.settings import ToolCaps

if TYPE_CHECKING:
    from mcp.server.mcpserver import MCPServer

DependencyTreeProvider = Callable[[str, DependencyDirection, int], "DependencyTree | None"]
# (entities, max distance) -> (rows nearest first, unresolved entities)
DependentTestsProvider = Callable[[list[str], int], tuple[list[DependentTest], list[str]]]
# (intermediate ids, changed entity ids) -> id -> usage lines
UsageProvider = Callable[[list[str], list[str]], dict[str, tuple[str, ...]]]
_USAGE_SHARE = 6  # usage lines may take 1/_USAGE_SHARE of the tool's output cap


def usage_intermediates(rows: list[DependentTest]) -> list[str]:
    """Distance-1 ids that distance-2 tests go through, most-used first."""
    through: dict[str, int] = {}
    for row in rows:
        if row.distance == 2:
            for entity in row.via:
                through[entity] = through.get(entity, 0) + 1
    return sorted(through, key=lambda entity: (-through[entity], entity))


_INDENT = "  "


def render_dependency_tree(tree: DependencyTree, caps: ToolCaps) -> str:
    """Indented rendering, capped by node count and size."""
    lines: list[str] = []
    nodes_shown = 0
    truncated = False

    def visit(node: DependencyTree, level: int) -> None:
        nonlocal nodes_shown, truncated
        if truncated:
            return
        if nodes_shown >= caps.dependency_tree_max_nodes:
            truncated = True
            return
        suffix = f" [{node.path}]" if node.path else ""
        lines.append(f"{_INDENT * level}{node.id} ({node.kind}){suffix}")
        nodes_shown += 1
        for child in node.children:
            visit(child, level + 1)

    visit(tree, 0)
    text = "\n".join(lines)
    if len(text) > caps.dependency_tree_max_output_chars:
        text = text[: caps.dependency_tree_max_output_chars]
        text = text[: text.rfind("\n")] if "\n" in text else text
        truncated = True
    if truncated:
        text += (
            f"\n{TRUNCATION_MARKER} output capped! Lower the depth or query a more specific entity."
        )
    return text


def _usage_text(usages: dict[str, tuple[str, ...]], max_chars: int) -> str:
    text = (
        "Where distance-1 intermediates use the changed code."
    )
    added = False
    for entity, lines in usages.items():
        block = "\n".join([f"{entity.rpartition('.')[2]}:", *(f"  {u}" for u in lines)])
        if len(text) + len(block) + 1 > max_chars:
            break
        text += "\n" + block
        added = True
    return text if added else ""


def render_dependent_tests(
    rows: list[DependentTest],
    unknown: list[str],
    caps: ToolCaps,
    usages: dict[str, tuple[str, ...]] | None = None,
) -> str:
    """Flat 'tests' view:
    one line per test class, capped like a tree, then
    the usage lines of the intermediates in *usages* order.
    """
    usage = _usage_text(usages or {}, caps.dependency_tree_max_output_chars // _USAGE_SHARE)
    max_chars = caps.dependency_tree_max_output_chars - (len(usage) + 2 if usage else 0)
    lines = [f"unknown entity: {entity!r}" for entity in unknown]
    if not rows:
        lines.append("no test classes depend on these entities (static, name-based)")
    rendered = dependent_test_lines(rows)
    lines += [line for line, _ in rendered[: caps.dependency_tree_max_nodes]]
    text = "\n".join(lines)
    truncated = len(rendered) > caps.dependency_tree_max_nodes
    if len(text) > max_chars:
        text = text[:max_chars]
        text = text[: text.rfind("\n")] if "\n" in text else text
        truncated = True
    if truncated:
        text += (
            f"\n{TRUNCATION_MARKER} {len(rows)} test classes in total! Lower the "
            "depth or query fewer entities."
        )
    return f"{text}\n\n{usage}" if usage else text


def register_dependency_tree_tool(
    mcp: MCPServer,
    provider: DependencyTreeProvider,
    caps: ToolCaps,
    tests_provider: DependentTestsProvider | None = None,
    usage_provider: UsageProvider | None = None,
) -> None:
    max_depth = caps.dependency_tree_max_depth

    @mcp.tool()
    def dependency_tree(entity: str, direction: str = "dependencies", depth: int = 1) -> str:
        """Static dependency tree of a code entity."""
        clamped = max(1, min(depth, max_depth))
        if direction == "tests" and tests_provider is not None:
            entities = [e.strip() for e in entity.split(",") if e.strip()]
            rows, unknown = tests_provider(entities, clamped)
            usages = None
            if usage_provider is not None:
                usages = usage_provider(usage_intermediates(rows), entities)
            return render_dependent_tests(rows, unknown, caps, usages)
        if direction not in ("dependencies", "dependents"):
            return "Error: direction must be 'dependencies', 'dependents' or 'tests'"
        tree = provider(entity, cast(DependencyDirection, direction), clamped)
        if tree is None:
            return (
                f"Unknown entity: {entity!r} - use the project's entity id "
                "format (see tool description)! Check spelling with grep first"
            )
        return render_dependency_tree(tree, caps)
