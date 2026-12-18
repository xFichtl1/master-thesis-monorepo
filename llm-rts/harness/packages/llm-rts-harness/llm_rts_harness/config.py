"""Typed access to config/*.yaml"""

from __future__ import annotations

import os
from functools import cached_property
from pathlib import Path
from typing import Literal, cast

import yaml

from llm_rts_core.settings import ExperimentConfig, ModelsConfig, StrictModel


class ConfigError(RuntimeError):
    pass


# -----------------------------------------------------------------------------
# projects.yaml


class ProjectDefaults(StrictModel):
    vcs: str
    language: str
    test_framework: str


class ProjectConfig(StrictModel):
    build: Literal["maven", "gradle"]
    adapter: str  # registry name in llm_rts_harness/adapters.py (e.g. "java")
    jdk: int
    suite_runtime_class: str = ""
    notes: str = ""
    # tests the static closure cannot reach
    always_run: tuple[str, ...] = ()


class ProjectsConfig(StrictModel):
    defaults: ProjectDefaults
    projects: dict[str, ProjectConfig]
    granularity: Literal["class"]

    def get(self, project: str) -> ProjectConfig:
        try:
            return self.projects[project]
        except KeyError:
            known = ", ".join(sorted(self.projects))
            raise ConfigError(
                f"unknown project {project!r} (pass --project; known: {known})"
            ) from None


# -----------------------------------------------------------------------------
# loading


def find_config_dir() -> Path:
    env = os.environ.get("LLM_RTS_CONFIG_DIR")
    path = Path(env) if env else Path(__file__).resolve().parents[3] / "config"
    if not (path / "models.yaml").is_file():
        raise ConfigError(f"{path} does not contain models.yaml")
    return path


def _load_yaml(path: Path) -> dict[str, object]:
    with path.open() as fh:
        data = yaml.safe_load(fh)
    if not isinstance(data, dict):
        raise ConfigError(f"{path} did not parse to a mapping")
    return data


class Config:
    """View over the three config files."""

    def __init__(self, config_dir: Path | None = None) -> None:
        self.config_dir = config_dir or find_config_dir()

    @cached_property
    def models(self) -> ModelsConfig:
        data = _load_yaml(self.config_dir / "models.yaml")
        host = os.environ.get("LLM_RTS_INFERENCE_HOST")
        port = os.environ.get("LLM_RTS_INFERENCE_PORT")
        if host or port:
            inf = dict(cast(dict[str, object], data.get("inference") or {}))
            if host:
                inf["host"] = host
            if port:
                inf["port"] = int(port)
            data["inference"] = inf
        return ModelsConfig.model_validate(data)

    @cached_property
    def projects(self) -> ProjectsConfig:
        return ProjectsConfig.model_validate(_load_yaml(self.config_dir / "projects.yaml"))

    @cached_property
    def experiment(self) -> ExperimentConfig:
        return ExperimentConfig.model_validate(_load_yaml(self.config_dir / "experiment.yaml"))
