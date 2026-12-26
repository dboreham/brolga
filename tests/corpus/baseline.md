# Corpus Check Baseline

`brolgac --check` over every manifest unit, against the stdlib (jstdlib and classlib). Classes and methods count program classes only.

## Sources

| Source | Tier | Commit | Java files | Units checked | Classes clean | Methods clean | Findings | Distinct gaps | Missing JDK classes | Missing third-party classes |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| avian | easy | 0871979b298a | 12 | 1 / 1 | 25 / 27 | 136 / 138 | 4 | 2 | 1 | 0 |
| benchmarksgame | easy | ec9e74819382 | 7 | 7 / 7 | 16 / 16 | 64 / 64 | 0 | 0 | 0 | 0 |
| are-we-fast-yet | medium | 23a67e76d396 | 79 | 1 / 1 | 92 / 92 | 594 / 594 | 0 | 0 | 0 | 0 |
| j2cl-integration | medium | 6f07f2f11460 | 208 | 1 / 1 | 670 / 671 | 2204 / 2205 | 7 | 7 | 1 | 0 |
| commonmark-java | hard | e3ed39956f03 | 134 | 1 / 1 | 172 / 172 | 904 / 904 | 0 | 0 | 0 | 0 |
| minimal-json | hard | c091e6985620 | 15 | 1 / 1 | 21 / 22 | 289 / 290 | 1 | 1 | 1 | 0 |
| exp4j | hard | 4657309f9cd9 | 19 | 1 / 1 | 58 / 58 | 174 / 174 | 0 | 0 | 0 | 0 |
| snakeyaml-engine | hard | a3c49d95687c | 137 | 1 / 1 | 226 / 226 | 1069 / 1069 | 0 | 0 | 0 | 0 |
| commons-cli | hard | d74613321325 | 36 | 1 / 1 | 43 / 47 | 587 / 593 | 10 | 6 | 3 | 0 |
| jbock | hard | 1ccf59c277d4 | 36 | 1 / 1 | 49 / 49 | 307 / 307 | 0 | 0 | 0 | 0 |
| gson | hard | fcd416909db2 | 85 | 1 / 1 | 164 / 208 | 1100 / 1217 | 353 | 90 | 20 | 0 |
| teavm-classlib | candidate | 96bc6bd76fb9 | 1079 | 1 / 1 | 1332 / 1537 | 11903 / 13129 | 3215 | 807 | 11 | 136 |

## Failures

None.

## Merged Ranked Gaps (Corpus Programs, Top 40)

Across avian, benchmarksgame, are-we-fast-yet, j2cl-integration, commonmark-java, minimal-json, exp4j, snakeyaml-engine, commons-cli, jbock, gson. Ranked by program classes, then sources, methods and occurrences. 99 distinct gaps in all.

