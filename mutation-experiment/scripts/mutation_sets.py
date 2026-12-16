# /// script
# requires-python = ">=3.11"
# ///
"""Wrapper for building LittleDarwin mutation sets on a Maven project (used by mutation_loop.py)."""
import json, os, re, shutil, signal, subprocess, sys, time
import xml.etree.ElementTree as ET
from pathlib import Path

M2 = Path.home() / ".m2/repository"
JACOCO_AGENT = M2 / "org/jacoco/org.jacoco.agent/0.8.15/org.jacoco.agent-0.8.15-runtime.jar"
JACOCO_CORE = M2 / "org/jacoco/org.jacoco.core/0.8.15/org.jacoco.core-0.8.15.jar"
LISTENER = Path(__file__).resolve().parent / "coverage-listener/classes"
JDK_BIN = Path(os.environ.get("JAVA_HOME", "/usr/lib/jvm/openjdk21")) / "bin"
FAST_RUNNER = Path(__file__).resolve().parent / "fast-runner"
# JVM flags surefire uses for commons-lang on JDK 9+ (pom.xml <argLine>/<extraArgs>)
TEST_JVM_ARGS = ["-Xmx1G"] + [x for m in ["java.lang.reflect", "java.lang", "java.util", "java.time",
                 "java.time.chrono", "java.util.concurrent.atomic"] for x in ("--add-opens", f"java.base/{m}=ALL-UNNAMED")]
FAST_JVMS = 8       # parallel JVMs for a targeted test run
FAST_TIMEOUT = 180  # per JVM (slowest test class: ~80 s)
MVN_FLAGS = ["-o", "-Drat.skip=true", "-Djacoco.skip=true", "-Danimal.sniffer.skip=true",
             "-Dcheckstyle.skip=true", "-Dspotbugs.skip=true", "-Dpmd.skip=true",
             "-Djapicmp.skip=true", "-Dmaven.javadoc.skip=true",
             "-DforkCount=16", "-Dsurefire.failIfNoSpecifiedTests=false"]
MVN_TIMEOUT = 300  # a full run should take ~90 s


class TrialTimeout(Exception):
    pass


def mvn(project, args, log):
    """Run maven. Returns (status, failing test classes, failing test methods);
    status is 'ok' | 'test_fail' | 'compile_error' | 'timeout' | 'build_error'."""
    reports = project / "target" / "surefire-reports"
    shutil.rmtree(reports, ignore_errors=True)
    with open(log, "w") as fh:
        p = subprocess.Popen(["mvn", *MVN_FLAGS, *args, "test"], cwd=project, stdout=fh,
                             stderr=subprocess.STDOUT, start_new_session=True)
        try:
            rc = p.wait(timeout=MVN_TIMEOUT)
        except BaseException as e:  # timeout or we are being terminated, kill surefire forks too
            os.killpg(p.pid, signal.SIGKILL)
            p.wait()
            if isinstance(e, subprocess.TimeoutExpired):
                return "timeout", set(), set()
            raise
    out = Path(log).read_text(errors="replace")
    if rc != 0 and ("COMPILATION ERROR" in out or "Compilation failure" in out):
        return "compile_error", set(), set()
    classes, methods = set(), set()
    for x in reports.glob("TEST-*.xml"):
        for tc in ET.parse(x).getroot().iter("testcase"):
            if tc.find("failure") is not None or tc.find("error") is not None:
                classes.add(tc.get("classname").split("$")[0])  # @Nested -> its test file
                # strip parameterized suffixes "(args)" / "[n]" so names match FastRunner's
                methods.add(f"{tc.get('classname')}#{re.sub(r'[(\[].*$', '', tc.get('name'))}")
    if rc != 0 and not classes:  # e.g. crashed/killed fork (System.exit, OOM, fork timeout)
        return "build_error", set(), set()
    return ("test_fail" if classes else "ok"), classes, methods


