# ClassMetadata

This library lacks `Class.getPackage` and `java.lang.Package`.

`Class.getPackageName` gives a class's package name, and for a fixed set of known types a direct class literal and an explicit branch such as `if (type == String.class)` will do. A manifest's version attributes and sealing need a JVM.

```java
static void exampleClassMetadata() throws Exception {
    Class<?> type = String.class;
    System.out.println(type.getPackageName());
}
```