| # | Gap | Sources | Classes | Methods | Occurrences |
| --- | --- | --- | --- | --- | --- |
| 1 | `virtual java/lang/reflect/Field.getName()Ljava/lang/String; (missing class)` | 1 | 11 | 11 | 11 |
| 2 | `virtual java/lang/reflect/Method.invoke(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object; (missing class)` | 2 | 9 | 11 | 13 |
| 3 | `class java/net/URL` | 2 | 5 | 7 | 8 |
| 4 | `static java/lang/Class.forName(Ljava/lang/String;)Ljava/lang/Class;` | 2 | 5 | 5 | 5 |
| 5 | `virtual java/lang/Class.getMethod(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;` | 2 | 4 | 5 | 8 |
| 6 | `virtual java/lang/reflect/Constructor.newInstance([Ljava/lang/Object;)Ljava/lang/Object; (missing class)` | 2 | 4 | 4 | 4 |
| 7 | `class java/lang/reflect/ParameterizedType` | 1 | 4 | 15 | 33 |
| 8 | `class java/lang/reflect/Type` | 1 | 4 | 12 | 15 |
| 9 | `class java/lang/reflect/GenericArrayType` | 1 | 4 | 10 | 22 |
| 10 | `class java/lang/reflect/WildcardType` | 1 | 4 | 10 | 22 |
| 11 | `virtual java/lang/reflect/Field.getAnnotation(Ljava/lang/Class;)Ljava/lang/annotation/Annotation; (missing class)` | 1 | 4 | 7 | 8 |
| 12 | `interface java/lang/reflect/Type.hashCode()I (missing class)` | 1 | 4 | 5 | 6 |
| 13 | `class java/sql/Date` | 1 | 4 | 5 | 5 |
| 14 | `class java/sql/Timestamp` | 1 | 4 | 5 | 5 |
| 15 | `static java/lang/reflect/Array.newInstance(Ljava/lang/Class;I)Ljava/lang/Object; (missing class)` | 2 | 3 | 3 | 4 |
| 16 | `interface java/lang/reflect/ParameterizedType.getActualTypeArguments()[Ljava/lang/reflect/Type; (missing class)` | 1 | 3 | 12 | 14 |
| 17 | `interface java/lang/reflect/WildcardType.getUpperBounds()[Ljava/lang/reflect/Type; (missing class)` | 1 | 3 | 8 | 9 |
| 18 | `class java/lang/reflect/TypeVariable` | 1 | 3 | 7 | 14 |
| 19 | `static java/lang/reflect/Modifier.isStatic(I)Z (missing class)` | 1 | 3 | 5 | 5 |
| 20 | `virtual java/lang/Class.getGenericSuperclass()Ljava/lang/reflect/Type;` | 1 | 3 | 4 | 5 |
| 21 | `virtual java/lang/reflect/Field.getModifiers()I (missing class)` | 1 | 3 | 4 | 4 |
| 22 | `class java/lang/reflect/Field` | 1 | 3 | 3 | 4 |
| 23 | `virtual java/lang/reflect/InvocationTargetException.getCause()Ljava/lang/Throwable; (missing class)` | 1 | 3 | 3 | 3 |
| 24 | `virtual java/lang/reflect/Field.get(Ljava/lang/Object;)Ljava/lang/Object; (missing class)` | 1 | 3 | 3 | 3 |
| 25 | `virtual java/lang/Class.getDeclaredConstructor([Ljava/lang/Class;)Ljava/lang/reflect/Constructor;` | 1 | 3 | 3 | 3 |
| 26 | `class java/lang/reflect/InvocationTargetException` | 1 | 3 | 3 | 3 |
| 27 | `special java/net/URL.<init>(Ljava/lang/String;)V (missing class)` | 2 | 2 | 2 | 2 |
| 28 | `interface java/lang/reflect/GenericArrayType.getGenericComponentType()Ljava/lang/reflect/Type; (missing class)` | 1 | 2 | 7 | 9 |
| 29 | `interface java/lang/reflect/ParameterizedType.getRawType()Ljava/lang/reflect/Type; (missing class)` | 1 | 2 | 6 | 8 |
| 30 | `interface java/lang/reflect/WildcardType.getLowerBounds()[Ljava/lang/reflect/Type; (missing class)` | 1 | 2 | 5 | 6 |
| 31 | `interface java/lang/reflect/TypeVariable.getName()Ljava/lang/String; (missing class)` | 1 | 2 | 4 | 6 |
| 32 | `interface java/lang/reflect/Type.equals(Ljava/lang/Object;)Z (missing class)` | 1 | 2 | 4 | 6 |
| 33 | `interface java/lang/reflect/ParameterizedType.getOwnerType()Ljava/lang/reflect/Type; (missing class)` | 1 | 2 | 4 | 5 |
| 34 | `interface java/lang/reflect/TypeVariable.getGenericDeclaration()Ljava/lang/reflect/GenericDeclaration; (missing class)` | 1 | 2 | 3 | 4 |
| 35 | `virtual java/lang/Class.getTypeParameters()[Ljava/lang/reflect/TypeVariable;` | 1 | 2 | 3 | 3 |
| 36 | `class java/sql/Time` | 1 | 2 | 3 | 3 |
| 37 | `virtual java/lang/Class.getDeclaredMethod(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;` | 1 | 2 | 2 | 4 |
| 38 | `virtual java/lang/Class.getGenericInterfaces()[Ljava/lang/reflect/Type;` | 1 | 2 | 2 | 3 |
| 39 | `virtual java/lang/Class.getAnnotation(Ljava/lang/Class;)Ljava/lang/annotation/Annotation;` | 1 | 2 | 2 | 3 |
| 40 | `interface java/lang/reflect/Type.toString()Ljava/lang/String; (missing class)` | 1 | 2 | 2 | 2 |

