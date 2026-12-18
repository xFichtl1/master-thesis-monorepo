"""MCP stdio server: fs tools + Java dependency_tree.

Usage: python -m llm_rts_java.mcp_server --root <checkout> --sha <sha>
           --project <name> [--cache-dir <dir>] [cap flags]
"""

from __future__ import annotations

import argparse
from functools import partial
from pathlib import Path

from llm_rts_core.approaches.tools.dep_tool import register_dependency_tree_tool
from llm_rts_core.approaches.tools.fs_server import (
    add_caps_arguments,
    build_server,
    caps_from_args,
)

from llm_rts_java import JavaAdapter


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, required=True)
    parser.add_argument("--sha", required=True)
    parser.add_argument("--project", required=True)
    parser.add_argument("--cache-dir", type=Path, default=None)
    add_caps_arguments(parser)
    args = parser.parse_args()

    caps = caps_from_args(args)
    mcp = build_server(args.root, caps, name="java-tools")
    context = JavaAdapter().code_context(args.project, args.root, args.sha, args.cache_dir)
    provider = partial(context.dependency_tree, max_nodes=caps.dependency_tree_max_nodes)
    register_dependency_tree_tool(
        mcp,
        provider,
        caps,
        tests_provider=context.dependent_tests,
        usage_provider=context.entity_usage_lines,
    )
    mcp.run(transport="stdio")


if __name__ == "__main__":
    main()
