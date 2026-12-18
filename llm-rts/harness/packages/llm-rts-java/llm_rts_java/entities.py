"""Diff hunk -> AST entity mapping"""

from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
from typing import Literal

from tree_sitter import Node

from llm_rts_core.diffing import FileDiff, StructuredDiff
from llm_rts_core.git import GitError, git_show
from llm_rts_core.adapter import ChangedEntity, FileEntityView
from llm_rts_java.skeleton import (
    _CALLABLE_DECLARATIONS,
    _TYPE_DECLARATIONS,
    _comment_ranges,
    _signature_until,
    _squash,
    _text,
    extract_skeleton,
    parse_java,
)

ChangeKind = Literal["added", "removed", "signature-changed", "body-changed"]

DeclKind = Literal["method", "constructor", "field", "type"]


@dataclass(frozen=True)
class Decl:
    """One declaration in one version of one file."""

    kind: DeclKind
    fqn: str  # package.Outer.Inner.name(params) for callables
    key: tuple[str, ...]
    name_key: tuple[str, ...]  # (container, name) - for signature-change matching
    signature: str
    start_line: int  # 1-based, inclusive
    end_line: int
    full_text: str
    node: Node = field(compare=False, repr=False, kw_only=True)

    @property
    def span(self) -> int:
        return self.end_line - self.start_line


def _package_of(source: bytes, root: Node) -> str:
    for child in root.children:
        if child.type == "package_declaration":
            return _squash(_text(source, child)).removeprefix("package ").rstrip(";")
    return ""


def _param_types(source: bytes, node: Node) -> str:
    """Comma-joined parameter types of a callable"""
    params = node.child_by_field_name("parameters")
    if params is None:
        return ""
    types: list[str] = []
    for child in params.named_children:
        if child.type in ("formal_parameter", "spread_parameter"):
            type_node = child.child_by_field_name("type")
            text = _squash(_text(source, type_node)) if type_node else "?"
            if child.type == "spread_parameter":
                text += "..."
            types.append(text)
        elif child.type == "receiver_parameter":
            continue
    return ", ".join(types)


def _collect_decls(source: bytes) -> tuple[str, list[Decl]]:
    """(package, all member/type declarations with line ranges)."""
    root = parse_java(source)
    package = _package_of(source, root)
    decls: list[Decl] = []

    def visit(node: Node, container: str) -> None:
        for child in node.children:
            if child.type in _TYPE_DECLARATIONS:
                name_node = child.child_by_field_name("name")
                name = _text(source, name_node) if name_node else "?"
                fqn = f"{container}.{name}" if container else name
                body = child.child_by_field_name("body")
                decls.append(
                    Decl(
                        kind="type",
                        fqn=fqn,
                        key=("type", fqn),
                        name_key=("type", fqn),
                        signature=_signature_until(source, child, body),
                        start_line=child.start_point[0] + 1,
                        end_line=child.end_point[0] + 1,
                        full_text=_text(source, child),
                        node=child,
                    )
                )
                if body is not None:
                    visit(body, fqn)
            elif child.type in _CALLABLE_DECLARATIONS:
                name_node = child.child_by_field_name("name")
                name = _text(source, name_node) if name_node else "?"
                params = _param_types(source, child)
                kind: DeclKind = "method" if child.type == "method_declaration" else "constructor"
                decls.append(
                    Decl(
                        kind=kind,
                        fqn=f"{container}.{name}({params})",
                        key=("callable", container, name, params),
                        name_key=("callable", container, name),
                        signature=_signature_until(
                            source, child, child.child_by_field_name("body")
                        ),
                        start_line=child.start_point[0] + 1,
                        end_line=child.end_point[0] + 1,
                        full_text=_text(source, child),
                        node=child,
                    )
                )
            elif child.type in ("field_declaration", "constant_declaration"):
                for declarator in child.children:
                    if declarator.type != "variable_declarator":
                        continue
                    name_node = declarator.child_by_field_name("name")
                    name = _text(source, name_node) if name_node else "?"
                    decls.append(
                        Decl(
                            kind="field",
                            fqn=f"{container}.{name}",
                            key=("field", container, name),
                            name_key=("field", container, name),
                            signature=_squash(_text(source, child)),
                            start_line=child.start_point[0] + 1,
                            end_line=child.end_point[0] + 1,
                            full_text=_text(source, child),
                            node=child,
                        )
                    )
            elif child.type in ("class_body", "enum_body_declarations", "enum_body"):
                visit(child, container)

    # top-level: package.Class containers
    for child in root.children:
        if child.type in _TYPE_DECLARATIONS:
            visit(root, package)
            break
    return package, decls


