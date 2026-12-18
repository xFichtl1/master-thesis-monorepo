"""Read-only git object access via pygit2."""

from __future__ import annotations

from collections.abc import Iterator
from pathlib import Path

import pygit2


class GitError(RuntimeError):
    pass


def _repository(repo: Path) -> pygit2.Repository:
    found = pygit2.discover_repository(str(repo))
    if found is None:
        raise GitError(f"not a git repository: {repo}")
    return pygit2.Repository(found)


def _commit(repository: pygit2.Repository, sha: str) -> pygit2.Commit:
    """Resolve a sha / tag / ref name to a commit."""
    try:
        return repository.revparse_single(sha).peel(pygit2.Commit)
    except (KeyError, pygit2.GitError, pygit2.InvalidSpecError) as exc:
        raise GitError(f"cannot resolve {sha!r}: {exc}") from exc


def resolve_commit(repo: Path, sha: str) -> str:
    """Full commit id for a sha / short sha / tag / ref name."""
    return str(_commit(_repository(repo), sha).id)


def checked_out_commit(repo: Path) -> str:
    """Full commit id the working tree's HEAD points at."""
    try:
        return str(_repository(repo).head.peel(pygit2.Commit).id)
    except pygit2.GitError as exc:
        raise GitError(f"no checked-out commit in {repo}: {exc}") from exc


def git_show(repo: Path, sha: str, path: str) -> bytes:
    """Content of *path* at *sha* (raises GitError if absent)."""
    repository = _repository(repo)
    tree = _commit(repository, sha).tree
    try:
        entry = tree[path]
    except KeyError as exc:
        raise GitError(f"{sha}:{path} does not exist") from exc
    obj = repository[entry.id]
    if not isinstance(obj, pygit2.Blob):
        raise GitError(f"{sha}:{path} is not a file")
    return obj.data


def _walk_blobs(
    repository: pygit2.Repository, tree: pygit2.Tree, prefix: str
) -> Iterator[tuple[str, pygit2.Oid]]:
    """(path, blob id) pairs in stored tree order"""
    for entry in tree:
        if entry.type_str == "tree":
            subtree = repository[entry.id]
            assert isinstance(subtree, pygit2.Tree)
            yield from _walk_blobs(repository, subtree, f"{prefix}{entry.name}/")
        elif entry.type_str == "blob":
            yield f"{prefix}{entry.name}", entry.id


def ls_tree(repo: Path, sha: str) -> list[str]:
    """All file paths in the tree at *sha* (submodule entries excluded)."""
    repository = _repository(repo)
    tree = _commit(repository, sha).tree
    return [path for path, _ in _walk_blobs(repository, tree, "")]


def iter_blobs(
    repo: Path,
    sha: str,
    *,
    suffix: str | None = None,
    prefix: str | None = None,
) -> Iterator[tuple[str, bytes]]:
    """(path, content) of files at *sha*, optionally filtered by path
    *suffix* and/or directory *prefix*."""
    repository = _repository(repo)
    tree = _commit(repository, sha).tree
    walk_prefix = ""
    if prefix:
        try:
            entry = tree[prefix]
        except KeyError:
            return
        if entry.type_str != "tree":
            return
        subtree = repository[entry.id]
        assert isinstance(subtree, pygit2.Tree)
        tree = subtree
        walk_prefix = prefix.rstrip("/") + "/"
    for path, blob_id in _walk_blobs(repository, tree, walk_prefix):
        if suffix is None or path.endswith(suffix):
            blob = repository[blob_id]
            assert isinstance(blob, pygit2.Blob)
            yield path, blob.data


def diff_text(repo: Path, base_sha: str, head_sha: str, context_lines: int = 3) -> str:
    """
    Diff text for base..head with rename detection, equivalent to
    ``git diff --no-color --no-ext-diff --find-renames --unified=N``.
    """
    repository = _repository(repo)
    base = _commit(repository, base_sha)
    head = _commit(repository, head_sha)
    diff = repository.diff(
        base,
        head,
        context_lines=context_lines,
        # git CLI defaults to the indent heuristic since 2.14; libgit2 does not
        flags=pygit2.enums.DiffOption.INDENT_HEURISTIC,
    )
    assert isinstance(diff, pygit2.Diff)
    diff.find_similar()  # rename detection
    return diff.patch or ""
