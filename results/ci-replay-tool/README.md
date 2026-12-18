# CI replay tool

Replays the commit history of a local Git repository onto a Forgejo instance, one commit at a time, waiting for CI to finish between each push. This simulates active development so that CI-based test selection tools can be evaluated under realistic conditions.

## What it does

1. Clones the source repository into a temporary working directory.
2. Creates a new repository on Forgejo (with a random suffix, e.g. `my-repo-a3x9`).
3. Checks out the given start commit as a seed and injects the project's CI workflow files into `.forgejo/workflows/`.
4. Embeds the original commit hash in the commit message (as `[original-commit: <hash>]`) so the CI job can report it back to the data server.
5. Pushes the seed commit and waits for CI to complete.
6. Replays each subsequent commit of the main branch (first-parent history) one by one, then pushes and waits for all configured workflows. Each replay commit gets the exact file tree of its original commit plus the workflow files, and keeps the full original commit message with the original commit hash appended. Merge commits are replayed as one commit containing everything they brought into the main branch; the commits of merged side branches are not replayed individually.
7. Removes the local replay clone after a project finishes, then starts the next project.

## Usage

The tool requires Python 3.13 or newer. From this directory, run it with `uv`
(or install the project with another Python package manager):

```
uv run replay.py <repo_path> <start_commit> <workflow_file> [options]
```

Arguments:
- `repo_path` -- Path to the local Git repository to replay.
- `start_commit` -- Commit hash to use as the seed (this commit itself is pushed first, subsequent commits are replayed on top).
- `workflow_file` -- Path to a Forgejo Actions workflow YAML file (e.g. `babelrts.yml`).

Options:
- `--config FILE` -- Run the projects and workflows declared in a JSON batch configuration.
- `--commits N` -- Limit the number of commits to replay (default: all until HEAD).
  Only for the positional form; with `--config`, set `commits` per project.
- `--timeout S` -- Timeout in seconds for each CI run (default: 10800). On a
  timeout the tool stops with an error instead of pushing the next commit;
  check the run in Forgejo, then continue with `--resume`.
- `--poll-interval S` -- Seconds between CI status polls (default: 5).
- `--resume` -- Resume a previous run from the saved state file (`.replay-state.json`).
- `--branch NAME` -- Remote branch name to push to (default: `main`).
- `--clean-actcache` -- After each project, delete the runner's actcache over SSH
  (`root@192.168.10.108`, key login; target and command in `settings.py`). The runner service is
  stopped during the delete. If SSH fails, the tool stops and `--resume` retries the cleanup.
- `--source-branch REF` -- Source branch to replay up to (default: `HEAD`, the
  branch currently checked out in `repo_path`).

### Calculate a seed commit

Use `seed-commit` to select a seed for a range that has a requested number of
replay checkpoints and ends at `HEAD`:

```bash
uv run replay.py seed-commit ../my-java-project 50
```

The command prints the value to put in `start_commit`. Its count has the same
meaning as `--commits`: it counts replay checkpoints after the seed, so this
example produces 50 replay commits plus the seed CI run. Pass the configured
folding rule as JSON to calculate against folded checkpoints:

```bash
uv run replay.py seed-commit ../my-java-project 50 \
  --fold-commits '{"only_touching":["pom.xml",".github/"]}'
```

Add `--source-branch REF` to calculate the seed for a range that ends at
another branch instead of `HEAD`, e.g. `--source-branch origin/7.4`.

If `HEAD` matches `fold_commits`, the command walks backwards to the most recent
non-foldable commit when counting checkpoints. The trailing matching commits
remain in the selected source range and are discarded by replay because there
is no later retained commit into which they can be folded.

## Example

```bash
uv run replay.py ../my-java-project abc123 babelrts.yml --commits 50
```

The positional form remains available for one project and one workflow. For
multiple projects or workflows, use a JSON configuration:

```bash
uv run replay.py --config replay-config.example.json
```

Paths in the configuration are resolved relative to the configuration file.
`commits` is optional and can be different for each project. It limits replay
checkpoints (and therefore CI runs), rather than the number of source commits
folded into those checkpoints:

```json
{
  "projects": [
    {
      "repo_path": "../project1",
      "start_commit": "abc123",
      "workflow_files": [
        "workflows/project1/workflow_file_1.yml",
        "workflows/project1/workflow_file_2.yml"
      ],
      "commits": 20,
      "fold_commits": {
        "only_touching": ["pom.xml", ".mvn/extensions.xml", ".github/"]
      }
    },
    {
      "repo_path": "../project2",
      "start_commit": "def456",
      "workflow_files": ["workflows/project2/workflow_file_1.yml"],
      "commits": 10,
      "fold_commits": {
        "not_touching": ["*.java", "src/"]
      }
    }
  ]
}
```

### Replaying another branch

By default, a project replays the first-parent history up to `HEAD`, i.e. the
branch currently checked out in `repo_path`. Set the optional `source_branch`
to replay up to another branch instead, for example a stable release branch:

```json
{
  "repo_path": "../../master-thesis-projects-to-test/hibernate-orm",
  "source_branch": "origin/7.4",
  "start_commit": "<seed on 7.4>",
  "workflow_files": ["workflows/hibernate-orm/testall.yml"]
}
```

