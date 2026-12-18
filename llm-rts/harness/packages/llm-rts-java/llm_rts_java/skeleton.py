"""Compact structural skeletons of Java files via tree-sitter.

Kept: package, project-internal imports, type declarations with their
hierarchy (extends/implements), field declarations (no initializers),
method/constructor with annotations.

Stripped: javadoc, comments, method bodies, initializer blocks, and
non-project imports (java.*/third-party carry no selection signal).
"""

from __future__ import annotations

from functools import cache

from tree_sitter import Language, Node, Parser

import tree_sitter_java

_TYPE_DECLARATIONS = frozenset(
    {
        "class_declaration",
        "interface_declaration",
        "enum_declaration",
        "record_declaration",
        "annotation_type_declaration",
    }
)

_CALLABLE_DECLARATIONS = frozenset(
    {"method_declaration", "constructor_declaration", "compact_constructor_declaration"}
)

_INDENT = "  "


@cache
def _parser() -> Parser:
    return Parser(Language(tree_sitter_java.language()))


def parse_java(source: bytes) -> Node:
    """Parse Java source, returning the tree-sitter root node."""
    return _parser().parse(source).root_node


def _text(source: bytes, node: Node) -> str:
    return source[node.start_byte : node.end_byte].decode("utf-8", errors="replace")


def _squash(text: str) -> str:
    """Collapse all whitespace runs to single spaces (one-line signatures)."""
    return " ".join(text.split())


def _comment_ranges(node: Node, end: int) -> list[tuple[int, int]]:
    """Byte ranges of comments inside *node* that start before *end*."""
    ranges: list[tuple[int, int]] = []
    stack = [node]
    while stack:
        current = stack.pop()
        if current.start_byte >= end:
            continue
        if current.type in ("line_comment", "block_comment"):
            ranges.append((current.start_byte, current.end_byte))
        else:
            stack.extend(current.children)
    return sorted(ranges)


def _signature_until(source: bytes, node: Node, stop: Node | None) -> str:
    """Node text up to (excluding) the *stop* child."""
    end = stop.start_byte if stop is not None else node.end_byte
    pieces: list[bytes] = []
    cursor = node.start_byte
    for c_start, c_end in _comment_ranges(node, end):
        pieces.append(source[cursor:c_start])
        cursor = max(cursor, c_end)
    pieces.append(source[cursor:end])
    text = b" ".join(pieces).decode("utf-8", errors="replace")
    return _squash(text).rstrip(" ;{")


def _render_field(source: bytes, node: Node) -> str:
    """Field declaration without initializers"""
    parts: list[str] = []
    names: list[str] = []
    for child in node.children:
        if child.type == "variable_declarator":
            name = child.child_by_field_name("name")
            if name is not None:
                names.append(_text(source, name))
        elif child.type not in (";", ",", "line_comment", "block_comment"):
            parts.append(_squash(_text(source, child)))
    return f"{' '.join(parts)} {', '.join(names)};".strip()


def _render_callable(source: bytes, node: Node) -> str:
    body = node.child_by_field_name("body")
    return _signature_until(source, node, body) + ";"


def _render_type(source: bytes, node: Node, indent: int) -> list[str]:
    pad = _INDENT * indent
    body = node.child_by_field_name("body")
    header = _signature_until(source, node, body)
    if body is None:
        return [f"{pad}{header};"]

    lines = [f"{pad}{header} {{"]
    inner = _INDENT * (indent + 1)

    if node.type == "enum_declaration":
        constants = [
            _text(source, c.child_by_field_name("name") or c)
            for c in body.children
            if c.type == "enum_constant"
        ]
        if constants:
            lines.append(f"{inner}{', '.join(constants)};")
        members = next((c for c in body.children if c.type == "enum_body_declarations"), None)
        member_nodes = members.children if members is not None else []
    else:
        member_nodes = body.children

    for member in member_nodes:
        if member.type == "field_declaration" or member.type == "constant_declaration":
            lines.append(f"{inner}{_render_field(source, member)}")
        elif member.type in _CALLABLE_DECLARATIONS:
            lines.append(f"{inner}{_render_callable(source, member)}")
        elif member.type == "annotation_type_element_declaration":
            lines.append(f"{inner}{_squash(_text(source, member))}")
        elif member.type in _TYPE_DECLARATIONS:
            lines.extend(_render_type(source, member, indent + 1))
        # initializer blocks, comments, punctuation: stripped

    lines.append(f"{pad}}}")
    return lines


def _import_name(source: bytes, node: Node) -> str:
    """Dotted name of an import_declaration (without `import`/`static`/`;`)."""
    for child in node.children:
        if child.type in ("scoped_identifier", "identifier"):
            name = _text(source, child)
            # wildcard imports keep their `.*` sibling
            if node.child_count and _text(source, node).rstrip().rstrip(";").endswith("*"):
                return name + ".*"
            return name
    return ""


def extract_skeleton(source: bytes, internal_prefixes: tuple[str, ...] = ()) -> str:
    """
    Skeleton of one Java file. *internal_prefixes* filters imports to
    project-internal ones (empty tuple => drop all imports).
    """
    root = parse_java(source)
    lines: list[str] = []
    for child in root.children:
        if child.type == "package_declaration":
            lines.append(_squash(_text(source, child)))
        elif child.type == "import_declaration":
            name = _import_name(source, child)
            if any(name.startswith(prefix) for prefix in internal_prefixes):
                lines.append(_squash(_text(source, child)))
        elif child.type in _TYPE_DECLARATIONS:
            lines.extend(_render_type(source, child, 0))
    return "\n".join(lines)


def compression_ratio(source: bytes, skeleton_text: str) -> float:
    """Skeleton size as a fraction of source size (character-level proxy)."""
    return len(skeleton_text) / max(len(source), 1)
