"""Prompt template loading and assembly.

Templates live in ``llm_rts_core/prompts/`` as markdown files with YAML
frontmatter (id, approach, spec_sections).
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from pathlib import Path

import yaml
from jinja2 import Environment, StrictUndefined, TemplateSyntaxError, meta

# order: 1–4 system, 5–9 user.
SPEC_SECTION_ORDER = (
    "role",
    "task",
    "output_contract",
    "tools",
    "project_context",
    "test_inventory",
    "code_context",
    "diff",
    "final_instruction",
)
SYSTEM_SECTIONS = frozenset({"role", "task", "output_contract", "tools"})

_USER_MARKER = "<!-- USER MESSAGE -->"
_SECTION_RE = re.compile(r"<(\w+)>\n(.*?)\n</\1>", re.DOTALL)

# No loaders, filters, or globals beyond Jinja2's builtins - section bodies
# are pure {{placeholder}} substitution
_ENV = Environment(undefined=StrictUndefined, keep_trailing_newline=True)


class PromptTemplateError(ValueError):
    pass


def _section_placeholders(body: str) -> frozenset[str]:
    return frozenset(meta.find_undeclared_variables(_ENV.parse(body)))


@dataclass(frozen=True)
class PromptTemplate:
    id: str
    approach: str
    spec_sections: tuple[str, ...]
    # section name -> raw section body (with {{placeholders}})
    sections: dict[str, str]

    @property
    def placeholders(self) -> frozenset[str]:
        return frozenset(
            name for body in self.sections.values() for name in _section_placeholders(body)
        )

    def render(
        self,
        values: dict[str, str],
        omit_sections: frozenset[str] = frozenset(),
    ) -> tuple[str, str]:
        """Render to (system_message, user_message)."""
        system_parts: list[str] = []
        user_parts: list[str] = []
        for name in SPEC_SECTION_ORDER:
            if name not in self.sections or name in omit_sections:
                continue
            body = self.sections[name]
            missing = sorted(_section_placeholders(body) - values.keys())
            if missing:
                raise PromptTemplateError(
                    f"template {self.id}: no value for "
                    f"placeholder {{{{{missing[0]}}}}} in section <{name}>"
                )
            rendered = _ENV.from_string(body).render(values)
            block = f"<{name}>\n{rendered}\n</{name}>"
            (system_parts if name in SYSTEM_SECTIONS else user_parts).append(block)
        return "\n\n".join(system_parts), "\n\n".join(user_parts)


def load_template(path: Path) -> PromptTemplate:
    text = path.read_text()
    if not text.startswith("---\n"):
        raise PromptTemplateError(f"{path}: missing YAML frontmatter")
    _, frontmatter, body = text.split("---\n", 2)
    meta = yaml.safe_load(frontmatter)
    for key in ("id", "approach", "spec_sections"):
        if key not in meta:
            raise PromptTemplateError(f"{path}: frontmatter missing {key!r}")

    sections: dict[str, str] = {}
    order_seen: list[str] = []
    for match in _SECTION_RE.finditer(body):
        name, content = match.group(1), match.group(2)
        if name not in SPEC_SECTION_ORDER:
            raise PromptTemplateError(f"{path}: unknown section <{name}>")
        if name in sections:
            raise PromptTemplateError(f"{path}: duplicate section <{name}>")
        try:
            _ENV.parse(content)
        except TemplateSyntaxError as exc:
            raise PromptTemplateError(
                f"{path}: invalid template syntax in section <{name}>: {exc}"
            ) from exc
        sections[name] = content
        order_seen.append(name)

    canonical = [s for s in SPEC_SECTION_ORDER if s in sections]
    if order_seen != canonical:
        raise PromptTemplateError(
            f"{path}: sections out of canonical order: {order_seen} (expected {canonical})"
        )
    declared = tuple(meta["spec_sections"])
    if set(declared) != set(sections):
        raise PromptTemplateError(
            f"{path}: frontmatter spec_sections {sorted(declared)} != "
            f"sections present {sorted(sections)}"
        )

    return PromptTemplate(
        id=str(meta["id"]),
        approach=str(meta["approach"]),
        spec_sections=declared,
        sections=sections,
    )


def prompts_dir() -> Path:
    return Path(__file__).resolve().parent / "prompts"
