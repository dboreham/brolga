# FinalizerNeverRuns

A class the program can create declares or inherits a nonempty finalizer. Its finalizer will never run in the compiled program.

Move cleanup to an explicit `close()` operation. Use `try`-with-resources for an owned resource.

Finalization is not supported. `java.lang.ref.Cleaner` is the replacement when cleanup after reachability is needed.

For example, `new Child()` produces this warning when `Child` inherits an overridden, nonempty `finalize()` from `Parent`.
