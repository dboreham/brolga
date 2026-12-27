# UnprovenAccess

A class uses a class or member that it may not access, or this build cannot show that it may.

This takes classes that were compiled at different times. `javac` refuses such a use in what it compiles together, so a library or a class was changed after the class that uses it was compiled: something lost `public`, became `protected` or private, or moved. Recompile the two together.

The JVM throws `IllegalAccessError` when such a use runs. A few cases throw something else: `VerifyError` for a `protected` member used on an object of a superclass, and `BootstrapMethodError` for a method reference to one. The build refuses each such use in a method that the program reaches, and no use in a method that it does not reach. The finding is also reported when a class cannot access its own superclass or superinterface, which the JVM then cannot load.

A method is refused as a whole, so a few uses are findings although the JVM would never get as far as checking them:

- a cast or an `instanceof` of a value that is always `null`;
- a `catch` of a hidden class that nothing is thrown to.

A `protected` member used on an object of a superclass is also a finding where only the JVM's verifier could tell that the object is of the using class, such as a local variable declared as the superclass and holding the subclass.

Reflection and method handle lookups are not findings. They throw `IllegalAccessException` when they run, as on the JVM.

For example, a changed member in `Nest$Open` can produce this finding when the supplied class also loses public access.