## Merged Missing JDK Classes (Corpus Programs, Top 40)

21 classes in all.

| # | Class | Sources | Classes | Methods |
| --- | --- | --- | --- | --- |
| 1 | `java/lang/reflect/Field` | 1 | 16 | 31 |
| 2 | `java/lang/reflect/Method` | 2 | 11 | 14 |
| 3 | `java/lang/reflect/Constructor` | 2 | 5 | 10 |
| 4 | `java/net/URL` | 2 | 5 | 8 |
| 5 | `java/lang/reflect/Type` | 1 | 5 | 22 |
| 6 | `java/lang/reflect/ParameterizedType` | 1 | 4 | 16 |
| 7 | `java/lang/reflect/GenericArrayType` | 1 | 4 | 10 |
| 8 | `java/lang/reflect/WildcardType` | 1 | 4 | 10 |
| 9 | `java/lang/reflect/Modifier` | 1 | 4 | 7 |
| 10 | `java/sql/Date` | 1 | 4 | 5 |
| 11 | `java/sql/Timestamp` | 1 | 4 | 5 |
| 12 | `java/lang/reflect/Array` | 2 | 3 | 4 |
| 13 | `java/lang/reflect/TypeVariable` | 1 | 3 | 9 |
| 14 | `java/lang/reflect/AccessibleObject` | 1 | 3 | 3 |
| 15 | `java/lang/reflect/InvocationTargetException` | 1 | 3 | 3 |
| 16 | `java/io/ObjectInputStream` | 2 | 2 | 2 |
| 17 | `java/sql/Time` | 1 | 2 | 3 |
| 18 | `java/io/ObjectStreamClass` | 1 | 1 | 1 |
| 19 | `java/lang/invoke/SerializedLambda` | 1 | 1 | 1 |
| 20 | `java/lang/reflect/Member` | 1 | 1 | 1 |
| 21 | `java/net/MalformedURLException` | 1 | 1 | 1 |

## Compiler Gaps (Corpus Programs)

Instructions, bootstraps, constants and handle kinds. Every distinct one is listed.

None.

## Members Not Found on Input Classes (Corpus Programs)

Members called or read on a class that is in the input, outside the JDK, and not found there, so the compiler does not resolve the member the way the JVM does (through superclasses, superinterfaces, or `Object`). Every distinct one is listed.

None.

## Per Source

### avian

| # | Gap | Classes | Methods | Occurrences |
| --- | --- | --- | --- | --- |
| 1 | `virtual java/lang/reflect/Method.invoke(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object; (missing class)` | 2 | 2 | 2 |
| 2 | `virtual java/lang/Class.getMethod(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;` | 2 | 2 | 2 |

### benchmarksgame

No gaps.

### are-we-fast-yet

No gaps.

### j2cl-integration

