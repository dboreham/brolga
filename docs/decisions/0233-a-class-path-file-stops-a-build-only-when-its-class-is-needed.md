# 0233: A class path file stops a build only when its class is needed

- Status: adopted
- Date: 2026-12-25
- Issue: #818

## Decision

A class is looked up by its path. A file on the class path that cannot supply the class its path names is set aside when the program is loaded. The build reports it by its file name when the program needs that class, and otherwise says nothing.

- Class files given as arguments are the program itself and keep their checks.
- `--check` without `--main` names no program, so it reports every such file that sits at the path of its name.
- Faults of a whole jar still refuse the jar: two entries with one name, unsafe entry names, encryption, an unreadable archive and the size limits.
- A bundle class that cannot be loaded, itself or through a supertype, stops a build only when no properties file of its name, or of a parent's name down to the base name, stands in. With one, creating the class throws, and the lookup goes on as on a JVM. A direct `newBundle` call throws for such a class and stops no build.

This amends 0046 for class path files. A preview class there stops a build only when it is needed.

## Context

One stray file in a class folder, such as a backup copy or an empty file, stopped a build that never used it. A JVM reads a class only when something asks for it. A file in a folder or under a name of the wrong case was worse: the build took the class and ran it, where a JVM fails to find it.

## Evidence

`class_path_defects_stop_only_the_programs_that_need_the_class` compares the program that needs the class and the one that does not with `java -cp`, in a folder and in a jar. It covers wrong names, paths, case, bytes, versions, packages and hierarchies, shadowed copies, and files that hold no class. Other tests cover a class reached as the main class, a service provider or a resource bundle. `every_way_to_end_names_the_file_of_a_class_that_cannot_load` walks every command and report, and `a_bundle_that_cannot_load_is_refused_unless_a_properties_file_stands_in` the bundles.

A Hello beside 3,000 unused classes builds with 2,303.7 million instructions, against 2,304.3 million before.

## What is given up

- The early report of a damaged or newer class that is never used.
- A needed class that cannot be loaded stops the build, where a JVM throws at the use and the program can catch it. Missing classes are treated the same way.

## What would reopen it

A program whose output differs from the JVM's because a class was set aside without a finding.
