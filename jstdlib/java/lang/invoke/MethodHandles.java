package java.lang.invoke;

import brolga.internal.ByteViews;
import java.nio.ByteOrder;
import java.util.Objects;

/**
 * The lookup of method handles and {@code VarHandle}s. The compiler answers {@link #lookup} and a
 * lookup's {@code find} methods itself, so the bodies here run only for a use it
 * does not see.
 */
public class MethodHandles {
    private MethodHandles() {
    }

    public static Lookup lookup() {
        throw new UnsupportedOperationException("lookup() is answered where it is called");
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
            throw new UnsupportedOperationException("findStatic is answered where it is called");
        }

        public MethodHandle findVirtual(Class<?> refc, String name, MethodType type)
                throws NoSuchMethodException, IllegalAccessException {
            throw new UnsupportedOperationException("findVirtual is answered where it is called");
        }

        public VarHandle findVarHandle(Class<?> recv, String name, Class<?> type)
                throws NoSuchFieldException, IllegalAccessException {
            throw new UnsupportedOperationException("findVarHandle is answered where it is called");
        }

        public VarHandle findStaticVarHandle(Class<?> decl, String name, Class<?> type)
                throws NoSuchFieldException, IllegalAccessException {
            throw new UnsupportedOperationException("findStaticVarHandle is answered where it is called");
        }

        @Override
        public String toString() {
            return lookupClass.getName();
        }
    }

    public static VarHandle byteArrayViewVarHandle(Class<?> viewArrayClass, ByteOrder byteOrder)
            throws IllegalArgumentException {
        Objects.requireNonNull(byteOrder);
        if (viewArrayClass == null) {
            throw new NullPointerException(
                    "Cannot invoke \"java.lang.Class.isArray()\" because \"viewArrayClass\" is null");
        }
        if (!viewArrayClass.isArray()) {
            throw new IllegalArgumentException("not an array: " + viewArrayClass);
        }
        Class<?> type = viewArrayClass.getComponentType();
        if (type != short.class && type != char.class && type != int.class && type != long.class
                && type != float.class && type != double.class) {
            throw new UnsupportedOperationException();
        }
        return ByteViews.make(type, byteOrder == ByteOrder.BIG_ENDIAN);
    }
}