| # | Gap | Classes | Methods | Occurrences |
| --- | --- | --- | --- | --- |
| 1 | `virtual java/lang/invoke/SerializedLambda.getImplMethodKind()I (missing class)` | 1 | 1 | 1 |
| 2 | `virtual java/lang/invoke/SerializedLambda.getFunctionalInterfaceClass()Ljava/lang/String; (missing class)` | 1 | 1 | 1 |
| 3 | `virtual java/lang/invoke/SerializedLambda.getFunctionalInterfaceMethodName()Ljava/lang/String; (missing class)` | 1 | 1 | 1 |
| 4 | `virtual java/lang/invoke/SerializedLambda.getFunctionalInterfaceMethodSignature()Ljava/lang/String; (missing class)` | 1 | 1 | 1 |
| 5 | `virtual java/lang/invoke/SerializedLambda.getImplClass()Ljava/lang/String; (missing class)` | 1 | 1 | 1 |
| 6 | `virtual java/lang/invoke/SerializedLambda.getImplMethodName()Ljava/lang/String; (missing class)` | 1 | 1 | 1 |
| 7 | `virtual java/lang/invoke/SerializedLambda.getImplMethodSignature()Ljava/lang/String; (missing class)` | 1 | 1 | 1 |

### commonmark-java

No gaps.

### minimal-json

| # | Gap | Classes | Methods | Occurrences |
| --- | --- | --- | --- | --- |
| 1 | `virtual java/io/ObjectInputStream.defaultReadObject()V (missing class)` | 1 | 1 | 1 |

### exp4j

No gaps.

### snakeyaml-engine

No gaps.

### commons-cli

| # | Gap | Classes | Methods | Occurrences |
| --- | --- | --- | --- | --- |
| 1 | `class java/net/URL` | 3 | 4 | 5 |
| 2 | `special java/net/URL.<init>(Ljava/lang/String;)V (missing class)` | 1 | 1 | 1 |
| 3 | `static java/lang/reflect/Array.newInstance(Ljava/lang/Class;I)Ljava/lang/Object; (missing class)` | 1 | 1 | 1 |
| 4 | `static java/lang/Class.forName(Ljava/lang/String;)Ljava/lang/Class;` | 1 | 1 | 1 |
| 5 | `virtual java/lang/Class.getConstructor([Ljava/lang/Class;)Ljava/lang/reflect/Constructor;` | 1 | 1 | 1 |
| 6 | `virtual java/lang/reflect/Constructor.newInstance([Ljava/lang/Object;)Ljava/lang/Object; (missing class)` | 1 | 1 | 1 |

### jbock

No gaps.

### gson

| # | Gap | Classes | Methods | Occurrences |
| --- | --- | --- | --- | --- |
| 1 | `virtual java/lang/reflect/Field.getName()Ljava/lang/String; (missing class)` | 11 | 11 | 11 |
| 2 | `virtual java/lang/reflect/Method.invoke(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object; (missing class)` | 7 | 9 | 11 |
| 3 | `class java/lang/reflect/ParameterizedType` | 4 | 15 | 33 |
| 4 | `class java/lang/reflect/Type` | 4 | 12 | 15 |
| 5 | `class java/lang/reflect/GenericArrayType` | 4 | 10 | 22 |
| 6 | `class java/lang/reflect/WildcardType` | 4 | 10 | 22 |
| 7 | `virtual java/lang/reflect/Field.getAnnotation(Ljava/lang/Class;)Ljava/lang/annotation/Annotation; (missing class)` | 4 | 7 | 8 |
| 8 | `interface java/lang/reflect/Type.hashCode()I (missing class)` | 4 | 5 | 6 |
| 9 | `class java/sql/Date` | 4 | 5 | 5 |
| 10 | `class java/sql/Timestamp` | 4 | 5 | 5 |

### teavm-classlib

