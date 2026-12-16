import enum
import json
import os
import sqlite3
import tempfile
from contextlib import asynccontextmanager
from datetime import UTC, datetime
from pathlib import Path
from typing import Literal

from fastapi import FastAPI
from fastapi.responses import FileResponse
from pydantic import BaseModel
from starlette.background import BackgroundTask

DB_PATH = Path("data.db")


class Method(str, enum.Enum):
    TEST_ALL = "test_all"
    BABELRTS = "babelrts"
    HYRTS = "hyrts"
    LLM_PRUNE = "llm_prune"
    LLM_AST = "llm_ast"
    LLM_AGENT = "llm_agent"


class TestType(str, enum.Enum):
    UNIT = "unit"
    INTEGRATION = "integration"


class TestResult(BaseModel):
    classname: str
    success: bool
    test_type: TestType = TestType.UNIT


class CIRunCreate(BaseModel):
    repo_name: str
    run_id: str
    forgejo_commit: str
    original_commit: str
    success: bool
    method: Method
    time_seconds: float
    energy_joules: float
    selection_time_seconds: float | None = None
    test_results: list[TestResult] = []


class TestResultOut(BaseModel):
    classname: str
    success: bool
    test_type: TestType


class CIRunOut(BaseModel):
    id: int
    repo_name: str
    run_id: str
    forgejo_commit: str
    original_commit: str
    success: bool
    method: Method
    time_seconds: float
    energy_joules: float
    selection_time_seconds: float | None
    test_results: list[TestResultOut]
    created_at: str


class MutationRunCreate(BaseModel):
    repo_name: str
    run: int
    commit: str
    base_commit: str
    seed: int
    mode: Literal["kill", "survive"]
    size: int
    affected_files: list[str]  # mutated files, relative to src/main/java
    affected_tests: list[str]  # test classes that must fail ([] for survive)
    covering_test_classes: list[str]  # test classes that execute a mutated file
    seconds: float


def init_db() -> None:
    con = sqlite3.connect(DB_PATH)
    con.execute("PRAGMA journal_mode=WAL")
    con.executescript("""
        CREATE TABLE IF NOT EXISTS ci_runs (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            repo_name TEXT NOT NULL,
            run_id TEXT NOT NULL,
            forgejo_commit TEXT NOT NULL,
            original_commit TEXT NOT NULL,
            success INTEGER NOT NULL,
            method TEXT NOT NULL,
            time_seconds REAL NOT NULL,
            energy_joules REAL NOT NULL,
            created_at TEXT NOT NULL,
            selection_time_seconds REAL
        );

        CREATE TABLE IF NOT EXISTS test_results (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            ci_run_id INTEGER NOT NULL REFERENCES ci_runs(id),
            classname TEXT NOT NULL,
            success INTEGER NOT NULL,
            test_type TEXT NOT NULL DEFAULT 'unit'
        );

        CREATE TABLE IF NOT EXISTS mutation_runs (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            repo_name TEXT NOT NULL,
            run INTEGER NOT NULL,
            commit_sha TEXT NOT NULL,
            base_commit TEXT NOT NULL,
            seed INTEGER NOT NULL,
            mode TEXT NOT NULL,
            size INTEGER NOT NULL,
            affected_files TEXT NOT NULL,          -- JSON list
            affected_tests TEXT NOT NULL,          -- JSON list
            covering_test_classes TEXT NOT NULL,   -- JSON list
            seconds REAL NOT NULL,
            created_at TEXT NOT NULL
        );
    """)

    con.close()


def get_db() -> sqlite3.Connection:
    con = sqlite3.connect(DB_PATH)
    con.row_factory = sqlite3.Row
    return con


@asynccontextmanager
async def lifespan(_app: FastAPI):
    init_db()
    yield


app = FastAPI(title="Master Thesis Data Server", lifespan=lifespan)


@app.post("/runs", status_code=201)
def create_run(run: CIRunCreate) -> dict:
    con = get_db()
    now = datetime.now(UTC).isoformat()
    cur = con.execute(
        """INSERT INTO ci_runs
           (repo_name, run_id, forgejo_commit, original_commit, success, method, time_seconds, energy_joules,
            selection_time_seconds, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        (
            run.repo_name,
            run.run_id,
            run.forgejo_commit,
            run.original_commit,
            int(run.success),
            run.method.value,
            run.time_seconds,
            run.energy_joules,
            run.selection_time_seconds,
            now,
        ),
    )
    ci_run_id = cur.lastrowid

    for tr in run.test_results:
        con.execute(
            "INSERT INTO test_results (ci_run_id, classname, success, test_type) VALUES (?, ?, ?, ?)",
            (ci_run_id, tr.classname, int(tr.success), tr.test_type.value),
        )

    con.commit()
    con.close()
    return {"id": ci_run_id}


@app.post("/mutation-runs", status_code=201)
def create_mutation_run(run: MutationRunCreate) -> dict:
    con = get_db()
    cur = con.execute(
        """INSERT INTO mutation_runs
           (repo_name, run, commit_sha, base_commit, seed, mode, size, affected_files, affected_tests,
            covering_test_classes, seconds, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        (
            run.repo_name,
            run.run,
            run.commit,
            run.base_commit,
            run.seed,
            run.mode,
            run.size,
            json.dumps(run.affected_files),
            json.dumps(run.affected_tests),
            json.dumps(run.covering_test_classes),
            run.seconds,
            datetime.now(UTC).isoformat(),
        ),
    )
    con.commit()
    con.close()
    return {"id": cur.lastrowid}


@app.get("/db")
def download_db():
    with tempfile.NamedTemporaryFile(delete=False, suffix=".db") as tmp:
        tmp_path = tmp.name

    src = sqlite3.connect(DB_PATH)
    dst = sqlite3.connect(tmp_path)
    src.backup(dst)
    dst.close()
    src.close()

    return FileResponse(
        tmp_path,
        media_type="application/octet-stream",
        filename="data.db",
        background=BackgroundTask(os.unlink, tmp_path),
    )
