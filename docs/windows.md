# Building a Windows program

Experimental. brolgac on Linux on x86-64 can build a program that runs on Windows on x86-64. The program is linked with MinGW-w64, and needs nothing installed on the Windows machine. brolgac itself does not run on Windows yet ([#486](https://github.com/brolgac/brolga/issues/486)).

No download carries the runtime for Windows yet, so you build brolgac and that runtime from source.

## What you need

On Linux on x86-64, beside what the README lists for building from source:

- MinGW-w64's C compiler, `x86_64-w64-mingw32-gcc`, on the `PATH`. On Debian or Ubuntu: `sudo apt install gcc-mingw-w64-x86-64`.
- Rust's Windows target: `rustup target add x86_64-pc-windows-gnu`.

## Build the compiler and the runtime for Windows

In a checkout of this repository:

```
cargo build --release -p brolgac -p brolga-rt
cargo build --release -p brolga-rt --target x86_64-pc-windows-gnu
```

The second command writes the runtime for Windows to `target/x86_64-pc-windows-gnu/release/libbrolga_rt.a`.

## Build a program

Compile your classes with `javac` as usual, then name the target and the runtime for it:

```
javac -d classes Hello.java
target/release/brolgac -cp classes --main Hello \
    --target=x86_64-pc-windows-gnu \
    --runtime=target/x86_64-pc-windows-gnu/release/libbrolga_rt.a \
    -o hello.exe
```

Copy `hello.exe` to a Windows machine and run it. Under WSL 2 it also runs from the Linux shell: `./hello.exe`.

`brolgac --settings hello.exe` shows what a program was built for, on the line `target = "x86_64-pc-windows-gnu"`. `--check` takes `--target` too, and then reports what a build for Windows would refuse. `--run` runs the program on the machine brolgac is on, so it takes no `--target`.

## What differs on Windows

- **Sockets are missing.** A program that reaches `java.net` sockets does not build: the build reports `SocketsUnsupported` (`brolgac --explain SocketsUnsupported`).
- **Paths are in the Unix style.** A program sees one tree: `C:\Users\me` is `/c/Users/me`, and `\\host\share\file` is `/unc/host/share/file`. `user.dir`, `user.home` and `java.io.tmpdir` have that form. A path written the Windows way opens the right file, but `Path.of("C:\\x").isAbsolute()` is false.
- **The file system is Windows's.** A name is found whatever its case, a file has one read-only flag and no permission bits, a file time has units of 100 ns, and making a symbolic link needs developer mode or an elevated process.
- **The load address depends on your linker.** With GNU ld 2.44 or newer, Windows loads the program at an address it picks for each run. With an older GNU ld, as in Ubuntu 24.04, the program loads at one fixed address. It runs either way.
- **Only x86-64.** There is no build for Windows on aarch64.

`experiments/windows-sweep/README.md` has the comparison of the test programs with the JVM, and `docs/research/2026-12-23-windows-mingw-target.md` says how the port works.