| # | Gap | Classes | Methods | Occurrences |
| --- | --- | --- | --- | --- |
| 1 | `static org/teavm/classlib/PlatformDetector.isWebAssemblyGC()Z (missing class)` | 18 | 46 | 48 |
| 2 | `virtual org/teavm/interop/Address.add(I)Lorg/teavm/interop/Address; (missing class)` | 16 | 121 | 186 |
| 3 | `static org/teavm/classlib/PlatformDetector.isJavaScript()Z (missing class)` | 14 | 37 | 37 |
| 4 | `static org/teavm/classlib/PlatformDetector.isC()Z (missing class)` | 12 | 26 | 26 |
| 5 | `class org/teavm/jso/typedarrays/Int8Array` | 12 | 16 | 23 |
| 6 | `special org/teavm/jso/typedarrays/Int8Array.<init>(Lorg/teavm/jso/typedarrays/ArrayBuffer;II)V (missing class)` | 9 | 13 | 20 |
| 7 | `virtual org/teavm/interop/Address.toInt()I (missing class)` | 9 | 9 | 9 |
| 8 | `virtual org/teavm/runtime/reflect/ClassInfo.classObject()Ljava/lang/Class; (missing class)` | 8 | 29 | 32 |
| 9 | `special org/teavm/jso/typedarrays/DataView.<init>(Lorg/teavm/jso/typedarrays/ArrayBuffer;II)V (missing class)` | 8 | 14 | 14 |
| 10 | `class org/teavm/jso/typedarrays/DataView` | 8 | 14 | 14 |

## Library: teavm-classlib

Classes clean 1332 / 1537, methods clean 11903 / 13129, 3215 findings in 807 distinct gaps.

### Compiler Gaps

None.

### Members Not Found on Input Classes (Top 40)

Members called or read on a class that is in the input, outside the JDK, and not found there, so the compiler does not resolve the member the way the JVM does (through superclasses, superinterfaces, or `Object`). 0 distinct members in all.

None.

### Per Package

Coupling columns count the package's classes that reference each missing third-party package.

