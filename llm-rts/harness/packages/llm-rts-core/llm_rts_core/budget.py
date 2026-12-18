"""Token counting and per-section prompt budgets."""

from __future__ import annotations

import json
import urllib.error
import urllib.request
from dataclasses import dataclass

import tiktoken

from llm_rts_core.settings import PromptBudgetConfig, SectionBudgets


class BudgetExceededError(RuntimeError):
    """A rendered prompt does not fit the input budget."""

    def __init__(self, tokens: int, budget: int, detail: str = "") -> None:
        self.tokens = tokens
        self.budget = budget
        super().__init__(f"prompt is {tokens} tokens, input budget is {budget} {detail}".strip())


class TokenCounter:
    """Estimate locally, count exactly against llama-server when available."""

    def __init__(
        self, base_url: str | None = None, estimate_margin: float = 1.15, model: str = ""
    ) -> None:
        self._base_url = base_url.rstrip("/") if base_url else None
        self._model = model  # a router-mode server 400s /tokenize without it
        self._margin = estimate_margin
        self._encoding = tiktoken.get_encoding("o200k_base")

    def estimate(self, text: str) -> int:
        """Fast upper-bound estimate (tiktoken * safety margin)."""
        return int(len(self._encoding.encode(text)) * self._margin) + 1

    def count_exact(self, text: str) -> int:
        """Exact count via llama-server ``/tokenize``. Fallback is estimate()."""
        if self._base_url is None:
            return self.estimate(text)
        request = urllib.request.Request(
            f"{self._base_url}/tokenize",
            data=json.dumps(
                {"content": text, **({"model": self._model} if self._model else {})}
            ).encode(),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                payload = json.loads(response.read())
        except (urllib.error.URLError, TimeoutError):
            # server unreachable
            return self.estimate(text)
        tokens = payload.get("tokens")
        if not isinstance(tokens, list):
            raise RuntimeError(f"unexpected /tokenize response: {payload!r}")
        return len(tokens)


@dataclass(frozen=True)
class EffectiveBudget:
    """Configured budget clamped to the live server context."""

    total_tokens: int
    reserved_output: int
    reserved_system: int
    sections: SectionBudgets

    @property
    def input_tokens(self) -> int:
        return self.total_tokens - self.reserved_output - self.reserved_system


def effective_budget(
    prompt_budget: PromptBudgetConfig,
    sections: SectionBudgets,
    server_ctx: int | None = None,
) -> EffectiveBudget:
    """Clamp the configured total to the server's n_ctx."""
    total = prompt_budget.total_tokens
    if server_ctx is not None and server_ctx < total:
        total = server_ctx
    budget = EffectiveBudget(
        total_tokens=total,
        reserved_output=prompt_budget.reserved_output,
        reserved_system=prompt_budget.reserved_system,
        sections=sections,
    )
    section_sum = (
        sections.project_context + sections.test_inventory + sections.code_context + sections.diff
    )
    if section_sum > budget.input_tokens:
        raise BudgetExceededError(
            section_sum,
            budget.input_tokens,
            detail="(configured section budgets exceed the effective input budget)",
        )
    return budget


def check_prompt_fits(
    counter: TokenCounter,
    budget: EffectiveBudget,
    system: str,
    user: str,
) -> int:
    """Exact-count the final prompt. Raises BudgetExceededError if over."""
    tokens = counter.count_exact(system) + counter.count_exact(user)
    limit = budget.total_tokens - budget.reserved_output
    if tokens > limit:
        raise BudgetExceededError(tokens, limit)
    return tokens
