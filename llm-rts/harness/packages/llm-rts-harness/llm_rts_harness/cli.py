"""CLI entry point called by the CI workflow."""

from pathlib import Path

import typer

from llm_rts_core.approaches.base import CommitPairCtx
from llm_rts_core.approaches.run import run_selection
from llm_rts_core.git import resolve_commit
from llm_rts_core.inventory import load_inventory
from llm_rts_core.selection import Selection
from llm_rts_harness.adapters import get_adapter
from llm_rts_harness.config import Config

app = typer.Typer(help="LLM-based regression test selection harness")

SELECT_ALL_SENTINEL = "*"


@app.callback()
def main() -> None:
    """Keeps `select` a subcommand"""


def selected_tests_text(selection: Selection) -> str:
    """The workflow's selected-tests file: one test_id per line, the single
    line ``*`` for select_all, empty = run nothing."""
    if selection.select_all:
        return SELECT_ALL_SENTINEL + "\n"
    return "".join(f"{test.test_id}\n" for test in selection.selected_tests)


@app.command()
def select(
    technique: str = typer.Option(
        ..., help="prune (approach A) | ast (approach B) | agent (approach C) | noop"
    ),
    repo: Path = typer.Option(..., help="path to the subject project checkout"),
    base: str = typer.Option(..., help="base commit sha"),
    head: str = typer.Option(..., help="head commit sha"),
    project: str = typer.Option("", help="project key in config/projects.yaml"),
    out: Path = typer.Option(Path("selection.json")),
    record: Path = typer.Option(Path("run-record.json")),
    tests_out: Path = typer.Option(
        Path("selected-tests.txt"), help="plain selected-tests file for the CI workflow"
    ),
    inventory_out: Path | None = typer.Option(
        None, help="all inventory test ids, one per line (the workflow excludes the unselected)"
    ),
    model: str = typer.Option(..., help="model key in config/models.yaml"),
    config_dir: Path | None = typer.Option(None, help="config directory (default: harness/config)"),
    build_rule: bool = typer.Option(
        False,
        help="build-file changes force their modules tests to select all"
    ),
) -> None:
    """Produce selection.json, run-record.json and the selected-tests file
    for a commit pair using TECHNIQUE."""
    tests_out.unlink(missing_ok=True)  # never leave an earlier run's list behind
    if inventory_out:
        inventory_out.unlink(missing_ok=True)
    config = Config(config_dir)
    repo_path = repo.resolve()
    project_key = project or repo_path.name
    project_config = config.projects.get(project_key)
    ctx = CommitPairCtx(
        project=project_key,
        repo_path=repo_path,
        base_sha=resolve_commit(repo_path, base),
        head_sha=resolve_commit(repo_path, head),
        adapter=get_adapter(project_config.adapter),
        build_tool=project_config.build,
        test_framework=config.projects.defaults.test_framework,
        always_run=project_config.always_run,
        build_rule=build_rule,
    )
    run_record = run_selection(technique, config.models, config.experiment, ctx, model, out, record)
    if run_record.outcome == "error":
        typer.echo(f"selection failed: {run_record.error}", err=True)
        raise typer.Exit(code=1)
    assert run_record.selection is not None
    tests_out.write_text(selected_tests_text(run_record.selection))
    if inventory_out:
        inventory = load_inventory(
            project_key, repo_path, ctx.head_sha, ctx.require_adapter(), config.experiment.cache_dir
        )
        inventory_out.write_text(
            "".join(f"{test_id}\n" for test_id in sorted(set(inventory.test_ids)))
        )
    typer.echo(
        f"{technique}: select_all={run_record.selection.select_all} "
        f"selected={len(run_record.selection.selected_tests)} -> {out}"
    )


if __name__ == "__main__":
    app()
