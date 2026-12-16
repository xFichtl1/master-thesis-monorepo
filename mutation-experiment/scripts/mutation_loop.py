# /// script
# requires-python = ">=3.11"
# ///
"""Replay loop: mutate a Git repo, push, wait for the Forgejo workflows, reset. Repeat.

Per run: pick kill (tests fail, 80 %) or survive (all tests pass, 20 %), pick a size
(kill 1-15, survive 1-10), build a compiling mutation set in a separate work copy, commit it
on top of the base commit of --repo, force-push, wait for all workflows of that commit,
report them, and reset --repo to the base commit.

Usage: uv run scripts/mutation_loop.py --repo project-with-remote/commons-lang --runs 50
"""
import argparse, json, random, signal, subprocess, sys, time, urllib.parse, urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE), str(HERE.parent)]
import mutation_sets as ms  # noqa: E402
import settings  # noqa: E402

MARK = "mutation-set"  # subject prefix of generated commits
FINAL = {"success", "failure", "cancelled", "skipped"}  # final Forgejo run states


def git(repo, *args, input=None):
    return subprocess.run(["git", *args], cwd=repo, capture_output=True, text=True, check=True,
                          input=input).stdout.strip()


def record_expected(rec, out, repo_name):
    """POST a finished run to the data server."""
    body = {"repo_name": repo_name, "run": rec["run"], "commit": rec["commit"],
            "base_commit": rec["base_commit"], "seed": rec["seed"], "mode": rec["mode"], "size": rec["size"],
            "affected_files": sorted({"src/main/java/" + m["file"] for m in rec["mutants"]}),
            "affected_tests": rec["expected_failing_test_classes"],  # [] for survive
            "covering_test_classes": rec["covering_test_classes"], "seconds": rec["seconds"]}
    req = urllib.request.Request(f"{settings.DATA_SERVER_URL}/mutation-runs", data=json.dumps(body).encode(),
                                 method="POST", headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=30):
            pass
    except OSError as e:  # includes HTTPError
        print(f"  !! NOT RECORDED on the data server ({e}); send it again from {out / 'runs.jsonl'}", flush=True)


def finish_run(rec, wait, out, repo_name, check):
    """Wait for the workflows of a pushed set, report them, record the run."""
    runs, timed_out = wait.result()
    failed = [w for w in runs if w["status"] != "success"]
    # kill sets should fail the CI, survive sets should pass it
    unexpected = check and (timed_out or not runs or bool(failed) != (rec["mode"] == "kill"))
    for w in failed:
        print(f"  !! WORKFLOW {w['workflow_id']} {w['status'].upper()}: {w['html_url']}", flush=True)
    if timed_out:
        print("  !! workflows did not finish within the timeout", flush=True)
    if unexpected:
        print(f"  !! UNEXPECTED: {rec['mode']} set, CI {'failed' if failed else 'passed'}", flush=True)
    rec["workflows"] = [{k: w[k] for k in ("workflow_id", "status", "html_url")} for w in runs]
    rec["ci_timed_out"], rec["unexpected"] = timed_out, bool(unexpected)
    record_expected(rec, out, repo_name)
    with open(out / "runs.jsonl", "a") as fh:
        fh.write(json.dumps(rec) + "\n")


def forgejo(path):
    req = urllib.request.Request(f"{settings.FORGEJO_URL}/api/v1{path}",
                                 headers={"Authorization": f"token {settings.FORGEJO_TOKEN}"})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)


def repo_slug(repo):
    url = git(repo, "remote", "get-url", "origin")
    path = urllib.parse.urlparse(url).path if "://" in url else url.split(":", 1)[-1]
    return path.strip("/").removesuffix(".git")


def wait_workflows(slug, sha, timeout, start_timeout=600):
    """Poll until every workflow run of `sha` is final. Returns (runs, timed_out)."""
    t0, last = time.time(), None
    while True:
        try:
            runs = forgejo(f"/repos/{slug}/actions/runs?head_sha={sha}&limit=50")["workflow_runs"]
        except (OSError, ValueError) as e:  # network hiccup: keep polling
            print(f"    forgejo api error: {e}", flush=True)
            runs = None
        if runs is not None:
            state = sorted((r["workflow_id"], r["status"]) for r in runs)
            if state != last:
                print(f"    workflows: {', '.join(f'{w}={s}' for w, s in state) or 'none yet'}", flush=True)
                last = state
            if runs and all(r["status"] in FINAL for r in runs):
                return runs, False
        waited = time.time() - t0
        if waited > timeout or (not runs and waited > start_timeout):
            return runs or [], True
        time.sleep(settings.DEFAULT_POLL_INTERVAL)


