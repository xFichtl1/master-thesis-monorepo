from __future__ import annotations

from dataclasses import dataclass, field, replace
from pathlib import Path, PurePosixPath

from llm_rts_core.budget import TokenCounter
from llm_rts_core.settings import SectionBudgets
from llm_rts_core.diffing import StructuredDiff
from llm_rts_core.inventory import TestInventory
from llm_rts_core.adapter import (
    CodeContext,
    DependentTest,
    LanguageAdapter,
    FileEntityView,
    dependent_test_lines,
    render_entity_views,
)

_BODY_CAP_LINES = 40
DEPENDENT_TEST_MAX_DISTANCE = 5
_USAGE_LINES_PER_FILE = 2


@dataclass
class ScopedContext:
    test_inventory: str
    code_context: str  # may be empty (section omitted)
    diff_text: str
    section_tokens: dict[str, int] = field(default_factory=dict)
    degradations: list[str] = field(default_factory=list)
    inventory_is_package_level: bool = False
    skeleton_files: list[str] = field(default_factory=list)
    dependent_tests: list[str] = field(default_factory=list)


def _capped_views(views: tuple[FileEntityView, ...], max_body_lines: int | None) -> str:
    if max_body_lines is None:
        return render_entity_views(views)
    capped = tuple(
        replace(
            v,
            entities=tuple(
                replace(e, new_body=_cap_lines(e.new_body, max_body_lines)) for e in v.entities
            ),
            raw_fallback=tuple(_cap_lines(r, max_body_lines) or "" for r in v.raw_fallback),
        )
        for v in views
    )
    return render_entity_views(capped)


def _cap_lines(text: str | None, limit: int) -> str | None:
    if text is None:
        return None
    lines = text.splitlines()
    if len(lines) <= limit:
        return text
    omitted = len(lines) - limit
    return "\n".join([*lines[:limit], f"    … [{omitted} lines truncated]"])


def _view_rank(view: FileEntityView, adapter: LanguageAdapter) -> int:
    """Test-affecting potential: main source > build files > tests > rest."""
    if adapter.is_source_file(view.path) and not adapter.is_test_file(view.path):
        return 0
    if adapter.is_build_file(view.path):
        return 1
    if adapter.is_test_file(view.path):
        return 2
    return 3


def _stub_line(view: FileEntityView) -> str:
    if not view.entities and not view.raw_fallback:
        return f"~ {view.change_type}: {view.path} (comment-only)"
    return (
        f"~ {view.change_type}: {view.path} "
        f"({len(view.entities)} changed entities, {len(view.raw_fallback)} raw hunks)"
    )


def _pack_views_with_stubs(
    views: tuple[FileEntityView, ...],
    counter: TokenCounter,
    budget: int,
    adapter: LanguageAdapter,
) -> str:
    """Final diff degradation"""
    ranked = sorted(views, key=lambda v: (_view_rank(v, adapter), v.path))
    stub_costs = [counter.estimate(_stub_line(v)) for v in ranked]
    used = sum(stub_costs)
    rendered: list[str] = []
    for view, stub_cost in zip(ranked, stub_costs, strict=True):
        block = _capped_views((view,), _BODY_CAP_LINES)
        delta = counter.estimate(block) - stub_cost
        if used + delta <= budget:
            used += delta
            rendered.append(block)
        else:
            rendered.append(_stub_line(view))
    return "\n\n".join(rendered)


def dependent_rows(
    dependents: dict[str, tuple[int, tuple[str, ...]]], inventory: TestInventory
) -> list[DependentTest]:
    """Inventory tests in the reverse closure, nearest first (via = file stems)."""
    return sorted(
        (
            DependentTest(
                test_id=entry.test_id,
                distance=dependents[entry.path][0],
                via=tuple(PurePosixPath(p).stem for p in dependents[entry.path][1]),
            )
            for entry in inventory.entries
            if entry.path in dependents
        ),
        key=lambda row: (row.distance, row.test_id),
    )


def _dependent_tests_block(
    dependents: dict[str, tuple[int, tuple[str, ...]]],
    inventory: TestInventory,
    counter: TokenCounter,
    budget: int,
) -> tuple[str, list[str], bool]:
    """Inventory tests in the reverse closure, nearest first"""
    rows = dependent_rows(dependents, inventory)
    if not rows:
        return "", [], False
    lines = [
        "Test classes that statically reference the changed code (distance 0 = "
        "changed test, 1 = uses a changed file, 2-3 = uses the named "
        "intermediate files one distance closer, 4+ = longer chains, grouped "
        "by package):"
    ]
    shown: list[str] = []
    used = counter.estimate(lines[0])
    for line, ids in dependent_test_lines(rows):
        cost = counter.estimate(line)
        if used + cost > budget:
            lines.append(f"[...] {len(rows) - len(shown)} more test classes omitted (budget)")
            return "\n".join(lines), shown, True
        used += cost
        lines.append(line)
        shown.extend(ids)
    return "\n".join(lines), shown, False


