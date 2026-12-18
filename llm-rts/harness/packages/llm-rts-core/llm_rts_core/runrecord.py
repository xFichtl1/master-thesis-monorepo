"""Run-record schema + writer.

One JSON record per selection run: what ran (approach/model/prompt), on what
(project/commit pair), what it cost (tokens, wall time, phase timestamps),
what happened (raw output, repair-ladder events, budget degradations, outcome).
Downstream evaluation
"""

from __future__ import annotations

from pathlib import Path
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

from llm_rts_core.client import ChatResult
from llm_rts_core.selection import RepairEvent, Selection


class LlmCallRecord(BaseModel):
    model_config = ConfigDict(extra="forbid")

    purpose: str  # e.g. "select", "select-stage1", "select-stage2"
    prompt_tokens: int
    completion_tokens: int
    latency_s: float
    retries: int
    t_start: float  # unix epoch
    t_end: float
    from_cassette: bool = False
    raw_output: str  # verbatim model output, for post-hoc analysis

    @classmethod
    def from_chat(cls, purpose: str, result: ChatResult) -> "LlmCallRecord":
        return cls(
            purpose=purpose,
            prompt_tokens=result.prompt_tokens,
            completion_tokens=result.completion_tokens,
            latency_s=result.latency_s,
            retries=result.retries,
            t_start=result.t_start,
            t_end=result.t_end,
            from_cassette=result.from_cassette,
            raw_output=result.content,
        )


class ToolCallRecord(BaseModel):
    """One tool call in the agent loop."""

    model_config = ConfigDict(extra="forbid")

    name: str
    arguments: str  # raw JSON string as the model produced it
    result_chars: int
    result_tokens_est: int
    truncated: bool  # a tool output cap fired
    # MCP/protocol error, unparsable arguments, or tool-call budget exhausted
    is_error: bool
    pruned: bool = False  # result later replaced by a stub mid-loop
    latency_s: float = 0.0


class RepairEventRecord(BaseModel):
    model_config = ConfigDict(extra="forbid")

    step: str
    detail: str

    @classmethod
    def from_event(cls, event: RepairEvent) -> "RepairEventRecord":
        return cls(step=event.step, detail=event.detail)


class BudgetRecord(BaseModel):
    model_config = ConfigDict(extra="forbid")

    effective_total_tokens: int
    server_ctx: int | None = None
    prompt_tokens_exact: int = 0
    # estimated tokens per prompt section
    section_tokens: dict[str, int] = Field(default_factory=dict)
    # named degradations that fired, e.g. "diff_truncated"
    # "inventory_packages_only", "code_context_reduced"
    degradations: list[str] = Field(default_factory=list)


class DroppedTestRecord(BaseModel):
    model_config = ConfigDict(extra="forbid")

    test_id: str
    reason: str


class PruneRecord(BaseModel):
    """Approach A: the static candidate set and what the model dropped."""

    model_config = ConfigDict(extra="forbid")

    candidates: int  # tests in the static closure, changed tests included
    batch_sizes: list[int] = Field(default_factory=list)  # judged tests per LLM call
    build_forced: int = 0  # heir module's build file changed
    dropped: list[DroppedTestRecord] = Field(default_factory=list)


class RunRecord(BaseModel):
    model_config = ConfigDict(extra="forbid")

    approach: str  # "prune", "ast", "agent", "noop"
    technique: str  # experiment-matrix label, e.g. "llm-B"
    model_id: str
    quant: str = ""
    prompt_id: str = ""
    project: str
    adapter: str = ""  # registry name from config/projects.yaml (e.g. "java")
    test_id_format: str = ""  # id format the adapter defines (e.g. "java-fqn")
    base_sha: str
    head_sha: str
    build_rule: bool = False  # build-file changes forced tests / select_all
    t_start: float = 0.0
    t_end: float = 0.0
    llm_calls: list[LlmCallRecord] = Field(default_factory=list)
    tool_calls: list[ToolCallRecord] = Field(default_factory=list)
    budget_exhausted: bool = False
    forced_answer_reason: str = ""
    repair_events: list[RepairEventRecord] = Field(default_factory=list)
    budget: BudgetRecord | None = None
    pruning: PruneRecord | None = None
    selection: Selection | None = None
    outcome: Literal["ok", "error"] = "ok"
    error: str = ""


def write_run_record(record: RunRecord, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(record.model_dump_json(indent=1))