def prepare(repo, work, out, rebuild):
    """Work copy at the base commit with LittleDarwin mutants and the coverage map (cached)."""
    if not (work / ".git").exists():
        work.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run(["git", "clone", "-q", "--no-hardlinks", str(repo), str(work)], check=True)
    base, stamp = git(repo, "rev-parse", "HEAD"), out / "base-commit"
    if rebuild or not stamp.exists() or stamp.read_text() != base:
        print(f"preparing {work} at {base[:10]} (LittleDarwin + coverage, ~10 min) ...", flush=True)
        git(work, "fetch", "-q", str(repo), "HEAD")
        git(work, "checkout", "-q", "-f", "FETCH_HEAD")
        git(work, "clean", "-qfdx")
        with open(out / "littledarwin.log", "w") as fh:
            subprocess.run(["littledarwin", "-m", "-p", "src/main/java", "-t", "."], cwd=work, stdout=fh,
                           stderr=subprocess.STDOUT, check=True)
        ms.build_coverage(work, out)
        stamp.write_text(base)
    assert git(work, "rev-parse", "HEAD") == base, "work copy is not at the base commit"
    cov = json.loads((out / "coverage-map.json").read_text())
    cands = ms.collect_candidates(work, cov, json.loads((out / "line-coverage.json").read_text()))
    return base, cov, cands