Any Git revision works, including remote-tracking branches such as
`origin/7.4` (a plain `7.4` only works if a local branch with that name
exists). `start_commit` must be an ancestor of `source_branch`; use
`seed-commit --source-branch origin/7.4` to calculate one. The branch is
resolved when the project starts, so run `git fetch` in the source repository
beforehand if you want its latest commits.

Projects and commits are always processed sequentially. All workflow files for
a project are included in the same replay commit. Forgejo decides whether those
workflows execute sequentially or in parallel; configure runner capacity or
workflow concurrency if they must not overlap. The replay waits until every
configured workflow has reached a terminal state before pushing the next commit.

## Folding commits

The optional `fold_commits` rule reduces CI runs for commits that cannot affect
test selection (dependency bumps, documentation, CI configuration, ...). It
contains exactly one of two keys, each a list of file patterns:

- `only_touching` -- fold commits that only touch matching files, i.e. **every**
  changed file matches a pattern. For example,
  `{"only_touching": ["README.md", "gradle/"]}` folds a commit that changes only
  `README.md` and `gradle/wrapper/gradle-wrapper.properties`, but keeps a commit
  that also changes `Foo.java`.
- `not_touching` -- fold commits that do not touch any matching file. For
  example, `{"not_touching": ["*.java", "src/"]}` keeps every commit that
  changes a Java file or anything under `src/`, and folds all others.

Commits without changed files are never folded.

Patterns follow `.gitignore` syntax (negation with `!` is not supported):

- A trailing `/` matches a directory and everything below it: `gradle/`.
- A pattern without any other `/` matches a file or directory name at any
  depth: `README.md` matches `README.md` and `docs/README.md`; `*.java` matches
  `src/main/java/Foo.java`.
- A pattern containing a `/` (other than a trailing one) is anchored at the
  repository root: `/pom.xml` only matches the root `pom.xml`, `.mvn/*.xml`
  matches `.mvn/extensions.xml`.
- `*` and `?` do not cross `/`; `**` does: `.github/**`, `**/pom.xml`.

Folded changes are accumulated into the next retained commit, which gets one
push and one set of CI runs. Matching commits at the end of the selected history
are discarded because there is no later retained commit into which to fold them.

The replay commit message keeps the retained hash in `[original-commit: ...]`
and records the accumulated hashes in `[folded-commits: ...]` for auditing.

## Skipping commits while running

While the replay waits for CI, type `s` and press Enter. The tool asks how many
of the following commits to skip; `s <count>` answers directly. For example,
while commit 20 of 50 runs, `s 29` jumps straight to commit 50.

Skipped commits get no CI run of their own. Their changes are still applied and
folded into the next replayed commit (listed in `[folded-commits: ...]`).
Skipping all remaining commits ends the project after the current run. The skip
is saved in the state file immediately, so it survives a pause and resume.

The current run is not cancelled: the tool keeps waiting until it finishes, so
cancel it in the Forgejo Actions dashboard if you do not need its results.
Skipping only works when the tool runs in an interactive terminal.

## Retrying CI after network outages

CI jobs need internet access, e.g. to download dependencies. When a workflow run
fails, the tool looks up `one.one.one.one` via DNS (`DNS_CHECK_HOST` in
`settings.py`). If the lookup works, the failure is kept. If it fails, the
internet is most likely down, so the tool:

1. waits until the DNS lookup works again (checked every 15 seconds),
2. starts all of the project's workflows again for the same commit through the
   Forgejo `workflow_dispatch` API (every workflow needs `workflow_dispatch` in
   its `on:` triggers),
3. waits for the retried runs, and repeats the check if they fail again.

If the workflows cannot be dispatched, the tool continues with the next commit
once the internet is back. The failed run's results are still reported to the
data server; the retried run reports its results a second time.

## Pause and resume

Press `Ctrl+C` (or send `SIGTERM`) to stop safely. Progress remains in
`.replay-state.json`, and the local clone is kept because it is needed to resume:

```bash
uv run replay.py --resume
```

The original arguments or config file are not needed when resuming. After each
project completes successfully, its `.replay-work-*` clone is deleted. After the
whole batch completes, the state file is deleted too. Failed or paused runs keep
both so they can be resumed or inspected.

## Workflow configurations

Each YAML file defines a Forgejo Actions workflow for a different test selection method:

| File | Method | Description |
|------|--------|-------------|
| `workflows/<project>/testall.yml` | `test_all` | Runs all tests (baseline). |
| `workflows/<project>/babelrts.yml` | `babelrts` | File-level regression test selection using BabelRTS. |
| `workflows/<project>/hyrts.yml` | `hyrts` | Class-level regression test selection using HyRTS. |
| `workflows/<project>/llmrts.yml` | `llm-A` / `llm-B` / `llm-C` | LLM-based test selection (master-thesis-llm), approaches A (prune), B (ast), C (agent) as a matrix, one job at a time. On the Gradle projects it shares the built workspace of a commit with the babelrts/hyrts jobs (`rts-build-cache` in the image). Its energy window covers the selection (GPU inference) and the tests. |

All workflows measure energy consumption via a Shelly power meter and report results (including the original commit hash) to a data collection server using `collect-results`.

## Tests

Run the unit tests from this directory:

```bash
uv run python -m unittest discover -s tests -v
```

## Following projects will be tested:
* checkstyle
* commons-io
* commons-lang
* hibernate-orm
* lucene
* pdfbox
* poi
* rdf4j
* XChange
