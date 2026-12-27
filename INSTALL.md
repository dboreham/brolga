# brolgac

brolgac compiles Java 25 command-line programs to native binaries for the system it runs on, Linux or macOS. A binary needs no JVM to run.

## What you need

- **Linux:** the compiler archive needs x86-64 with glibc 2.39 or later. By default an executable you build needs Linux, an x86-64-v2 or newer CPU, a compatible glibc and `libgcc_s.so.1`, which most distributions install (Debian's package is `libgcc-s1`). Building on the oldest system you support helps keep it portable. With `--target-cpu=native`, the destination CPU also needs the features used from the build machine.
- **macOS:** the compiler and the executables you build need macOS 15 or newer on Apple silicon (M1 or newer). Macs with an Intel processor are not supported. Releases before 0.2 have no archive for macOS.
- A JDK 8 or later, to compile your application. brolgac reads the class files `javac` writes for Java 8 through 25. With a JDK later than 25, compile with `javac --release 25`. brolgac itself doesn't need a JDK.
- A C compiler and the C library's development files, which brolgac uses to link.

On Ubuntu run the following commands.

```bash
sudo apt update
sudo apt install openjdk-25-jdk-headless gcc libc6-dev
```

On other distributions install a JDK, `gcc` and the C library's headers. Fedora calls them `gcc` and `glibc-devel`, and Arch has both in `base-devel`.

On macOS install Apple's Command Line Tools, which hold the C compiler. The command opens a window that asks before it installs them. They are enough, so you don't need Xcode.

```bash
xcode-select --install
```

Then install a JDK, for example from [Adoptium](https://adoptium.net/temurin/releases/?version=25), and check that `javac -version` prints its version. If it can't locate a Java Runtime instead, put the JDK's `bin` folder first in `PATH`, or set `JAVA_HOME` to the JDK's folder. macOS has a `javac` of its own, which looks for a JDK there and in `/Library/Java/JavaVirtualMachines`.

If you install with mise (below), mise can supply the JDK too, so you can skip that part. The C compiler and the C library's development files come from the system.

## Install

Each release now includes `status.html` as a separate download. Open it in a browser to check which features that version supports.

The downloadable compiler is for Linux x86-64 and for macOS on Apple silicon.

There are two ways. Both give the same files, and the compiler finds its libraries beside itself wherever they land.

### From the Releases page

Download the archive for your system and `SHA256SUMS` from the same release into an empty folder.

| System | Archive |
| --- | --- |
| Linux x86-64 | `brolgac-0.2.0-x86_64-unknown-linux-gnu.tar.gz` |
| macOS on Apple silicon | `brolgac-0.2.0-aarch64-apple-darwin.tar.gz` |

#### On Linux

In that folder, check the download.

```bash
sha256sum --ignore-missing -c SHA256SUMS
```

Continue only if it prints the archive's name and `OK`. Then install the archive.

```bash
mkdir -p ~/.local/brolgac
tar -xzf brolgac-0.2.0-x86_64-unknown-linux-gnu.tar.gz -C ~/.local/brolgac --strip-components=1
export PATH="$HOME/.local/brolgac/bin:$PATH"
brolgac --version
```

The `export` line changes only the current shell. Add it to your shell's startup file to keep it, such as `~/.bashrc` for Bash or `~/.zshrc` for Zsh, and open a new terminal.

#### On macOS

In that folder, check the download.

```bash
shasum -a 256 --ignore-missing -c SHA256SUMS
```

Continue only if it prints the archive's name and `OK`. Then install the archive.

```bash
xattr -c brolgac-0.2.0-aarch64-apple-darwin.tar.gz
mkdir -p ~/.local/brolgac
tar -xzf brolgac-0.2.0-aarch64-apple-darwin.tar.gz -C ~/.local/brolgac --strip-components=1
export PATH="$HOME/.local/brolgac/bin:$PATH"
brolgac --version
```

**Why `xattr`:** a browser marks what it downloads as quarantined, and `tar` gives the mark to every file it unpacks. macOS then refuses to start `brolgac`, because Apple has not notarized it. The first command removes the mark, which is why the check comes before it. A download with `curl` or mise has no mark.

If macOS has already refused to start `brolgac`, close the window without moving the file to the Trash, and remove the mark from the installed files.

```bash
xattr -dr com.apple.quarantine ~/.local/brolgac
```

The `export` line changes only the current shell. Add it to `~/.zshrc` to keep it.

### With mise

[mise](https://mise.jdx.dev/installing-mise.html) can install the same archive from the public repository. Install this exact release:

```bash
mise use --pin github:brolgac/brolga@0.2.0
mise exec -- brolgac --version
```

On macOS use 0.2.0 or later. Releases before that have no archive for it.

The first command installs the release and writes the resolved version to the project's mise configuration. Commit that file to share the pin. Add `-g` for a global installation. `mise where github:brolgac/brolga` prints the installed folder.

Without a version, mise can reuse an installed copy or skip a release less than a day old. An unversioned `mise use github:brolgac/brolga` remains a release-day probe, not the first installation command.

To install the JDK with the compiler, put both in `mise.toml` and run `mise install`.

```toml
[tools]
java = "temurin-25"
"github:brolgac/brolga" = "0.2.0"
```

In a shell where mise is active you can run the commands below as written. Otherwise put `mise exec --` before `javac` and `brolgac`.

## Build your first program

Save this as `Hello.java`.

```java
public class Hello {
    public static void main(String[] args) {
        System.out.println("Hello, world!");
    }
}
```

Compile it with `javac`, then with `brolgac`, and run it. If your JDK is older than 25, leave out `--release 25`.

```bash
javac --release 25 -d classes Hello.java
brolgac -cp classes --main Hello -o hello
./hello
```

- `-cp` takes folders of class files and jars, separated by `:`, as `java -cp` does. Name each jar, because `lib/*` is not expanded.
- `--main` names the class whose `main` method runs.
- The binary is one file. The destination needs a compatible system and CPU, as described above.
- The binary is stripped of symbols, which keeps it small. Build with `--no-strip` to keep them for a debugger or a profiler.

## Working with a coding agent

Put this line in your project's own `AGENTS.md`, or the file your agent reads in its place.

```markdown
This project is built with brolgac. Run `brolgac --agents.md` before you add a dependency or fix a refused build.
```

The command prints a short table of contents for the installed version: where to find how to check and build, what a refusal means, what is left out and what differs from a JVM. Leave its output out of your file, so that it cannot go stale.

## Coming from `java` options

A built program passes every argument to `main`, as `java App args` does for what follows the class name. `./hello -Xmx64m` sets no heap limit. A built program reads a subset of JVM options from `JAVA_TOOL_OPTIONS`; other options can stop startup.

```bash
JAVA_TOOL_OPTIONS="-Dname=value -Xmx512m" ./hello
```

| `java` | When you build | When you run |
| --- | --- | --- |
| `-Dname=value` | No equivalent | `JAVA_TOOL_OPTIONS=-Dname=value` |
| `-Xmx512m` | `--max-heap 512m` | `BROLGA_MAX_HEAP=512m`, or `JAVA_TOOL_OPTIONS=-Xmx512m` when nothing was built in |
| `-Xss2m` | `--stack-size 2m` | `BROLGA_STACK_SIZE=2m`, or `JAVA_TOOL_OPTIONS=-Xss2m` when nothing was built in |
| `-ea` | `-ea` | No equivalent |

- The variable is split and quoted as the JVM does, and the program prints the JVM's `Picked up JAVA_TOOL_OPTIONS: ...` line on stderr first.
- A size built in with `--max-heap` or `--stack-size` (or the project file) wins over the variable, as `java -Xmx` on the command line wins over `JAVA_TOOL_OPTIONS`. `BROLGA_MAX_HEAP` and `BROLGA_STACK_SIZE` win over both, because they are set for one run of one program, where the tool variable is set for every JVM on a host.
- Without any of these, a program in a container takes its maximum heap from the container's memory limit (cgroup v2): the limit less 16 MiB and a tenth.
- `-Xmx` and `-Xss` also come as `-XX:MaxHeapSize=` and `-XX:ThreadStackSize=`. `-XX:MaxHeapSize` uses bytes by default; `-XX:ThreadStackSize` uses KiB. Sizes may be hex (`0x4000000`). `-XX:MaxRAM`, `-XX:MaxRAMPercentage` and `-XX:MinRAMPercentage` cannot be honored here, so the program ends naming the option. So does `-xmx64m` with a wrong case.
- An unmatched quote, a word that is not an option or an unusable `-Xmx` or `-Xss` ends the program with the JVM's message and status 1.
- Any other option stops the program before `main`, in the JVM's words for that form (`Unrecognized VM option 'Bogus'`, or `Unrecognized option: -bogus`) and with status 1, followed by one line of this runtime's that names `-XX:+IgnoreUnrecognizedVMOptions`. That covers options the JVM itself knows and this runtime does not handle, such as `-XX:+UseG1GC`, `-Xms` and `-ea`, because no list of options passes silently here.
- With `-XX:+IgnoreUnrecognizedVMOptions` anywhere in the variable, every such option is skipped, with one line on stderr for each (`brolgac: skipped JAVA_TOOL_OPTIONS option: -XX:+UseG1GC`). As on the JVM, the last `-XX:+IgnoreUnrecognizedVMOptions` or `-XX:-IgnoreUnrecognizedVMOptions` counts. The flag does not skip a limit this runtime cannot honour (`-XX:MaxRAM*`, `-XX:MinRAMPercentage`, `-xmx`, `-xss`) or a value the JVM refuses such as `-Xmx0`. Those still end the program, because skipping one would remove a limit you set.
- `-D` sets the property, except those the JVM keeps for itself (`java.version`, `java.vm.name`, `native.encoding` and the like). `user.timezone`, `user.language`, `user.country`, `user.script`, `user.variant` and `file.encoding` can also change the default time zone, locale and charset. To use UTF-32, UTF-32BE or UTF-32LE, pass the charset explicitly. Setting `file.encoding` or `stdin.encoding` to one of them leaves the default charset or standard input on UTF-8. `line.separator` and `stdout.encoding` change the property only. `java.io.tmpdir` moves the folder `Files.createTempFile` uses, `user.dir` is the folder `java.nio.file` resolves relative paths against in every call, and `java.io` opens relative names in the working directory, as on the JVM. A later `System.setProperty` of `file.encoding` or `java.io.tmpdir` changes the property only.
- When Linux marks execution as secure (set-user-ID, set-group-ID or file capabilities), the runtime ignores `JAVA_TOOL_OPTIONS`, `BROLGA_MAX_HEAP`, `BROLGA_STACK_SIZE` and `JRT_GC_STRESS`. Such a program prints no `Picked up` line, backtrace or address on a runtime failure, whatever `RUST_BACKTRACE` says. It removes that variable before Java code reads the environment. For a service running with the user's own privileges, clear these variables in the environment that starts it.
- On macOS the same holds when the system marks the program as set-ID (`issetugid(2)`), and when its real and effective user or group IDs differ.
- Locale and time-zone settings can still affect a privileged program's output. On Linux the dynamic loader removes `TZDIR`, `LOCPATH` and `NLSPATH` in secure execution (`ld.so(8)`).
- `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS` and `JAVA_OPTS` are not read.

Under a hard address-space limit, leave room outside the heap for stacks. After a program caught `OutOfMemoryError` with the address space full, deep recursion could crash it before shutdown. In that case it now throws `StackOverflowError`, allowing hooks to run on exit (#365).

## Examples

Each folder in `examples/` has a `run.sh` that builds the program and runs it.

```bash
cp -r ~/.local/brolgac/examples .
./examples/shapes/run.sh
```

With mise, copy from `$(mise where github:brolgac/brolga)/examples` instead, and run `./examples/shapes/run.sh` through `mise exec --` so that `brolgac` and `javac` are on the path.

| Folder | Shows |
| --- | --- |
| `hello` | The smallest program |
| `wordcount` | Files and standard input |
| `inventory` | Collections and streams |
| `shapes` | Records, sealed interfaces and pattern matching |
| `timesheet` | Dates, time zones and number formatting |
| `with-jar` | A library jar on the class path |

## When a program does not build

A missing class or method in reachable code can stop the build, even on a path you never take. This includes an `instanceof` test against a missing class. Compile your program and its libraries against the same versions and put all the dependencies on the class path. To list the gaps, run `--check`.

```bash
brolgac -cp classes --main Hello --check
```

A build with `-o` and a run with `--run` exit 3 when they refuse a program. Under `--run` the status is otherwise the program's own, which can also be 3, so the status alone does not tell the two apart. Standard error names what was refused.

With `--main`, status 3 means a compiler finding blocks the build; status 0 means no such finding was found. Linking can still fail. Without an entry point, a completed check lists problems in every method and returns 0. Input, usage or reporting failures can still return another nonzero status.

This release lacks HTTP, UDP, sockets on macOS, general reflection, loading classes at run time, native methods (JNI), `ForkJoinPool`, scheduled executors and other parts of the class library.

brolgac reads class files up to version 69 (Java 25). With a newer `javac`, compile with `javac --release 25`. Use class files that pass JVM verification. Invalid bytecode can cause a compiler panic or a wrong answer.

## Locales

Some gaps show only when a program runs. A call that needs missing formatting data can throw `UnsupportedOperationException`. The message can name the locale or the missing data.

- For numbers, `SimpleDateFormat` and dates in `MessageFormat`, use `Locale.US`, `Locale.ENGLISH` or `Locale.ROOT`.
- The localized date styles of `java.time` also work with `Locale.UK`. For parsing time zone names such as `BST`, use `Locale.US` or `Locale.ENGLISH`.
- When a script lacks date data, a call that needs a missing pattern or name throws `UnsupportedOperationException`. Even `UTC` under `z` throws with built-in names. Use ISO numeric dates and offsets.
- `Locale` keeps valid language-tag extensions and private-use text. A formatter that needs unavailable extension data throws. For British short dates with `java.time`, use `en-GB` instead of `en-US-u-rg-gbzzzz` (#98, #135, #450).
- US dollars are the only currency. `Currency.getInstance` throws `UnsupportedOperationException` for every other code, including EUR, except `XXX`, which stands for no currency. Print other amounts as a plain number beside the code (#503). For a locale without data, a currency's symbol and display name are its code.
- To print a date with `String.format`, format it separately with `DateTimeFormatter` and pass the text with `%s`. Date conversions such as `%tB` can throw for valid dates.

### Time zone names

With the built-in symbols for `Locale.ROOT`, `SimpleDateFormat` throws `UnsupportedOperationException` when parsing a zone name, even one the JVM accepts. The formatter keeps its zone. A blank before `GMT` makes it a name, so `" GMT"` throws too. Plain `GMT` and numeric offsets still work.

`SimpleDateFormat` formats and parses names supplied through `DateFormatSymbols.setZoneStrings`. Fill in every name, including the daylight names. In any locale, reaching an empty or null name throws `UnsupportedOperationException` before the formatter tries later names. The cell and the formatter’s zone stay unchanged. Plain `GMT` and numeric offsets bypass the table.

### Choosing the default locale

The default locale comes from `LC_ALL` first, then `LC_MESSAGES` for display or `LC_CTYPE` for formatting, then `LANG`. A locale the machine lacks gives US English. The program starts even if it has no formatting data for the locale. When a call needs that data, the exception names the locale and the environment variable.

On macOS the default locale is the first preferred language of the system settings, as on the JVM, and the variables count only when there is none. The exception then names the settings as the source. For US English, set `JAVA_TOOL_OPTIONS="-Duser.language=en -Duser.country=US -Duser.script="`; the last option drops the script of a language such as `zh-Hans`.

On Linux, run with `LC_ALL=C.UTF-8` for English and UTF-8 output, or call `Locale.setDefault(Locale.US)` in the program. With `LC_ALL=C` you get US English and ASCII output.

## Threads

Java threads take turns on one OS thread. A thread can give another a turn by sleeping, waiting, parking, joining or yielding. During normal execution, a loop that just checks a flag can keep the thread that sets it from running. Call `Thread.onSpinWait()` in the loop. Parallel streams run sequentially.

The stack trace of another live thread can be empty. Use the deadlock report and the thread's name when diagnosing a wait (#457).

`ThreadPoolExecutor`, `CompletableFuture`, `CountDownLatch`, `Semaphore`, blocking queues such as `ArrayBlockingQueue` and `LinkedBlockingQueue`, and `CopyOnWriteArrayList` are available. Shut down every pool you make, or use a `try`-with-resources statement. An idle worker in a fixed or single-thread pool counts as a waiting thread after `main` returns.

When all threads wait and none can wake another, the program prints a deadlock report. Without a registered shutdown hook it ends with status 1. With a hook registered and shutdown still to come, it prints the report once and waits for a signal.

During ordinary execution a blocking read or write on a file, pipe or console, or an open that waits for the other end of a FIFO, can stop every thread. Avoid using a pipe between Java threads. Use a blocking queue instead.

## Shutdown hooks

A program that can reach `Runtime.addShutdownHook`, even through a library, is compiled with thread support. That can make locks and synchronized methods cost more, even if the program never calls the method.

With a hook registered, a handled `SIGINT`, `SIGTERM` or `SIGHUP` starts shutdown and other threads can keep running alongside the hooks. A hook can wait for `main` or join it. The program ends when the last hook ends, even if `main` still has work to do. Avoid joining a thread that called `System.exit` or waiting for a lock it holds.

A signal ignored at startup stays ignored. With a hook registered and working timers, one handled signal suffices even just before a blocking FIFO or terminal open, or a blocking write through a standard or file stream to a pipe, socket or terminal. If the system refuses a timer, the call may have to finish or receive another signal first.

During shutdown other threads get turns while the runtime waits for data or room. A call blocked inside the operating system can still hold them up.

- Before an open that may block, ready hooks get up to one second to run. An open that then blocks stops the others too.
- During shutdown started by a signal, a writer that is not a hook gives a ready hook a turn. A hook that becomes ready after the write blocks can still wait for it. A hook's own write has no such timer, and neither does a write during shutdown started by `System.exit` or the last non-daemon thread ending.
- A reader or writer can hold a stream's lock while waiting. Keep hook output off a stream that can stay full.

A long counted loop or a library call such as a regular expression that backtracks on a long string can delay a signal. Break long loops into shorter ones and limit the size of the input where you can.

## When output stops

When a pipe's reader leaves, as in `./program | head`, or a file reaches its size limit, a file stream can throw `IOException`. A `PrintStream` such as `System.out` records the error and lets the program continue. In a loop that prints until the reader leaves, check `System.out.checkError()` and stop when it returns `true`.

## Moving files

Avoid changing the source during a move across file systems. If another process saves a new file over the source after the move has taken hold of it, the move fails and tries to leave the new file in place. Check the paths in the exception and its suppressed exceptions before retrying. Keep a backup if the old target matters. Recovery can fail, and a signal can leave a partial copy.

## Distributing a program you built

A program brolgac builds contains code from its runtime and standard library and from other projects. When distributing it, include the notices printed by `brolgac --notices` and check the licences of your own dependencies.

```bash
brolgac --notices > NOTICES
```

The text is `share/doc/brolgac/PROGRAM-NOTICES`. It does not cover your own code or the libraries and resources you build into the program.

## The installed files

| Path | Contents |
| --- | --- |
| `bin/brolgac` | The compiler |
| `lib/brolgac/` | The standard library and the runtime that is linked into your programs |
| `share/doc/brolgac/` | Licences. `PROGRAM-NOTICES` is what a program you distribute carries. `THIRD-PARTY` also covers the compiler |
| `examples/` | The programs above |

- The folder can be moved or renamed, or its compiler reached through a symlink. The compiler never writes to it.
- `bin` and `lib` must come from the same archive. A compiler refuses a `lib` from another release and names both.
- `brolgac --version` names the JDK that built the standard library. `System.getProperty("java.version")` returns that version in every program you build.
- `brolgac --help` lists every option.
