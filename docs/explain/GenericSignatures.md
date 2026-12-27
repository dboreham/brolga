# GenericSignatures

`TypeVariable.getGenericDeclaration` does not exist. For a variable of a method, the JDK answers with a `Method`, and a program cannot have one here, because members cannot be found at run time.

Start from the class whose `getTypeParameters` lists the variable, and keep that class beside the variable. A program's own implementation of `TypeVariable` is called through its class, not through the interface.

```java
static void exampleGenericSignatures() throws Exception {
    Class<?> declaring = ArrayList.class;
    TypeVariable<?> element = declaring.getTypeParameters()[0];
    System.out.println(element.getName() + " is declared by " + declaring.getSimpleName());
}
```
