"""Approach B: single-shot selection from skeleton + changed-entity diff."""

from __future__ import annotations

import time
from functools import partial

from llm_rts_core.approaches.ast.scope import assemble_scope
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
    LlmCallRecord,
    RepairEventRecord,
    RunRecord,
)
from llm_rts_core.selection import (
    Selection,
    add_always_run,
    add_build_tests,
    add_changed_tests,
    parse_selection,
    selection_json_schema,
    validate_selection,
)
from llm_rts_core.settings import ExperimentConfig, ModelsConfig

APPROACH_NAME = "ast"
TECHNIQUE_LABEL = "llm-B"


class AstApproach:
    """Tree-sitter skeleton + diff-to-AST mapping."""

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
        self.template = load_template(prompts_dir() / experiment.prompt_file("b_select"))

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
        cache_dir = experiment.cache_dir
        adapter, diff, inventory = load_change(ctx, experiment, record)

        if diff.is_empty:
            # nothing, so no inference needed
            return Selection(notes=EMPTY_DIFF_NOTES)
        forced = (
            build_affected_tests(ctx.repo_path, ctx.head_sha, diff, inventory, adapter)
            if ctx.build_rule
            else set()
        )
        if forced is None:
            return Selection(select_all=True, notes=BUILD_SELECT_ALL_NOTES)

        code_context = adapter.code_context(ctx.project, ctx.repo_path, ctx.head_sha, cache_dir)
        if code_context is None:
            raise NotImplementedError(
                f"adapter {adapter.name!r} has no code-context capability"
            )
        views = code_context.changed_entity_views(diff)

        counter = TokenCounter(
            base_url=self.client.base_url,
            estimate_margin=experiment.estimate_margin,
            model=self.client.model_id,
        )
        sections = experiment.budgets_for("b")
        server_ctx = self.client.server_ctx_size()
        budget = effective_budget(self.models.prompt_budget, sections, server_ctx)

        scope = assemble_scope(
            ctx.repo_path, diff, views, code_context, inventory, sections, counter, adapter
        )
        if scope.inventory_is_package_level:
            raise NotImplementedError(
                "inventory exceeds its budget"
            )

        values = {
            "project_name": ctx.project,
            "build_tool": ctx.build_tool or "unknown",
            "test_framework": ctx.test_framework or "unknown",
            "test_inventory": scope.test_inventory,
            "skeletons": scope.code_context,
            "changed_entity_view": scope.diff_text,
        }
        omit = frozenset({"code_context"}) if not scope.code_context else frozenset()
        system, user = self.template.render(values, omit_sections=omit)

        # recorded before the fit check so a too-big prompt still shows what was cut
        record.budget = BudgetRecord(
            effective_total_tokens=budget.total_tokens,
            server_ctx=server_ctx,
            section_tokens=dict(scope.section_tokens),
            degradations=list(scope.degradations),
        )
        record.budget.prompt_tokens_exact = check_prompt_fits(counter, budget, system, user)

        result = self.client.chat(
            system,
            user,
            json_schema=selection_json_schema(self.experiment.output_reasons, inventory.test_ids),
        )
        record.llm_calls.append(LlmCallRecord.from_chat("select", result))

        raw = parse_selection(result.content)
        selection, events = validate_selection(raw, inventory, adapter)
        selection, added = add_changed_tests(selection, diff, inventory)
        events += added
        selection, added = add_build_tests(selection, forced, inventory)
        events += added
        selection, added = add_always_run(selection, ctx.always_run, inventory)
        events += added
        record.repair_events = [RepairEventRecord.from_event(e) for e in events]
        return selection


class NoopApproach:
    """Trivial technique selecting nothing. Used for debugging."""

    name = "noop"

    def select_with_record(self, ctx: CommitPairCtx) -> tuple[Selection, RunRecord]:
        now = time.time()
        selection = Selection(select_all=False, selected_tests=[], notes="noop technique")
        record = RunRecord(
            approach="noop",
            technique="noop",
            model_id="n/a",
            project=ctx.project,
            base_sha=ctx.base_sha,
            head_sha=ctx.head_sha,
            t_start=now,
            t_end=time.time(),
            selection=selection,
        )
        return selection, record
