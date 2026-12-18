"""LanguageAdapter registry"""

from __future__ import annotations

from llm_rts_core.adapter import LanguageAdapter
from llm_rts_java import JavaAdapter

__all__ = ["get_adapter", "register"]

_REGISTRY: dict[str, LanguageAdapter] = {}


def register(adapter: LanguageAdapter) -> None:
    if adapter.name in _REGISTRY:
        raise ValueError(f"Adapter {adapter.name!r} is already registered")
    _REGISTRY[adapter.name] = adapter


def get_adapter(name: str) -> LanguageAdapter:
    """The registered adapter for *name* (a config/projects.yaml key)."""
    try:
        return _REGISTRY[name]
    except KeyError as exc:
        known = ", ".join(sorted(_REGISTRY)) or "none"
        raise KeyError(f"unknown adapter {name!r} (registered: {known})") from exc


register(JavaAdapter())
