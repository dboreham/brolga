# An HTTP server under rising load

Measured 2026-12-26 on an Intel Core i9-13900HX (32 threads, limited to 65 W), with the machine to the benchmark alone. brolga was measured in a second session that evening, after its HTTP server had become faster. OpenJDK ran again on one core in that session and reached 37,450, 38,240 and 38,478, the same as before.

## The server

`Shop.java` uses the JDK's own `com.sun.net.httpserver` with one virtual thread for each request. `GET /orders/N` looks up 60 of 20,000 products, filters and sorts them, and answers with about 1.7 KB of JSON.

## Versions and build options

| Server | Version | Built with |
| --- | --- | --- |
| brolga | brolgac commit `5f15f28c` | no options, the default optimized build |
| OpenJDK | Temurin 25.0.5.1 | not built, started with `java -cp classes Shop` |
| OpenJDK (-Xmx100m) | Temurin 25.0.5.1 | the same with `-Xmx100m` |
| Native Image | GraalVM Community Edition 25.6.5.1 (JDK 25.0.5.1) | `--add-modules jdk.httpserver` |
| Native Image (Oracle) | Oracle GraalVM 25.6.5.1 (JDK 25.0.5.1) | `--add-modules jdk.httpserver -O3` |
| Native Image (Oracle+PGO) | Oracle GraalVM 25.6.5.1 (JDK 25.0.5.1) | `--add-modules jdk.httpserver --pgo=shop.iprof` |

Profile-guided optimization exists only in Oracle GraalVM. A profile turns on `-O3`, so the Oracle build without one asks for it, and those two lines differ in the profile alone. Without a profile the build reports `PGO: ML-inferred`. The profile comes from 30 seconds of the same requests on an instrumented build, at up to 5,000 a second. `build.sh` has the exact commands. The measured builds of Native Image and Native Image (Oracle+PGO) also passed `--no-fallback`, which this version reports as having no effect.

## Setup

- Each server starts cold in a container with 2 GB of memory, and runs with its default settings, apart from OpenJDK's heap where a row names it. One core is CPU 0, four are CPUs 0, 2, 4 and 6.
- The load generator, `load.rs`, runs beside it on CPUs 8, 10, 12 and 14, with 128 connections over loopback.
- A ramp has five steps of 60 seconds. Requests come at random moments with the step's mean rate.
- Latency is end to end, as the client sees it: from the moment the request was due until the whole response has arrived. A server that falls behind can't hide it, and requests from one step can still wait in the next.
- CPU is a share of one core, so four cores can reach 400%. OpenJDK chooses its serial collector on one core.

## The most each server answers

Requests a second with 128 connections that never pause. Each of the three rounds starts a fresh server, runs for 20 seconds and counts the last 5.

| Server | One core | Four cores |
| --- | ---: | ---: |
| brolga | 35,180, 35,256, 35,366 | 34,940, 35,525, 35,602 |
| Native Image | 27,447, 27,482, 28,682 | 119,014, 120,294, 120,552 |
| Native Image (Oracle) | 32,949, 34,121, 34,228 | 142,100, 142,981, 143,869 |
| Native Image (Oracle+PGO) | 37,323, 37,392, 38,815 | 159,160, 159,502, 160,632 |
| OpenJDK | 37,947, 38,047, 38,579 | 165,086, 165,413, 166,556 |
| OpenJDK (-Xmx100m) | 38,228, 38,512, 38,795 | 151,106, 155,559, 160,772 |

## Less memory for OpenJDK

Requests a second at full load as above, and the most memory the whole process used. The rows of brolga, those with `-Xmx100m` and, on one core, `-Xmx60m` are the median of three rounds. Every other row is one round, all from one session. The default heap reached 159,879 here on four cores and 165,086 to 166,556 in the rounds above, so differences of a few percent mean nothing.