def _text_without_comments(source: bytes, node: Node) -> str:
    """Node text with all comments removed, lines stripped, blank lines
    dropped. Whitespace inside a line is kept as it may be in a string literal."""
    pieces: list[bytes] = []
    cursor = node.start_byte
    for c_start, c_end in _comment_ranges(node, node.end_byte):
        pieces.append(source[cursor:c_start])
        cursor = max(cursor, c_end)
    pieces.append(source[cursor : node.end_byte])
    text = b" ".join(pieces).decode("utf-8", errors="replace")
    return "\n".join(line.strip() for line in text.splitlines() if line.strip())


def _is_comment_only_hunk(text: str) -> bool:
    """All added/removed lines are (parts of) comments or blank."""
    for line in text.splitlines():
        if not line.startswith(("+", "-")) or line.startswith(("+++", "---")):
            continue
        stripped = line[1:].strip()
        if stripped and not stripped.startswith(("//", "/*", "*", "*/")):
            return False
    return True


def _smallest_containing(decls: list[Decl], line: int) -> Decl | None:
    best: Decl | None = None
    for decl in decls:
        if decl.start_line <= line <= decl.end_line:
            if best is None or decl.span < best.span:
                best = decl
    return best


_COMMENT_STARTS = ("//", "/*", "*")


def _field_order(decls: list[Decl], container: str) -> list[str]:
    fields = [d for d in decls if d.kind == "field" and d.key[1] == container]
    return [d.fqn for d in sorted(fields, key=lambda d: d.start_line)]


def _entity_map(decls: list[Decl]) -> dict[tuple[str, ...], Decl]:
    return {decl.key: decl for decl in decls}