def generate(a, seed, rng, base, work, out, cov, cands, stats):
    """Yield a.runs sets that compile and give the wanted full-suite result (kill: tests fail,
    survive: all pass). Each set is a plan line: everything a push needs, without commit data."""
    fast = ms.FastEnv(work, out)
    logdir = out / "logs"
    logdir.mkdir(exist_ok=True)
    modes = []
    while len(modes) < a.runs:
        stats["attempts"] += 1
        mode = "kill" if rng.random() < a.kill_ratio else "survive"
        missing = sorted({"kill", "survive"} - set(modes))
        if 0 < a.runs - len(modes) <= len(missing):  # make sure both modes occur at least once
            mode = missing[0]
        size = rng.randint(1, a.max_kill_size if mode == "kill" else a.max_survive_size)
        print(f"[set {len(modes) + 1}/{a.runs}] {mode} size={size}", flush=True)
        t0 = time.time()
        try:
            r = ms.run_trial(work, mode, size, rng, cands, cov, logdir, t0 + a.trial_cap, fast)
        except (ms.TrialTimeout, RuntimeError) as e:
            print(f"  no set found ({type(e).__name__} {e}), drawing again", flush=True)
            continue
        if r["final_status"] != ("test_fail" if mode == "kill" else "ok"):
            print(f"  full suite gave {r['final_status']}, drawing again", flush=True)
            continue
        print(f"  set built in {(time.time() - t0) / 60:.1f} min, "
              f"{len(r['final_failing_test_classes'])} test files must fail", flush=True)
        modes.append(mode)
        yield {"seed": seed, "generated_on": base, "mode": mode, "size": size, "patch": r["patch"],
               "expected_failing_test_classes": r["final_failing_test_classes"],
               "expected_failing_test_methods": r["final_failing_test_methods"],
               "covering_test_classes": sorted(set().union(*(cands[m["file"]][1] for m in r["accepted"]))),
               "mutants": r["accepted"], "generation": r["stats"]}


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--repo", type=Path, required=True, help="Git repo with remote 'origin' (gets pushed)")
    ap.add_argument("--runs", type=int, default=50)
    ap.add_argument("--kill-ratio", type=float, default=0.8, help="share of runs where tests must fail")
    ap.add_argument("--max-kill-size", type=int, default=15)
    ap.add_argument("--max-survive-size", type=int, default=10)
    ap.add_argument("--seed", type=int, default=None, help="default: random (printed)")
    ap.add_argument("--work", type=Path, default=None, help="work copy for generation (default work/<repo name>)")
    ap.add_argument("--out", type=Path, default=Path("results/loop"))
    ap.add_argument("--trial-cap", type=int, default=30 * 60, help="give up on one set after N s, draw a new one")
    ap.add_argument("--ci-timeout", type=int, default=settings.DEFAULT_TIMEOUT, help="max wait per push in s")
    ap.add_argument("--no-ci", action="store_true", help="push, but do not wait for workflows")
    ap.add_argument("--rebuild", action="store_true", help="rebuild mutants and coverage")
    ap.add_argument("--generate", type=Path, metavar="PLAN", help="only build the sets and write them to PLAN (jsonl), no push")
    ap.add_argument("--replay", type=Path, metavar="PLAN", help="push the sets of PLAN instead of building new ones")
    a = ap.parse_args()
    if a.generate and a.replay:
        ap.error("--generate and --replay exclude each other")
    signal.signal(signal.SIGTERM, lambda *_: sys.exit("terminated"))  # so `finally` blocks reset
    repo, out = a.repo.resolve(), a.out.resolve()
    work = (a.work or Path("work") / repo.name).resolve()
    out.mkdir(parents=True, exist_ok=True)
    seed = a.seed if a.seed is not None else random.randrange(10**6)
    rng = random.Random(seed)

    stats = {"attempts": 0}
    t_run = time.time()  # run 1 also pays for preparation (coverage etc.)
    # --repo must be its own repo: a plain dir inside another repo would make us push the parent
    if Path(git(repo, "rev-parse", "--show-toplevel")).resolve() != repo:
        sys.exit(f"{repo} is not the top level of a Git repo, aborting")
    if git(repo, "status", "--porcelain", "--untracked-files=no"):
        sys.exit(f"{repo} has uncommitted changes, aborting")
    branch = git(repo, "rev-parse", "--abbrev-ref", "HEAD")
    if branch == "HEAD":
        sys.exit(f"{repo} is on a detached HEAD, check out the branch to push")
    while git(repo, "log", "-1", "--format=%s").startswith(MARK):  # leftover of an interrupted run
        print(f"resetting leftover commit {git(repo, 'log', '-1', '--format=%h %s')}", flush=True)
        git(repo, "reset", "-q", "--hard", "HEAD~1")
    slug = repo_slug(repo)
    print(f"seed {seed} (repeat with --seed {seed})\nrepo {repo} ({slug}, branch {branch})", flush=True)

    if a.replay:  # sets come from the plan; no LittleDarwin/coverage needed
        sets = [json.loads(l) for l in a.replay.read_text().splitlines() if l.strip()]
        base = git(repo, "rev-parse", "HEAD")
        gen_base = sets[0]["generated_on"]
        # the expected failures are only valid for the code they were computed on
        if git(repo, "diff", "--name-only", gen_base, base, "--", "src", "pom.xml"):
            sys.exit(f"src/ or pom.xml of {repo} differ from the plan's base {gen_base[:10]}, aborting")
        print(f"replaying {len(sets)} sets of {a.replay} (seed {sets[0]['seed']})", flush=True)
    else:
        base, cov, cands = prepare(repo, work, out, a.rebuild)
        sets = generate(a, seed, rng, base, work, out, cov, cands, stats)
    if a.generate:  # "x": never overwrite an existing plan
        with open(a.generate, "x") as fh:
            for s in sets:
                fh.write(json.dumps(s) + "\n")
                fh.flush()
        print(f"\nplan {a.generate} written, {stats['attempts']} attempts, seed {seed}")
        return
    summary = []
    # One CI wait at a time: the wait for set k runs in this thread while set k+1 is built, and the
    # push of k+1 waits until the CI of k is finished (a force-push must not replace a running set).
    pool = ThreadPoolExecutor(max_workers=1)
    pending = None  # (rec, future of its workflow wait)
    t_last = t_run  # run 1 also pays for preparation
    try:
        for n, s in enumerate(sets, 1):
            if a.replay:
                print(f"[run {n}/{len(sets)}] {s['mode']} size={s['size']}", flush=True)
            if pending:
                finish_run(*pending, out, repo.name, not a.no_ci)
                pending = None
            try:
                git(repo, "apply", "--index", "-", input=s["patch"])
                git(repo, "commit", "-q", "-m", f"{MARK} {n}")
                sha = git(repo, "rev-parse", "HEAD")
                rec = {"run": n, "commit": sha, "base_commit": base,
                       **{k: v for k, v in s.items() if k != "patch"}}
                git(repo, "push", "-q", "--force-with-lease", "origin", f"HEAD:{branch}")
            finally:
                git(repo, "reset", "-q", "--hard", base)
            print(f"  pushed {sha[:10]}", flush=True)
            now = time.time()  # seconds = wall time since the previous push, so the sum is the total runtime
            rec["seconds"], t_last = round(now - t_last, 1), now
            summary.append(rec)
            wait = pool.submit(wait_workflows, slug, sha, a.ci_timeout) if not a.no_ci else pool.submit(lambda: ([], False))
            pending = (rec, wait)
        if pending:
            finish_run(*pending, out, repo.name, not a.no_ci)
            pending = None
    finally:
        pool.shutdown(wait=False, cancel_futures=True)
        if pending:
            print(f"!! commit {pending[0]['commit'][:10]} was pushed but its CI result is not recorded", flush=True)

    print(f"\n{len(summary)} runs ({f"{stats['attempts']} attempts" if stats['attempts'] else 'from plan'}), seed {summary[0]['seed'] if summary else seed}")
    for s in summary:
        ci = ", ".join(f"{w['workflow_id']}={w['status']}" for w in s["workflows"]) or "-"
        print(f"  {s['run']:>3} {s['commit'][:10]} {s['mode']:<7} size {s['size']:>2} "
              f"expect {len(s['expected_failing_test_classes']):>3} failing files | {ci}"
              f"{'  << UNEXPECTED' if s['unexpected'] else ''}")
    bad = [s for s in summary if any(w["status"] != "success" for w in s["workflows"])]
    print(f"{len(bad)} runs with at least one failing workflow, "
          f"{sum(s['unexpected'] for s in summary)} unexpected")


if __name__ == "__main__":
    main()
