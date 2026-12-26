# MethodLookupReference

The program makes a method reference to `MethodHandles.lookup`, `Lookup.findStatic` or `Lookup.findVirtual`. The compiler answers each of these where it is called, so a reference has nothing to run.

Call the method in a lambda instead, naming the class there, such as `name -> lookup.findStatic(Handlers.class, name, type)`.

For example, `Finder find = lookup::findStatic;` reports this finding.
