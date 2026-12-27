package java.lang.invoke;

/**
 * A handle of {@code MethodHandles.arrayElementVarHandle}. The compiler generates a class of
 * these for each primitive element type and one for the reference types.
 */
abstract class ArrayElementVarHandle extends IndexedVarHandle {
    ArrayElementVarHandle(Class<?> arrayClass, boolean exact) {
        super(arrayClass.getComponentType(), arrayClass, exact);
    }
}