def _view_for_java_file(
    repo: Path,
    diff: StructuredDiff,
    file_diff: FileDiff,
    internal_prefixes: tuple[str, ...],
) -> FileEntityView:
    base_source = head_source = b""
    if file_diff.change_type != "added":
        try:
            base_source = git_show(repo, diff.base_sha, file_diff.base_path)
        except GitError:
            base_source = b""
    if file_diff.change_type != "deleted":
        try:
            head_source = git_show(repo, diff.head_sha, file_diff.path)
        except GitError:
            head_source = b""

    if file_diff.change_type == "added":
        _, decls = _collect_decls(head_source)
        top = [d for d in decls if d.kind == "type"]
        entity = ChangedEntity(
            change="added",
            kind="type",
            fqn=top[0].fqn if top else file_diff.path,
            signature=top[0].signature if top else "",
            new_body=extract_skeleton(head_source, internal_prefixes),
        )
        return FileEntityView(file_diff.path, "added", (entity,))
    if file_diff.change_type == "deleted":
        _, decls = _collect_decls(base_source)
        entities = tuple(
            ChangedEntity(
                change="removed", kind="type", fqn=d.fqn, signature=d.signature, new_body=None
            )
            for d in decls
            if d.kind == "type"
        )
        return FileEntityView(file_diff.path, "deleted", entities)

    _, base_decls = _collect_decls(base_source)
    _, head_decls = _collect_decls(head_source)
    base_by_key = _entity_map(base_decls)
    head_by_key = _entity_map(head_decls)
    base_by_name: dict[tuple[str, ...], list[Decl]] = {}
    for decl in base_decls:
        base_by_name.setdefault(decl.name_key, []).append(decl)
    head_by_name: dict[tuple[str, ...], list[Decl]] = {}
    for decl in head_decls:
        head_by_name.setdefault(decl.name_key, []).append(decl)

    base_lines = base_source.decode("utf-8", "replace").splitlines()
    head_lines = head_source.decode("utf-8", "replace").splitlines()

    def touches(decl: Decl, lines: list[str], line: int) -> bool:
        """Blank and comment lines between members (a moved member, a new
        member's Javadoc) do not change their type."""
        text = lines[line - 1].strip()
        return decl.kind != "type" or bool(text) and not text.startswith(_COMMENT_STARTS)

    touched_base: dict[tuple[str, ...], Decl] = {}
    touched_head: dict[tuple[str, ...], Decl] = {}
    # a type's own changed lines (enum constants, initializer blocks): its view body
    type_lines: dict[tuple[str, ...], list[str]] = {}
    unmapped: list[str] = []
    for hunk in file_diff.hunks:
        hunk_mapped = True
        for line in hunk.removed_lines:
            decl = _smallest_containing(base_decls, line)
            if decl is None:
                hunk_mapped = False
            elif touches(decl, base_lines, line):
                touched_base.setdefault(decl.key, decl)
                if decl.kind == "type":
                    type_lines.setdefault(decl.key, []).append(f"- {base_lines[line - 1].strip()}")
        for line in hunk.added_lines:
            decl = _smallest_containing(head_decls, line)
            if decl is None:
                hunk_mapped = False
            elif touches(decl, head_lines, line):
                touched_head.setdefault(decl.key, decl)
                if decl.kind == "type":
                    type_lines.setdefault(decl.key, []).append(f"+ {head_lines[line - 1].strip()}")
        if not hunk_mapped and not _is_comment_only_hunk(hunk.text):
            unmapped.append(hunk.text)
    # moved fields are unchanged decls, but their order is the initialization order
    for key, head_decl in head_by_key.items():
        if head_decl.kind == "type" and key in base_by_key:
            base_order = _field_order(base_decls, head_decl.fqn)
            head_order = _field_order(head_decls, head_decl.fqn)
            # added/removed fields are reported themselves: compare the common ones
            if [f for f in base_order if f in head_order] != [
                f for f in head_order if f in base_order
            ]:
                touched_head.setdefault(key, head_decl)
                type_lines.setdefault(key, []).append("(field order changed)")

    def body(decl: Decl) -> str | None:
        """Full new text for members; for a type its signature and own changed lines."""
        if decl.kind != "type":
            return decl.full_text
        if decl.key not in type_lines:
            return None
        return "\n".join(
            [f"  signature: {decl.signature}", *(f"  {t}" for t in type_lines[decl.key])]
        )

    entities: dict[str, ChangedEntity] = {}

    def add(entity: ChangedEntity) -> None:
        entities.setdefault(entity.fqn + entity.change, entity)

    def is_doc_only(base_decl: Decl, head_decl: Decl) -> bool:
        """Identical code once comments are stripped (Javadoc-only edits)."""
        return _text_without_comments(base_source, base_decl.node) == _text_without_comments(
            head_source, head_decl.node
        )

    for key, head_decl in touched_head.items():
        base_decl = base_by_key.get(key)
        if base_decl is not None and is_doc_only(base_decl, head_decl):
            continue
        if base_decl is None:
            # key absent: signature change (unique name match) or addition
            candidates = base_by_name.get(head_decl.name_key, [])
            if len(candidates) == 1 and candidates[0].key not in head_by_key:
                add(
                    ChangedEntity(
                        change="signature-changed",
                        kind=head_decl.kind,
                        fqn=head_decl.fqn,
                        signature=head_decl.signature,
                        new_body=body(head_decl),
                    )
                )
            else:
                add(
                    ChangedEntity(
                        change="added",
                        kind=head_decl.kind,
                        fqn=head_decl.fqn,
                        signature=head_decl.signature,
                        new_body=head_decl.full_text if head_decl.kind != "type" else None,
                    )
                )
        else:
            change: ChangeKind = (
                "signature-changed"
                if base_decl.signature != head_decl.signature
                else "body-changed"
            )
            # a touched type declaration means its header changed
            add(
                ChangedEntity(
                    change=change,
                    kind=head_decl.kind,
                    fqn=head_decl.fqn,
                    signature=head_decl.signature,
                    new_body=body(head_decl),
                )
            )

    for key, base_decl in touched_base.items():
        if key in head_by_key:
            if key not in touched_head:
                # pure deletion inside the entity's body
                head_decl = head_by_key[key]
                if is_doc_only(base_decl, head_decl):
                    continue
                change = (
                    "signature-changed"
                    if base_decl.signature != head_decl.signature
                    else "body-changed"
                )
                add(
                    ChangedEntity(
                        change=change,
                        kind=head_decl.kind,
                        fqn=head_decl.fqn,
                        signature=head_decl.signature,
                        new_body=body(head_decl),
                    )
                )
            continue
        candidates = head_by_name.get(base_decl.name_key, [])
        if len(candidates) == 1 and candidates[0].key not in base_by_key:
            continue  # already reported as signature-changed from the head side
        add(
            ChangedEntity(
                change="removed",
                kind=base_decl.kind,
                fqn=base_decl.fqn,
                signature=base_decl.signature,
                new_body=None,
            )
        )

    ordered = tuple(sorted(entities.values(), key=lambda e: (e.fqn, e.change)))
    return FileEntityView(file_diff.path, file_diff.change_type, ordered, tuple(unmapped))


def changed_entity_views(
    repo: Path,
    diff: StructuredDiff,
    internal_prefixes: tuple[str, ...],
) -> tuple[FileEntityView, ...]:
    """One FileEntityView per changed file (raw-diff fallback for non-Java)."""
    views: list[FileEntityView] = []
    for file_diff in diff.files:
        if file_diff.is_source:
            views.append(_view_for_java_file(repo, diff, file_diff, internal_prefixes))
        else:
            views.append(
                FileEntityView(
                    path=file_diff.path,
                    change_type=file_diff.change_type,
                    entities=(),
                    raw_fallback=tuple(h.text for h in file_diff.hunks),
                )
            )
    return tuple(views)
