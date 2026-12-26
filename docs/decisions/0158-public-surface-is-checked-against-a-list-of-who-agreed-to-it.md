# 0158: Public surface is checked against a list of who agreed to it

- Status: adopted
- Date: 2026-12-18

## Decision

`tests/public-surface.toml` lists what a user can name: options and their fixed values, project file keys, environment variables, the names in JSON reports, and the library classes and members that JDK 25 lacks. Each group says which decision or issue adopted it. `just verify` fails on an item that is not listed, and on an entry that matches nothing.

- `scripts/guards/public_surface.py` reads each item from where the code defines it. What it cannot follow is an error that names the place.
- The owner agrees to each addition (decision 0150), so the list is a protected path of `scripts/guards/weaker_check.py`.
- A name that nobody is on record as agreeing to is `pending`. It passes `just verify` and stops a release.
- For a name older than decision 0150, the record that adopted the feature counts as agreement.
- An extra member of the library becomes private where it can. One that another library package needs stays and is listed.

## Why

Issue 375. Decision 0150 makes new public surface the owner's, and nothing noticed it when it arrived as a side effect of other work.

The library part guards less than the rest. `javac` resolves a program against JDK 25, so a program cannot call an extra member. The hazard left is a subclass that declares the same name and types as an extra method and so replaces it.

## Evidence

- The first run over the library found 10 leftovers of the `java.time` import, among them `JapaneseEra.registerEra` and a public constant `FROM` in seven classes. They are removed or private now.
- The selftest plants an extra of each sort, a stale entry, and five definitions the script must refuse to read.
- The library as built before this change fails the check on those 10 members and nothing else.
- The compiler comparison takes about 1 second and the library comparison 3.6 seconds on an ordinary laptop. The older comparison took 76 seconds, because it started `javap` once per class.

## What is given up

- A new option, key, variable, JSON name or finding kind needs an edit of the list, and the owner's word, before it merges.
- JSON names are listed by the Rust type that holds them, so renaming such a type changes the list though no user sees it.
- Exit statuses, the text form of the output, the settings record of a built program, and a class whose supertypes differ from the JDK's are not covered.

## What would reopen it

- The list regularly holds up work over names that need no judgment, such as the kinds of findings.
- A second compiler front end or a plugin interface, whose surface this script does not read.
