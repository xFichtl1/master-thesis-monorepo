"""Project-internal import graph, built by tree sitter.

Cached as JSON per (project, sha) under the cache_dir.
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass
from pathlib import Path, PurePosixPath

from llm_rts_core.git import iter_blobs
from llm_rts_core.inventory import read_cache

_PACKAGE_RE = re.compile(r"^package\s+(?P<package>[\w.]+)\s*;")
_IMPORT_RE = re.compile(r"^import\s+(?:static\s+)?(?P<import>[\w.]+(?:\.\*)?)\s*;")
_WORD_RE = re.compile(r"[A-Za-z_$][\w$]*")
# string/char literals first, so "http://x" is not taken for a comment
_LITERAL_OR_COMMENT_RE = re.compile(
    r'"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|//[^\n]*|/\*.*?\*/', re.DOTALL
)


def _without_comments(text: str) -> str:
    """Comments replaced by a space: a class named in prose is no dependency
    ("Buffers are created lazily…" linked IOUtils to a new class Buffers)."""
    return _LITERAL_OR_COMMENT_RE.sub(lambda m: m.group() if m.group()[0] in "\"'" else " ", text)


@dataclass(frozen=True)
class JavaFile:
    path: str
    package: str
    imports: tuple[str, ...]  # raw imported names (classes, or pkg.* wildcards)
    # simple names of other same-package classes mentioned
    package_refs: tuple[str, ...] = ()
    # FQNs of classes in wildcard-imported packages that the file mentions
    wildcard_refs: tuple[str, ...] = ()

    @property
    def simple_name(self) -> str:
        return PurePosixPath(self.path).stem

    @property
    def fqn(self) -> str:
        return f"{self.package}.{self.simple_name}" if self.package else self.simple_name


class ImportGraph:
    def __init__(self, files: dict[str, JavaFile]) -> None:
        self.files = files  # path -> JavaFile
        self._by_fqn: dict[str, str] = {jf.fqn: path for path, jf in files.items()}
        self._by_package: dict[str, list[str]] = {}
        for path, jf in files.items():
            self._by_package.setdefault(jf.package, []).append(path)

        self._imports: dict[str, set[str]] = {path: set() for path in files}
        self._importers: dict[str, set[str]] = {path: set() for path in files}
        for path, jf in files.items():
            for name in jf.imports:
                targets: list[str] = []
                if name.endswith(".*"):
                    prefix = name[:-2]
                    if prefix in self._by_fqn:  # import static pkg.Class.* / pkg.Outer.*
                        targets = [self._by_fqn[prefix]]
                    else:
                        refs = set(jf.wildcard_refs)
                        targets = [
                            t for t in self._by_package.get(prefix, []) if files[t].fqn in refs
                        ]
                else:
                    target = self._by_fqn.get(name)
                    if target is None:
                        # static member import: pkg.Class.member
                        target = self._by_fqn.get(name.rpartition(".")[0])
                    if target is not None:
                        targets = [target]
                for target in targets:
                    if target != path:
                        self._imports[path].add(target)
                        self._importers[target].add(path)
        # same-package references, by package NAME
        # spans over modules and the parallel src/test root
        self._package_referencers: dict[str, set[str]] = {path: set() for path in files}
        for path, jf in files.items():
            for name in jf.package_refs:
                target = self._by_fqn.get(f"{jf.package}.{name}" if jf.package else name)
                if target is not None and target != path:
                    self._package_referencers[target].add(path)

    def path_of(self, fqn: str) -> str | None:
        return self._by_fqn.get(fqn)

    def imports_of(self, path: str) -> tuple[str, ...]:
        """Files that *path* imports (dependencies)."""
        return tuple(sorted(self._imports.get(path, ())))

    def importers_of(self, path: str) -> tuple[str, ...]:
        """Files that import *path* (dependents - includes test classes)."""
        return tuple(sorted(self._importers.get(path, ())))

    def referencers_of(self, path: str) -> tuple[str, ...]:
        """Importers plus same-package referencers of *path* (all dependents)."""
        return tuple(
            sorted(self._importers.get(path, set()) | self._package_referencers.get(path, set()))
        )

    def package_files(self, package: str) -> tuple[str, ...]:
        return tuple(sorted(self._by_package.get(package, ())))


def _scan(repo: Path, sha: str) -> dict[str, JavaFile]:
    packages: dict[str, str] = {}
    imports: dict[str, list[str]] = {}
    words: dict[str, set[str]] = {}
    for path, blob in iter_blobs(repo, sha, suffix=".java"):
        text = blob.decode("utf-8", errors="replace")
        words[path] = set(_WORD_RE.findall(_without_comments(text)))
        for line in text.splitlines():
            if match := _PACKAGE_RE.match(line):
                packages.setdefault(path, match.group("package"))
            elif match := _IMPORT_RE.match(line):
                imports.setdefault(path, []).append(match.group("import"))

    paths = sorted(set(packages) | set(imports))
    names_by_package: dict[str, set[str]] = {}
    for path in paths:
        names_by_package.setdefault(packages.get(path, ""), set()).add(PurePosixPath(path).stem)
    return {
        path: JavaFile(
            path=path,
            package=packages.get(path, ""),
            imports=tuple(imports.get(path, ())),
            package_refs=tuple(
                sorted(
                    (names_by_package[packages.get(path, "")] & words[path])
                    - {PurePosixPath(path).stem}
                )
            ),
            wildcard_refs=tuple(
                sorted(
                    f"{name[:-2]}.{ref}"
                    for name in imports.get(path, ())
                    if name.endswith(".*")
                    for ref in names_by_package.get(name[:-2], set()) & words[path]
                )
            ),
        )
        for path in paths
    }


def _cache_path(cache_dir: Path, project: str, sha: str) -> Path:
    return cache_dir.expanduser() / "imports" / project / f"{sha}.json"


def load_import_graph(
    project: str,
    repo: Path,
    sha: str,
    cache_dir: Path | None = None,
) -> ImportGraph:
    cache_file = _cache_path(cache_dir, project, sha) if cache_dir else None
    data = read_cache(cache_file)
    if data != {}:
        files = {
            path: JavaFile(
                path=path,
                package=entry["package"],
                imports=tuple(entry["imports"]),
                package_refs=tuple(entry["package_refs"]),
                wildcard_refs=tuple(entry["wildcard_refs"]),
            )
            for path, entry in data["files"].items()
        }
        return ImportGraph(files)

    files = _scan(repo, sha)
    if cache_file is not None:
        cache_file.parent.mkdir(parents=True, exist_ok=True)
        cache_file.write_text(
            json.dumps(
                {
                    "files": {
                        path: {
                            "package": jf.package,
                            "imports": list(jf.imports),
                            "package_refs": list(jf.package_refs),
                            "wildcard_refs": list(jf.wildcard_refs),
                        }
                        for path, jf in files.items()
                    },
                },
                indent=1,
            )
        )
    return ImportGraph(files)


def same_package_referencers(
    repo: Path, sha: str, graph: ImportGraph, path: str
) -> tuple[str, ...]:
    """Same-package files that mention *path*'s simple class name."""
    java_file = graph.files.get(path)
    if java_file is None:
        return ()
    directory = str(PurePosixPath(path).parent)
    word = re.compile(rf"\b{re.escape(java_file.simple_name)}\b")
    directories = {
        directory,
        # tests live in a parallel source root with the same package
        directory.replace("src/main/java", "src/test/java"),
    }
    hits: set[str] = set()
    for prefix in sorted(directories):
        subtree = None if prefix == "." else prefix  # root package: scan everything
        for other, blob in iter_blobs(repo, sha, suffix=".java", prefix=subtree):
            if other == path or other not in graph.files:
                continue
            if word.search(blob.decode("utf-8", errors="replace")):
                hits.add(other)
    return tuple(sorted(hits))