class FastEnv:
    """Targeted test runs without Maven: javac only the mutated file into an overlay dir that
    shadows a clean copy of the compiled classes, then run the selected test classes with
    FastRunner in FAST_JVMS parallel JVMs."""

    def __init__(self, project, out):
        self.project, self.root = project, out / "fast"
        shutil.rmtree(self.root, ignore_errors=True)
        self.overlay = self.root / "overlay"
        self.overlay.mkdir(parents=True)
        log = out / "fast-setup.log"
        status, _, _ = mvn(project, ["-DskipTests", f"-Dmdep.outputFile={self.root / 'deps.txt'}",
                                     "-Dmdep.includeScope=test", "dependency:build-classpath"], log)
        if status != "ok":
            sys.exit(f"fast setup failed, see {log}")
        for d in ("classes", "test-classes"):  # sources are clean here
            shutil.copytree(project / "target" / d, self.root / d)
        deps = (self.root / "deps.txt").read_text().strip()
        self.compile_cp = f"{self.overlay}{os.pathsep}{self.root / 'classes'}{os.pathsep}{deps}"
        self.test_cp = os.pathsep.join(map(str, [FAST_RUNNER, self.overlay, self.root / "test-classes",
                                                 self.root / "classes", deps]))
        self.produced = {}  # source file -> class files it put into the overlay

    def reset(self):
        shutil.rmtree(self.overlay)
        self.overlay.mkdir()
        self.produced = {}

    def compile(self, project_src_file, rel):
        tmp = self.root / "javac-tmp"
        shutil.rmtree(tmp, ignore_errors=True)
        tmp.mkdir()
        r = subprocess.run([str(JDK_BIN / "javac"), "--release", "8", "-nowarn", "-proc:none", "-encoding", "UTF-8",
                            "-cp", self.compile_cp, "-d", str(tmp), str(project_src_file)],
                           capture_output=True, text=True)
        if r.returncode != 0:
            return False
        self.produced[rel] = []
        for c in tmp.rglob("*.class"):
            dst = self.overlay / c.relative_to(tmp)
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.move(c, dst)
            self.produced[rel].append(dst)
        return True

    def revert(self, rel):
        for c in self.produced.pop(rel, []):
            c.unlink(missing_ok=True)

    def run_tests(self, tests, failfast):
        status, classes, methods = self._run([tests[i::FAST_JVMS] for i in range(min(FAST_JVMS, len(tests)))],
                                             failfast)
        if status != "test_fail" or failfast:
            return status, classes, methods
        failing = sorted({t for t in tests if t in classes})
        status, classes, methods = self._run([[t] for t in failing], False)
        return status, classes, methods

    def _run(self, chunks, failfast):
        """Run each chunk of test classes in its own JVM, at most FAST_JVMS at a time."""
        outdir = self.root / "runs"
        shutil.rmtree(outdir, ignore_errors=True)
        outdir.mkdir()
        procs, waiting = [], list(enumerate(chunks))

        def start():
            i, c = waiting.pop(0)
            fh = open(outdir / f"{i}.out", "w")
            p = subprocess.Popen([str(JDK_BIN / "java"), *TEST_JVM_ARGS, f"-Dfailfast={str(failfast).lower()}",
                                  "-cp", self.test_cp, "FastRunner", *c], cwd=self.project, stdout=fh,
                                 stderr=subprocess.DEVNULL, start_new_session=True)
            fh.close()
            p.out = outdir / f"{i}.out"
            procs.append(p)
            return p

        classes, methods, status = set(), set(), "ok"
        try:
            pending = [start() for _ in range(min(FAST_JVMS, len(waiting)))]
            deadline = time.time() + FAST_TIMEOUT
            while pending:
                for p in list(pending):
                    if p.poll() is None:
                        continue
                    pending.remove(p)
                    if waiting:
                        pending.append(start())
                    for line in p.out.read_text(errors="replace").splitlines():
                        if line.startswith("FAIL "):
                            name = line[5:]
                            classes.add(name.split("#")[0].split("$")[0])
                            methods.add(name)
                    if p.returncode not in (0, 1, 3):  # crashed JVM (e.g. System.exit in code)
                        status = "build_error"
                if failfast and classes:
                    break
                if time.time() > deadline:  # a hanging JVM discards the mutant, even if others failed
                    return "timeout", set(), set()
                time.sleep(0.05)
        finally:
            for p in procs:
                if p.poll() is None:
                    os.killpg(p.pid, signal.SIGKILL)
                    p.wait()
        if classes and status == "ok":
            status = "test_fail"
        return status, classes, methods