| Package | Classes clean | Methods clean | Findings | Compiler findings | Missing JDK classes | `com.jcraft.jzlib` | `org.joda.time` | `org.teavm.backend` | `org.teavm.classlib` | `org.teavm.common` | `org.teavm.dependency` | `org.teavm.extension` | `org.teavm.interop` | `org.teavm.jso` | `org.teavm.model` | `org.teavm.parsing` | `org.teavm.platform` | `org.teavm.runtime` | `org.teavm.vm` |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| impl | 12 / 35 | 51 / 172 | 152 | 0 | 0 |  |  | 6 |  |  | 4 | 1 |  |  | 10 |  | 3 |  | 1 |
| impl.console | 6 / 9 | 43 / 47 | 16 | 0 | 0 |  |  | 3 | 3 |  |  |  |  |  |  |  |  |  |  |
| impl.currency | 3 / 8 | 6 / 27 | 24 | 0 | 3 |  |  |  |  |  |  |  |  |  |  |  | 3 |  |  |
| impl.lambda | 0 / 2 | 0 / 12 | 44 | 0 | 0 |  |  |  |  |  | 1 |  |  |  | 1 |  |  |  |  |
| impl.nio | 0 / 1 | 1 / 2 | 1 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| impl.record | 0 / 2 | 0 / 13 | 34 | 0 | 0 |  |  |  |  |  | 1 |  |  |  | 2 |  |  |  |  |
| impl.reflection | 0 / 1 | 0 / 27 | 30 | 0 | 0 |  |  |  |  |  |  |  |  |  | 1 |  |  |  |  |
| impl.regex | 4 / 8 | 12 / 38 | 97 | 0 | 0 |  |  |  |  |  |  |  |  |  | 4 |  |  |  |  |
| impl.string | 0 / 4 | 0 / 37 | 37 | 0 | 0 |  |  | 2 |  |  |  |  |  |  | 2 |  |  |  |  |
| impl.text | 10 / 10 | 32 / 32 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| impl.tz | 19 / 26 | 168 / 189 | 72 | 0 | 0 |  | 2 | 1 |  |  |  |  |  |  | 1 |  | 3 |  |  |
| impl.unicode | 15 / 35 | 84 / 179 | 476 | 0 | 2 |  |  |  |  | 3 |  |  |  |  |  | 2 | 17 |  |  |
| java.awt | 3 / 3 | 12 / 12 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.io | 49 / 54 | 537 / 590 | 79 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  | 4 |  |
| java.lang | 86 / 120 | 1055 / 1320 | 574 | 0 | 3 |  |  | 8 | 7 |  | 4 |  | 4 | 4 |  |  | 4 | 8 |  |
| java.lang.annotation | 7 / 7 | 10 / 10 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.lang.invoke | 10 / 11 | 30 / 31 | 1 | 0 | 1 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.lang.ref | 4 / 7 | 20 / 34 | 15 | 0 | 0 |  |  |  |  |  |  |  |  | 1 |  |  |  | 2 |  |
| java.lang.reflect | 10 / 25 | 67 / 148 | 305 | 0 | 1 |  |  |  | 2 |  | 1 |  | 2 |  |  |  |  | 11 |  |
| java.math | 12 / 12 | 286 / 286 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.net | 14 / 14 | 190 / 190 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.net.impl | 2 / 3 | 18 / 22 | 18 | 0 | 0 |  |  |  |  |  |  |  | 1 | 1 |  |  |  |  |  |
| java.nio | 41 / 79 | 788 / 1085 | 883 | 0 | 0 |  |  | 2 | 15 |  |  |  | 23 | 31 |  |  |  | 3 |  |
| java.nio.channels | 8 / 8 | 3 / 3 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.nio.charset | 15 / 15 | 97 / 97 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.nio.charset.impl | 16 / 16 | 57 / 57 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.nio.file | 31 / 32 | 149 / 150 | 2 | 0 | 1 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.nio.file.attribute | 3 / 3 | 11 / 11 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.nio.file.impl | 3 / 8 | 61 / 86 | 67 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  | 5 |  |
| java.nio.file.spi | 1 / 1 | 8 / 8 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.security | 10 / 11 | 30 / 32 | 7 | 0 | 0 |  |  |  | 1 |  |  |  |  | 1 |  |  |  |  |  |
| java.text | 50 / 53 | 432 / 437 | 5 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  | 3 |  |  |
| java.util | 251 / 265 | 2634 / 2689 | 190 | 0 | 1 |  |  |  | 2 |  |  |  |  | 5 |  |  | 3 |  |  |
| java.util.concurrent | 29 / 32 | 237 / 250 | 14 | 0 | 1 |  |  |  |  |  |  |  |  |  |  |  |  | 2 |  |
| java.util.concurrent.atomic | 11 / 14 | 145 / 148 | 6 | 0 | 1 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.util.function | 43 / 43 | 75 / 75 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.util.jar | 13 / 13 | 100 / 100 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.util.logging | 3 / 5 | 67 / 69 | 20 | 0 | 0 |  |  |  | 1 |  |  |  |  | 1 |  |  |  |  |  |
| java.util.random | 1 / 1 | 31 / 31 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.util.regex | 176 / 176 | 906 / 906 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.util.stream | 19 / 19 | 169 / 169 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.util.stream.doubleimpl | 36 / 36 | 177 / 177 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.util.stream.impl | 44 / 44 | 216 / 216 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.util.stream.intimpl | 43 / 43 | 207 / 207 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.util.stream.longimpl | 38 / 38 | 185 / 185 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| java.util.zip | 18 / 22 | 152 / 179 | 46 | 0 | 0 | 4 |  |  |  |  |  |  |  |  |  |  |  |  |  |
| org.threeten.bp | 44 / 44 | 970 / 970 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| org.threeten.bp.chrono | 37 / 37 | 691 / 691 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| org.threeten.bp.format | 42 / 42 | 351 / 351 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| org.threeten.bp.temporal | 31 / 31 | 232 / 232 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |
| org.threeten.bp.zone | 9 / 9 | 100 / 100 | 0 | 0 | 0 |  |  |  |  |  |  |  |  |  |  |  |  |  |  |

### Ranked Gaps (Top 40)

