# Findings as JSON

`brolgac --format=json` prints a build's or a check's findings as one JSON document on standard output, for editors and CI. Without the option, findings print as named text diagnostics. The option changes only how findings are printed. It never changes what is refused, or the exit status, unless standard output fails while the report is written (below).

| Invocation | Standard output with `--format=json` |
| --- | --- |
| A build (`-o`) | a build report, below |
| `--check` | the check report, whose findings have the shape below; or a build report when a finding stops the check, such as a reserved package, a newer class file or two class files for one class (`refused`), or the check cannot finish for another reason, such as an unusable archive on the class path (`failed`) |
| `--run`, `--dump-ir`, with or without `--check` | refused with status 2, because the program's output or the IR is on standard output |
| `--throws`, `--throws-all` | outside this page once the program is read: they print their own report, whose shape this page does not cover, also when they exit 3 because a build would be refused, or 1 because the query names no single method. A check that stops while reading the program prints this page's report as any check does: `refused` for a class in a reserved package or a newer class file, `failed` for an archive the compiler refuses or a library class file that changed after its index was written. A `--main` that names no class, and a library index another build of `brolgac` wrote, stop before the report: nothing on standard output, and the message on standard error |

Messages that are not findings stay on standard error in both forms: the class path problems, the standard library being built, the embedded resources, and the hints after a refusal.

Some stops come before the report exists, and print none: a usage error (status 2), no class files to compile (status 2), an input that cannot be read, and a standard library that cannot be found or whose index another build of `brolgac` wrote. Standard output is then empty, and standard error says why. Every other end of a build or a check prints its report, including a service or bundle file that cannot be read and a runtime that cannot be found, which end `failed` and keep the findings met before them. A crash of the compiler itself prints no report.

Two runs on the same input print the same bytes, except for a linker's message in `error`, which can name a temporary file such as `/proc/<pid>/fd/3`; the text form varies the same way.

## Exit status of a check

The status is the same for both forms of output.

| Status | A check with `--main`, or of a jar that names a `Main-Class` |
| --- | --- |
| 0 | no finding stops a build. There are no findings, or the only gaps are in code that cannot run, which the check does not list. `Ignored` warnings do not change this |
| 3 | a build would be refused. Either the report lists findings (`summary.program_findings` or `summary.stdlib_findings` is above 0), or a finding stopped the check and the build report's `outcome` is `refused` |
| 1 | the class path was refused (a reserved package, a newer class file or an unusable archive), or the check cannot run |
| 2 | a usage error |

A check without an entry class covers every method of every input class. It names no program to build, so it exits 0 whatever it lists. It still exits 3, 1 or 2 when it stops as above before it has a report.

A status of 0 says that no finding stops the build. A build can still fail for another reason, such as a resource it cannot read or a missing C compiler.

`--perf`, `--check-exceptions`, `--why` and a `brolga.toml` change what the report holds and leave the status as above. What `--perf` and `--check-exceptions` report never changes it.

## Schema version

Each report has `schema_version`, now `7`. The number changes with any change to the shape of a report or a finding. Version 3 added `message` to every finding, and the build report. Version 4 added `why` and `size_drivers`, which [why-in-binary.md](why-in-binary.md) describes. Version 5 added `cause` for unresolved classes, methods and fields, and missing supertypes. Version 6 added `feature_line` when a status feature covers the finding. Version 7 adds `gap`.

## Build report

| Field | Type | Meaning |
| --- | --- | --- |
| `schema_version` | integer | `7` |
| `outcome` | string | `built`: the binary was written. `refused`: the findings listed stopped the build or the check. `failed`: the build or the check stopped for a reason that is not a finding, given in `error`. |
| `findings` | array of findings | every finding the text form prints on standard error, in the order the build meets them: class files named by themselves, then the class path (reserved packages, then class files newer than Java 25, whose `kind.source` names the jar or folder that holds them), then service files, then the finding that stopped the compile |
| `error` | string, only when `outcome` is `failed` | why it stopped, for a person: the message the text form ends with, such as `compilation failed: …`; for a class path archive the compiler refuses, a summary, with each problem on standard error as in the text form |
| `why` | object, only with `--why` | the chain to the class or package; see [why-in-binary.md](why-in-binary.md) |
| `size_drivers` | object, only with `--size-drivers` | the references that bring in the most code; see [why-in-binary.md](why-in-binary.md) |

The exit status is the text form's: 0 when the binary was written, 3 when the compile met an unsupported construct, 1 when the class path was refused (a reserved package, a newer class file or an unusable archive) or the build failed, 2 for a usage error.

