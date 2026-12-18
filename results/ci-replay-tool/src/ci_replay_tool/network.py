"""Internet connectivity checks via DNS."""

import socket
import time

from .settings import DNS_CHECK_HOST, DNS_CHECK_INTERVAL
from .style import dim, green, yellow


def dns_available(host=DNS_CHECK_HOST):
    try:
        socket.getaddrinfo(host, None)
    except OSError:
        return False
    return True


def wait_for_dns(host=DNS_CHECK_HOST, interval=DNS_CHECK_INTERVAL):
    """Block until host resolves again, printing how long it was down."""
    print(
        yellow(f"  Waiting for DNS ({host}) to resolve again..."), end="", flush=True
    )
    start = time.time()
    while not dns_available(host):
        print(dim("."), end="", flush=True)
        time.sleep(interval)
    print(green(f" back after {round(time.time() - start)}s"))
