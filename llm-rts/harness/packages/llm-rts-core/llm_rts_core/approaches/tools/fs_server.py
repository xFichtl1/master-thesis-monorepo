"""Minimal MCP stdio server exposing the four capped filesystem tools.

Runs as a subprocess of the agent loop. Caps arrive as CLI flags because a separate
process cannot share the harness Config object. The loop passes them from config/experiment.yaml.

Usage: python -m llm_rts_core.approaches.tools.fs_server --root /path/to/checkout
"""

from __future__ import annotations

import argparse
from pathlib import Path

from mcp.server.mcpserver import MCPServer

from llm_rts_core.approaches.tools.fs_tools import ToolExecutor, ToolInputError
from llm_rts_core.settings import ToolCaps


def add_caps_arguments(parser: argparse.ArgumentParser) -> None:
    """One ``--flag`` per ToolCaps field"""
    for name, field in ToolCaps.model_fields.items():
        parser.add_argument(f"--{name.replace('_', '-')}", type=int, default=field.default)


def caps_from_args(args: argparse.Namespace) -> ToolCaps:
    return ToolCaps(**{name: getattr(args, name) for name in ToolCaps.model_fields})


def build_server(root: Path, caps: ToolCaps, name: str = "fs-tools") -> MCPServer:
    """Return MCPServer with the four capped fs tools on."""
    executor = ToolExecutor(root, caps)
    mcp = MCPServer(name)

    def guarded(call) -> str:
        try:
            return call()
        except ToolInputError as exc:
            return f"error: {exc}"

    # descriptions carry the configured caps, so the model is told the real limits
    @mcp.tool(
        description="List directory entries (directories get a trailing '/'), up to\n"
        f"`depth` levels deep (max {caps.list_dir_max_depth}), capped at "
        f"{caps.list_dir_max_entries} entries. Use for\n"
        "orientation. Prefer find_files/grep for locating code."
    )
    def list_dir(path: str = ".", depth: int = 1) -> str:
        return guarded(lambda: executor.list_dir(path, depth))

    @mcp.tool(
        description="Find files by glob pattern relative to the project root, e.g.\n"
        "'**/StringUtils*.java' or 'src/test/**/*Test.java'. Returns up to\n"
        f"{caps.find_files_max} repo-relative paths, sorted."
    )
    def find_files(glob: str) -> str:
        return guarded(lambda: executor.find_files(glob))

    @mcp.tool(
        description="Search file contents with a regex (ripgrep syntax). Returns\n"
        f"matches as 'path:line: text', optionally with up to "
        f"{caps.grep_max_context_lines} context\n"
        f"lines, capped at {caps.grep_max_matches} matches. If output is truncated, narrow the\n"
        "pattern or scope it with `glob` (e.g. '**/test/**/*.java')."
    )
    def grep(pattern: str, glob: str | None = None, context_lines: int = 0) -> str:
        return guarded(lambda: executor.grep(pattern, glob, context_lines))

    @mcp.tool(
        description="Read lines [start, end] (1-indexed, inclusive) of a file, at\n"
        f"most {caps.read_lines_max} lines per call. The response header states the file's\n"
        "total line count. Locate interesting lines with grep first, then\n"
        "read precisely."
    )
    def read_lines(path: str, start: int, end: int) -> str:
        return guarded(lambda: executor.read_lines(path, start, end))

    return mcp


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, required=True)
    add_caps_arguments(parser)
    args = parser.parse_args()
    build_server(args.root, caps_from_args(args)).run(transport="stdio")


if __name__ == "__main__":
    main()
