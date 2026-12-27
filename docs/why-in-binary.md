# Why is this in my binary

Two build options explain what reachability put in a binary. Both leave the binary unchanged: it is byte for byte the binary the same build writes without them. (`why.rs`; [reachability.md](reachability.md) describes the analysis.)

## `--why=<class|package>`

```
brolgac -cp classes --main app.Main -o app --why=app.Report
```

It prints a chain to the class from the entry point, or from a runtime root (something the runtime uses in every program), one step a line: how the step was reached, what it reached, and the instruction it was reached from, with its method, bytecode offset and source line.

```
why app.Report: reached
  main              app/Main.main([Ljava/lang/String;)V
  call              app/Helper.go()Ljava/lang/String;  from app/Main.main([Ljava/lang/String;)V (pc=9, line 4)
  new               app/Report instantiated  from app/Helper.go()Ljava/lang/String; (pc=0, line 4)
```

- A class is named with dots or slashes. A nested class can be named with dots throughout (`app.Main.Outer.Inner` for `app.Main$Outer$Inner`) when no class or package has that name.
- A package name reaches the nearest class of the package or of its subpackages, and the first line counts the others reached.
- A class the program has but nothing reaches is `not reached`: none of its code is in the binary, though its name may be, when a reached method names it as a type, an array element or a class literal. A name the program has no class or package for is `not in the program`.
- The chain is the shortest in printed steps, from `main` or from a runtime root, where each dispatch follows the cause described below; a chain that followed the other cause could be shorter. Where a static call or a `new` both initializes a class and calls or instantiates it, the step names the call or the `new`.
- The chain is one reason, not the only one: take out the instruction on a `from` line, and that path to the class is gone. Another path may remain, such as a second call or a second `new` of the same class, and `--why` then prints it. To take the class out, every call, or every `new`, that leads to it has to go.
- The runtime brings some classes into every program, such as the exceptions it raises itself, and no change to the program takes those out. Such an exception answers with one `runtime root` line. Another class the runtime brings in may still answer with a shorter chain from `main`.
- `--check --main` takes the option too, and prints the same chain after the check report. `--throws` and `--throws-all` print only their own report, so `--why` with them is a usage error.

### Dispatch

A method a virtual or interface call reaches needs two things: the call, and the instantiation of a class whose method it is. Both are needed, so the chain may follow either. It follows:

1. the one that a chain from `main` reaches, when only one is;
2. the instantiation, when a chain from `main` reaches both or neither. A call is shared by every class it could reach, and the instantiation is the class's own.

It names the other on the next line, with its location:

```
  new               app/Money instantiated  from app/Main.step2()Ljava/lang/Object; (pc=0, line 11)
  virtual target    app/Money.describe()V
                    called: app/Base.describe()V  from app/Main.main([Ljava/lang/String;)V (pc=9, line 6)
```

`called:` names the call when the chain came through the `new`, and `instance:` names the `new` when it came through the call. Each line names one call or one `new`; another call to the same method, or another `new` of the same class, serves as well. The method leaves the binary only when every such call, or every such `new`, is gone. The same holds for what the runtime calls back from a method that dispatch reaches; a call the runtime makes reads `by runtime callback` where a location would be.

A step can need more than one thing beside the chain: its `called:` or `instance:` line comes first, then any `once reached:` line (below).

### Generated code

The compiler generates classes for service providers, resource bundles and lambdas. A chain makes no step of their code and names them by what they stand for:

- A `ServiceLoader.load` call reaches `the providers of service <name>`, and the step to each provider says which files list it: `(listed in <folder or jar>/META-INF/services/<name>)`. Every generated provider and bundle class is created through one shared call, so the step has no `called:` line; the chain runs through the `load` that lists the provider.
- A `getBundle` call with a constant name reaches `the bundles named <name>`, and the step to each bundle class says `(a class of bundle <name>)`.
- A lambda or a method reference is a step to the method it calls, from where it is written, marked `(a lambda)` or `(a method reference)`:

  ```
    call              app/Main.work()V  from app/Main.main([Ljava/lang/String;)V (pc=113, line 28)  (a method reference)
                      called: java/lang/Runnable.run()V  from app/Main.main([Ljava/lang/String;)V (pc=108, line 27)
  ```

- Asked for by its own name, such as `--why='app.Main$$Lambda$1'`, a generated class ends the chain with its name and what it stands for: `(a method reference calling app/Main.work()V)`.

### Facts about the program

Some library code branches on facts about the whole program, such as whether it starts threads, and pruning keeps only the arm the facts choose (`program_facts.rs`).

