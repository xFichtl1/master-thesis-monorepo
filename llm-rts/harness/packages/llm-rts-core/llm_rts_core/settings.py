"""Typed settings consumed by the library."""

from __future__ import annotations

from pathlib import Path

from pydantic import BaseModel, ConfigDict, Field


class StrictModel(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)


# --------------------------------------------------------------------------- models


class InferenceConfig(StrictModel):
    engine: str
    host: str
    port: int
    api: str
    parallel_slots: int
    kv_cache_quant: str
    flash_attention: bool
    gpu_layers: int
    seed: int
    ctx_size: int

    @property
    def base_url(self) -> str:
        return f"http://{self.host}:{self.port}"


class SamplingConfig(StrictModel):
    temperature: float


class PromptBudgetConfig(StrictModel):
    total_tokens: int
    reserved_output: int
    reserved_system: int


class QuantConfig(StrictModel):
    label: str
    file: str
    sha256: str


class ModelConfig(StrictModel):
    display_name: str
    hf_repo: str
    alias: str = ""
    quants: dict[str, QuantConfig]
    # forwarded to llama-server per request (e.g. enable_thinking: false)
    chat_template_kwargs: dict[str, bool | int | float | str] = {}
    notes: str = ""


class ModelsConfig(StrictModel):
    inference: InferenceConfig
    sampling: SamplingConfig
    prompt_budget: PromptBudgetConfig
    models: dict[str, ModelConfig]


# -----------------------------------------------------------------------------
# experiment


class SectionBudgets(StrictModel):
    """Per-section input token budgets."""

    project_context: int
    test_inventory: int
    code_context: int = 0
    diff: int


class DiffFilters(StrictModel):
    """Noise filters applied by diffing.py."""

    exclude_globs: tuple[str, ...] = ()
    drop_whitespace_only_hunks: bool = True


class ToolCaps(StrictModel):
    """Hard output caps for the agent approaches' tools (fs_tools.py, and the
    adapter-supplied dependency_tree via dep_tool.py). The same values feed
    the tool descriptions the model sees (fs_server.py)."""

    list_dir_max_entries: int = Field(200, gt=0)
    list_dir_max_depth: int = Field(2, gt=0)
    grep_max_matches: int = Field(80, gt=0)
    grep_max_output_chars: int = Field(16_000, gt=0)
    grep_max_context_lines: int = Field(3, ge=0)
    read_lines_max: int = Field(250, gt=0)
    find_files_max: int = Field(200, gt=0)
    # approach C only: caps for the adapter-supplied dependency_tree tool
    dependency_tree_max_depth: int = Field(2, gt=0)
    dependency_tree_max_nodes: int = Field(60, gt=0)
    dependency_tree_max_output_chars: int = Field(6_000, gt=0)


class AgentLimitsConfig(StrictModel):
    """Hard limits for the agent loop (approach C)."""

    max_tool_calls: int = Field(15, gt=0)
    prune_threshold: float = Field(0.75, gt=0, le=1)
    tool_caps: ToolCaps = ToolCaps()


class ExperimentConfig(StrictModel):
    estimate_margin: float = Field(gt=0)
    cache_dir: Path
    section_budgets: dict[str, SectionBudgets]
    diff_filters: DiffFilters = DiffFilters()
    agent_limits: AgentLimitsConfig = AgentLimitsConfig()
    output_reasons: bool = True

    def prompt_file(self, template_id: str) -> str:
        return f"{template_id}.md" if self.output_reasons else f"{template_id}_minimal.md"

    def budgets_for(self, approach: str) -> SectionBudgets:
        try:
            return self.section_budgets[approach]
        except KeyError as exc:
            raise KeyError(
                f"no section_budgets for approach {approach!r} in experiment.yaml"
            ) from exc
