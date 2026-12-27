# brolgac {version}: where to look

brolgac compiles the class files `javac` (JDK 8 or later) writes into a native executable, linking with a C compiler, and takes only part of Java: a build can refuse code that runs on a JVM.
Below, sources are in `src`, classes in `classes` (with Maven, `target/classes`) and the main class is `App`. With jars, put them on `-cp` to compile the sources, and to check, run or build the program where the command has `-cp`: `lib.jar` for `javac`, `classes:lib.jar` for `brolgac`.
{checkout}
## Check, run, build
- Make class files, after each edit: `javac --release 25 -d classes src/App.java` (leave out `--release 25` with an older JDK)
- Would the build refuse it? `brolgac -cp classes --main App --check` (exit 3: yes; without a main class, a completed check lists gaps and exits 0)
- Run it without writing a binary: `brolgac -cp classes --main App --run`
- Make the executable: `brolgac -cp classes --main App -o app`
- Will a jar work? Call it, `javac --release 25 -cp lib.jar -d classes src/App.java`, then `brolgac -cp classes:lib.jar --main App --check` (only what the program reaches is judged, and only a class it needs must load; on failure, read stderr)

## A refused build
- Why, and what to write instead? `brolgac --explain <name>`, with the name in `error[<name>]`
- The findings as JSON: `brolgac -cp classes --main App --check --format=json`; fields: {findings}

## Before writing code
- Which parts of Java are left out, and what to use instead? `brolgac --explain LeftOut`
- What behaves differently from a JVM? `brolgac --explain Differences`
- What can build and then throw at run time, such as locales and currencies? {run-time-gaps}
- What are the limits of a partly supported feature? {features}

## Project file and options
- Settings kept in `brolga.toml`: `brolgac --help`, under "Project file" (with `main` and `classpath` there, `brolgac --check` is enough)
- Every option: `brolgac --help`
