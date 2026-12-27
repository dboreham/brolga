package java.lang.invoke;

import brolga.internal.ArrayHandles;
import brolga.internal.ByteViews;
import java.nio.ByteOrder;
import java.util.Objects;

/**
 * The lookup of method handles and {@code VarHandle}s. The compiler replaces every call of
 * {@link #lookup} and of a lookup's {@code find} methods with code of its own, so their bodies here
 * run only for a use that it does not see.
 */
public class MethodHandles {
    private MethodHandles() {
    }

    public static Lookup lookup() {
        throw new UnsupportedOperationException("the compiler replaces every call of lookup");
    }

    /** What looks methods up, with the access of the class that asked for it. */
    public static final class Lookup {
        private final Class<?> lookupClass;

        private Lookup(Class<?> lookupClass) {
            this.lookupClass = lookupClass;
        }

        /** For the compiler: the lookup of a call of {@code lookup()} in {@code lookupClass}. */
        public static Lookup __jrtOf(Class<?> lookupClass) {
            return new Lookup(lookupClass);
        }

        public Class<?> lookupClass() {
            return lookupClass;
        }

        public MethodHandle findStatic(Class<?> refc, String name, MethodType type)
                throws NoSuchMethodException, IllegalAccessException {
            throw new UnsupportedOperationException("the compiler replaces every call of findStatic");
        }

        public MethodHandle findVirtual(Class<?> refc, String name, MethodType type)
                throws NoSuchMethodException, IllegalAccessException {
            throw new UnsupportedOperationException("the compiler replaces every call of findVirtual");
        }

        public VarHandle findVarHandle(Class<?> recv, String name, Class<?> type)
                throws NoSuchFieldException, IllegalAccessException {
            throw new UnsupportedOperationException("the compiler replaces every call of findVarHandle");
        }

        public VarHandle findStaticVarHandle(Class<?> decl, String name, Class<?> type)
                throws NoSuchFieldException, IllegalAccessException {
            throw new UnsupportedOperationException("the compiler replaces every call of findStaticVarHandle");
        }

        @Override
        public String toString() {
            return lookupClass.getName();
        }
    }

    public static VarHandle arrayElementVarHandle(Class<?> arrayClass) throws IllegalArgumentException {
        if (arrayClass == null) {
            throw new NullPointerException("Cannot invoke \"java.lang.Class.isArray()\" because \"arrayClass\" is null");
        }
        if (!arrayClass.isArray()) {
            throw new IllegalArgumentException("not an array: " + arrayClass);
        }
        return ArrayHandles.make(arrayClass);
    }

    public static VarHandle byteArrayViewVarHandle(Class<?> viewArrayClass, ByteOrder byteOrder)
            throws IllegalArgumentException {
        var type = viewType(viewArrayClass, byteOrder);
        return ByteViews.make(type, byteOrder == ByteOrder.BIG_ENDIAN);
    }

    public static VarHandle byteBufferViewVarHandle(Class<?> viewArrayClass, ByteOrder byteOrder)
            throws IllegalArgumentException {
        var type = viewType(viewArrayClass, byteOrder);
        return ByteViews.makeOverBuffer(type, byteOrder == ByteOrder.BIG_ENDIAN);
    }

    /** The type of the numbers of a view, after the checks that both kinds of view make. */
    private static Class<?> viewType(Class<?> viewArrayClass, ByteOrder byteOrder) {
        Objects.requireNonNull(byteOrder);
        if (viewArrayClass == null) {
            throw new NullPointerException(
                    "Cannot invoke \"java.lang.Class.isArray()\" because \"viewArrayClass\" is null");
        }
        if (!viewArrayClass.isArray()) {
            throw new IllegalArgumentException("not an array: " + viewArrayClass);
        }
        var type = viewArrayClass.getComponentType();
        if (type != short.class && type != char.class && type != int.class && type != long.class
                && type != float.class && type != double.class) {
            throw new UnsupportedOperationException();
        }
        return type;
    }
}