def build_coverage(project, out):
    """One full run with the JaCoCo agent and one fresh JVM per test class (so static
    initializers are attributed to every test class that needs them)."""
    covdir = out / "covmap"
    shutil.rmtree(covdir, ignore_errors=True)
    agent = f"-javaagent:{JACOCO_AGENT}=output=none,includes=*"
    status, fail, _ = mvn(project, ["-DreuseForks=false", f"-DsystemProperties={agent} -Dcovmap.dir={covdir}",
                                    f"-Dmaven.test.additionalClasspath={LISTENER},{JACOCO_CORE}"],
                          out / "coverage-build.log")
    if status != "ok":
        sys.exit(f"coverage run failed: {status} {fail}, see {out / 'coverage-build.log'}")
    src = project / "src/main/java"
    cov = {}
    for f in covdir.glob("*.txt"):
        files = set()
        for cls in f.read_text().split():
            rel = cls.split("$")[0].replace(".", "/") + ".java"
            if (src / rel).exists():
                files.add(rel)
        cov[f.stem] = sorted(files)
    (out / "coverage-map.json").write_text(json.dumps(cov, indent=1, sort_keys=True))

    # line coverage of the whole suite
    merged = out / "all-tests.exec"
    with open(merged, "wb") as fh:
        for e in sorted(covdir.glob("*.exec")):
            fh.write(e.read_bytes())
    log = out / "coverage-report.log"
    with open(log, "w") as fh:
        r = subprocess.run(["mvn", "-o", "org.jacoco:jacoco-maven-plugin:0.8.15:report",
                            f"-Djacoco.dataFile={merged}"], cwd=project, stdout=fh, stderr=subprocess.STDOUT)
    if r.returncode != 0:
        sys.exit(f"jacoco report failed, see {log}")
    lines = {}
    for pkg in ET.parse(project / "target/site/jacoco/jacoco.xml").getroot().iter("package"):
        for sf in pkg.iter("sourcefile"):
            lines[f"{pkg.get('name')}/{sf.get('name')}"] = {
                ln.get("nr"): int(ln.get("ci")) > 0 for ln in sf.iter("line")}
    (out / "line-coverage.json").write_text(json.dumps(lines))
    return cov


def collect_candidates(project, cov, lines):
    """source file (relative to src/main/java) -> (mutants, covering test classes), where
    mutants = [(mutant file, line executed by any test?)]."""
    res = project / "LittleDarwinResults"
    tests_of = {}
    for test, files in cov.items():
        for f in files:
            tests_of.setdefault(f, set()).add(test)
    cands = {}
    for d in res.rglob("*.java"):
        if not d.is_dir():
            continue
        rel = str(d.relative_to(res))
        cov_lines = lines.get(rel, {})
        mutants = [(m, cov_lines.get(mutant_info(m)["line"], True))  # unknown line -> assume covered
                   for m in sorted(d.glob("*.java")) if re.fullmatch(r"\d+\.java", m.name)]
        if mutants and (project / "src/main/java" / rel).exists():
            cands[rel] = (mutants, sorted(tests_of.get(rel, ())))
    return cands


def mutant_info(path):
    head = path.read_text(errors="replace").split("*/", 1)[0]
    g = lambda k: (re.search(rf"{k}:\s*(.*)", head) or [None, ""])[1].strip()
    return {"type": g("mutant type"), "line": g("line number in original file"),
            "before": g("----> before"), "after": g("----> after")}


