# Performance

How brolga compares with OpenJDK 25 and GraalVM Native Image on ten programs, measured on 2026-12-20.

- **Run time:** faster than OpenJDK on one core for nine of the ten programs. Against Native Image, brolga is faster on five, slower on four, and level on one.
- **Peak memory:** less than a quarter of OpenJDK's on all ten.
- **Build time:** 6 to 43 times faster than Native Image. The lead shrinks as programs grow.

These are small programs that run for less than two seconds. A [small HTTP server](#an-http-server) runs for five minutes under rising load. [What these numbers leave out](#what-these-numbers-leave-out) says what that means, and [Methodology](#methodology) describes the programs and how we measured.

## Run time

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/performance/run-time-dark.svg">
  <img alt="Run time of each program as a share of OpenJDK's on one core, for brolga and Native Image. The table below has the numbers." src="docs/performance/run-time-light.svg">
</picture>

Milliseconds for the whole process, start included. Lower is better.

| Program | OpenJDK | OpenJDK, all cores | Native Image | brolga |
| --- | ---: | ---: | ---: | ---: |
| Hello world | 17.1 | 30.8 | 1.1 | 0.7 |
| YAML | 1,428.0 | 445.7 | 325.3 | 526.5 |
| JSON | 276.1 | 137.2 | 77.9 | 75.6 |
| Expressions | 185.0 | 86.8 | 52.6 | 43.5 |
| Havlak | 353.3 | 168.5 | 60.2 | 73.7 |
| Storage | 65.5 | 69.7 | 35.8 | 39.0 |
| Small objects | 47.2 | 53.3 | 45.0 | 38.0 |
| n-body | 142.0 | 142.0 | 102.0 | 97.8 |
| fannkuch-redux | 222.6 | 240.0 | 223.2 | 236.5 |
| Orbit | 1,467.4 | 1,481.3 | 1,428.2 | 1,427.4 |

- With every core available, OpenJDK can compile while the program runs. It then beats brolga on YAML.
- Limiting Native Image's heap changes speed as well as memory. At the smallest positive `-Xmx` value tested, JSON takes 66.8 ms, Expressions 41.3 ms and Storage 27.2 ms; Havlak slows to 96.0 ms.

## Peak memory

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/performance/memory-dark.svg">
  <img alt="Peak memory of each program in MiB, for brolga, Native Image and OpenJDK. The table below has the numbers." src="docs/performance/memory-light.svg">
</picture>

MiB for the whole process. Lower is better. The chart shows OpenJDK on one core and Native Image with its default heap.

| Program | OpenJDK | OpenJDK, all cores | Native Image | Native Image, lowest heap setting | brolga |
| --- | ---: | ---: | ---: | ---: | ---: |
| Hello world | 39 | 40 | 6 | 6 | 4 |
| YAML | 83 | 204 | 59 | 16 | 20 |
| JSON | 62 | 138 | 54 | 10 | 5 |
| Expressions | 57 | 80 | 55 | 10 | 6 |
| Havlak | 79 | 132 | 64 | 16 | 13 |
| Storage | 51 | 62 | 54 | 11 | 5 |
| Small objects | 44 | 55 | 7 | 7 | 4 |
| n-body | 44 | 45 | 10 | 10 | 5 |
| fannkuch-redux | 43 | 44 | 7 | 7 | 4 |
| Orbit | 50 | 61 | 7 | 7 | 4 |

- A Native Image binary needs about 6 MiB to run. Most of the 54 to 64 MiB in five of the programs is garbage it hasn't collected yet, because its default heap limit is [80% of the machine's memory](https://www.graalvm.org/jdk25/reference-manual/native-image/optimizations-and-performance/MemoryManagement/).
- Native Image usually uses less memory when `-Xmx` limits its heap. At the smallest positive limit tested, every program here uses 6 to 16 MiB, and YAML uses less than it does with brolga.

## Build time

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/performance/build-time-dark.svg">
  <img alt="Build time against Java source lines for 173 programs. brolga takes 0.3 to 4.2 seconds and Native Image 12.4 to 18.3." src="docs/performance/build-time-light.svg">
</picture>

Each pair of dots is one of 173 programs that both compilers can build. brolgac starts at about 0.3 seconds and Native Image at about 13, and each adds about 3 seconds for every 1,000 methods. The per-method figures come from the results table below; the chart counts source lines. Only four of these programs have more than 200 methods, so the figure per method is a rough one.

The horizontal axis counts nonblank, noncomment Java source lines for classes `javac` emitted. It includes libraries compiled from source with the program, and excludes the JDK and prebuilt jars. The methods measured by `brolgac --check` remain in the [results table](tests/benchmarks/native-image/results.md).

Seconds for the ten programs on this page. Both compilers start from class files, so `javac` runs first either way.

| Program | `javac` | Native Image adds | brolgac adds |
| --- | ---: | ---: | ---: |
| Hello world | 0.3 | 12.6 | 0.3 |
| YAML | 0.8 | 18.0 | 2.9 |
| JSON | 0.4 | 12.9 | 0.4 |
| Expressions | 0.4 | 13.3 | 0.5 |
| Havlak | 0.4 | 12.9 | 0.4 |
| Storage | 0.3 | 12.7 | 0.3 |
| Small objects | 0.3 | 13.1 | 0.3 |
| n-body | 0.3 | 17.5 | 0.7 |
| fannkuch-redux | 0.3 | 12.6 | 0.3 |
| Orbit | 0.3 | 12.9 | 0.3 |

brolgac also builds its class library once after it is installed, which took 3.9 seconds.

## An HTTP server

A small shop on the JDK's own HTTP server, measured on 2026-12-26. Every request looks up 60 products, sorts them and answers with JSON. Native Image runs three times here: built by the Community Edition, by Oracle GraalVM, and by Oracle GraalVM with profile-guided optimization (PGO), which the Community Edition doesn't have. OpenJDK runs twice, with its default heap and with at most 100 MB (`-Xmx100m`).

### Maximum throughput

The bars show how many requests a second each server answers at full load. All of its 128 connections send the next request as soon as they have an answer. Answers take longer there than under a normal load, which the next section shows. The number is the median of three rounds.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/performance/http-limit-dark.svg">
  <img alt="Most requests a second: on one core brolga 35,256, Native Image 27,482, Native Image from Oracle 34,121, with PGO 37,392, OpenJDK 38,047, and with a 100 MB heap 38,512; on four cores 35,525, 120,294, 142,981, 159,502, 165,413 and 155,559." src="docs/performance/http-limit-light.svg">
</picture>

On one core, brolga answers 28% more than the Community Edition's Native Image, about as many as Oracle's, and 6 to 7% fewer than Native Image with PGO and OpenJDK. With four cores it falls far behind, because threads in a brolga program take turns on one core. A 100 MB heap costs OpenJDK nothing on one core and about 6% on four.

### Latency as the load rises

The next chart shows end-to-end latency over five minutes on one core: the time from the moment a request is due until the client has the whole response. The load starts at 5,000 requests a second and rises every minute.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/performance/http-response-one-dark.svg">
  <img alt="End-to-end latency of the five servers on one core at p50, p90, p99 and p99.9. Up to 20,000 requests a second the p50 of all five is 0.1 ms or lower." src="docs/performance/http-response-one-light.svg">
</picture>

- Up to 20,000 requests a second, p50 is 0.1 ms or lower for all five.
- At 35,000 requests a second OpenJDK and Native Image with PGO keep up. brolga is at its limit, with a p50 of 25 ms. For the other two, requests arrive faster than they can be answered, so the wait grows by the second.
- Up to 20,000 a second, brolga's p99 is 0.6 to 0.8 ms. The others are at 0.1 to 0.6 ms once they are warm.
- In its first minute, OpenJDK's p99 is 0.17 seconds, while it warms up.

### Memory

Memory during the same five minutes:

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/performance/http-memory-one-dark.svg">
  <img alt="Memory of the five servers on one core during the same five minutes." src="docs/performance/http-memory-one-light.svg">
</picture>

brolga needs 20 to 22 MiB throughout. The Native Image servers peak at 69 to 76 MiB in the first minute and settle at 35 to 43, and OpenJDK takes 89 to 97. With a 100 MB heap OpenJDK's lines are nearly the same on one core, so the two charts leave them out.

How much memory OpenJDK needs depends on how much it is given. The last chart shows full load on four cores, with OpenJDK's heap limited to 100 MB and less.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/performance/http-full-load-four-dark.svg">
  <img alt="Requests a second over peak memory on four cores: brolga 35,525 at 23 MiB, Native Image 116,852 at 71, with Oracle's PGO 159,778 at 84, OpenJDK 159,879 at 215 with its default heap, 152,748 at 123 with 32 MB, 104,129 at 121 with 24 MB, and 142,695 at 104 with 24 MB and the serial collector." src="docs/performance/http-full-load-four-light.svg">
</picture>

- Down to a 32 MB heap, OpenJDK keeps 96% of its requests a second and uses 43% less memory. At 24 MB its default collector falls behind, and the serial collector does better.
- Its heap is the smaller part of its memory. With 16 MB of heap the process still peaks at 110 MiB.
- To get down to Native Image's memory, it has to give up its optimizing compiler too (`C1 only`), and then answers 28% fewer requests than Native Image.

[results.md](tests/benchmarks/http-server/results.md) has every number, the same ramp on four cores, the build options and how to run it.

## What these numbers leave out

- **Long runs.** OpenJDK keeps optimizing while a program runs, so we expect it to win over minutes and hours.
- **Parallel work.** Only the HTTP server uses more than one Java thread. Threads in a brolga program take turns on one core.
- **Large programs.** The largest program we ran has 892 methods of its own, and the largest we built has 998.
- **Files and networks.** The ten programs make their own input and print a short result. The HTTP server is only reached from the same machine.
- **Oracle GraalVM.** It has a stronger optimizer than the Community Edition, and can optimize from a recorded profile. Only the HTTP server was measured with it.
- **What each one supports.** Native Image runs far more of Java, and part of brolgac's faster build comes from doing less.

## Methodology

### The programs

Three are real open-source libraries with a small driver, four come from public benchmark suites, and three are our own.

| Program | What it does | From |
| --- | --- | --- |
| Hello world | Prints one line | [Ours](tests/budget/Hello.java) |
| YAML | Writes 200 records as YAML, then reads and writes them 40 times | [snakeyaml-engine](https://github.com/snakeyaml/snakeyaml-engine) |
| JSON | Writes 200 records as JSON, then reads and writes them 300 times | [minimal-json](https://github.com/ralfstx/minimal-json) |
| Expressions | Parses a formula 2,000 times and evaluates it 100 times after each | [exp4j](https://github.com/fasseg/exp4j) |
| Havlak | Finds the loops in a control-flow graph | [Are We Fast Yet](https://github.com/smarr/are-we-fast-yet) |
| Storage | Builds trees of nested arrays, 400 times | [Are We Fast Yet](https://github.com/smarr/are-we-fast-yet) |
| Small objects | Makes 5 million two-field objects, then fills and sums an array 10,000 times | [Ours](tests/benchmarks/BenchAblation.java) |
| n-body | Simulates planets for 2 million steps | [Benchmarks Game](https://salsa.debian.org/benchmarksgame-team/archive-alioth-benchmarksgame) |
| fannkuch-redux | Flips permutations of 10 numbers | [Benchmarks Game](https://salsa.debian.org/benchmarksgame-team/archive-alioth-benchmarksgame) |
| Orbit | Moves a point 300 million steps with short-lived records | [Ours](tests/benchmarks/BenchOrbit.java) |

What each one puts under load:

| Program | Mostly exercises | Own methods | Library methods | Allocates |
| --- | --- | ---: | ---: | ---: |
| Hello world | Startup | 1 | 298 | 0.2 MB |
| YAML | Strings, collections, interface calls | 892 | 1,993 | 438 MB |
| JSON | Strings, collections | 162 | 383 | 78 MB |
| Expressions | Parsing, many small objects | 150 | 470 | 83 MB |
| Havlak | Collections, object graphs | 115 | 324 | 187 MB |
| Storage | Allocation, garbage collection | 10 | 324 | 96 MB |
| Small objects | Removing allocations and bounds checks | 5 | 299 | 120 MB |
| n-body | Floating-point arithmetic | 11 | 719 | 0.6 MB |
| fannkuch-redux | Integer arithmetic, array access | 2 | 325 | 0.3 MB |
| Orbit | Removing allocations, floating-point arithmetic | 10 | 298 | 76,800 MB |

- **Own methods** are the methods of the program and its library that can be reached from `main`. **Library methods** are the same for brolga's Java class library. `brolgac --check` counts both.
- **Allocates** is what the source code asks for in total, not what is in use at once. We counted it on OpenJDK with the optimizing compiler off, because that compiler removes some allocations. Nearly all of Orbit's can be removed.

### The machine and the versions

| Item | Value |
| --- | --- |
| Processor | Intel Core i9-13900HX, 32 logical CPUs |
| Memory | 31 GiB |
| brolgac | commit `6c1e469c` |
| OpenJDK | 25.0.5.1 |
| Native Image | GraalVM Community Edition 25.0.5.1 |

### How we measured

- **Run time** is the median of 30 runs, after 3 runs that don't count. It covers the whole process from start to exit.
- **Peak memory** is the most physical memory the process used at any point.
- **Build time** is the median of 5 builds.
- **Cores.** Programs run on one core, except in the "all cores" columns. Builds can use every core, and Native Image does.
- **Settings.** OpenJDK uses `-XX:-UsePerfData` to disable a monitoring file; the other runs use their defaults, except the lowest-heap column. That column runs the same Native Image binary with `-Xmx1`, the smallest positive value Native Image accepts; the process uses more memory than this one-byte limit.
- **Isolation.** Programs run in a container with 2 GB of memory and no network. Starting the container isn't counted.
- **Same result.** Every program printed the same output in every column. The script fails if one doesn't.

### Run it yourself

`scripts/native_image_compare.py` builds and measures everything here. It needs Docker and the GraalVM image. [results.md](tests/benchmarks/native-image/results.md) has every number, with the spread of the runs and two more Native Image settings. The build-time chart uses a separate 173-program run from 2026-12-19; the results table labels its provenance.
