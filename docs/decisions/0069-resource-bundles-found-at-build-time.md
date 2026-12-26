# 0069: Resource bundles are found at build time from constant base names

- Status: adopted
- Date: 2026-12-08

## Decision

`ResourceBundle.getBundle` finds bundles by name at run time on a JVM. Here the compiler decides which bundles exist, and the library runs the documented lookup over them.

- A `getBundle` call whose base name is a string constant in the IR embeds every class path resource `B(_*).properties` for that name, for all locales, and the lifter sends the call to a generated `jdk.internal.brolga.BundleTable` method that passes the library the bundle classes named `B` or `B_*`. A bundle class is compiled only through that table. No library class is replaced, so decision 0061's single replaced class stands.
- A constant means a literal, a constant variable `javac` writes at each use, or a concatenation `javac` folds. A blank `static final` assigned in an initializer is not one.
- A base name built at run time is a warning, not a finding. That call finds properties bundles among the embedded resources only, so `--resources=all` makes them findable; it never finds a bundle class.
- `ResourceBundle` and `ResourceBundle.Control` are written for this project. `PropertyResourceBundle`, `ListResourceBundle` and `MissingResourceException` are imported from TeaVM, the first two with edits.
- `System.getLogger(String, ResourceBundle)` and the `LogRecord` and `Formatter` bundle support are added, which decision 0065 had left out.

Added on 2026-12-24 (#744): a program that calls `ResourceBundle.Control.newBundle` itself carries a list of its own classes, because that call takes any name (principle 15). The list holds a factory for each bundle class that can be created, and the names of the other classes with the exception to throw for each. Its cost is bounded by the program's classes, and only programs with such a call pay it. In such a program `getBundle` finds a class bundle under a name built at run time too.

## Evidence

- TeaVM's `ResourceBundle` discovers bundles only through `META-INF/services/java.util.ResourceBundle`, a file the JVM never reads and no surveyed jar ships, and its lookup has no candidate list: `getLocale` returns null and the Norwegian candidates (`nb`, `no`, `nn`) that joda-time and threeten-extra ship are never tried.
- Of 113 `getBundle` and `Control` call sites in the 40 surveyed libraries, read with `javap -c`: joda-time, threeten-extra, opencsv and one log4j-api site pass a constant; six libraries pass the user's own name; no surveyed library defines a bundle class. Four libraries catch `MissingResourceException` at these sites, which is why a run-time name is a warning.
- The lookup rules were settled by probes on OpenJDK 25.0.5.1 in two rounds and are kept in the class path test `resource_bundles_match_java_cp`: candidate lists, fallback to the default locale before the root, class before properties at one candidate, the exception texts, and the cache rule, whose history-dependent cases each run in a fresh process.
- Demand coverage, 0.1 scope: call sites 98.6% to 98.8%, classes missing nothing 96.4% to 96.6%.
- Cost: a program that never calls `getBundle` gets no generated class and the plan reads no library (`programs_without_get_bundle_pay_nothing`). Compile budget moved by 0.4% to 0.7%, inside the margin.

## What is given up

- A bundle class reached by a name built at run time is never found. The JVM would find it.
- A program with run-time names builds with a warning and gets `MissingResourceException` unless its properties files are embedded by another lookup or by `--resources=all`.
- A `getBundle` call written through a subclass name, such as `ListResourceBundle.getBundle`, finds no bundle classes.
- Candidate lists carry scripts (`zh_Hant`, `sr_Latn`) since `Locale` gained one for the default locale (decision 0089).
- A `ClassLoader` argument other than null is ignored; time to live and reloading are never consulted; the module overloads and `java.util.spi` are absent.
- `Logger.getLogger(String, String)`, `setResourceBundle` and `logrb` are absent.
- Key order of `getKeys` and `keySet` is not matched (decision 0068).
- A `Control` subclass whose `newBundle` throws, or whose fallbacks loop, was not probed.
- `newBundle` with the name of a library class answers null, where the JVM throws. Listing those classes would grow with the library.

## What would reopen it

- A surveyed program that loads a bundle class by a name built at run time.
- (Met by decision 0089: script-named bundles are found.)
- Demand for the `java.util.logging` bundle methods or the module overloads.
- A program that calls `newBundle` and for which compiling every bundle class costs too much.