| # | Gap | Classes | Methods | Occurrences |
| --- | --- | --- | --- | --- |
| 1 | `static org/teavm/classlib/PlatformDetector.isWebAssemblyGC()Z (missing class)` | 18 | 46 | 48 |
| 2 | `virtual org/teavm/interop/Address.add(I)Lorg/teavm/interop/Address; (missing class)` | 16 | 121 | 186 |
| 3 | `static org/teavm/classlib/PlatformDetector.isJavaScript()Z (missing class)` | 14 | 37 | 37 |
| 4 | `static org/teavm/classlib/PlatformDetector.isC()Z (missing class)` | 12 | 26 | 26 |
| 5 | `class org/teavm/jso/typedarrays/Int8Array` | 12 | 16 | 23 |
| 6 | `special org/teavm/jso/typedarrays/Int8Array.<init>(Lorg/teavm/jso/typedarrays/ArrayBuffer;II)V (missing class)` | 9 | 13 | 20 |
| 7 | `virtual org/teavm/interop/Address.toInt()I (missing class)` | 9 | 9 | 9 |
| 8 | `virtual org/teavm/runtime/reflect/ClassInfo.classObject()Ljava/lang/Class; (missing class)` | 8 | 29 | 32 |
| 9 | `special org/teavm/jso/typedarrays/DataView.<init>(Lorg/teavm/jso/typedarrays/ArrayBuffer;II)V (missing class)` | 8 | 14 | 14 |
| 10 | `class org/teavm/jso/typedarrays/DataView` | 8 | 14 | 14 |
| 11 | `virtual org/teavm/jso/typedarrays/Int8Array.set(Lorg/teavm/jso/typedarrays/ArrayBufferView;I)V (missing class)` | 7 | 10 | 11 |
| 12 | `native method org/teavm/classlib/java/nio/TJSBufferHelper$WasmGC.getLinearMemory()Lorg/teavm/jso/typedarrays/ArrayBuffer;` | 7 | 7 | 7 |
| 13 | `virtual org/teavm/jso/typedarrays/DataView.getByteOffset()I (missing class)` | 6 | 12 | 18 |
| 14 | `virtual org/teavm/jso/typedarrays/DataView.getBuffer()Lorg/teavm/jso/typedarrays/ArrayBuffer; (missing class)` | 6 | 12 | 18 |
| 15 | `interface org/teavm/runtime/fs/VirtualFile.isFile()Z (missing class)` | 6 | 11 | 13 |
| 16 | `static java/lang/reflect/Array.newInstance(Ljava/lang/Class;I)Ljava/lang/Object; (missing class)` | 6 | 9 | 9 |
| 17 | `virtual org/teavm/jso/typedarrays/DataView.getByteLength()I (missing class)` | 6 | 6 | 6 |
| 18 | `virtual org/teavm/interop/Address.diff(Lorg/teavm/interop/Address;)J (missing class)` | 6 | 6 | 6 |
| 19 | `static org/teavm/classlib/PlatformDetector.isLowLevel()Z (missing class)` | 5 | 22 | 23 |
| 20 | `interface org/teavm/platform/metadata/StringResource.getValue()Ljava/lang/String; (missing class)` | 5 | 14 | 14 |
| 21 | `interface org/teavm/platform/metadata/ResourceMap.get(Ljava/lang/String;)Lorg/teavm/platform/metadata/Resource; (missing class)` | 5 | 10 | 19 |
| 22 | `interface org/teavm/platform/metadata/ResourceMap.has(Ljava/lang/String;)Z (missing class)` | 5 | 9 | 14 |
| 23 | `class org/teavm/jso/typedarrays/Int16Array` | 5 | 8 | 8 |
| 24 | `virtual org/teavm/interop/Address.toStructure()Lorg/teavm/interop/Structure; (missing class)` | 5 | 5 | 6 |
| 25 | `virtual org/teavm/runtime/reflect/ClassInfo.primitiveKind()I (missing class)` | 4 | 21 | 21 |
| 26 | `interface org/teavm/runtime/fs/VirtualFile.isDirectory()Z (missing class)` | 4 | 12 | 12 |
| 27 | `virtual org/teavm/interop/Address.putInt(I)V (missing class)` | 4 | 11 | 14 |
| 28 | `virtual org/teavm/interop/Address.putLong(J)V (missing class)` | 4 | 11 | 14 |
| 29 | `virtual org/teavm/interop/Address.getInt()I (missing class)` | 4 | 10 | 10 |
| 30 | `virtual org/teavm/interop/Address.getLong()J (missing class)` | 4 | 10 | 10 |
| 31 | `virtual org/teavm/runtime/StringInfo.getStringObject()Ljava/lang/String; (missing class)` | 4 | 8 | 10 |
| 32 | `class org/teavm/platform/metadata/StringResource` | 4 | 8 | 10 |
| 33 | `special org/teavm/jso/typedarrays/BigInt64Array.<init>(Lorg/teavm/jso/typedarrays/ArrayBuffer;II)V (missing class)` | 4 | 7 | 7 |
| 34 | `special org/teavm/jso/typedarrays/Float32Array.<init>(Lorg/teavm/jso/typedarrays/ArrayBuffer;II)V (missing class)` | 4 | 7 | 7 |
| 35 | `special org/teavm/jso/typedarrays/Float64Array.<init>(Lorg/teavm/jso/typedarrays/ArrayBuffer;II)V (missing class)` | 4 | 7 | 7 |
| 36 | `special org/teavm/jso/typedarrays/Int16Array.<init>(Lorg/teavm/jso/typedarrays/ArrayBuffer;II)V (missing class)` | 4 | 7 | 7 |
| 37 | `special org/teavm/jso/typedarrays/Int32Array.<init>(Lorg/teavm/jso/typedarrays/ArrayBuffer;II)V (missing class)` | 4 | 7 | 7 |
| 38 | `special org/teavm/jso/typedarrays/Uint16Array.<init>(Lorg/teavm/jso/typedarrays/ArrayBuffer;II)V (missing class)` | 4 | 7 | 7 |
| 39 | `class org/teavm/jso/typedarrays/BigInt64Array` | 4 | 7 | 7 |
| 40 | `class org/teavm/jso/typedarrays/Float32Array` | 4 | 7 | 7 |

