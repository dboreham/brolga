#!/usr/bin/env python3
"""Asks each server that build.sh built for the same orders and fails if an answer differs.

usage: same.py WORK [PORT]
"""
import http.client
import subprocess
import sys
import time

SERVERS = ["shop-brolgac", "shop-go", "shop-rust"]
ORDERS = [*range(3000), 99_999, 2**31 - 1, -1]


def answers(work: str, server: str, port: int) -> list[tuple[int, str | None, bytes]]:
    subprocess.run(["docker", "run", "-d", "--rm", "--name", f"same-{server}", "--network", "host",
                    "--read-only", "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                    "--pids-limit", "256", "--memory", "1g", "--user", "65534:65534",
                    "-v", f"{work}:/w:ro", "ubuntu:24.04", f"/w/{server}", str(port)],
                   check=True, stdout=subprocess.DEVNULL)
    try:
        connection = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
        for _ in range(100):
            try:
                connection.connect()
                break
            except OSError:
                time.sleep(0.1)

        got = []
        for order in ORDERS:
            connection.request("GET", f"/orders/{order}")
            answer = connection.getresponse()
            got.append((answer.status, answer.getheader("Content-Type"), answer.read()))
        return got
    finally:
        subprocess.run(["docker", "stop", "-t", "1", f"same-{server}"], stdout=subprocess.DEVNULL)


def main() -> None:
    if len(sys.argv) not in (2, 3):
        sys.exit(__doc__)
    port = int(sys.argv[2]) if len(sys.argv) == 3 else 18081
    first, *others = [answers(sys.argv[1], server, port) for server in SERVERS]
    for server, got in zip(SERVERS[1:], others):
        for order, ours, theirs in zip(ORDERS, first, got):
            if ours != theirs:
                sys.exit(f"{server} answers order {order} with {theirs}, and {SERVERS[0]} with {ours}")
    print(f"{len(SERVERS)} servers give the same {len(ORDERS)} answers")


if __name__ == "__main__":
    main()
