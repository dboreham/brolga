# 0229: Generic signatures of classes are read from a table the compiler builds

- Status: adopted
- Date: 2026-12-25
- Issue: #718

## Decision

`Class.getGenericSuperclass`, `getGenericInterfaces` and `getTypeParameters` are supported for every class. A program that reaches one of them carries, for each class, its signature's types or the exception the JVM throws for them. A program that reaches none carries no table. `TypeVariable.getGenericDeclaration` is not planned; the replacement is to start from the class whose `getTypeParameters` lists the variable.

## Context

Type references (Avaje Inject, Jackson, Gson) read their own superclass argument. The class asked is not known at build time in general. Under decision 0154's test, part 1 fails: the calls hide no call, field write or construction.

## Evidence

Release builds. A program that asks pays about 200 KB once, then 51 B a class for the table, plus a class record (about 270 B) for each class that only signatures name. Asking adds about 45 ms of compile time, with no measured per-class cost up to 500 classes. A program that does not ask keeps its section sizes, except 40 B where it uses `Class` as a `Type`. A prototype with a pointer per reference cost about 318 B a class; generated construction code cost about 1,480 B.

## Consequences

The cost grows with the program, which principle 15 would otherwise refuse. The owner accepted it (2026-12-25) because it is data only and costs no optimization. Generic types of members stay out with 0154. A library that calls `getGenericDeclaration` does not build. Library supertypes show in answers, so their differences are listed on the status page. Type arguments and member suffixes are read at most 100 deep, so that the compiler's walks fit a 2 MiB stack. An interface's `getGenericSuperclass` is null as documented, also where OpenJDK throws for its signature. A type variable's hash code isn't the JVM's, because its documentation gives no formula. Some damaged class files that the JVM refuses build, and `InnerClasses` entries are not checked against the outer class's.

## What would reopen it

A program where the table is a material share of the binary: then a bound declared in the project file, or entries for constant classes only. A library that needs `getGenericDeclaration`.