def run_trial(project, mode, size, rng, cands, cov, logdir, deadline, fast):
    src = project / "src/main/java"
    pool = [f for f in cands if mode == "survive" or cands[f][1]]  # kill needs a covering test
    files_of_test = {t: set(fs) for t, fs in cov.items()}
    originals, banned = {}, set()
    accepted, failing, failing_m = [], set(), set()
    stats = {"tried": 0, "compile_error": 0, "timeout": 0, "build_error": 0, "rejected": 0,
             "repairs": 0, "uncovered_line_mutants": 0}
    fast.reset()

    def drop(f):
        (src / f).write_bytes(originals.pop(f))
        fast.revert(f)

    tried = set()  # each mutant is tried at most once per trial

    def untried(f, unexec_only=False):
        return [(m, c) for m, c in cands[f][0] if m not in tried and not (unexec_only and c)]

    def pick():
        free = [f for f in pool if f not in originals and f not in banned and untried(f)]
        if mode == "survive":  # prefer mutants on lines that no test executes
            unexec = [f for f in free if untried(f, True)]
            if unexec:
                f = rng.choice(unexec)
                m, c = rng.choice(untried(f, True))
                tried.add(m)
                return f, m, c
        if not free:
            raise RuntimeError("ran out of candidate mutants")
        f = rng.choice(free)
        m, c = rng.choice(untried(f))
        tried.add(m)
        return f, m, c

    try:
        while True:
            while len(accepted) < size:
                if time.time() > deadline:
                    raise TrialTimeout()
                f, mutant, line_covered = pick()
                tests = cands[f][1]
                originals[f] = (src / f).read_bytes()
                body = mutant.read_bytes()
                (src / f).write_bytes(body[body.index(b"*/") + 2:].removeprefix(b"\n\n")) # drop LittleDarwin's header comment
                stats["tried"] += 1
                if not fast.compile(src / f, f):
                    status, fcls, fmeth = "compile_error", set(), set()
                elif not tests:
                    status, fcls, fmeth = "ok", set(), set()
                else:  # survive: only pass/fail matters -> stop at the first failure
                    status, fcls, fmeth = fast.run_tests(tests, failfast=mode == "survive")
                new_cls, new_meth = fcls - failing, fmeth - failing_m
                keep = (status == "test_fail" and bool(new_cls)) if mode == "kill" else status == "ok"
                if status in ("compile_error", "timeout", "build_error"):
                    stats[status] += 1
                elif not keep:
                    stats["rejected"] += 1
                if not keep:
                    drop(f)
                    continue
                if mode == "kill":
                    failing |= fcls
                    failing_m |= fmeth
                stats["uncovered_line_mutants"] += not line_covered
                accepted.append({"file": f, "mutant": mutant.name, **mutant_info(mutant),
                                 "line_executed_by_tests": line_covered, "covering_tests": len(tests),
                                 "new_failing_test_classes": sorted(new_cls),
                                 "failing_test_methods": sorted(new_meth)})
                print(f"    + {len(accepted)}/{size} {f} #{mutant.stem} (tried {stats['tried']})", flush=True)
            patch = subprocess.run(["git", "diff", "src"], cwd=project, capture_output=True, text=True).stdout
            # full suite (Maven) on the whole set: kill -> real failing tests; survive -> verify all pass
            # one JVM per test class: no static state leaking between test classes
            fstatus, fcls, fmeth = mvn(project, ["-DreuseForks=false"], logdir / "last_full.log")
            if mode == "kill" or fstatus == "ok":
                break
            # survive repair: drop mutants in files the failing tests cover, then refill
            suspects = set().union(*(files_of_test.get(t, set()) for t in fcls)) if fcls else set()
            bad = [a for a in accepted if a["file"] in suspects] or accepted[-1:]
            print(f"    ! full suite {fstatus} ({sorted(fcls)}), dropping {[a['file'] for a in bad]}", flush=True)
            stats["repairs"] += 1
            for a in bad:
                accepted.remove(a)
                drop(a["file"])
                banned.add(a["file"])
        attributed = set().union(*(a["new_failing_test_classes"] for a in accepted)) if accepted else set()
        return {"accepted": accepted, "stats": stats, "final_status": fstatus,
                "final_failing_test_classes": sorted(fcls), "final_failing_test_methods": sorted(fmeth),
                # failures of the full run that the coverage-selected runs did not see (should be empty)
                "unattributed_failing_test_classes": sorted(fcls - attributed), "patch": patch}
    finally:
        for f, data in originals.items():
            (src / f).write_bytes(data)