When standard output cannot take the report, two cases differ. A reader that closed the pipe, such as `head`, chose to stop reading: the rest of the report is dropped without a message, and the run ends with the status it would have had. Any other failure to write, such as a full disk, ends the run with status 1, whatever the status would have been, and standard error says `brolgac: cannot write the report to standard output: ` and the reason, when standard error can be written. A binary the build wrote stays in both cases. The text form of a check's report and the `--throws` report end the same way. So does everything else brolgac writes to standard output, with its own name in place of `the report`: `the help`, `the version`, `the notices`, `the guide` (`--agents.md`), `the settings`, `the summary` (`--build-stdlib`), `the class list` (`--builtin-classes`), `the answers` (`--builtin-calls`) and `the IR` (`--dump-ir`). A standard error that cannot be written changes no status: what it would have said is lost.

A `built` report can list findings: warnings of the `Ignored` category, which do not stop a build.

## Finding

The same in a build report and in every place a check report holds a finding (`program_classes[].methods[].findings`, `stdlib_issues[].methods[].findings`, `class_path_findings`).

| Field | Type | Meaning |
| --- | --- | --- |
| `category` | string | who acts on it: `Unsupported` (the compiler cannot compile this), `Ignored` (it has no effect on the program), `InherentlySlow`, `Unoptimized`, `MissedHere` |
| `kind` | object | what the finding is. `kind.type` names it, a stable identifier such as `NativeMethod` or `UnresolvedClass`; the other fields of `kind` are that type's own, such as `owner`, `name` and `descriptor` |
| `cause` | string, only for `UnresolvedClass`, `UnresolvedMethod`, `UnresolvedField` and `MissingSupertype` | the status feature or the fallback cause `MissingFromLibrary`, `MissingDependency` or `VersionMismatch`; the text form prints it after the kind name |
| `feature_line` | string, only when a status feature covers the finding | the status and action line printed in text; absent for fallback causes and other findings |
| `gap` | string, for a covered feature or `MissingFromLibrary` | `intentional` when a decision leaves it out, `planned` when an issue tracks implementation, or `undecided` when neither settles it. A covered undecided gap can have a tracking issue; its `feature_line` says `See #…`. The `MissingFromLibrary` fallback has `undecided` without a `feature_line` |
| `message` | string | a human-readable diagnostic for the kind. Text output may use shorter wording and Java type names; tools match on `kind`, not on this |
| `location.class` | string | the class, as a JVM internal name (`com/example/App`) |
| `location.method_name` | string | the method, or `""` for a finding about a class, such as a reserved package, or for a step inside the library that has no name |
| `location.method_descriptor` | string | the method's descriptor, or `""` when `method_name` is. Both keys are always present |
| `location.bytecode_offset` | integer or `null` | the instruction's byte offset in the method's code |
| `location.line` | integer or `null` | the source line, when the class file has a line number table |

A location gives the names a report prints. Counts go by the method itself, so a class's `methods` can hold two entries with the same name and descriptor, such as a library method and the variant the compiler calls in its place.

The kinds and their fields are those of `FindingKind` in `crates/brolga-frontend/src/finding.rs`. A test there serializes one finding of every kind and fails when a kind is added without one.

A check's `ranked_gaps` entries also have `category`, `kind` and the same optional `cause`, `feature_line` and `gap` fields. Their counts are unchanged.

The `performance` and `exceptions` sections of a check report have their own finding shapes, which this page does not cover. The names in the `performance` section follow the optimizer, so they may change in any 0.x release. `schema_version` changes when they do.

## Example

`brolgac -cp classes --main=App -o app --format=json` on a program that calls a `native` method:

```json
{
  "schema_version": 7,
  "outcome": "refused",
  "findings": [
    {
      "category": "Unsupported",
      "kind": {
        "type": "NativeMethod",
        "owner": "App",
        "name": "m",
        "descriptor": "()I"
      },
      "feature_line": "JNI (native methods): left out on purpose. Use a Java implementation, or java.lang.foreign for native code.",
      "gap": "intentional",
      "message": "no implementation for native method App.m()I; JNI is not supported",
      "location": {
        "class": "App",
        "method_name": "main",
        "method_descriptor": "([Ljava/lang/String;)V",
        "bytecode_offset": 19,
        "line": 62
      }
    }
  ]
}
```

The exit status is 3. The text form prints `error[NativeMethod]: App.main, line 62: no implementation for native method App.m(); JNI is not supported`, the feature line, then `More: brolgac --explain NativeMethod`.
