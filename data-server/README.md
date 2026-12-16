# Data Server

A FastAPI server that collects CI run data for evaluating regression test selection (RTS) frameworks.
CI pipelines POST their results here after each run with `scripts/collect-results`,
and the data can be queried via GET endpoints or by downloading the raw SQLite database.

## Setup

Requires Python 3.14+ and [uv](https://docs.astral.sh/uv/).

```bash
uv sync
```

## Running

```bash
uv run uvicorn main:app --host 0.0.0.0 --port 8000
```

## Endpoints

### `POST /runs`

Ingest a CI run result. Returns `{"id": <int>}` with status 201.

**Request body:**

```json
{
  "repo_name": "my-repo",
  "run_id": "42",
  "forgejo_commit": "abc123def",
  "original_commit": "def456abc",
  "success": true,
  "method": "babelrts",
  "time_seconds": 120.5,
  "energy_joules": 3400.0,
  "selection_time_seconds": 4.2,
  "test_results": [
    {"classname": "com.example.AuthTest", "success": true, "test_type": "unit"},
    {"classname": "com.example.AuthFlowIT", "success": false, "test_type": "integration"}
  ]
}
```

| Field | Type | Description |
|---|---|---|
| `repo_name` | string | Repository name |
| `run_id` | string | CI run identifier |
| `forgejo_commit` | string | Forgejo commit hash |
| `original_commit` | string | Original commit hash |
| `success` | bool | Whether the overall CI run passed |
| `method` | string | RTS method used (see below) |
| `time_seconds` | float | Wall-clock time of the run |
| `energy_joules` | float | Energy consumed |
| `selection_time_seconds` | float | Time spent selecting tests (optional, `null` if omitted) |
| `test_results` | object[] | Individual test outcomes (optional, defaults to `[]`) |

**Valid `method` values:**

`test_all`, `babelrts`, `hyrts`, `llm_prune`, `llm_ast`, `llm_agent`

**`test_results` entries** mirror JUnit/Surefire XML reports:

| Field | Type | Description |
|---|---|---|
| `classname` | string | Fully qualified test class |
| `success` | bool | Whether the test passed |
| `test_type` | string | `unit` or `integration` (optional, defaults to `unit`) |

### `POST /mutation-runs`

Ingest one pushed mutation set. Returns `{"id": <int>}` with status 201.
Stored in table `mutation_runs`. The list fields are JSON text.

```json
{
  "repo_name": "commons-lang",
  "run": 1,
  "commit": "3f9c0d2a...",
  "base_commit": "b6489c682...",
  "seed": 562700,
  "mode": "kill",
  "size": 3,
  "affected_files": ["src/main/java/org/apache/commons/lang3/BooleanUtils.java"],
  "affected_tests": ["org.apache.commons.lang3.BooleanUtilsTest"],
  "covering_test_classes": ["org.apache.commons.lang3.BooleanUtilsTest"],
  "seconds": 1234.5
}
```

`mode` is `kill` (tests must fail) or `survive` (`affected_tests` is `[]`). The RTS selection of a
commit is in `ci_runs`/`test_results` with `forgejo_commit` = `commit`.

### `GET /db`

Download a consistent snapshot of the SQLite database (taken with SQLite's
backup API, so it includes commits still in the WAL file).

```bash
curl -o data.db http://localhost:8000/db
```

## Collecting test results (`scripts/collect-results`)

The `collect-results` helper parses JUnit test reports and POSTs the run to this
server. It discovers **unit and integration** test reports for **single- and
multi-module** projects built with either **Maven** or **Gradle**, and tags each
result with its `test_type`. The script figures this out from where the build
system wrote the report:

Point it at the project root with `--project-root` and it recursively finds:

| Build system | Unit tests | Integration tests |
|---|---|---|
| Maven | `<module>/target/surefire-reports/` (Surefire) | `<module>/target/failsafe-reports/` (Failsafe) |
| Gradle | `<module>/build/test-results/test/` (`test` task) | `<module>/build/test-results/<task>/` (any other test task, e.g. `integrationTest`) |

Skipped-only classes are excluded.

```bash
DATA_SERVER=your-server:8000 METHOD=babelrts \
  uv run --project scripts/collect-results collect-results \
    --repo-name my-repo \
    --run-id 42 \
    --forgejo-commit abc123 \
    --original-commit def456 \
    --ci-status GREEN \
    --time-seconds 120.5 \
    --energy-joules 3400 \
    --selection-time-seconds 4.2 \
    --project-root .
```

`DATA_SERVER` and `METHOD` are read from the environment. `--selection-time-seconds`
is optional.

## Example: Posting from CI

```bash
curl -X POST http://your-server:8000/runs \
  -H "Content-Type: application/json" \
  -d '{
    "repo_name": "'"$REPO_NAME"'",
    "run_id": "'"$RUN_ID"'",
    "forgejo_commit": "'"$FORGEJO_COMMIT"'",
    "original_commit": "'"$ORIGINAL_COMMIT"'",
    "success": true,
    "method": "babelrts",
    "time_seconds": 120.5,
    "energy_joules": 3400.0,
    "test_results": []
  }'
```

## systemd User Service

To run the server as a background service, create `~/.config/systemd/user/master-thesis-data-server.service`:

```ini
[Unit]
Description=Master Thesis Data Server (FastAPI)

[Service]
Type=simple
WorkingDirectory=/home/anon/master-thesis-data-server
ExecStart=/usr/bin/uv run uvicorn main:app --host 0.0.0.0 --port 8000
Restart=on-failure
RestartSec=5

[Install]
WantedBy=default.target
```

Adjust `WorkingDirectory` and the path to `uv` (`which uv`) to match your setup.

```bash
systemctl --user daemon-reload
systemctl --user enable --now master-thesis-data-server   # start and enable on login
systemctl --user status master-thesis-data-server         # check status
systemctl --user stop master-thesis-data-server           # stop
journalctl --user -u master-thesis-data-server -f         # tail logs
```