### Missing JDK Classes (Top 40)

| # | Class | Classes | Methods |
| --- | --- | --- | --- |
| 1 | `java/lang/reflect/Array` | 6 | 9 |
| 2 | `java/lang/annotation/Annotation` | 4 | 9 |
| 3 | `java/lang/reflect/Modifier` | 4 | 5 |
| 4 | `org/w3c/dom/Element` | 2 | 2 |
| 5 | `org/w3c/dom/NodeList` | 1 | 3 |
| 6 | `java/lang/invoke/MethodHandleInfo` | 1 | 1 |
| 7 | `java/nio/file/ProviderNotFoundException` | 1 | 1 |
| 8 | `java/util/WeakHashMap` | 1 | 1 |
| 9 | `java/util/zip/ZipEntry` | 1 | 1 |
| 10 | `java/util/zip/ZipInputStream` | 1 | 1 |
| 11 | `org/w3c/dom/Node` | 1 | 1 |

### Missing Third-Party Classes by Package

| Package | Missing classes | Referencing class count (summed) |
| --- | --- | --- |
| `com.jcraft.jzlib` | 5 | 6 |
| `org.joda.time` | 8 | 8 |
| `org.teavm.backend` | 13 | 25 |
| `org.teavm.classlib` | 2 | 31 |
| `org.teavm.common` | 8 | 8 |
| `org.teavm.dependency` | 4 | 15 |
| `org.teavm.extension` | 1 | 1 |
| `org.teavm.interop` | 3 | 32 |
| `org.teavm.jso` | 26 | 79 |
| `org.teavm.model` | 20 | 45 |
| `org.teavm.parsing` | 2 | 4 |
| `org.teavm.platform` | 10 | 47 |
| `org.teavm.runtime` | 33 | 87 |
| `org.teavm.vm` | 1 | 1 |
