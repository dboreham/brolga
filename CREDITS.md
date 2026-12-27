# Credits

The history before 0.1 is in a private archive, so this file credits the people, other than the maintainer, whose commits are there.

## Contributors

- [@vedantjk](https://github.com/vedantjk), with the machine account [@vedantjk-bot](https://github.com/vedantjk-bot):
  - Library: the thread pool, concurrent and blocking collections, latches, semaphores, atomic arrays, `Properties` files and XML, UTF-32, date formatting in `MessageFormat` and logging, and fixes to casing, maps and currencies.
  - Compiler: the reports that say why a class is in a binary, JSON findings, and fixes to `--check`, output errors and signal reports.

## TeaVM

The class library in `classlib/` comes from [TeaVM](https://www.teavm.org/). Its terms are in [`classlib/LICENSE`](classlib/LICENSE) and [`classlib/NOTICE`](classlib/NOTICE), and the README's [License](README.md#license) section covers the other third-party code.

## zlib

The decompressor and compressor in `jstdlib/brolga/internal/` are [zlib](https://zlib.net/) 1.3.1's `inflate`, `inftrees`, `deflate` and `trees` translated to Java. zlib is by Jean-loup Gailly and Mark Adler. Its notice is at the top of each translated file and in [`jstdlib/NOTICE`](jstdlib/NOTICE).
