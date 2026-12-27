package java.lang.invoke;

import java.lang.constant.Constable;
import brolga.internal.foreign.Region;
import java.lang.foreign.AddressLayout;
import java.lang.foreign.MemorySegment;

/**
 * Something that can be called with the types of its {@link #type()}. The compiler turns each
 * {@code invokeExact} into a check of the type and the call, so this class declares no method for
 * it. A handle is a downcall handle, which {@code java.lang.foreign.Linker} makes, or an object of
 * a class the compiler generates for a method that a {@code Lookup} finds.
 */
public abstract class MethodHandle implements Constable {
    private final MethodType type;

    MethodHandle(MethodType type) {
        this.type = type;
    }

    /** For the linker in {@code brolga.internal.foreign}: a handle that calls a C function. */
    public static MethodHandle __jrtDowncall(MethodType type, MemorySegment function, AddressLayout returned) {
        return new DowncallHandle(type, (Region) function, returned);
    }

    /** For the generated lookups: a handle of {@code type} that no code runs for. */
    public static MethodHandle __jrtTyped(MethodType type) {
        return new TypedHandle(type);
    }

    /** For the generated lookups: the same for a method that declares {@code exceptions}. */
    public static MethodHandle __jrtThrowing(MethodType type, String exceptions) {
        return new ThrowingHandle(type, exceptions);
    }

    public MethodType type() {
        return type;
    }

    /** A handle of this one's target with {@code x} as its first argument. */
    public MethodHandle bindTo(Object x) {
        Class<?> first = type.parameterCount() == 0 ? null : type.parameterType(0);
        if (first == null || first.isPrimitive()) {
            throw new IllegalArgumentException("no leading reference parameter");
        }
        if (x != null && !first.isInstance(x)) {
            throw new ClassCastException("Cannot cast " + x.getClass().getName() + " to " + first.getName());
        }
        MethodHandle bound = __jrtBound(x);
        return bound != null ? bound : new TypedHandle(type.dropParameterTypes(0, 1));
    }

    /**
     * The handle that holds {@code x}, which {@link #bindTo} has checked, or null when nothing
     * calls a handle of what is left.
     */
    protected MethodHandle __jrtBound(Object x) {
        return null;
    }

    @Override
    public String toString() {
        return "MethodHandle" + type;
    }
}
