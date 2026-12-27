package brolga.internal;

import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;

/**
 * What the generated accesses of {@code MethodHandles.arrayElementVarHandle} leave to Java. A
 * handle of a reference array that is not a constant learns its element type here, as the program
 * runs. The order of these checks is what a probe prints on a JVM (fixture ArrayHandleRefusals).
 */
public final class ArrayHandles {
    private ArrayHandles() {
    }

    /**
     * Makes a handle for the elements of {@code arrayClass}. The class of the handle exists only
     * in a compiled program, so Java code can't create one. The compiler generates the method that
     * does, and replaces every call of this one with a call of it. This body never runs.
     */
    public static VarHandle make(Class<?> arrayClass) {
        throw new Error("the compiler replaces every call of make");
    }

    private static MethodType type(VarHandle handle, String mode) {
        return handle.accessModeType(VarHandle.AccessMode.valueFromMethodName(mode));
    }

    /** An exact handle accepts only a call whose types are exactly its own. */
    public static void checkExact(VarHandle handle, String mode, MethodType site) throws Throwable {
        if (handle.hasInvokeExactBehavior() && type(handle, mode) != site) {
            throw VarHandles.wrongExactType(type(handle, mode), site);
        }
    }

    /** Whether a primitive argument, boxed to {@code box}, can be an element. */
    public static boolean takes(VarHandle handle, Class<?> box) {
        return handle.varType().isAssignableFrom(box);
    }

    /** Whether an element converts to the primitive result whose box is {@code box}. */
    public static boolean gives(VarHandle handle, Class<?> box) {
        var element = handle.varType();
        return rank(element) < 0 ? element.isAssignableFrom(box) : widens(element, box);
    }

    /** Throws for a call whose primitive types don't convert to or from the element type. */
    public static void refuse(VarHandle handle, String mode, MethodType site) throws Throwable {
        throw VarHandles.wrongType(type(handle, mode), site);
    }

    /** The place of a box class in the order of widening, or -1 for another class. */
    private static int rank(Class<?> box) {
        if (box == Byte.class) {
            return 0;
        }
        if (box == Short.class || box == Character.class) {
            return 1;
        }
        if (box == Integer.class) {
            return 2;
        }
        if (box == Long.class) {
            return 3;
        }
        if (box == Float.class) {
            return 4;
        }
        if (box == Double.class) {
            return 5;
        }
        return box == Boolean.class ? 6 : -1;
    }

    /** Whether the primitive of the box {@code from} is that of {@code to} or widens to it. */
    private static boolean widens(Class<?> from, Class<?> to) {
        if (from == to) {
            return true;
        }
        int a = rank(from);
        int b = rank(to);
        return a < b && b < 6 && to != Character.class;
    }

    /** The array that a call passes, which has to be of the handle's array class. */
    public static Object[] array(VarHandle handle, Object array) {
        return (Object[]) VarHandles.cast(array, handle.__jrtSource());
    }

    /** A value that a call passes, which has to fit an element. */
    public static Object value(VarHandle handle, Object value) {
        return VarHandles.cast(value, handle.varType());
    }

    /** The store check of an atomic update, which a JVM makes without a message. */
    public static void checkStore(Object[] array, Object value) {
        if (value != null && !array.getClass().getComponentType().isInstance(value)) {
            throw new ArrayStoreException();
        }
    }
}
