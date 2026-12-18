"""Approach C: diff + agentic retrieval over MCP tools.

The model receives the filtered diff and the test inventory, explores the
checkout via the four capped tools (fs_tools.py, served over stdio MCP),
and when it stops calling tools or a hard limit trips, delivers the
selection in one final constrained-decoding call.
"""

from __future__ import annotations

import json
import time
from collections.abc import Callable
from functools import partial
from contextlib import AbstractContextManager
from pathlib import Path
from typing import Any, Protocol

from llm_rts_core.adapter import LanguageAdapter
from llm_rts_core.approaches.base import (
    BUILD_SELECT_ALL_NOTES,
    EMPTY_DIFF_NOTES,
    build_affected_tests,
    CommitPairCtx,
    load_change,
    run_recorded,
)
from llm_rts_core.approaches.tools.mcp_bridge import (
    McpToolsClient,
    ToolCallResult,
)
from llm_rts_core.budget import TokenCounter, check_prompt_fits, effective_budget
from llm_rts_core.client import LlamaClient, ToolCallRequest
from llm_rts_core.diffing import StructuredDiff
from llm_rts_core.git import checked_out_commit, resolve_commit
from llm_rts_core.prompt import load_template, prompts_dir
from llm_rts_core.runrecord import (
    BudgetRecord,
    LlmCallRecord,
    RepairEventRecord,
    RunRecord,
    ToolCallRecord,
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
from llm_rts_core.settings import ExperimentConfig, ModelsConfig, ToolCaps

APPROACH_NAME = "agent"
TECHNIQUE_LABEL = "llm-C"

FINAL_ANSWER_NUDGE = (
    "Stop investigating now. Based on the evidence gathered so far, output "
    "the selection as JSON following the contract exactly. Remember: Include "
    "every test class that could be affected! Select from the inventory only."
)
PRUNE_STUB = "[result pruned - re-read if needed]"
# temperature 0 can lock into re-issuing one call
DUPLICATE_CALL_ERROR = (
    "error: identical call already made - its result is above; "
    "run a different query or give your final answer"
)


class ToolsSession(Protocol):
    """What the loop needs from the tool layer)."""

    def openai_tools(self) -> list[dict[str, Any]]: ...

    def call_tool(self, name: str, arguments: dict[str, Any]) -> ToolCallResult: ...


ToolsSessionFactory = Callable[[Path, ToolCaps], AbstractContextManager[ToolsSession]]


class ToolsApproach:
    """Agent loop: seeded prompt -> capped tool calls -> final constrained call."""

    def __init__(
        self,
        models: ModelsConfig,
        experiment: ExperimentConfig,
        model_key: str,
        client: LlamaClient | None = None,
        session_factory: ToolsSessionFactory | None = None,
    ) -> None:
        self.name = APPROACH_NAME
        self.technique = TECHNIQUE_LABEL
        self.models = models
        self.experiment = experiment
        self.model_key = model_key
        model = models.models[model_key]
        self.model_id = model.hf_repo
        self.quant = model.quants["primary"].label
        self.client = client or LlamaClient.from_config(models, model_key)
        self.session_factory = session_factory
        self.template = load_template(prompts_dir() / experiment.prompt_file("c_select"))

    def select_with_record(self, ctx: CommitPairCtx) -> tuple[Selection, RunRecord]:
        record = RunRecord(
            approach=self.name,
            technique=self.technique,
            model_id=self.model_id,
            quant=self.quant,
            prompt_id=self.template.id,
            project=ctx.project,
            base_sha=ctx.base_sha,
            head_sha=ctx.head_sha,
            t_start=time.time(),
        )
        return run_recorded(record, partial(self._run, ctx))

    # -------------------------------------------------------------------------
    # run

    def _run(self, ctx: CommitPairCtx, record: RunRecord) -> Selection:
        experiment = self.experiment
        limits = experiment.agent_limits
        adapter, diff, inventory = load_change(ctx, experiment, record)
        if diff.is_empty:
            # nothing => no inference needed
            return Selection(notes=EMPTY_DIFF_NOTES)
        forced = (
            build_affected_tests(ctx.repo_path, ctx.head_sha, diff, inventory, adapter)
            if ctx.build_rule
            else set()
        )
        if forced is None:
            return Selection(select_all=True, notes=BUILD_SELECT_ALL_NOTES)

        counter = TokenCounter(
            base_url=self.client.base_url,
            estimate_margin=experiment.estimate_margin,
            model=self.client.model_id,
        )
        sections = experiment.budgets_for("c")
        server_ctx = self.client.server_ctx_size()
        budget = effective_budget(self.models.prompt_budget, sections, server_ctx)
        degradations: list[str] = []

        inventory_text = adapter.render_inventory(inventory)
        if counter.estimate(inventory_text) > sections.test_inventory:
            raise NotImplementedError(
                "Inventory exceeds its budget!"
            )
        diff_text, diff_degradations = _render_diff(diff, counter, sections.diff)
        degradations.extend(diff_degradations)

        system, user = self.template.render(
            {
                "project_name": ctx.project,
                "build_tool": ctx.build_tool or "unknown",
                "test_framework": ctx.test_framework or "unknown",
                "test_inventory": inventory_text,
                "diff": diff_text,
                "max_tool_calls": str(limits.max_tool_calls),
            }
        )
        # recorded before anything can fail, so failed runs still show what was cut
        record.budget = BudgetRecord(
            effective_total_tokens=budget.total_tokens,
            server_ctx=server_ctx,
            section_tokens={
                "test_inventory": counter.estimate(inventory_text),
                "diff": counter.estimate(diff_text),
            },
            degradations=degradations,
        )
        record.budget.prompt_tokens_exact = check_prompt_fits(counter, budget, system, user)

        with self._open_session(ctx, adapter, limits.tool_caps) as tools:
            raw = self._agent_loop(
                tools, system, user, budget.input_tokens, counter, record, inventory.test_ids
            )

        selection, events = validate_selection(raw, inventory, adapter)
        selection, added = add_changed_tests(selection, diff, inventory)
        events += added
        selection, added = add_build_tests(selection, forced, inventory)
        events += added
        selection, added = add_always_run(selection, ctx.always_run, inventory)
        events += added
        record.repair_events = [RepairEventRecord.from_event(e) for e in events]
        return selection

    def _open_session(
        self, ctx: CommitPairCtx, adapter: LanguageAdapter, caps: ToolCaps
    ) -> AbstractContextManager[ToolsSession]:
        # the tools read files from disk, while diff and inventory come from
        # the object store at head_sha
        if checked_out_commit(ctx.repo_path) != resolve_commit(ctx.repo_path, ctx.head_sha):
            raise RuntimeError(
                f"{ctx.repo_path} is not checked out at head {ctx.head_sha}! The "
                "agent's tools read the working tree - check out the head commit first"
            )
        if self.session_factory is not None:  # test override
            return self.session_factory(ctx.repo_path, caps)
        server = adapter.dependency_server(
            ctx.project, ctx.repo_path, ctx.head_sha, caps, self.experiment.cache_dir
        )
        if server is None:
            raise RuntimeError(
                f"Adapter {adapter.name!r} provides no dependency server! "
                "Agent is unsupported for this project"
            )
        return McpToolsClient(server)

    # -------------------------------------------------------------------------
    # loop

    def _agent_loop(
        self,
        tools: ToolsSession,
        system: str,
        user: str,
        input_budget: int,
        counter: TokenCounter,
        record: RunRecord,
        test_ids: tuple[str, ...],
    ) -> Selection:
        limits = self.experiment.agent_limits
        openai_tools = tools.openai_tools()
        messages: list[dict[str, Any]] = [
            {"role": "system", "content": system},
            {"role": "user", "content": user},
        ]
        # message index of each un-pruned tool result, oldest first,
        # paired with its record index
        prunable: list[tuple[int, int]] = []
        calls_used = 0
        seen_calls: set[tuple[str, str]] = set()
        forced_reason = ""

        while True:
            result = self.client.chat_messages(messages, tools=openai_tools)
            record.llm_calls.append(
                LlmCallRecord.from_chat(f"agent-turn-{len(record.llm_calls)}", result)
            )

            if not result.tool_calls:
                # the model considers its investigation finished, keep its
                # conclusion in the transcript for the final constrained call
                if result.content:
                    messages.append({"role": "assistant", "content": result.content})
                break

            messages.append(
                {
                    "role": "assistant",
                    "content": result.content or "",
                    "tool_calls": [c.as_message_entry() for c in result.tool_calls],
                }
            )
            for call in result.tool_calls:
                over_budget = calls_used >= limits.max_tool_calls
                duplicate = (call.name, call.arguments) in seen_calls
                seen_calls.add((call.name, call.arguments))
                text, tool_record = self._execute_tool(tools, call, counter, over_budget, duplicate)
                messages.append({"role": "tool", "tool_call_id": call.id, "content": text})
                record.tool_calls.append(tool_record)
                if not over_budget:
                    prunable.append((len(messages) - 1, len(record.tool_calls) - 1))
                    calls_used += 1

            if calls_used >= limits.max_tool_calls:
                forced_reason = "max_tool_calls"
                break

            # mid-loop pruning: oldest tool RESULTS -> stubs, calls stay
            threshold = int(input_budget * limits.prune_threshold)
            while prunable and _conversation_tokens(messages, counter) > threshold:
                message_index, record_index = prunable.pop(0)
                messages[message_index]["content"] = PRUNE_STUB
                record.tool_calls[record_index].pruned = True
            if _conversation_tokens(messages, counter) > input_budget:
                forced_reason = "token_budget"
                break

        if forced_reason:
            record.budget_exhausted = True
            record.forced_answer_reason = forced_reason

        # final constrained call with no tools
        messages.append({"role": "user", "content": FINAL_ANSWER_NUDGE})
        result = self.client.chat_messages(
            messages,
            json_schema=selection_json_schema(self.experiment.output_reasons, test_ids),
        )
        record.llm_calls.append(LlmCallRecord.from_chat("select-final", result))
        return parse_selection(result.content)

    def _execute_tool(
        self,
        tools: ToolsSession,
        call: ToolCallRequest,
        counter: TokenCounter,
        over_budget: bool,
        duplicate: bool = False,
    ) -> tuple[str, ToolCallRecord]:
        t_start = time.time()
        if over_budget:
            text = "Error: tool-call budget exhausted! Answer with what you have."
            outcome = ToolCallResult(text=text, is_error=True, truncated=False)
        elif duplicate:
            text = DUPLICATE_CALL_ERROR
            outcome = ToolCallResult(text=text, is_error=True, truncated=False)
        else:
            try:
                arguments = json.loads(call.arguments)
                if not isinstance(arguments, dict):
                    raise ValueError("arguments must be a JSON object")
            except ValueError as exc:
                outcome = ToolCallResult(
                    text=f"Error: invalid tool arguments: {exc}", is_error=True, truncated=False
                )
            else:
                outcome = tools.call_tool(call.name, arguments)
            text = outcome.text or "(empty result)"
        return text, ToolCallRecord(
            name=call.name,
            arguments=call.arguments,
            result_chars=len(text),
            result_tokens_est=counter.estimate(text),
            truncated=outcome.truncated,
            is_error=outcome.is_error,
            latency_s=0.0 if over_budget else time.time() - t_start,
        )


def _conversation_tokens(messages: list[dict[str, Any]], counter: TokenCounter) -> int:
    """Estimate of the transcript (content + tool-call args)."""
    total = 0
    for message in messages:
        total += counter.estimate(str(message.get("content") or ""))
        for call in message.get("tool_calls", ()):  # assistant tool-call turns
            total += counter.estimate(call["function"]["arguments"]) + 20
    return total


def _render_diff(diff: StructuredDiff, counter: TokenCounter, budget: int) -> tuple[str, list[str]]:
    """Filtered unified diff, packed file-by-file into the section budget.

    Files that do not fit degrade to a one-line header stating what was
    omitted (the model can read the file via tools instead).
    """
    blocks: list[str] = []
    used = 0
    truncated = False
    for file in diff.files:
        header = f"--- {file.base_path}\n+++ {file.path} ({file.change_type})"
        body = "\n".join(hunk.text.rstrip("\n") for hunk in file.hunks)
        block = f"{header}\n{body}" if body else header
        cost = counter.estimate(block)
        if used + cost > budget:
            stub = f"{header}\n[{len(file.hunks)} hunks omitted for budget - inspect via tools]"
            blocks.append(stub)
            used += counter.estimate(stub)
            truncated = True
            continue
        blocks.append(block)
        used += cost
    return "\n\n".join(blocks), (["diff_truncated"] if truncated else [])
