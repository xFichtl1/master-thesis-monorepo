"""Approach A: LLM drops tests from all tests gathered."""

from __future__ import annotations

import json
import time
from collections.abc import Mapping
from functools import partial

from pydantic import BaseModel, ConfigDict, Field

from llm_rts_core.adapter import (
    DEPENDENT_TEST_DETAIL_DISTANCE,
    INCOMPLETE_USAGE,
    CodeContext,
    DependentTest,
    FileEntityView,
    LanguageAdapter,
    dependent_test_lines,
)
from llm_rts_core.approaches.ast.scope import (
    DEPENDENT_TEST_MAX_DISTANCE,
    dependent_rows,
    pack_diff,
    reverse_roots,
    usage_block,
)
from llm_rts_core.approaches.base import (
    BUILD_SELECT_ALL_NOTES,
    EMPTY_DIFF_NOTES,
    build_affected_tests,
    CommitPairCtx,
    load_change,
    run_recorded,
)
from llm_rts_core.budget import TokenCounter, check_prompt_fits, effective_budget
from llm_rts_core.client import LlamaClient
from llm_rts_core.prompt import load_template, prompts_dir
from llm_rts_core.runrecord import (
    BudgetRecord,
    DroppedTestRecord,
    LlmCallRecord,
    PruneRecord,
    RepairEventRecord,
    RunRecord,
)
from llm_rts_core.selection import (
    RepairEvent,
    SelectedTest,
    Selection,
    add_always_run,
    add_changed_tests,
    fill_reasons,
    strip_reason,
)
from llm_rts_core.settings import ExperimentConfig, ModelsConfig

APPROACH_NAME = "prune"
_CANDIDATE_USAGE_LINES = 6
TECHNIQUE_LABEL = "llm-A"
SELECT_ALL_NOTES = (
    "Static candidates cover more than half the inventory. Selected without inference!"
)


class DroppedTest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    reason: str = Field(max_length=200)
    test_id: str


class PruneAnswer(BaseModel):
    """Per-batch model output."""

    model_config = ConfigDict(extra="forbid")

    drop: list[DroppedTest]


def prune_json_schema(test_ids: list[str], reasons: bool = True) -> dict[str, object]:
    """PruneAnswer schema with test_id constrained to the batch's candidates."""
    schema = PruneAnswer.model_json_schema()
    if not reasons:
        strip_reason(schema["$defs"]["DroppedTest"])
    schema["$defs"]["DroppedTest"]["properties"]["test_id"]["enum"] = test_ids
    # bounds the output
    schema["properties"]["drop"]["maxItems"] = len(test_ids)
    return schema


def pack_batches(
    rows: list[DependentTest],
    counter: TokenCounter,
    budget: int,
    evidence: Mapping[str, str] | None = None,
) -> list[tuple[str, list[str]]]:
    """Candidate lines (nearest first), each followed by its *evidence*
    block if it has one (indented)"""
    evidence = evidence or {}
    batches: list[tuple[list[str], list[str]]] = []
    used = budget + 1  # forces a new batch for the first line
    for line, ids in dependent_test_lines(rows):
        if len(ids) == 1 and ids[0] in evidence:
            line += "\n" + "\n".join(f"    {s}" for s in evidence[ids[0]].splitlines())
        cost = counter.estimate(line)
        if used + cost > budget:
            batches.append(([], []))
            used = 0
        used += cost
        batches[-1][0].append(line)
        batches[-1][1].extend(ids)
    return [("\n".join(lines), ids) for lines, ids in batches]


def _kept_test(row: DependentTest) -> SelectedTest:
    confidence = "high" if row.distance == 1 else "medium" if row.distance <= 3 else "low"
    reason = f"static distance {row.distance}"
    if row.via:
        reason += f" via {', '.join(row.via[:3])}"
    return SelectedTest(test_id=row.test_id, confidence=confidence, reason=reason[:200])


