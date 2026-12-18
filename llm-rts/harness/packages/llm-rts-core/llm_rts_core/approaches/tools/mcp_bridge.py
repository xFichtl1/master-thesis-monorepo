"""Sync facade over an MCP stdio session"""

from __future__ import annotations

import asyncio
import sys
import threading
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from mcp import Client, MCPError, StdioServerParameters

from llm_rts_core.approaches.tools.fs_tools import TRUNCATION_MARKER
from llm_rts_core.settings import ToolCaps


class McpBridgeError(RuntimeError):
    """The MCP subprocess/session failed (startup, call, or shutdown)."""


@dataclass(frozen=True)
class ToolCallResult:
    text: str
    is_error: bool  # protocol-level error (bad tool name, server crash)
    truncated: bool  # a cap fired (detected via the truncation marker)


def caps_cli_flags(caps: ToolCaps) -> list[str]:
    """CLI flags carrying every cap."""
    flags: list[str] = []
    for name, value in caps.model_dump().items():
        flags += [f"--{name.replace('_', '-')}", str(value)]
    return flags


def fs_server_parameters(root: Path, caps: ToolCaps) -> StdioServerParameters:
    """Command line for capped fs server (caps travel as flags)."""
    args = ["-m", "llm_rts_core.approaches.tools.fs_server", "--root", str(root)]
    args += caps_cli_flags(caps)
    return StdioServerParameters(command=sys.executable, args=args)


class McpToolsClient:
    """Blocking MCP client. Use as a context manager.

    with McpToolsClient(fs_server_parameters(root, caps)) as tools:
        schemas = tools.openai_tools()
        result = tools.call_tool("grep", {"pattern": "..."})
    """

    def __init__(self, server: StdioServerParameters, call_timeout_s: float = 120.0) -> None:
        self._server = server
        self._call_timeout_s = call_timeout_s
        self._loop: asyncio.AbstractEventLoop | None = None
        self._session: Client | None = None
        self._stop: asyncio.Event | None = None
        self._ready = threading.Event()
        self._startup_error: BaseException | None = None
        self._thread: threading.Thread | None = None

    # ------------------------------------------------------------ lifecycle

    def __enter__(self) -> "McpToolsClient":
        self._thread = threading.Thread(target=self._thread_main, name="mcp-fs-tools", daemon=True)
        self._thread.start()
        self._ready.wait(timeout=30)
        if self._startup_error is not None:
            raise McpBridgeError(
                f"MCP server failed to start: {self._startup_error}"
            ) from self._startup_error
        if self._session is None:
            raise McpBridgeError("MCP server did not become ready within 30s")
        return self

    def __exit__(self, *exc_info: object) -> None:
        if self._loop is not None and self._stop is not None:
            self._loop.call_soon_threadsafe(self._stop.set)
        if self._thread is not None:
            self._thread.join(timeout=10)

    def _thread_main(self) -> None:
        try:
            asyncio.run(self._session_main())
        except BaseException as exc:  # surfaced via _startup_error if pre-ready
            if not self._ready.is_set():
                self._startup_error = exc
                self._ready.set()

    async def _session_main(self) -> None:
        async with Client(self._server) as session:
            self._loop = asyncio.get_running_loop()
            self._session = session
            self._stop = asyncio.Event()
            self._ready.set()
            await self._stop.wait()

    def _submit(self, coro: Any) -> Any:
        assert self._loop is not None
        future = asyncio.run_coroutine_threadsafe(coro, self._loop)
        try:
            return future.result(timeout=self._call_timeout_s)
        except MCPError:
            raise  # a JSON-RPC error reply; the session is still alive
        except Exception as exc:
            raise McpBridgeError(f"MCP call failed: {exc}") from exc

    # -------------------------------------------------------------------------
    # calls

    def openai_tools(self) -> list[dict[str, Any]]:
        """The server's tools as OpenAI function-calling schemas."""
        if self._session is None:
            raise McpBridgeError("bridge not started (use as context manager)")
        listed = self._submit(self._session.list_tools())
        return [
            {
                "type": "function",
                "function": {
                    "name": tool.name,
                    "description": tool.description or "",
                    "parameters": tool.input_schema,
                },
            }
            for tool in listed.tools
        ]

    def call_tool(self, name: str, arguments: dict[str, Any]) -> ToolCallResult:
        if self._session is None:
            raise McpBridgeError("bridge not started (use as context manager)")
        try:
            result = self._submit(self._session.call_tool(name, arguments))
        except MCPError as exc:
            return ToolCallResult(text=f"error: {exc.message}", is_error=True, truncated=False)
        text = "\n".join(
            block.text for block in result.content if getattr(block, "type", "") == "text"
        )
        return ToolCallResult(
            text=text,
            is_error=bool(result.is_error),
            truncated=TRUNCATION_MARKER in text,
        )