- A step in code that runs only once a fact holds names, on a line of its own, the method whose reaching made it hold: `once reached: java/lang/Thread.setDefaultUncaughtExceptionHandler(…)`. When that code is the call beside a dispatch, the line follows the `called:` line. When a dispatch is what reached the method, the line names no location and ends `by virtual target` or `by interface target`.
- A chain avoids an arm that pruning removes. When only such code reaches the class, the chain runs through it and marks the step `(code that pruning removes)`: the class is in the analysis, and its code is likely not in the binary.

Step kinds:

| Kind | Reached by |
| --- | --- |
| `main` | the entry class's `main` |
| `runtime root` | something the runtime uses in every program |
| `call` | a static, special or private call |
| `new` | a `new` |
| `static field` | a static field access |
| `initializes` | a class initialization the instruction triggers |
| `enum label` | a `switch` on an enum, which needs the enum's labels |
| `service provider` | a `ServiceLoader` call, which reaches the providers the class path lists |
| `class initializer` | a class's initialization, which runs its `<clinit>` and initializes its superclass |
| `virtual target`, `interface target` | dispatch from a call to a method of an instantiated class |
| `runtime callback` | a Java method the runtime calls back from a runtime function |
| `registration` | a runner the compiler links when its registration is reached, such as shutdown hooks |

Reachability records no step for a field's type: a class that only a field's type names is not reached.

## `--size-drivers`, `--size-drivers=<n>`

It lists the `n` references (default 10) in the program's own classes that alone bring in the most generated code. Removing a reference takes at least the bytes shown out of the binary, about that many, because with it gone the optimizer may treat the rest of the program differently. The header's two totals, all Java methods' bytes and the binary's `.text`, show how large the rest is.

```
size drivers: Java methods 3110133 bytes, .text 4298994 bytes; each at least
    1.   2617266 bytes   1605 methods  app/App.pick([Ljava/lang/String;)Lapp/App$Shape;  at app/App.main([Ljava/lang/String;)V (pc=4, line 10)
```

- A reference's bytes are those of the methods every path to which goes through it: the methods it dominates in the graph reachability followed, with each method's compiled size.
- Only methods the binary holds count. A method every caller inlined is left out of the binary, and it is in neither a reference's bytes nor the header's total. To learn which, the link reads a copy of the object file whose functions' sections are named for them; the binary it writes is the same.
- A method that dispatch reaches needs both its call and its class's instantiation. The ranking takes the larger of two counts, one where only the call leads to it and one where only the instantiation does. Each is a lower bound.
- The lines can nest: a reference that dominates another counts the other's bytes too, so the second line of the list may be part of the first.
- Ties are broken by the reference's location, then by what it reaches. A call of a method that is inlined everywhere can tie with a reference inside that method.
- It needs a build, so `--check` with it is a usage error.
- A line is one reference, never one method: references that show the same name stay separate lines, since each is a place to change.

`--why` and `--size-drivers` name a method as the source calls it, such as `java/lang/String.<init>` for `new String(...)`. A step inside the library with no such name is left out of a chain, or shown as its class alone.

## JSON

With `--format=json`, the build report (or, for `--why`, the check report) carries `why` and `size_drivers`. See [findings-json.md](findings-json.md) for the rest of the report.

`why`:

| Field | Type | Meaning |
| --- | --- | --- |
| `status` | string | `reached`, `not_reached` or `not_in_program` |
| `target` | string | the class or package, with `/` |
| `chain` | array, when reached | the steps, below |
| `other_classes` | integer, when reached | the other reached classes of the package and its subpackages |

Each step of `chain`:

| Field | Type | Meaning |
| --- | --- | --- |
| `kind` | string | the step kinds above, in snake case |
| `to` | string | what it reached |
| `location` | finding location, when an instruction reached it | the instruction |
| `via` | string, when generated code reached it | what that code stands for, such as `listed in <file>` |
| `pruned` | `true`, when so | the instruction is in code that pruning removes |
| `needs` | array, when the step needs more than its chain | each: `cause` (`call`, `instance` or `fact`), `kind`, `to`, and `location` and `via` as for a step. The dispatch cause the chain does not follow comes first, then any fact |

`size_drivers`:

| Field | Type | Meaning |
| --- | --- | --- |
| `method_bytes` | integer | the compiled bytes of all Java methods the binary holds |
| `text_bytes` | integer | the binary's `.text` |
| `references` | array | each: `location`, `callee`, `bytes` (at least what removing it saves), `methods` (how many) |
