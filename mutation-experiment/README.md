# master-thesis-mutation

Generates mutation sets with [LittleDarwin](https://github.com/aliparsai/LittleDarwin) on a Maven
project, pushes each set as a commit to a Forgejo repo, waits for the workflows and records which
tests must fail.

## 1. Setup

Assumed: JDK, Maven and `uv` are installed. Additionally needed:

* LittleDarwin 0.11.0: `uv tool install littledarwin`, check `littledarwin --help`
* JaCoCo and JUnit Platform launcher locally installed: `mvn dependency:get -Dartifact=org.jacoco:org.jacoco.agent:0.8.15:jar:runtime`, `...:org.jacoco.core:0.8.15`, `org.junit.platform:junit-platform-launcher:1.14.3` |
* `settings.py`: Rename `settings-template.py` to `settings.py`

### The Git repo to mutate (`--repo`)

- Repo must have `origin` and a checked-out branch
- Its current `HEAD` is the **base commit**
- `--repo` must be the top level of its own Git repo
- The base commit must contain the Forgejo workflow in **`.forgejo/workflows/`**. The one for `commons-lang` are stored in the directory `./commons-lang`

## 2. Usage

```bash
export JAVA_HOME=~/.sdkman/candidates/java/25.0.4-tem   # same JDK as the workflow
uv run scripts/mutation_loop.py --repo project-with-remote/commons-lang --runs 50
```

### Parameters

| Parameter | Default | Meaning |
|---|---|---|
| `--repo PATH` | required | Git repo to mutate and push |
| `--runs N` | 50 | number of pushed mutation sets |
| `--kill-ratio F` | 0.8 | share of `kill` runs |
| `--max-kill-size N` | 15 | `kill` size is uniform in 1..N |
| `--max-survive-size N` | 10 | `survive` size is uniform in 1..N |
| `--seed N` | random | printed at start; same seed + same base commit = same mode/size sequence |
| `--work PATH` | `work/<repo name>` | work copy for generating sets (never pushed) |
| `--out PATH` | `results/loop` | coverage data, logs, `runs.jsonl` |
| `--trial-cap S` | 1800 | give up on one set after S seconds and draw a new one |
| `--ci-timeout S` | `settings.DEFAULT_TIMEOUT` (10800) | max wait for the workflows of one push |
| `--no-ci` | off | push, but do not wait for workflows (for testing with a local remote) |
| `--rebuild` | off | recreate mutants and coverage even if the base commit is unchanged |
| `--generate PLAN` | off | only build the sets (steps 1–3) and write them to `PLAN` (jsonl, refuses to overwrite); no push |
| `--replay PLAN` | off | push the sets of `PLAN` (steps 4–8) instead of building new ones |

### Same sets for several workflow setups (plan + replay)

To compare several CI setups on identical sets, build the sets once and replay them per setup:

```bash
uv run scripts/mutation_loop.py --repo project/commons-lang --runs 50 --generate results/plan.jsonl
# setup A (workflow file / runner hardware), then:
uv run scripts/mutation_loop.py --repo project/commons-lang --replay results/plan.jsonl
# switch to setup B, then the same command again
```
