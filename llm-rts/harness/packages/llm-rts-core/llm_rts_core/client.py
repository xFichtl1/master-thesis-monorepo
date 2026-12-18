"""OpenAI-compatible client for llama-server with constrained decoding."""

from __future__ import annotations

import hashlib
import json
import time
import urllib.parse
import urllib.request
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Literal

import openai

from llm_rts_core.settings import ModelsConfig

CassetteMode = Literal["off", "record", "replay"]


class TransportError(RuntimeError):
    """Transport-level failure after the allowed retry."""


@dataclass(frozen=True)
class ToolCallRequest:
    """A tool call the model asked for (arguments as the raw JSON string)."""

    id: str
    name: str
    arguments: str

    def as_message_entry(self) -> dict[str, Any]:
        """OpenAI assistant-message ``tool_calls`` entry."""
        return {
            "id": self.id,
            "type": "function",
            "function": {"name": self.name, "arguments": self.arguments},
        }


@dataclass(frozen=True)
class ChatResult:
    content: str
    prompt_tokens: int
    completion_tokens: int
    latency_s: float
    retries: int
    t_start: float  # unix epoch
    t_end: float
    from_cassette: bool = False
    tool_calls: tuple[ToolCallRequest, ...] = ()


def _cassette_key(payload: dict[str, Any]) -> str:
    canonical = json.dumps(payload, sort_keys=True, ensure_ascii=False)
    return hashlib.sha256(canonical.encode()).hexdigest()


