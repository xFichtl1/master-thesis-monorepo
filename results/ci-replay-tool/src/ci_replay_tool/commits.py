"""Commit filtering and folding rules."""

import re

from .git import get_commit_list, git

FOLD_MODES = ("only_touching", "not_touching")


def normalize_fold_rules(raw_rules):
    """Validate a rule with one key: ``only_touching`` or ``not_touching``."""
    if raw_rules is None:
        return None
    if not isinstance(raw_rules, dict):
        raise ValueError("fold_commits must be a JSON object")
    if len(raw_rules) != 1 or next(iter(raw_rules)) not in FOLD_MODES:
        raise ValueError(
            "fold_commits must contain exactly one key: "
            "'only_touching' or 'not_touching'"
        )
    mode, patterns = next(iter(raw_rules.items()))
    if not isinstance(patterns, list) or not patterns:
        raise ValueError(f"fold_commits.{mode} must be a non-empty list")
    if not all(isinstance(value, str) and value.strip("/") for value in patterns):
        raise ValueError(f"fold_commits.{mode} values must be non-empty patterns")
    if any(value.startswith("!") for value in patterns):
        raise ValueError("fold_commits patterns do not support '!' negation")
    return {mode: patterns}


def _glob_to_regex(glob):
    """Translate a gitignore glob to regex ``*`` stops at ``/`` while ``**`` does not."""
    parts = []
    index = 0
    while index < len(glob):
        char = glob[index]
        at_segment_start = index == 0 or glob[index - 1] == "/"
        if glob.startswith("**/", index) and at_segment_start:
            parts.append("(?:.*/)?")
            index += 3
        elif glob[index:] == "**" and at_segment_start:
            parts.append(".*")
            index += 2
        elif char == "*":
            parts.append("[^/]*")
            index += 1
        elif char == "?":
            parts.append("[^/]")
            index += 1
        elif char == "[" and "]" in glob[index + 2 :]:
            closing = glob.index("]", index + 2)
            content = glob[index + 1 : closing].replace("\\", "\\\\")
            if content.startswith("!"):
                content = "^" + content[1:]
            parts.append(f"[{content}]")
            index = closing + 1
        elif char == "\\" and index + 1 < len(glob):
            parts.append(re.escape(glob[index + 1]))
            index += 2
        else:
            parts.append(re.escape(char))
            index += 1
    return re.compile("".join(parts))


def path_matches_pattern(path, pattern):
    """Match a repository-relative file path using .gitignore semantics."""
    directory_only = pattern.endswith("/")
    pattern = pattern.rstrip("/")
    anchored = "/" in pattern
    regex = _glob_to_regex(pattern.lstrip("/"))

    components = path.split("/")
    candidate_count = len(components) - 1 if directory_only else len(components)
    for end in range(1, candidate_count + 1):
        candidate = "/".join(components[:end]) if anchored else components[end - 1]
        if regex.fullmatch(candidate):
            return True
    return False


def path_matches_any(path, patterns):
    return any(path_matches_pattern(path, pattern) for pattern in patterns)


def commit_can_be_folded(repo_path, commit, rules):
    """Decide by changed paths whether a commit is folded forward.

    ``only_touching``: fold when every changed path matches a pattern.
    ``not_touching``: fold when no changed path matches a pattern.
    """
    if not rules:
        return False
    changed_output = git(
        ["diff", "--name-only", "--no-renames", f"{commit}^1", commit], cwd=repo_path
    )
    changed_paths = changed_output.splitlines() if changed_output else []
    if not changed_paths:
        return False
    if "only_touching" in rules:
        patterns = rules["only_touching"]
        return all(path_matches_any(path, patterns) for path in changed_paths)
    patterns = rules["not_touching"]
    return not any(path_matches_any(path, patterns) for path in changed_paths)


def build_commit_groups(repo_path, commits, rules):
    """Fold matching commits into the next retained commit.

    Return (groups, trailing_discarded). Each group produces exactly one replay
    commit and CI run. Matching commits at the end have no target and are dropped.
    """
    groups = []
    pending = []
    for commit in commits:
        if commit_can_be_folded(repo_path, commit, rules):
            pending.append(commit)
            continue
        groups.append(
            {
                "target_commit": commit,
                "source_commits": [*pending, commit],
                "folded_commits": pending,
            }
        )
        pending = []
    return groups, pending


def skip_checkpoints(groups, first_index, count):
    """Fold the ``count`` checkpoints starting at first_index into the next one.

    The skipped source commits are still applied, but get no CI run of their
    own. Skipping every remaining checkpoint drops them. Return the removed
    groups.
    """
    skipped = groups[first_index : first_index + count]
    sources = [commit for group in skipped for commit in group["source_commits"]]
    next_index = first_index + count
    if next_index < len(groups):
        target = groups[next_index]
        target["source_commits"] = sources + target["source_commits"]
        target["folded_commits"] = sources + target["folded_commits"]
    del groups[first_index:next_index]
    return skipped


def calculate_seed_commit(repo_path, checkpoint_count, rules=None, end_commit="HEAD"):
    """Find the seed whose replay range ends at end_commit with N checkpoints.

    The returned seed is excluded from the replay range, just as
    ``get_commit_list`` excludes a project's configured ``start_commit``.
    ``checkpoint_count`` therefore has the same meaning as ``--commits``.
    """
    if not isinstance(checkpoint_count, int) or checkpoint_count < 1:
        raise ValueError("commits must be a positive integer")

    history = get_commit_list(repo_path, None, end_commit)
    if len(history) < 2:
        raise ValueError("repository needs a seed commit and at least one later commit")

    # Each retained commit ends one checkpoint, so the seed is the retained
    # commit before the last checkpoint_count ones. Walking backwards stops
    # early instead of inspecting the whole history.
    retained = 0
    for commit in reversed(history[1:]):
        if not commit_can_be_folded(repo_path, commit, rules):
            retained += 1
            if retained > checkpoint_count:
                return commit
    if retained < checkpoint_count:
        raise ValueError(
            f"only {retained} replay checkpoints are available before "
            f"{end_commit}; cannot select {checkpoint_count}"
        )
    return history[0]
