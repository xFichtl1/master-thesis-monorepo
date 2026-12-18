"""Selection output schema + validation + repair ladder."""

from __future__ import annotations

import json
import re
from collections.abc import Iterable, Sequence
from dataclasses import dataclass
from typing import TYPE_CHECKING, Any, Literal

from pydantic import BaseModel, ConfigDict, Field

from llm_rts_core.inventory import TestInventory

if TYPE_CHECKING:
    from llm_rts_core.adapter import LanguageAdapter
    from llm_rts_core.diffing import StructuredDiff

Confidence = Literal["high", "medium", "low"]

_CONFIDENCE_RANK = {"high": 2, "medium": 1, "low": 0}


class SelectedTest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    test_id: str  # format defined by the project's adapter (Java: FQN)
    confidence: Confidence
    # maxLength is grammar-enforced at generation time. Without it the model
    # writes multi-line justifications and hits the output-token cap mid-JSON
    reason: str = Field(max_length=200)


class Selection(BaseModel):
    model_config = ConfigDict(extra="forbid")

    select_all: bool = False
    selected_tests: list[SelectedTest] = Field(default_factory=list)
    notes: str = Field(default="", max_length=500)


def selection_json_schema(
    reasons: bool = True, test_ids: Sequence[str] | None = None
) -> dict[str, object]:
    """
    JSON schema for llama-server constrained decoding (response_format).
    *reasons* False = the minimal output ablation: no per-test reason, no notes.
    *test_ids* = the inventory: test_id must match one of them, so the model cannot
    invent names
    """
    schema = Selection.model_json_schema()
    if test_ids is not None:
        schema["$defs"]["SelectedTest"]["properties"]["test_id"]["pattern"] = inventory_id_pattern(
            test_ids
        )
    if not reasons:
        del schema["properties"]["notes"]
        strip_reason(schema["$defs"]["SelectedTest"])
    return schema


def inventory_id_pattern(test_ids: Sequence[str]) -> str:
    """Anchored regex matching exactly *test_ids*, nested by dot-separated segment."""
    tree: dict[str, dict] = {}
    for test_id in test_ids:
        node = tree
        for part in test_id.split("."):
            node = node.setdefault(part, {})
        node[""] = {}  # an id ends here

    def alternatives(node: dict[str, dict]) -> str:
        options = []
        for part, child in sorted(node.items()):
            if not part:
                continue
            option = re.escape(part)
            if any(child.keys() - {""}):
                rest = r"\." + alternatives(child)
                option += f"(?:{rest})?" if "" in child else rest
            options.append(option)
        return options[0] if len(options) == 1 else "(?:" + "|".join(options) + ")"

    return "^" + alternatives(tree) + "$"


def strip_reason(item_schema: dict[str, Any]) -> None:
    """Remove the grammar's `reason` from one item schema (minimal output ablation)."""
    del item_schema["properties"]["reason"]
    item_schema["required"].remove("reason")


def fill_reasons(items: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Minimal-output answers decode without reasons."""
    for item in items:
        item.setdefault("reason", "")
    return items


def parse_selection(content: str) -> Selection:
    data = json.loads(content)
    fill_reasons(data.get("selected_tests", []))
    return Selection.model_validate(data)


RepairStep = Literal[
    "renamed_to_inventory",
    "hallucinated_selection",
    "deduplicated",
    "select_all_wins",
    "changed_test_added",
    "always_run_added",
    "build_test_added",
]


@dataclass(frozen=True)
class RepairEvent:
    step: RepairStep
    detail: str


def validate_selection(
    raw: Selection,
    inventory: TestInventory,
    adapter: LanguageAdapter,
) -> tuple[Selection, list[RepairEvent]]:
    """Return the repaired selection + event log."""
    events: list[RepairEvent] = []
    inventory_ids = inventory.test_ids

    resolved: list[SelectedTest] = []
    for entry in raw.selected_tests:
        target = adapter.resolve_test_id(entry.test_id, inventory_ids)
        if target is None:
            events.append(RepairEvent(step="hallucinated_selection", detail=entry.test_id))
            continue
        if target != entry.test_id:
            events.append(
                RepairEvent(step="renamed_to_inventory", detail=f"{entry.test_id} -> {target}")
            )
            entry = entry.model_copy(update={"test_id": target})
        resolved.append(entry)

    deduped: dict[str, SelectedTest] = {}
    for entry in resolved:
        existing = deduped.get(entry.test_id)
        if existing is None:
            deduped[entry.test_id] = entry
        else:
            if _CONFIDENCE_RANK[entry.confidence] > _CONFIDENCE_RANK[existing.confidence]:
                deduped[entry.test_id] = entry
            events.append(RepairEvent(step="deduplicated", detail=entry.test_id))

    tests = sorted(deduped.values(), key=lambda t: t.test_id)

    select_all = raw.select_all
    if select_all and tests:
        events.append(
            RepairEvent(step="select_all_wins", detail=f"dropped {len(tests)} listed tests")
        )
        tests = []

    repaired = Selection(
        select_all=select_all,
        selected_tests=tests,
        notes=raw.notes,
    )
    return repaired, events


def add_changed_tests(
    selection: Selection, diff: StructuredDiff, inventory: TestInventory
) -> tuple[Selection, list[RepairEvent]]:
    """Inventory tests added or modified by the commit are always selected, whatever the model said"""
    if selection.select_all:
        return selection, []
    chosen = {test.test_id for test in selection.selected_tests}
    changed = {file.path for file in diff.files if file.change_type != "deleted"}
    added = [
        SelectedTest(test_id=entry.test_id, confidence="high", reason="changed by this commit")
        for entry in inventory.entries
        if entry.path in changed and entry.test_id not in chosen
    ]
    if not added:
        return selection, []
    tests = sorted([*selection.selected_tests, *added], key=lambda t: t.test_id)
    events = [RepairEvent(step="changed_test_added", detail=t.test_id) for t in added]
    return selection.model_copy(update={"selected_tests": tests}), events


def add_always_run(
    selection: Selection, always_run: Sequence[str], inventory: TestInventory
) -> tuple[Selection, list[RepairEvent]]:
    """The project's always_run tests are selected if the inventory has them."""
    return _add_required(
        selection, always_run, inventory, "always_run (project config)", "always_run_added"
    )


def add_build_tests(
    selection: Selection, forced: Iterable[str], inventory: TestInventory
) -> tuple[Selection, list[RepairEvent]]:
    """Tests of modules whose build file changed are selected."""
    return _add_required(
        selection, forced, inventory, "its module's build file changed", "build_test_added"
    )


def _add_required(
    selection: Selection,
    test_ids: Iterable[str],
    inventory: TestInventory,
    reason: str,
    step: RepairStep,
) -> tuple[Selection, list[RepairEvent]]:
    if selection.select_all:
        return selection, []
    chosen = {test.test_id for test in selection.selected_tests}
    present = {entry.test_id for entry in inventory.entries}
    added = [
        SelectedTest(test_id=test_id, confidence="high", reason=reason)
        for test_id in sorted(set(test_ids))
        if test_id in present and test_id not in chosen
    ]
    if not added:
        return selection, []
    tests = sorted([*selection.selected_tests, *added], key=lambda t: t.test_id)
    events = [RepairEvent(step=step, detail=t.test_id) for t in added]
    return selection.model_copy(update={"selected_tests": tests}), events
