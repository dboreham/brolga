# Reachability

Read this before a change that must keep a library feature out of programs that do not use it.

File names without a folder are in `crates/brolgac/src/`. Frontend files are written as `frontend/…` and live in `crates/brolga-frontend/src/`.

## Model

- The analysis is Rapid Type Analysis. It keeps a set of reached methods, initialized classes, instantiated classes and dispatch sites, and grows them to a fixed point. (`reach.rs`, `analyze_from`)
- A method is lifted and scanned when it is first reached. An unreached method is never lifted. (`reach.rs`, `analyze`)
- A scan reads every op in every block of a method. It does not ask whether a block can run. (`reach.rs`, `Analysis::scan`)
- It runs once, before the optimizer. Constant folding and devirtualization cannot take anything out of its result. (`lib.rs`, `prepare` and `prune_to_reachable`)
- After the optimizer, a function that nothing names any more is not compiled, so a method inlined at every call has no code of its own. A table keeps every method it names, whether or not a call still dispatches through it. (`uncalled.rs`, `find` and `verify`)
- What cannot be compiled is found in the same result, also before the optimizer. A build reports all of it, with the optimizer on or off, and `--check` with the same `--main` lists the same findings in the same order. (`lowering/gaps.rs`, `find`; `check.rs`, `in_listing_order`)
- The link later drops a function that nothing references any more. (`codegen.rs`, `emit_object_file`; `lib.rs`, `link_executable`)

## Roots

| Root | Source |
| --- | --- |
| The entry class's `main` and its initialization | `reach.rs`, `roots` |
| `System`'s initialization, its uncaught-exception handler, `System.in`, `out`, `err` | `reach.rs`, `roots` and `runtime_called_methods` |
| The class-initialization helper methods | `reach.rs`, `runtime_called_methods` |
| Every concrete built-in class counts as instantiated | `reach.rs`, `runtime_roots` |
| So do the classes the runtime allocates itself, such as `String` | `reach.rs`, `runtime_roots`; `crates/brolga-rt/src/runtime_writes.rs`, `RUNTIME_CLASSES` |

## Calls

Lowering and reachability classify calls with the same functions. (`lowering/calls.rs`, `classify_static`, `classify_special`, `classify_virtual`, `classify_interface`)

| Call | What it reaches | Source |
| --- | --- | --- |
| Static, `invokespecial`, private | The target, always | `reach.rs`, `Analysis::follow` |
| Virtual or interface | The override in each instantiated subtype of the receiver's static type | `reach.rs`, `Analysis::add_site` and `Analysis::dispatch` |
| Runtime function | The Java methods the runtime calls back from it | `reach.rs`, `Analysis::runtime_callbacks` |

- Order does not matter. A class instantiated after a site was found is still matched with it. (`reach.rs`, `Analysis::instantiate`)
- A class is instantiated by a `new` in any reached method, or by being a root. There is no tracking of which values reach which call. (`reach.rs`, `Analysis::scan_op`)
- A lambda's class counts once the method that creates it is reached. (`frontend/lifter.rs`, `lift_invokedynamic`)
- A call on a broad type is expensive. A reached `toString()` call on an `Object` reaches the override of every instantiated class. (`reach.rs`, `Analysis::dispatch`)
- The runtime's callbacks are listed by runtime function. `Object.toString` calls `hashCode()`, so reaching it opens a `hashCode` site. (`crates/brolga-rt/src/lib.rs`, `VIRTUAL_CALLBACKS`)
- Reaching `Class.getEnumConstants` reaches every enum's `values()`. (`crates/brolga-rt/src/lib.rs`, `ENUM_VALUES_CALLERS`)

## Class initializers

- A `<clinit>` is reached when its class is initialized. (`reach.rs`, `Analysis::initialize`)
- A class is initialized by a `new`, a direct static call, a static field access, an initialization guard, or being a root. A static call or field access initializes the declaring class. (`reach.rs`, `Analysis::scan_op` and `Analysis::access_static_field`)
- Initializing a class also initializes its superclass and each superinterface with a default method. (`reach.rs`, `Analysis::initialize`)
- Whether an initializer runs before `main` or at first use is decided after reachability. (`class_init.rs`, module comment and `plan`)

## Keeping a feature out

The aim is that no reached code names the feature unless the program uses it. The techniques below are in the tree.

### Move it off the common path

A direct call is always followed, so the feature has to sit behind a method that only its users call.

