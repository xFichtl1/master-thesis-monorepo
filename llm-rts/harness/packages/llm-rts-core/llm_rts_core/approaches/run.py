"""Run one approach, write selection.json + run-record.json."""

from __future__ import annotations

from pathlib import Path

from llm_rts_core.approaches.ast.approach import AstApproach, NoopApproach
from llm_rts_core.approaches.base import Approach, CommitPairCtx
from llm_rts_core.approaches.prune.approach import PruneApproach
from llm_rts_core.runrecord import RunRecord, write_run_record
from llm_rts_core.settings import ExperimentConfig, ModelsConfig


def build_approach(
    technique: str,
    models: ModelsConfig,
    experiment: ExperimentConfig,
    model_key: str,
) -> Approach:
    technique = technique.lower()  # CI passes "llm-a", records say "llm-A"
    if technique in ("a", "prune", "llm-a"):
        return PruneApproach(models, experiment, model_key)
    if technique in ("c", "agent", "llm-c", "llm_approach_ast_mcp"):
        # local import: tools pulls in the MCP client stack
        from llm_rts_core.approaches.tools.approach import ToolsApproach

        return ToolsApproach(models, experiment, model_key)
    if technique in ("b", "ast", "llm-b", "llm_approach_ast"):
        return AstApproach(models, experiment, model_key)
    if technique == "noop":
        return NoopApproach()
    raise ValueError(f"Unknown technique {technique!r} (expected: prune | ast | agent | noop)")


def run_selection(
    technique: str,
    models: ModelsConfig,
    experiment: ExperimentConfig,
    ctx: CommitPairCtx,
    model_key: str,
    selection_out: Path,
    record_out: Path,
) -> RunRecord:
    """
    Run a technique and persist its outputs (the CI entry point).
    On error only the run-record is written.
    """
    selection_out.unlink(missing_ok=True)  # no stale file from an earlier run
    approach = build_approach(technique, models, experiment, model_key)
    selection, record = approach.select_with_record(ctx)
    if record.outcome == "ok":
        selection_out.parent.mkdir(parents=True, exist_ok=True)
        selection_out.write_text(selection.model_dump_json(indent=1))
    write_run_record(record, record_out)
    return record