| Server | One core | Peak memory | Four cores | Peak memory |
| --- | ---: | ---: | ---: | ---: |
| brolga | 35,256 | 22 MiB | 35,525 | 23 MiB |
| Native Image | 27,636 | 68 MiB | 116,852 | 71 MiB |
| Native Image (Oracle+PGO) | 39,063 | 63 MiB | 159,778 | 84 MiB |
| OpenJDK, default heap | 38,049 | 97 MiB | 159,879 | 215 MiB |
| OpenJDK, `-Xmx100m` | 38,512 | 95 MiB | 155,559 | 137 MiB |
| OpenJDK, `-Xmx64m` | 38,400 | 93 MiB | 156,125 | 133 MiB |
| OpenJDK, `-Xmx60m` | 38,423 | 96 MiB | not run | |
| OpenJDK, `-Xmx48m` | 38,628 | 93 MiB | 157,061 | 130 MiB |
| OpenJDK, `-Xmx32m` | 38,396 | 95 MiB | 152,748 | 123 MiB |
| OpenJDK, `-Xmx24m` | 38,118 | 92 MiB | 104,129 | 121 MiB |
| OpenJDK, `-Xmx16m` | 37,898 | 86 MiB | 97,033 | 110 MiB |
| OpenJDK, `-Xmx24m`, serial collector | 37,812 | 92 MiB | 142,695 | 104 MiB |
| OpenJDK, `-Xmx24m`, serial, C1 only | 22,974 | 66 MiB | 83,970 | 73 MiB |

"C1 only" is `-XX:TieredStopAtLevel=1`, which leaves out the JVM's optimizing compiler. Without `-XX:+UseSerialGC`, OpenJDK takes the G1 collector on four cores.

## One core

| Requests/s | Server | p50 | p90 | p99 | p99.9 | Answered | CPU | Peak memory |
| ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 5,000 | brolga | 0.03 ms | 0.08 ms | 0.63 ms | 0.76 ms | 100% | 19% | 20 MiB |
| 5,000 | Native Image | 0.04 ms | 0.08 ms | 0.13 ms | 2.07 ms | 100% | 30% | 72 MiB |
| 5,000 | Native Image (Oracle) | 0.03 ms | 0.07 ms | 0.12 ms | 1.99 ms | 100% | 27% | 76 MiB |
| 5,000 | Native Image (Oracle+PGO) | 0.03 ms | 0.07 ms | 0.10 ms | 1.23 ms | 100% | 26% | 69 MiB |
| 5,000 | OpenJDK | 0.03 ms | 0.08 ms | 165 ms | 345 ms | 100% | 29% | 97 MiB |
| 5,000 | OpenJDK (-Xmx100m) | 0.03 ms | 0.07 ms | 132 ms | 334 ms | 100% | 29% | 93 MiB |
| 12,500 | brolga | 0.03 ms | 0.07 ms | 0.69 ms | 0.78 ms | 100% | 40% | 21 MiB |
| 12,500 | Native Image | 0.04 ms | 0.11 ms | 0.22 ms | 0.46 ms | 100% | 61% | 38 MiB |
| 12,500 | Native Image (Oracle) | 0.03 ms | 0.08 ms | 0.17 ms | 0.55 ms | 100% | 55% | 42 MiB |
| 12,500 | Native Image (Oracle+PGO) | 0.03 ms | 0.07 ms | 0.14 ms | 0.48 ms | 100% | 52% | 35 MiB |
| 12,500 | OpenJDK | 0.03 ms | 0.07 ms | 0.13 ms | 0.26 ms | 100% | 50% | 89 MiB |
| 12,500 | OpenJDK (-Xmx100m) | 0.03 ms | 0.07 ms | 0.14 ms | 0.50 ms | 100% | 50% | 87 MiB |
| 20,000 | brolga | 0.04 ms | 0.35 ms | 0.75 ms | 0.87 ms | 100% | 62% | 21 MiB |
| 20,000 | Native Image | 0.10 ms | 0.27 ms | 0.55 ms | 0.84 ms | 100% | 87% | 39 MiB |
| 20,000 | Native Image (Oracle) | 0.06 ms | 0.14 ms | 0.36 ms | 0.74 ms | 100% | 79% | 42 MiB |
| 20,000 | Native Image (Oracle+PGO) | 0.05 ms | 0.11 ms | 0.35 ms | 2.73 ms | 100% | 74% | 35 MiB |
| 20,000 | OpenJDK | 0.04 ms | 0.10 ms | 0.20 ms | 0.76 ms | 100% | 71% | 89 MiB |
| 20,000 | OpenJDK (-Xmx100m) | 0.04 ms | 0.10 ms | 0.21 ms | 1.14 ms | 100% | 71% | 87 MiB |
| 27,500 | brolga | 0.08 ms | 0.66 ms | 0.89 ms | 1.22 ms | 100% | 82% | 21 MiB |
| 27,500 | Native Image | 28 ms | 84 ms | 120 ms | 128 ms | 100% | 100% | 39 MiB |
| 27,500 | Native Image (Oracle) | 0.19 ms | 0.58 ms | 1.14 ms | 3.57 ms | 100% | 96% | 42 MiB |
| 27,500 | Native Image (Oracle+PGO) | 0.09 ms | 0.26 ms | 0.60 ms | 3.99 ms | 100% | 91% | 35 MiB |
| 27,500 | OpenJDK | 0.07 ms | 0.19 ms | 0.42 ms | 4.34 ms | 100% | 88% | 90 MiB |
| 27,500 | OpenJDK (-Xmx100m) | 0.07 ms | 0.20 ms | 0.40 ms | 4.26 ms | 100% | 88% | 87 MiB |
| 35,000 | brolga | 25 ms | 48 ms | 69 ms | 76 ms | 100% | 100% | 22 MiB |
| 35,000 | Native Image | 6.5 s | 11.6 s | 12.7 s | 12.9 s | 79% | 100% | 39 MiB |
| 35,000 | Native Image (Oracle) | 1.7 s | 3.1 s | 3.4 s | 3.4 s | 94% | 100% | 43 MiB |
| 35,000 | Native Image (Oracle+PGO) | 2.87 ms | 4.33 ms | 6.38 ms | 8.13 ms | 100% | 100% | 36 MiB |
| 35,000 | OpenJDK | 0.62 ms | 1.61 ms | 2.70 ms | 3.57 ms | 100% | 99% | 90 MiB |
| 35,000 | OpenJDK (-Xmx100m) | 0.74 ms | 1.94 ms | 3.39 ms | 14 ms | 100% | 99% | 87 MiB |

