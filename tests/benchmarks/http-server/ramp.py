#!/usr/bin/env python3
"""Starts one fresh server in a container and raises its load step by step.

usage: ramp.py WORK JDK RUNTIME CPUS SECONDS RATE,RATE,... NAME

WORK is the folder that build.sh filled, RUNTIME is brolgac, java, java-100m, native-image,
native-image-oracle, native-image-pgo, go or rust, and SECONDS is the length of a step. Writes three
files to WORK/runs: NAME.load has every request, NAME.mem has one line a second (seconds, resident KiB, CPU
ticks, threads), and NAME.txt describes the run.
"""
import json
import os
import pathlib
import subprocess
import sys
import threading
import time

PORT = "18080"
LOAD_CPUS = "8,10,12,14"
LOAD_THREADS, CONNECTIONS = "4", "128"
COMMANDS = {
    "brolgac": ["/w/shop-brolgac"],
    "java": ["/jdk/bin/java", "-cp", "/w/classes", "Shop"],
    "java-100m": ["/jdk/bin/java", "-Xmx100m", "-cp", "/w/classes", "Shop"],
    "native-image": ["/w/shop-ni"],
    "native-image-oracle": ["/w/shop-ni-oracle"],
    "native-image-pgo": ["/w/shop-ni-pgo"],
    "go": ["/w/shop-go"],
    "rust": ["/w/shop-rust"],
}


def sample(pid, stop, rows):
    zero = time.monotonic()
    while not stop.is_set():
        status = pathlib.Path(f"/proc/{pid}/status").read_text()
        stat = pathlib.Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
        memory, threads = (int(status.split(key)[1].split()[0]) for key in ("VmRSS:", "Threads:"))
        rows.append((time.monotonic() - zero, memory, int(stat[11]) + int(stat[12]), threads))
        stop.wait(1 - (time.monotonic() - zero) % 1)


def main():
    work, jdk, runtime, cpus, seconds, rates, name = sys.argv[1:]
    work = pathlib.Path(work).resolve()
    out = work / "runs"
    out.mkdir(exist_ok=True)
    box = f"ramp-{os.getpid()}"
    subprocess.run([
        "docker", "run", "-d", "--rm", "--name", box, "--network", "host", "--read-only", "--cap-drop", "ALL",
        "--security-opt", "no-new-privileges", "--pids-limit", "1024", "--memory", "2g", "--memory-swap", "2g",
        "--user", "65534:65534", "--cpuset-cpus", cpus, "--tmpfs", "/tmp", "-v", f"{work}:/w:ro",
        "-v", f"{pathlib.Path(jdk).resolve()}:/jdk:ro", "ubuntu:24.04", *COMMANDS[runtime], PORT,
    ], check=True, stdout=subprocess.DEVNULL)
    try:
        pid = subprocess.run(["docker", "inspect", "-f", "{{.State.Pid}}", box],
                             check=True, capture_output=True, text=True).stdout.strip()
        while "ready" not in subprocess.run(["docker", "logs", box], capture_output=True, text=True).stdout:
            time.sleep(0.05)
        stop, rows = threading.Event(), []
        sampler = threading.Thread(target=sample, args=(pid, stop, rows))
        sampler.start()
        load = subprocess.run([work / "load", PORT, LOAD_THREADS, CONNECTIONS, seconds, rates,
                               out / f"{name}.load", LOAD_CPUS], capture_output=True, text=True)
        stop.set()
        sampler.join()
        (out / f"{name}.mem").write_text("".join(f"{t:.3f} {m} {c} {n}\n" for t, m, c, n in rows))
        (out / f"{name}.txt").write_text(json.dumps({
            "runtime": runtime, "cpus": cpus, "seconds": float(seconds), "rates": rates,
            "load": load.stdout + load.stderr, "exit": load.returncode}))
        print(name, load.stdout.strip(), load.stderr.strip()[-300:])
    finally:
        subprocess.run(["docker", "kill", box], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


if __name__ == "__main__":
    main()