- `RunningThread` is a class of its own, so reading its field reaches no thread code. (`jstdlib/brolga/internal/RunningThread.java`)
- `Throwables.decimal` formats a number by hand, so printing a trace does not add `StringBuilder`'s number code. (`jstdlib/brolga/internal/Throwables.java`, `decimal`)
- `ZoneParseNames.read` scans by hand, so reading its table links no regex engine. (`jstdlib/brolga/internal/ZoneParseNames.java`, `read`)
- `StandardCharsets` inherits `UTF_32`, `UTF_32BE` and `UTF_32LE` from an interface. Reading one initializes the interface that declares it and not `StandardCharsets`, whose own initializer every program runs, so the three charsets are created only where a constant is read or a charset is looked up by name. (`jstdlib/java/nio/charset/Utf32Charsets.java`; `classlib/src/java/nio/charset/Charset.java`, `Utf32Names`)
- The `UTF_16` constants are inherited the same way. The table of names reads them, so a lookup by name and the default charset still create them; printing does neither. (`jstdlib/java/nio/charset/Utf16Charsets.java`)

### Dispatch through a type

Code behind a virtual or interface call links only when some reached code instantiates an implementing class.

- `java.time` zone names hang off the `NamedZone` interface. The formatter calls it, and `ZoneRegion` implements it. A program that makes no region zone links no names. (`jstdlib/brolga/internal/NamedZone.java`; `classlib/src/java/time/ZoneRegion.java`, `__jrtZoneName`; `classlib/src/java/time/format/DateTimeFormatterBuilder.java`)
- `Scanner` calls `delimiter.matcher(…)` on a path that token reads can reach. That virtual call reaches nothing unless some reached code creates a `Pattern`, so a program that sets no delimiter and searches for no pattern links no regex engine. (`jstdlib/java/util/Scanner.java`, `findDelimitedToken`; `docs/decisions/0052`)
- The limit is that one instantiation anywhere counts. `LocalDate.now()` creates a region zone, so a program with a pattern formatter links the names even if it prints none. (`docs/decisions/0086`)

### Rewrite a call with a constant argument

The frontend replaces a general call with a call to a generated method that names only what this argument needs.

- `ResourceBundle.getBundle` with a constant base name goes to `BundleTable.bundle_<hex>`, which creates that name's bundle classes. (`frontend/lifter.rs`, `try_lift_invoke`; `bundles.rs`, `plan` and `generate`)
- The constant must come straight from an `ldc`, as a literal does. A name that the bytecode reads from a local variable or a field is not rewritten. (`frontend/lifter.rs`, `try_lift_invoke` and `load_local`)
- The rewrite happens while a body is lifted, so reachability sees only the rewritten call. (`frontend/lifter.rs`, `try_lift_invoke`)
- Logging's zone works the other way round: the rewrite adds the feature. A `System.setProperty` call whose key is `java.util.logging.SimpleFormatter.format` as a constant and whose value may be a format with `%tZ`, `%tc` or the time as an object goes to `LogZone`'s method of the same name, which instantiates `JavaTimeLogZone`; so does `TimeZone.setDefault`. The formatter calls the zone virtually, so a program with none of these links no `java.time` and no zone names. A key that is the same constant on every path into the call counts as that constant: in `setProperty("java.util.logging.SimpleFormatter.format", c ? a : b)` javac pushes the key before it branches, so the lifter sees a block argument, and it follows the values each edge passes to it (`merged_constant_text`). Any other key that is not a constant does not count, and neither do `System.setProperties`, a method reference to either, or a `-D` option. A format that reaches the formatter that way, or that asks for zone names in a locale without them, prints each record in the default format, with one notice on standard error. (`frontend/logging_format.rs`, `may_need_zone`; `jstdlib/brolga/internal/LogZone.java`)
- A call can also be renamed when no class overrides what it would otherwise skip. `SimpleFormatter` reads a record's time as numbers, so no `Instant` is made, unless a class overrides `LogRecord.getInstant`; then its calls go to the forms that ask `getInstant`. `MessageFormat.applyPattern` is the same case. (`frontend/lifter.rs`, `overridden_below`)
- What only one system needs can be renamed away in a build for the other. `File.list` composes names on macOS alone, so on Linux its call of `NativeFiles.composed` becomes one of `asStored`, and no Unicode table is linked. `UnixPathMatcher` does the same for a glob. (`frontend/lifter.rs`, `try_lift_invoke`)

### Service lookup

