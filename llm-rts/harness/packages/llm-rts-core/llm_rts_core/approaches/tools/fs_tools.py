"""filesystem tools"""

from __future__ import annotations

import subprocess
from pathlib import Path

from llm_rts_core.settings import ToolCaps

# Machine-detectable prefix for cap summaries (the agent loop records a
# per-call `truncated` flag by looking for it).
TRUNCATION_MARKER = "[truncated]"

TOOL_NAMES = ("list_dir", "grep", "read_lines", "find_files")

# shared by every rg call: dotfiles visible, .git/ not, no machine-specific
# global gitignore (same view on every host)
_RG_VISIBILITY = ("--hidden", "--no-ignore-global", "--glob", "!.git")


class ToolInputError(ValueError):
    """Invalid tool arguments (bad path, range, pattern) - reported back to
    the model as the tool result so it can correct itself."""


class ToolExecutor:
    """The four capped tools, rooted read-only at *root*."""

    def __init__(self, root: Path, caps: ToolCaps | None = None) -> None:
        self.root = root.resolve()
        if not self.root.is_dir():
            raise ValueError(f"tool root is not a directory: {self.root}")
        self.caps = caps or ToolCaps()

    # -------------------------------------------------------------------------
    # helpers

    def _resolve(self, path: str) -> Path:
        """Resolve *path* inside the root. Reject escapes (.., symlinks,
        absolute paths outside the checkout)."""
        candidate = Path(path)
        if candidate.is_absolute():
            resolved = candidate.resolve()
        else:
            resolved = (self.root / candidate).resolve()
        if resolved != self.root and self.root not in resolved.parents:
            raise ToolInputError(f"path escapes the project root: {path}")
        if ".git" in resolved.relative_to(self.root).parts:
            raise ToolInputError(f"not accessible: {path}")
        return resolved

    def _visible_files(self) -> set[str]:
        """Repo-relative paths of every file the tools may show (ripgrep's
        view: .gitignore respected, dotfiles in, .git/ out)."""
        proc = subprocess.run(
            ["rg", "--files", *_RG_VISIBILITY, "./"],
            cwd=self.root,
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            timeout=60,
        )
        if proc.returncode not in (0, 1):  # 1 = no files at all
            raise ToolInputError(f"file listing failed: {proc.stderr.strip()[:500]}")
        return {line.removeprefix("./") for line in proc.stdout.splitlines()}

    # -------------------------------------------------------------------------
    # list_dir

    def list_dir(self, path: str = ".", depth: int = 1) -> str:
        """Entry names (dirs get a trailing ``/``), up to *depth* levels."""
        caps = self.caps
        depth = max(1, min(depth, caps.list_dir_max_depth))
        base = self._resolve(path)
        if not base.is_dir():
            raise ToolInputError(f"not a directory: {path}")

        files = self._visible_files()
        directories = {str(parent) for f in files for parent in Path(f).parents}
        entries: list[str] = []
        omitted = 0

        def walk(directory: Path, level: int) -> None:
            nonlocal omitted
            children = sorted(directory.iterdir(), key=lambda p: (not p.is_dir(), p.name))
            for child in children:
                relative = str(child.relative_to(self.root))
                if relative not in files and relative not in directories:
                    continue
                if len(entries) >= caps.list_dir_max_entries:
                    omitted += 1
                    continue
                suffix = "/" if child.is_dir() else ""
                entries.append(f"{'  ' * (level - 1)}{child.name}{suffix}")
                if child.is_dir() and level < depth:
                    walk(child, level + 1)

        walk(base, 1)
        if not entries:
            return f"{path}: empty directory"
        text = "\n".join(entries)
        if omitted:
            text += (
                f"\n{TRUNCATION_MARKER} {omitted} more entries omitted "
                f"(cap {caps.list_dir_max_entries}) - list a subdirectory instead"
            )
        return text

    # -------------------------------------------------------------------------
    # find_files

    def find_files(self, glob: str) -> str:
        """Repo-relative paths matching *glob* (``**`` supported), sorted."""
        if not glob.strip():
            raise ToolInputError("empty glob")
        caps = self.caps
        files = self._visible_files()
        try:
            matches = sorted(
                relative
                for p in self.root.glob(glob)
                if (relative := str(p.relative_to(self.root))) in files
            )
        except (ValueError, NotImplementedError) as exc:
            raise ToolInputError(f"invalid glob {glob!r}: {exc}") from exc
        if not matches:
            return f"no files match {glob!r}"
        shown = matches[: caps.find_files_max]
        text = "\n".join(shown)
        if len(matches) > len(shown):
            text += (
                f"\n{TRUNCATION_MARKER} showing {len(shown)} of {len(matches)} files "
                "- narrow the glob"
            )
        return text

    # -------------------------------------------------------------------------
    # read_lines

    def read_lines(self, path: str, start: int, end: int) -> str:
        """Lines [start, end] (1-indexed, inclusive), numbered, max
        ``read_lines_max`` per call. The header always states the file's
        total line count so follow-up ranges need no guessing."""
        caps = self.caps
        target = self._resolve(path)
        if not target.is_file():
            raise ToolInputError(f"not a file: {path}")
        if start < 1 or end < start:
            raise ToolInputError(f"invalid range {start}-{end} (need 1 <= start <= end)")

        lines = target.read_text(errors="replace").splitlines()
        total = len(lines)
        if total == 0:
            return f"{path} (0 lines total)"
        if start > total:
            raise ToolInputError(f"start {start} is past the end of {path} ({total} lines)")

        clamped_end = min(end, total)
        capped = False
        if clamped_end - start + 1 > caps.read_lines_max:
            clamped_end = start + caps.read_lines_max - 1
            capped = True

        width = len(str(clamped_end))
        body = "\n".join(
            f"{number:>{width}}: {line}"
            for number, line in enumerate(lines[start - 1 : clamped_end], start=start)
        )
        header = f"{path} ({total} lines total), showing {start}-{clamped_end}:"
        text = f"{header}\n{body}"
        if capped:
            text += (
                f"\n{TRUNCATION_MARKER} range cut at {caps.read_lines_max} lines/call "
                f"- continue with start={clamped_end + 1}"
            )
        return text

    # -------------------------------------------------------------------------
    # grep

    def grep(self, pattern: str, glob: str | None = None, context_lines: int = 0) -> str:
        """ripgrep search over the checkout. ``path:line:`` prefixed matches."""
        if not pattern:
            raise ToolInputError("empty pattern")
        caps = self.caps
        context_lines = max(0, min(context_lines, caps.grep_max_context_lines))

        command = [
            "rg",
            "--line-number",
            "--no-heading",
            "--color",
            "never",
            "--sort",
            "path",
            "--max-columns",
            "250",
            "-e",
            pattern,
        ]
        if context_lines:
            command += ["-C", str(context_lines)]
        if glob:
            command += ["--glob", glob]
        command += _RG_VISIBILITY  # after the model's glob: the last --glob wins
        # explicit search path: without it rg reads stdin when stdin is a
        # pipe (as it is under the MCP stdio server) and blocks forever
        command.append("./")

        proc = subprocess.run(
            command,
            cwd=self.root,
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            timeout=60,
        )
        if proc.returncode == 1:
            return f"no matches for {pattern!r}" + (f" in {glob!r}" if glob else "")
        if proc.returncode != 0:
            raise ToolInputError(f"grep failed: {proc.stderr.strip()[:500]}")

        lines = [line.removeprefix("./") for line in proc.stdout.splitlines()]
        # match lines are `path:line:text`. context lines use `path-line-text`
        total_matches = sum(1 for line in lines if _is_match_line(line))

        shown: list[str] = []
        shown_matches = 0
        chars = 0
        for line in lines:
            is_match = _is_match_line(line)
            if shown_matches + (1 if is_match else 0) > caps.grep_max_matches:
                break
            if chars + len(line) + 1 > caps.grep_max_output_chars:
                break
            shown.append(line)
            chars += len(line) + 1
            if is_match:
                shown_matches += 1

        text = "\n".join(shown)
        if shown_matches < total_matches:
            files = len({line.split(":", 1)[0] for line in lines if _is_match_line(line)})
            text += (
                f"\n{TRUNCATION_MARKER} showing {shown_matches} of {total_matches} matches "
                f"in {files} files - narrow the pattern or add a glob"
            )
        return text


def _is_match_line(line: str) -> bool:
    """rg match lines look like ``path:NUM:...`` (context lines use dashes)."""
    first, _, rest = line.partition(":")
    if not rest or not first:
        return False
    number, _, _ = rest.partition(":")
    return number.isdigit()
