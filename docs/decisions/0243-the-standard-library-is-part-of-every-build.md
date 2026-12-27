# 0243: The standard library is part of every build

- Status: adopted
- Date: 2026-12-26
- Issue: #815

## Decision

- Every build has the standard library, however the program is named. `--stdlib=<dir>` only chooses another copy of it.
- Class files, folders and jars named without an option join the class path after every `-cp` entry. `brolgac app.jar` and `brolgac -cp app.jar` build the same program.
- `-jar app.jar` builds what `java -jar app.jar` runs, with the manifest's main class and class path. It is refused together with `-cp`, because `java` ignores `-cp` there without a word.
- `*` and `dir/*` stand for the jars of a folder, in the order of their names. Two jars of one `*` that hold different versions of a class give a warning, and the first is used. There is no warning when an earlier entry of the class path already supplies the class, because then the program chose.
- What is given on the command line wins over the same setting in `brolga.toml`.

## Evidence

Until now, naming a folder or a jar without `-cp` left the standard library out. No such build ever succeeded: each stopped because `java/lang/String` was missing. Only `--check` ran to its end.

`java`'s manual leaves the order of the jars behind a `*` unspecified. In a probe with six jars, OpenJDK 25 took the file system's order, so which class wins can change from machine to machine. Sorting by name gives the same program everywhere.

The tests `named_inputs_build_what_the_class_path_builds`, `jar_option_*`, `a_class_path_wildcard_takes_every_jar_of_the_folder` and `the_command_line_wins_over_every_key_of_the_project_file` hold the rules. The first three compare with `java`.

## What is given up

- Checking a program against no library from the command line. The library API still can.
- The class path order of a `*` can differ from the one a JVM happened to use.

## What would reopen it

- A user who needs a check without the standard library.