class LlamaClient:
    def __init__(
        self,
        base_url: str,
        model_id: str,
        temperature: float = 0.0,
        seed: int = 42,
        max_output_tokens: int = 2048,
        timeout_s: float = 600.0,
        cassette_path: Path | None = None,
        cassette_mode: CassetteMode = "off",
        extra_body: dict[str, Any] | None = None,
    ) -> None:
        self.base_url = base_url.rstrip("/")
        self.model_id = model_id
        self.temperature = temperature
        self.seed = seed
        self.max_output_tokens = max_output_tokens
        self.cassette_path = cassette_path
        self.cassette_mode: CassetteMode = cassette_mode
        self.extra_body = extra_body or {}
        self._client = openai.OpenAI(
            base_url=f"{self.base_url}/v1",
            api_key="local",  # llama-server ignores it, SDK requires it
            timeout=timeout_s,
            max_retries=0,  # we count retries ourselves
        )

    @classmethod
    def from_config(
        cls,
        models: ModelsConfig,
        model_key: str,
        cassette_path: Path | None = None,
        cassette_mode: CassetteMode = "off",
    ) -> "LlamaClient":
        """Build a client for a configured model"""
        model = models.models[model_key]
        extra_body: dict[str, Any] = {}
        if model.chat_template_kwargs:
            extra_body["chat_template_kwargs"] = dict(model.chat_template_kwargs)
        return cls(
            base_url=models.inference.base_url,
            model_id=model.alias or model.hf_repo,
            temperature=models.sampling.temperature,
            seed=models.inference.seed,
            max_output_tokens=models.prompt_budget.reserved_output,
            cassette_path=cassette_path,
            cassette_mode=cassette_mode,
            extra_body=extra_body,
        )

    # -------------------------------------------------------------------------
    # cassette

    def _load_cassette(self) -> dict[str, Any]:
        if self.cassette_path is not None and self.cassette_path.is_file():
            return json.loads(self.cassette_path.read_text())
        return {}

    def _store_cassette(self, key: str, entry: dict[str, Any]) -> None:
        assert self.cassette_path is not None
        cassette = self._load_cassette()
        cassette[key] = entry
        self.cassette_path.parent.mkdir(parents=True, exist_ok=True)
        self.cassette_path.write_text(json.dumps(cassette, indent=1, sort_keys=True))

    # -------------------------------------------------------------------------
    # chat

    def chat(
        self,
        system: str,
        user: str,
        json_schema: dict[str, Any] | None = None,
        schema_name: str = "selection",
    ) -> ChatResult:
        messages = [
            {"role": "system", "content": system},
            {"role": "user", "content": user},
        ]
        return self.chat_messages(messages, json_schema=json_schema, schema_name=schema_name)

    def chat_messages(
        self,
        messages: list[dict[str, Any]],
        tools: list[dict[str, Any]] | None = None,
        json_schema: dict[str, Any] | None = None,
        schema_name: str = "selection",
    ) -> ChatResult:
        """Multi-turn chat, optionally advertising tools.

        The request payload only gains keys when features are used, so
        cassette keys for plain system+user calls stay stable."""
        request: dict[str, Any] = {
            "model": self.model_id,
            "messages": messages,
            "temperature": self.temperature,
            "seed": self.seed,
            "max_tokens": self.max_output_tokens,
        }
        if tools is not None:
            request["tools"] = tools
        if json_schema is not None:
            request["response_format"] = {
                "type": "json_schema",
                "json_schema": {"name": schema_name, "schema": json_schema, "strict": True},
            }
        if self.extra_body:
            request["extra_body"] = self.extra_body

        key = _cassette_key(request)
        if self.cassette_mode == "replay":
            cassette = self._load_cassette()
            if key not in cassette:
                raise TransportError(
                    f"cassette replay miss for key {key[:12]}… in {self.cassette_path}"
                )
            entry = cassette[key]
            now = time.time()
            return ChatResult(
                content=entry["content"],
                prompt_tokens=entry["prompt_tokens"],
                completion_tokens=entry["completion_tokens"],
                latency_s=0.0,
                retries=0,
                t_start=now,
                t_end=now,
                from_cassette=True,
                tool_calls=tuple(ToolCallRequest(**call) for call in entry.get("tool_calls", [])),
            )

        result = self._chat_live(request)
        if self.cassette_mode == "record":
            entry = {
                "content": result.content,
                "prompt_tokens": result.prompt_tokens,
                "completion_tokens": result.completion_tokens,
            }
            if result.tool_calls:
                entry["tool_calls"] = [
                    {"id": c.id, "name": c.name, "arguments": c.arguments}
                    for c in result.tool_calls
                ]
            self._store_cassette(key, entry)
        return result

    def _chat_live(self, request: dict[str, Any]) -> ChatResult:
        retries = 0
        t_start = time.time()
        while True:
            try:
                response = self._client.chat.completions.create(**request)
                break
            except (
                openai.APIConnectionError,
                openai.APITimeoutError,
                openai.InternalServerError,
            ) as exc:
                if retries >= 1:
                    raise TransportError(f"llama-server call failed after retry: {exc}") from exc
                retries += 1
        t_end = time.time()

        choice = response.choices[0]
        content = choice.message.content or ""
        tool_calls = tuple(
            ToolCallRequest(id=c.id, name=c.function.name, arguments=c.function.arguments)
            for c in choice.message.tool_calls or ()
        )
        usage = response.usage
        return ChatResult(
            content=content,
            prompt_tokens=usage.prompt_tokens if usage else 0,
            completion_tokens=usage.completion_tokens if usage else 0,
            latency_s=t_end - t_start,
            retries=retries,
            t_start=t_start,
            t_end=t_end,
            tool_calls=tool_calls,
        )

    # -------------------------------------------------------------------------
    # server info

    def server_ctx_size(self) -> int | None:
        """The live server's n_ctx (per slot), or None if unreachable."""
        try:
            with urllib.request.urlopen(
                f"{self.base_url}/props?model={urllib.parse.quote(self.model_id)}", timeout=10
            ) as response:
                props = json.loads(response.read())
            n_ctx = props.get("default_generation_settings", {}).get("n_ctx")
            return int(n_ctx) if n_ctx else None
        except Exception:
            return None
