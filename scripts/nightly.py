#!/usr/bin/env python3
"""Prints the nightly toolchain pinned in nightly-toolchain.toml, which the Miri and
AddressSanitizer suites run on. The justfile and scripts/guards/verify.py both read the pin here.
"""

import dataclasses
import re
import subprocess
import sys
import tomllib
from pathlib import Path

PIN = Path(__file__).resolve().parent.parent / "nightly-toolchain.toml"


@dataclasses.dataclass(frozen=True)
class Nightly:
    channel: str
    components: tuple

    def install_command(self):
        return f"rustup toolchain install {self.channel} --profile minimal --component {','.join(self.components)}"

    def miri_setup_command(self):
        """Builds the standard library Miri interprets, when it is not already built. That fetches
        crates the workspace's lock file does not list."""
        return ["cargo", f"+{self.channel}", "miri", "setup"]

    def missing(self, host):
        """What of this toolchain is not installed for `host`, or None. It asks rustup only what
        is installed, because naming an absent toolchain to cargo would make rustup try to
        download it."""
        def rustup(*args):
            return subprocess.run(["rustup", *args], capture_output=True, text=True, check=True).stdout.split()
        if f"{self.channel}-{host}" not in rustup("toolchain", "list"):
            return f"the nightly toolchain {self.channel}"
        installed = rustup("component", "list", "--toolchain", self.channel, "--installed")
        absent = [c for c in self.components if c not in installed and f"{c}-{host}" not in installed]
        if absent:
            return f"{', '.join(absent)} of the nightly toolchain {self.channel}"
        return None


def host_triple() -> str:
    """The target triple rustc builds for by default, which is also the one a toolchain's and a
    component's installed names end in."""
    out = subprocess.run(["rustc", "-vV"], capture_output=True, text=True, check=True).stdout
    return next(line.removeprefix("host: ") for line in out.splitlines() if line.startswith("host: "))


def pin():
    """The pinned toolchain. Exits, naming the file, when it is missing or pins no dated nightly."""
    if not PIN.is_file():
        raise SystemExit(f"the nightly toolchain pin is missing: {PIN}")
    toolchain = tomllib.loads(PIN.read_text(encoding="utf-8")).get("toolchain", {})
    channel, components = toolchain.get("channel"), toolchain.get("components")
    if not isinstance(channel, str) or not re.fullmatch(r"nightly-\d{4}-\d{2}-\d{2}", channel):
        raise SystemExit(f"{PIN}: [toolchain] channel must be a dated nightly, nightly-YYYY-MM-DD, not {channel!r}")
    if not isinstance(components, list) or not components:
        raise SystemExit(f"{PIN}: [toolchain] components must list the components the suites need")
    return Nightly(channel, tuple(components))


if __name__ == "__main__":
    sys.exit(print(pin().channel))
