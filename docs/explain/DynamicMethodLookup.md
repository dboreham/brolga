# DynamicMethodLookup

The compiler could not tell which class this `Lookup.findStatic` or `findVirtual` call looks in, so it cannot decide which methods to include.

Pass a class literal, such as `lookup.findStatic(Handlers.class, name, type)`. The name and the type may be computed while the program runs.

The class may also be a parameter of a private or static method that makes the lookup, when every call of that method passes a class literal and no method handle or method reference can call it.

For example, a lookup on `target.getClass()` reports this finding.
