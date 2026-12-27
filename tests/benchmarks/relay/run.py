#!/usr/bin/env python3
"""Benchmark of the HTTP relays (tests/fixtures/packages/relay), compiled and on the JVM.

`Relay` serves one connection at a time and `RelayThreads` has a virtual thread for each.

    python3 tests/benchmarks/relay/run.py --brolgac /build/release/brolgac --work DIR

The relay, the upstream stub and the load client run on separate cores.
"""

import argparse
import os
import pathlib
import socket
import statistics
import subprocess
import time
import zlib

HERE = pathlib.Path(__file__).resolve().parent
SOURCES = HERE.parent.parent / "fixtures" / "packages" / "relay" / "relay"
REQUEST = b"GET /many?min=4 HTTP/1.1\r\nHost: relay\r\n\r\n"


def pinned(cpus, command):
    return ["taskset", "-c", cpus, *command]


def ready(path, process):
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline and process.poll() is None:
        try:
            text = path.read_text()
        except FileNotFoundError:
            text = ""
        if text.endswith("\n"):
            return text.split()
        time.sleep(0.0002)
    raise SystemExit(f"{path.name}: never listened")


def reply(connection):
    data = b""
    while b"\r\n\r\n" not in data:
        data += connection.recv(65536) or exit_closed()
    head, _, body = data.partition(b"\r\n\r\n")
    length = int(head.split(b"Content-Length: ")[1].split(b"\r\n")[0])
    while len(body) < length:
        body += connection.recv(65536) or exit_closed()
    return head + b"\r\n\r\n" + body


def exit_closed():
    raise SystemExit("the relay closed in a reply")


class Relay:
    def __init__(self, work, command, upstream, cpu):
        port_file = work / "relay-port"
        port_file.unlink(missing_ok=True)
        self.process = subprocess.Popen(pinned(cpu, [*command, upstream, str(port_file)]))
        self.port = int(ready(port_file, self.process)[0])

    def ask(self):
        with socket.create_connection(("127.0.0.1", self.port), timeout=30) as connection:
            connection.sendall(REQUEST)
            return reply(connection)

    def peak_kib(self):
        for line in pathlib.Path(f"/proc/{self.process.pid}/status").read_text().splitlines():
            if line.startswith("VmHWM:"):
                return int(line.split()[1])
        raise SystemExit("no VmHWM")

    def stop(self):
        with socket.create_connection(("127.0.0.1", self.port), timeout=30) as connection:
            connection.sendall(b"POST /quit HTTP/1.1\r\nContent-Length: 0\r\n\r\n")
            reply(connection)
        self.process.wait(timeout=30)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--brolgac", required=True)
    parser.add_argument("--work", required=True, type=pathlib.Path)
    parser.add_argument("--relay-cpu", default="2")
    parser.add_argument("--upstream-cpu", default="4,6")
    parser.add_argument("--load-cpus", default="8-15")
    parser.add_argument("--seconds", type=int, default=5)
    parser.add_argument("--warmup", type=int, default=5)
    parser.add_argument("--starts", type=int, default=20)
    parser.add_argument("--rounds", type=int, default=3)
    parser.add_argument("--connections", default="1,64,1000")
    parser.add_argument("--per-connection", default="100,1")
    args = parser.parse_args()
    work = args.work.resolve()
    classes = work / "classes"
    classes.mkdir(parents=True, exist_ok=True)
    subprocess.run(["javac", "-d", classes, *sorted(SOURCES.glob("*.java")),
                    HERE / "LoadClient.java"], check=True, stderr=subprocess.DEVNULL)
    binaries = {}
    for main_class in ("Relay", "RelayThreads"):
        binaries[main_class] = work / main_class
        subprocess.run([args.brolgac, "-cp", classes, "--main", f"relay.{main_class}", "-o",
                        binaries[main_class]], check=True)
        print(f"{main_class}: binary {binaries[main_class].stat().st_size} bytes")
    java = ["java", "-cp", str(classes), "relay.RelayThreads"]
    commands = {
        "compiled-blocking": [str(binaries["Relay"])],
        "compiled-virtual": [str(binaries["RelayThreads"])],
        "jvm-virtual": java,
    }
    print(f"relay classes {sum(f.stat().st_size for f in (classes / 'relay').glob('*.class'))} bytes")

    port_file = work / "upstream-port"
    port_file.unlink(missing_ok=True)
    upstream = subprocess.Popen(pinned(args.upstream_cpu, [
        "java", "-cp", str(classes), "relay.Upstream", str(port_file), "quiet"]))
    try:
        at = ready(port_file, upstream)[0]
        warm = Relay(work, commands["compiled-blocking"], at, args.relay_cpu)
        # The upstream is warm before anything is timed.
        for _ in range(3000):
            warm.ask()
        expected = warm.ask()
        print(f"reply {len(expected)} bytes, crc {zlib.crc32(expected)}")
        warm.stop()

        for kind, command in commands.items():
            times = []
            for _ in range(args.starts):
                start = time.perf_counter()
                relay = Relay(work, command, at, args.relay_cpu)
                answer = relay.ask()
                times.append((time.perf_counter() - start) * 1000)
                assert answer == expected, "a different answer"
                relay.stop()
            print(f"{kind}: start to first answer {statistics.median(times):.1f} ms "
                  f"(median of {args.starts}, {min(times):.1f} to {max(times):.1f})")

        for per_connection in map(int, args.per_connection.split(",")):
            for connections in map(int, args.connections.split(",")):
                for round_ in range(args.rounds):
                    for kind, command in commands.items():
                        warm = Relay(work, commands["compiled-blocking"], at, args.relay_cpu)
                        for line in load_run(work, classes, command, at, warm, zlib.crc32(expected),
                                             connections, per_connection, args):
                            print(f"{kind} c={connections} k={per_connection} "
                                  f"round {round_ + 1} {line}", flush=True)
    finally:
        upstream.kill()
        upstream.wait()


def load_run(work, classes, command, at, warm, crc, connections, per_connection, args):
    """One load on a fresh relay. `warm` stops before it starts: the upstream serves one
    connection at a time."""
    load = subprocess.Popen(pinned(args.load_cpus, [
        "java", "-cp", str(classes), "LoadClient", str(warm.port), str(crc),
        str(connections),
        str(per_connection), str(args.warmup), str(args.seconds)]),
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    try:
        said = load.stdout.readline().strip()
        if said != "warm":
            raise SystemExit(f"the load client did not warm up: {said}")
        warm.stop()
        relay = Relay(work, command, at, args.relay_cpu)
        load.stdin.write(f"{relay.port}\n")
        load.stdin.flush()
        lines = [line.rstrip() for line in load.stdout]
        if load.wait(timeout=60) != 0:
            raise SystemExit(f"the load client failed: {lines}")
        lines.append(f"peak memory {relay.peak_kib()} KiB")
        relay.stop()
        return lines
    finally:
        load.kill()


if __name__ == "__main__":
    main()