- `ServiceLoader.load(X.class)` goes to a generated `ServiceTable` method for `X`, so a provider is reachable only through a load of its service. (`frontend/lifter.rs`, `try_lift_invoke`; `services.rs`, `plan`)
- A `load` without a class literal is a finding. (`frontend/lifter.rs`, `try_lift_invoke`)
- Providers of the services the library loads itself (zone rules, chronologies, file type detectors, HTTP server providers) work by class replacement. The library's `ClassPathProviders` finds none, and a generated class takes its place when the class path lists a provider. (`services.rs`, `class_path_providers_class`; `frontend/lifter.rs`, `take_library_replacements`)

### Add an edge in the compiler

Use this when registering something must link the code that later runs it.

- Reaching `ShutdownHooks.add` reaches the hook runner. Reaching `Tasks.start` reaches the task runner. (`reach.rs`, `Analysis::reach`; `shutdown.rs`; `tasks.rs`)
- Emission then depends on what was reached. The runners are registered at startup only when compiled. (`codegen/emit.rs`, `emit_c_main_prologue`)
- Loops poll for signals only when the hook runner is reached. (`lowering.rs`, `lower_function`)
- Class records carry declared names only when a method that reports them is compiled. (`codegen.rs`, `emit_to_module`)

### Keep runtime code unnamed

The runtime is linked with `--gc-sections`, so a direct reference inside it keeps code in every program. (`lib.rs`, `link_executable`)

- The task paths sit in a table of function pointers, `JRT_TASK_PATHS`, that only compiled code names. (`crates/brolga-rt/src/tasks.rs`, `JRT_TASK_PATHS`; `codegen/emit.rs`, `emit_c_main_prologue`)

### Embed data by use

- A class path resource is embedded when reached code looks it up by a constant name. (`resources.rs`, `lookups` and `plan`)

## What does not work

| Idea | Why it fails | Source |
| --- | --- | --- |
| Branch on a run-time value, such as a pattern string | Both arms are scanned, and both stay in the binary | `reach.rs`, `Analysis::scan` |
| Branch on a flag or parameter the optimizer could fold | Reachability has already counted both arms. The link may drop an unreferenced function, but classes the dead arm instantiates stay counted | `lib.rs`, `prune_to_reachable`; `codegen.rs`, `emit_object_file` |
| A hook that the feature's class initializer installs in another class | Such a `<clinit>` is not pure, so it runs at first use. A program can need the feature before it first uses that class | `class_init.rs`, module comment; issue #101 |

## Measuring

A brief with a size property expects numbers, not an argument from the model above.

- Build with a release compiler on `main` and on the branch, on one machine, with the default stripped output.
- Report file bytes and `.text` for a program that does not use the feature, and for one that does.
- Measure the library's own callers too. A library method that calls the changed entry with a run-time argument takes the full path, and every program that reaches that method pays. Search `jstdlib/` and `classlib/src/` for callers of the entry, and add a program for each one a user reaches without asking for the feature. `java.util.logging.Formatter.formatMessage` calls `MessageFormat.format` with the record's message, so a change to `MessageFormat` is measured on a program that only logs (pull request 239, where such a program grew 61%). Decision 0086 is an example, and the review on #101 lists the rows it wanted.
- To see why a class is compiled in, build with `--why=<class|package>`. To see which references bring in the most code, build with `--size-drivers`. ([why-in-binary.md](why-in-binary.md); `why.rs`)
- To see which methods linked, build with `--no-strip` and read `nm`. A method's symbol is `jm_<class>__<name>__<descriptor>`, with `/` written as `_`. (`main.rs`, usage text; `frontend/lib.rs`, `mangle_method_symbol` and `push_symbol_part`)
- A missing symbol does not prove the method was never reached. It may have been inlined at every call, or the link may have dropped it. (`uncalled.rs`; `codegen.rs`, `emit_object_file`)

### Library additions

- A new library class or interface changes the bytes of every binary, including programs that never reach it. Interface ids are numbered in class order over the whole library. (`frontend/hierarchy.rs`, `build_program_metadata`; decisions 0027, 0058, 0065)
- So a byte comparison against `main` cannot show that non-users are unaffected. Compare `main`'s `crates/` against the branch's `crates/`, both building the branch's `jstdlib/` and `classlib/`. That isolates the compiler and runtime changes. (decision 0065)
- Report the library's own effect separately, as `.text` against `main`.

## When a property cannot be met

When a brief's property cannot be met inside the issue's stated scope, stop and ask in the issue, with measurements and options, as #101 did.