class PruneApproach:
    """Static candidate set, one constrained drop-list call per batch."""

    name = APPROACH_NAME

    def __init__(
        self,
        models: ModelsConfig,
        experiment: ExperimentConfig,
        model_key: str,
        client: LlamaClient | None = None,
    ) -> None:
        self.models = models
        self.experiment = experiment
        self.model_key = model_key
        model = models.models[model_key]
        self.model_id = model.hf_repo
        self.quant = model.quants["primary"].label
        self.client = client or LlamaClient.from_config(models, model_key)
        self.template = load_template(prompts_dir() / experiment.prompt_file("a_select"))

    def select_with_record(self, ctx: CommitPairCtx) -> tuple[Selection, RunRecord]:
        record = RunRecord(
            approach=self.name,
            technique=TECHNIQUE_LABEL,
            model_id=self.model_id,
            quant=self.quant,
            prompt_id=self.template.id,
            project=ctx.project,
            base_sha=ctx.base_sha,
            head_sha=ctx.head_sha,
            t_start=time.time(),
        )
        return run_recorded(record, partial(self._run, ctx))

    def _run(self, ctx: CommitPairCtx, record: RunRecord) -> Selection:
        experiment = self.experiment
        adapter, diff, inventory = load_change(ctx, experiment, record)
        if diff.is_empty:
            return Selection(notes=EMPTY_DIFF_NOTES)
        # build configuration (dependency versions, compiler level) reaches tests
        forced = (
            build_affected_tests(ctx.repo_path, ctx.head_sha, diff, inventory, adapter)
            if ctx.build_rule
            else set()
        )
        if forced is None:
            return Selection(select_all=True, notes=BUILD_SELECT_ALL_NOTES)

        code_context = adapter.code_context(
            ctx.project, ctx.repo_path, ctx.head_sha, experiment.cache_dir
        )
        if code_context is None:
            # the candidates ARE the static closure
            raise RuntimeError(
                f"Adapter {adapter.name!r} has no code-context capability!"
                "Prune is unsupported for this project"
            )
        views = code_context.changed_entity_views(diff)
        roots = reverse_roots(diff, views)
        dependents = code_context.dependents_by_distance(roots, DEPENDENT_TEST_MAX_DISTANCE)
        # multi-module repos repeat a test id
        nearest: dict[str, DependentTest] = {}
        for row in dependent_rows(dependents, inventory):
            nearest.setdefault(row.test_id, row)
        rows = list(nearest.values())
        record.pruning = PruneRecord(candidates=len(rows), build_forced=len(forced))

        # selection over half the inventory becomes select_all
        if 2 * len(set(nearest) | forced) > len(inventory.entries):
            return Selection(select_all=True, notes=SELECT_ALL_NOTES)

        # distance 0 = changed tests
        judged = [row for row in rows if row.distance > 0 and row.test_id not in forced]

        paths = {entry.test_id: entry.path for entry in inventory.entries}
        evidence: dict[str, str] = {}
        judgeable: list[DependentTest] = []
        for row in judged:
            if row.distance > DEPENDENT_TEST_DETAIL_DISTANCE:
                continue
            path = paths[row.test_id]
            closure = [other for other in dependents if other != path]
            # one extra line tells whether every use fits
            lines = code_context.usage_lines([path], closure, _CANDIDATE_USAGE_LINES + 1).get(
                path, ()
            )
            if len(lines) <= _CANDIDATE_USAGE_LINES and INCOMPLETE_USAGE not in lines:
                judgeable.append(row)
                if lines:
                    evidence[row.test_id] = "\n".join(lines)
        events: list[RepairEvent] = []
        dropped: dict[str, str] = {}
        if judgeable:
            dropped = self._prune(
                ctx,
                record,
                judgeable,
                evidence,
                views,
                roots,
                dependents,
                code_context,
                adapter,
                events,
            )

        kept = [_kept_test(row) for row in judged if row.test_id not in dropped]
        kept += [
            SelectedTest(
                test_id=test_id, confidence="high", reason="its module's build file changed"
            )
            for test_id in sorted(forced)
        ]
        selection = Selection(
            selected_tests=kept,
            notes=f"kept {len(kept) - len(forced)} of {len(judged)} statically reached tests"
            + (f", {len(forced)} for build changes" if forced else ""),
        )
        selection, added = add_changed_tests(selection, diff, inventory)
        events += added
        selection, added = add_always_run(selection, ctx.always_run, inventory)
        events += added
        record.repair_events = [RepairEventRecord.from_event(e) for e in events]
        return selection

    def _prune(
        self,
        ctx: CommitPairCtx,
        record: RunRecord,
        judged: list[DependentTest],
        evidence: dict[str, str],
        views: tuple[FileEntityView, ...],
        roots: list[str],
        dependents: dict[str, tuple[int, tuple[str, ...]]],
        code_context: CodeContext,
        adapter: LanguageAdapter,
        events: list[RepairEvent],
    ) -> dict[str, str]:
        """One drop-list call per batch. Returns test id -> drop reason."""
        experiment = self.experiment
        counter = TokenCounter(
            base_url=self.client.base_url,
            estimate_margin=experiment.estimate_margin,
            model=self.client.model_id,
        )
        # test_inventory = one batch's candidate list, code_context = usage lines
        sections = experiment.budgets_for("a")
        server_ctx = self.client.server_ctx_size()
        budget = effective_budget(self.models.prompt_budget, sections, server_ctx)

        diff_text, degradations = pack_diff(views, counter, sections.diff, adapter)
        usage_text = usage_block(dependents, code_context, roots, counter, sections.code_context)
        batches = pack_batches(judged, counter, sections.test_inventory, evidence)
        record.budget = BudgetRecord(
            effective_total_tokens=budget.total_tokens,
            server_ctx=server_ctx,
            section_tokens={
                "test_inventory": max(counter.estimate(text) for text, _ in batches),
                "code_context": counter.estimate(usage_text),
                "diff": counter.estimate(diff_text),
            },
            degradations=degradations,
        )
        assert record.pruning is not None
        omit = frozenset() if usage_text else frozenset({"code_context"})

        dropped: dict[str, str] = {}
        values = {
            "project_name": ctx.project,
            "build_tool": ctx.build_tool or "unknown",
            "test_framework": ctx.test_framework or "unknown",
            "usage_lines": usage_text,
            "changed_entity_view": diff_text,
        }
        system, shared = self.template.render(values, omit | {"final_instruction"})
        only_final = frozenset(self.template.sections) - {"final_instruction"}
        for index, (batch_text, ids) in enumerate(batches):
            _, batch_message = self.template.render({"candidates": batch_text}, only_final)
            exact = check_prompt_fits(counter, budget, system, f"{shared}\n\n{batch_message}")
            record.budget.prompt_tokens_exact = max(record.budget.prompt_tokens_exact, exact)
            # the hybrid model's KV cache can only be restored at a checkpoint, and llama-server
            # sets one where the last message starts
            messages = [
                {"role": "system", "content": system},
                {"role": "user", "content": shared},
                {"role": "user", "content": batch_message},
            ]
            result = self.client.chat_messages(
                messages,
                json_schema=prune_json_schema(ids, self.experiment.output_reasons),
                schema_name="prune",
            )
            record.llm_calls.append(LlmCallRecord.from_chat(f"prune-batch-{index}", result))
            record.pruning.batch_sizes.append(len(ids))

            data = json.loads(result.content)
            fill_reasons(data["drop"])
            answer = PruneAnswer.model_validate(data)
            batch_ids = set(ids)
            for drop in answer.drop:
                if drop.test_id not in batch_ids:
                    # the grammar's enum should prevents this live
                    events.append(RepairEvent(step="hallucinated_selection", detail=drop.test_id))
                elif drop.test_id in dropped:
                    events.append(RepairEvent(step="deduplicated", detail=drop.test_id))
                else:
                    dropped[drop.test_id] = drop.reason
        record.pruning.dropped = [
            DroppedTestRecord(test_id=test_id, reason=reason)
            for test_id, reason in sorted(dropped.items())
        ]
        return dropped
