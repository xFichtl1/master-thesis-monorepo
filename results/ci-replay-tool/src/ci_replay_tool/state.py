"""Persistence of resumable replay state."""

import json


def load_state(state_path):
    if not state_path.exists():
        return None
    with state_path.open(encoding="utf-8") as state_file:
        return json.load(state_file)


def save_state(state_path, state):
    """Atomically persist progress so Ctrl+C can safely stop the replay."""
    temporary_path = state_path.with_suffix(state_path.suffix + ".tmp")
    with temporary_path.open("w", encoding="utf-8") as state_file:
        json.dump(state, state_file, indent=2)
        state_file.write("\n")
    temporary_path.replace(state_path)

