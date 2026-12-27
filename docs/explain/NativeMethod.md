# NativeMethod

This compiler cannot call a program’s JNI `native` method.

Write the method in Java when the work is expressible there. For native calls, `java.lang.foreign` calls C functions that take and return numbers and pointers. Variadic functions and structs or unions passed by value are not supported. Or run on a JVM with the native library.

https://github.com/brolgac/brolga/blob/main/docs/decisions/0092-jni-is-not-planned-and-new-jdk-mechanisms-win.md