OpenJDK's slowest requests all fall in the first minute, while it warms up on the one core.

## Four cores

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="../../../docs/performance/http-response-four-dark.svg">
  <img alt="End-to-end latency on four cores as requests rise from 10,000 to 130,000 a second." src="../../../docs/performance/http-response-four-light.svg">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="../../../docs/performance/http-memory-four-dark.svg">
  <img alt="Memory on four cores during the same five minutes." src="../../../docs/performance/http-memory-four-light.svg">
</picture>

| Requests/s | Server | p50 | p90 | p99 | p99.9 | Answered | CPU | Peak memory |
| ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | brolga | 0.03 ms | 0.07 ms | 0.68 ms | 0.80 ms | 100% | 33% | 20 MiB |
| 10,000 | Native Image | 0.03 ms | 0.08 ms | 0.13 ms | 2.49 ms | 100% | 51% | 71 MiB |
| 10,000 | Native Image (Oracle) | 0.03 ms | 0.07 ms | 0.13 ms | 0.96 ms | 100% | 49% | 75 MiB |
| 10,000 | Native Image (Oracle+PGO) | 0.03 ms | 0.07 ms | 0.12 ms | 1.48 ms | 100% | 44% | 68 MiB |
| 10,000 | OpenJDK | 0.03 ms | 0.07 ms | 0.13 ms | 66 ms | 100% | 48% | 139 MiB |
| 10,000 | OpenJDK (-Xmx100m) | 0.03 ms | 0.07 ms | 0.17 ms | 87 ms | 100% | 47% | 112 MiB |
| 25,000 | brolga | 0.05 ms | 0.53 ms | 0.80 ms | 0.94 ms | 100% | 74% | 20 MiB |
| 25,000 | Native Image | 0.03 ms | 0.04 ms | 0.10 ms | 0.35 ms | 100% | 110% | 38 MiB |
| 25,000 | Native Image (Oracle) | 0.03 ms | 0.04 ms | 0.13 ms | 0.42 ms | 100% | 97% | 42 MiB |
| 25,000 | Native Image (Oracle+PGO) | 0.03 ms | 0.03 ms | 0.08 ms | 0.32 ms | 100% | 91% | 35 MiB |
| 25,000 | OpenJDK | 0.03 ms | 0.03 ms | 0.07 ms | 0.47 ms | 100% | 86% | 140 MiB |
| 25,000 | OpenJDK (-Xmx100m) | 0.03 ms | 0.03 ms | 0.11 ms | 0.64 ms | 100% | 87% | 113 MiB |
| 50,000 | brolga | 12.0 s | 21.2 s | 23.3 s | 23.6 s | 100% | 100% | 22 MiB |
| 50,000 | Native Image | 0.04 ms | 0.05 ms | 0.27 ms | 0.45 ms | 100% | 203% | 41 MiB |
| 50,000 | Native Image (Oracle) | 0.03 ms | 0.04 ms | 0.29 ms | 0.55 ms | 100% | 178% | 45 MiB |
| 50,000 | Native Image (Oracle+PGO) | 0.03 ms | 0.03 ms | 0.20 ms | 0.38 ms | 100% | 165% | 38 MiB |
| 50,000 | OpenJDK | 0.03 ms | 0.03 ms | 0.12 ms | 0.66 ms | 100% | 157% | 163 MiB |
| 50,000 | OpenJDK (-Xmx100m) | 0.03 ms | 0.03 ms | 0.32 ms | 0.79 ms | 100% | 159% | 114 MiB |
| 90,000 | brolga | 52.7 s | 75.8 s | 81.0 s | 81.6 s | 64% | 100% | 22 MiB |
| 90,000 | Native Image | 0.05 ms | 0.12 ms | 0.79 ms | 6.90 ms | 100% | 315% | 62 MiB |
| 90,000 | Native Image (Oracle) | 0.03 ms | 0.08 ms | 0.56 ms | 2.21 ms | 100% | 284% | 62 MiB |
| 90,000 | Native Image (Oracle+PGO) | 0.03 ms | 0.05 ms | 0.28 ms | 0.52 ms | 100% | 269% | 55 MiB |
| 90,000 | OpenJDK | 0.03 ms | 0.04 ms | 0.34 ms | 0.85 ms | 100% | 257% | 179 MiB |
| 90,000 | OpenJDK (-Xmx100m) | 0.03 ms | 0.06 ms | 0.55 ms | 1.00 ms | 100% | 258% | 122 MiB |
| 130,000 | brolga | none | none | none | none | 0% | 100% | 22 MiB |
| 130,000 | Native Image | 2.2 s | 4.5 s | 5.0 s | 5.1 s | 92% | 361% | 72 MiB |
| 130,000 | Native Image (Oracle) | 0.11 ms | 0.80 ms | 16 ms | 26 ms | 100% | 352% | 80 MiB |
| 130,000 | Native Image (Oracle+PGO) | 0.04 ms | 0.18 ms | 2.12 ms | 7.57 ms | 100% | 335% | 74 MiB |
| 130,000 | OpenJDK | 0.04 ms | 0.20 ms | 2.55 ms | 11 ms | 100% | 324% | 214 MiB |
| 130,000 | OpenJDK (-Xmx100m) | 0.04 ms | 0.31 ms | 1.34 ms | 3.30 ms | 100% | 324% | 131 MiB |

brolga runs Java on one core at a time, so it falls behind above about 35,000 requests a second with four cores, too ([parallel threads](https://github.com/brolgac/brolga/milestone/16) are planned for 0.7).

A line in a response chart ends where the server didn't catch up before the ramp was over.

## Run it again

```sh
cargo build --release -p brolgac -p brolga-rt
cd tests/benchmarks/http-server
NATIVE_IMAGE=<container image> ./build.sh <target>/release/brolgac <JDK 25> <dir>
./ramp.py <dir> <JDK 25> brolgac 0 60 5000,12500,20000,27500,35000 one-brolgac
./ramp.py <dir> <JDK 25> brolgac 0 5 0,0,0,0 limit
./reduce.py <dir>/runs ramps.json one-brolgac
python3 ../../../docs/performance/http_charts.py results.json ../../../docs/performance
```

A rate of 0 sends as fast as the connections allow. `results.json` holds the output of `reduce.py` as `ramps`, and the limits.
