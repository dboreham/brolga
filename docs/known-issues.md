# Known issues

What to watch for in brolgac 0.2.0, and what to do instead. [Differences from the JDK](jdk-differences.md) lists the parts of Java that are left out.

## Not working yet, or wrong

- US dollars are the only currency. `Currency.getInstance` throws `UnsupportedOperationException` for every other code, including EUR, except `XXX`, which stands for no currency. Print other amounts as a plain number beside the code (#503). For a locale without data, a currency's symbol and display name are its code.
- If you replace a library without rebuilding its callers, old code can still call a method made private or write a static field made final. Compile the program and its libraries against matching versions (#113).
- A `NullPointerException` from inside the class library, such as `"a".compareTo(null)`, has no message. Check the argument first if you need one. Another live thread's stack can be empty; use thread names and the deadlock report to investigate waits (#457).
- Dropping an `InheritableThreadLocal` can keep its value alive until every thread holding it ends. Reuse the key or call `remove()` on each such thread before dropping it (#348).
- Long loops and regular expressions can delay signals and shutdown hooks. Break up the work and bound the input. Keep hook output off pipes that can fill (#120, #163).
- Use class files that pass JVM verification. Invalid bytecode can crash the compiler or give a wrong result (#166).
- `Math.random()` and `StrictMath.random()` share a generator. Constructing an unseeded `Random` advances it to obtain a seed. Use separate explicitly seeded instances for repeatable sequences (#232).
- Choosing a logging format conditionally can include unnecessary time-zone data or leave required data out. If it is missing, the logger warns on standard error and uses the default format. Set the format key directly and avoid zone conversions if you need predictable output (#265).
- `new Random().ints().count()` and the other unlimited streams of `Random` never finish counting. Give the stream a size (#676).
- On aarch64 Linux, a `byte`, `short`, `char` or `boolean` argument reaches a C function with undefined upper bits, which some C compilers rely on. Describe the parameter as `JAVA_INT` in the `FunctionDescriptor`, which passes all 32 bits (#680).
- A callback from C needs x86-64 Linux. While C runs it, no other Java thread can, and a wait that only another thread could end stops the program with a report. Don't call back from a signal handler that interrupted `malloc` or `free` (#379).
- `MessageFormat` accepts the format types `list` and `dtf_date`, `dtf_time`, `dtf_datetime` and the names of the `DateTimeFormatter` constants, such as `ISO_LOCAL_DATE`, in a pattern only on a JVM. Here they throw. Format the value first and pass the text (#787).
- `MessageFormat` prints the style's name before the number for `{0,number,compact_short}` and `{0,number,compact_long}`, such as `compact_short1234567` instead of `1M`. Shorten the number first and pass the text (#841).
- For locale tags with extensions, such as `en-US-u-rg-auzzzz`, `NumberFormat` can print another text for NaN or another exponent letter than OpenJDK. Set them with `DecimalFormatSymbols` if they matter (#540).
- Changing a `Properties` object while you walk it throws `ConcurrentModificationException`, where OpenJDK goes on. Walk a copy of the keys. Eight smaller differences are listed with it (#788), and more in #647.
- `Stream.toArray` throws when its generator returns an array of another length than asked for, also after a `filter`, where OpenJDK accepts a longer one. Return an array of the length that is passed in (#791).
- A date pattern that puts a week letter (`w`, `W`, `e`, `c`, `Y`) directly beside another number, such as `YYYYww`, doesn't parse text like `202405`. Put a separator in the pattern and the text (#789).
- `SimpleDateFormat.format` leaves the indexes of a used `FieldPosition` as they were when the text doesn't have that field. Use a new `FieldPosition` for each call (#808).
- `Collections.unmodifiableMap` around a map class of your own can pass a writable entry to the `equals` of the object you ask `entrySet().contains` about. Don't call `setValue` in an `equals` method (#790).
- `OffsetDateTime.parse` throws when the formatter's zone is an offset: with `withZone(ZoneOffset.UTC)`, or with the letters `VV`, `z` or `v` and a text such as `+05:30`. Use `XXX` for the offset, or parse a `ZonedDateTime` and call `toOffsetDateTime()` (#825).
- A date pattern with a single `e`, `c` or `W` accepts two digits, and the pattern `O:` can't read what it printed. Check the text's form first if it comes from outside (#824).
- The date conversions of `String.format`, such as `%tF`, throw. For a `LocalDate` the message blames the argument. Use `DateTimeFormatter` (#813).
- `values()` and `entrySet()` of a `TreeMap` are also `SequencedCollection`s here. Test for `SortedMap` before you hand the views to code that asks with `instanceof` (#820).
- On macOS, `File.list`, `listFiles`, `getCanonicalPath` and `getCanonicalFile` keep an accent that is stored as a separate character, where OpenJDK gives `é`. Ask `Files.exists` for a name instead of searching the list for it (#833). A `glob:` pattern with an `é` doesn't match such a stored name either (#836).
- On macOS, a move that fails because an ExFAT volume is full can leave a partial copy at the target. The source stays whole. Remove the copy yourself (#840).
- Log records in a `StreamHandler` are lost when the program ends without `flush()` or `close()` on the handler (#827).
- `Properties.load` reads `\b` as a backspace, where OpenJDK reads the letter `b`. Write a backslash in a value as `\\`, as the format asks for anyway (#838).
- A map from `Collections.checkedMap` lets a value or key of the wrong type through in one call that OpenJDK refuses. Which call isn't known yet. The methods that add or replace entries refuse them (#839).
- `LinkedList.addAll` with the list itself throws. Add a copy (#816).
- A class resource can still be read after its stream was closed (#819). Six smaller differences are listed in #828.
- Class files below a class path folder are all read, wherever they are. A copy such as `backup/Main.class` stops the build with `DuplicateClass`. Keep copies out of the folder (#818).
- A program that drops many objects of one size and then makes many of another can need more memory than on OpenJDK. Set a larger heap limit (#812).
- If you override `LogRecord.getSourceClassName()`, return a stable value. A getter that changes on each call can put a different source in the log than on OpenJDK.

## Behaves differently from OpenJDK

- Threads take turns on one operating-system thread. Parallel streams run sequentially. A loop waiting for a flag can prevent the setter from running; call `Thread.onSpinWait()` or use a latch (#164). A blocking file or pipe call can stall all threads; use a queue between threads (#163). A read or write on a socket stops only its own thread.
- A class-path resource whose name is computed at run time may be absent. Check build warnings and use `--resources=all` for ordinary resources; hidden resources still need an explicit reference.
- The executable passes every argument to `main`. Set a heap limit with `--max-heap` when building or `BROLGA_MAX_HEAP` when running. Without one, `Runtime.maxMemory()` reports physical memory. A container's memory limit isn't read either, so set a heap limit well below it, or the system can kill the program without a message (#814).
- Collection order, object hashes, thread IDs, private class names and inferred log sources can differ. Sort output if order matters. Some `Math` results differ in their last digits. File-type detection depends on the host and can return null for a type OpenJDK recognises.
- Most formatting data is for English and the root locale. Missing names or patterns can throw at run time. Use ISO dates and numeric offsets. Format dates separately before passing them to `String.format` or a log message. `en-US-u-rg-gbzzzz` cannot select British formatting here; use `en-GB` (#450).
- For Thai Buddhist and Minguo dates, `WeekFields.ISO.weekOfWeekBasedYear()` can give week 1 instead of 53. Convert to `LocalDate` before asking for the ISO week. Thai Buddhist parsing can reject dates outside ISO ranges. Selecting a calendar with a tag such as `th-TH-u-ca-buddhist` can throw; choose the chronology explicitly or use a JVM (#36, decision 0059).

The [complete feature table](https://github.com/brolgac/brolga/releases/download/v0.2.0/status.html) also records allowed differences in empty-object identity, blocker objects, concurrent stream modification, NaN bits, calendar text and hashes, Greek sigma case mapping and time-zone rules after 2100.
