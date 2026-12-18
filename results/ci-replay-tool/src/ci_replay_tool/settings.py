"""Shared settings for the replay tool."""

FORGEJO_URL = "https://git.mustermann.dev" # CHANGE THIS
FORGEJO_USER = "anon" # CHANGE THIS
FORGEJO_TOKEN = "abcdefghijklmnopq" # CHANGE THIS

DEFAULT_POLL_INTERVAL = 5
# Safety net above the 45 min test step limit in the workflows, plus build time.
DEFAULT_TIMEOUT = 10800
STATE_FILE = ".replay-state.json"
TERMINAL_STATUSES = {"success", "failure", "cancelled", "skipped"}


# Checked after a CI failure to tell network outages from real failures.
DNS_CHECK_HOST = "one.one.one.one"
DNS_CHECK_INTERVAL = 15

# --clean-actcache: after each project, the runner's cache server is emptied over SSH key login.
# The runner is stopped during cleanup.
ACTCACHE_SSH_TARGET = "root@xxx.xxx.xxx.xxx" # CHANGE THIS
ACTCACHE_CLEAN_COMMAND = (
    "systemctl stop forgejo-runner && rm -rf /home/runner/.cache/actcache"
    " && systemctl start forgejo-runner"
)
