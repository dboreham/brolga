# 0046: Preview class files are refused, with no flag to allow them

- Status: adopted
- Date: 2026-12-07

## Decision

A class file whose minor version is 65535, which `javac --enable-preview` writes for a class that uses a preview feature, is refused when the program is loaded. The finding is `PreviewClassFile` with the class and its version. A build, `--check` with or without `--main`, and `--throws` all refuse it, whether or not the class is reachable. For a file on the class path this was changed by [0233](0233-a-class-path-file-stops-a-build-only-when-its-class-is-needed.md): it stops a build only when the program needs the class. There is no flag to allow such a file. The library build panics if `javac` wrote one of its own classes as preview.

## Evidence

- Before this, the compiler accepted such files without a word. With JDK 25 and `--enable-preview`, `switch (5) { case byte b -> ...; case int i -> ... }` took the `int` case with the optimizer off, where the JVM takes the `byte` case. With the optimizer on, IR verification failed with "blocks its entry cannot reach". A narrower primitive pattern never matched.
- Found by the Java 27 probe on 2026-12-06.
- `check_mode` test `a_preview_class_file_is_refused` compiles one class with `javac --enable-preview --release 25` and checks the finding in a build and in `--check`.
- A scratch copy of the library with one preview class added failed its build naming that class.
- The full verification run passed on the merged tree.

## Given up

- Preview features of Java 25: primitive patterns in `switch` and `instanceof`, and the others of that release. The status page lists them as missing.
- A program whose only preview class is unreachable is refused too. Reachability is computed from lifted bytecode, and a preview class may hold bytecode the lifter misreads.
- The status row has no probe, because status probes compile with plain `javac`.

## What would reopen it

- Support for a preview feature. The first one brings a flag, since a preview feature's behaviour may change between releases and the user must ask for it.
- The Java 28 work on value classes, which are preview there.