def usage_block(
    dependents: dict[str, tuple[int, tuple[str, ...]]],
    code_context: CodeContext,
    roots: list[str],
    counter: TokenCounter,
    budget: int,
) -> str:
    """Lines where distance-1 files use the changed files."""
    through: dict[str, int] = {}
    for distance, via in dependents.values():
        if distance == 2:
            for path in via:
                through[path] = through.get(path, 0) + 1
    ranked = sorted(through, key=lambda path: (-through[path], path))
    usages = code_context.usage_lines(ranked, roots, _USAGE_LINES_PER_FILE)
    lines = [
        "Where distance-1 intermediates use the changed code (first lines per class, "
        "prefixed with the enclosing member):"
    ]
    used = counter.estimate(lines[0])
    for path in ranked:
        if path not in usages:
            continue
        block = "\n".join([f"{PurePosixPath(path).stem}:", *(f"  {u}" for u in usages[path])])
        cost = counter.estimate(block)
        if used + cost > budget:
            break
        used += cost
        lines.append(block)
    return "\n".join(lines) if len(lines) > 1 else ""


def pack_diff(
    views: tuple[FileEntityView, ...],
    counter: TokenCounter,
    budget: int,
    adapter: LanguageAdapter,
) -> tuple[str, list[str]]:
    """Changed-entity view within *budget*"""
    degradations: list[str] = []
    diff_text = _capped_views(views, None)
    if counter.estimate(diff_text) > budget:
        diff_text = _capped_views(views, _BODY_CAP_LINES)
        degradations.append("diff_bodies_capped")
    if counter.estimate(diff_text) > budget:
        diff_text = _pack_views_with_stubs(views, counter, budget, adapter)
        degradations.append("diff_truncated")
    return diff_text, degradations


def reverse_roots(diff: StructuredDiff, views: tuple[FileEntityView, ...]) -> list[str]:
    substantive = {v.path for v in views if v.entities or v.raw_fallback}
    return [
        f.path
        for f in diff.files
        if f.change_type not in ("deleted", "added") and f.path in substantive
    ]


def assemble_scope(
    repo: Path,
    diff: StructuredDiff,
    views: tuple[FileEntityView, ...],
    code_context: CodeContext,
    inventory: TestInventory,
    budgets: SectionBudgets,
    counter: TokenCounter,
    adapter: LanguageAdapter,
) -> ScopedContext:
    scope = ScopedContext(test_inventory="", code_context="", diff_text="")

    # test inventory (always included)
    inventory_text = adapter.render_inventory(inventory)
    if counter.estimate(inventory_text) > budgets.test_inventory:
        inventory_text = adapter.render_package_inventory(inventory)
        scope.degradations.append("inventory_packages_only")
        scope.inventory_is_package_level = True
    scope.test_inventory = inventory_text

    # diff (changed-entity view, degradations cap bodies, then stubs)
    scope.diff_text, diff_degradations = pack_diff(views, counter, budgets.diff, adapter)
    scope.degradations.extend(diff_degradations)

    # skeletons by priority until the budget is full
    substantive = {v.path for v in views if v.entities or v.raw_fallback}
    changed_source = [
        f
        for f in diff.files
        if f.is_source and f.change_type != "deleted" and f.path in substantive
    ]
    changed_paths = [f.path for f in changed_source]
    candidates = changed_paths + code_context.neighbor_paths(changed_paths)

    roots = reverse_roots(diff, views)
    dependents = code_context.dependents_by_distance(roots, DEPENDENT_TEST_MAX_DISTANCE)
    dependents_text, scope.dependent_tests, truncated = _dependent_tests_block(
        dependents,
        inventory,
        counter,
        budgets.code_context,
    )
    if truncated:
        scope.degradations.append("dependent_tests_truncated")

    usage_text = usage_block(
        dependents,
        code_context,
        roots,
        counter,
        budgets.code_context - counter.estimate(dependents_text),
    )
    blocks: list[str] = [b for b in (dependents_text, usage_text) if b]
    used = sum(counter.estimate(b) for b in blocks)
    skipped_changed_file = False
    for path in candidates:
        skeleton = code_context.skeleton_of(path)
        if skeleton is None:
            continue
        block = f"// {path}\n{skeleton}"
        cost = counter.estimate(block)
        if used + cost > budgets.code_context:
            if path in changed_paths:
                skipped_changed_file = True
            continue
        used += cost
        blocks.append(block)
        scope.skeleton_files.append(path)
    if skipped_changed_file:
        scope.degradations.append("code_context_changed_file_dropped")
    elif len(scope.skeleton_files) < len(candidates):
        scope.degradations.append("code_context_neighbors_truncated")
    scope.code_context = "\n\n".join(blocks)

    scope.section_tokens = {
        "test_inventory": counter.estimate(scope.test_inventory),
        "code_context": counter.estimate(scope.code_context),
        "diff": counter.estimate(scope.diff_text),
    }
    return scope
