"""Shared settings for the replay tool."""

FORGEJO_URL = ""
FORGEJO_USER = ""
FORGEJO_TOKEN = "" # needs read access to the repo's actions

DATA_SERVER_URL = ""  # data-server, POST /mutation-runs

DEFAULT_POLL_INTERVAL = 5
# 45 minutes per CI workflow
DEFAULT_TIMEOUT = 10800
