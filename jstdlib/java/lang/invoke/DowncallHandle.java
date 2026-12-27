package java.lang.invoke;

import brolga.internal.Inline;
import brolga.internal.foreign.NativeLinker;
import brolga.internal.foreign.Region;
import java.lang.foreign.AddressLayout;
import java.lang.foreign.MemorySegment;

/**
 * A handle that calls a C function. The compiler turns each
 * {@code invokeExact} of one into calls of the methods here and one call to C, whose C signature it takes
 * from the call site's types. {@link #enter} first proves those types are this handle's.
 */
class DowncallHandle extends MethodHandle {
    /** The descriptor of the type, interned, so that a call site compares references. */
    private final String key;
    /** The function, or {@link MemorySegment#NULL} when each call passes it as the first argument. */
    private final Region function;
    private final boolean passed;
    /** The layout of a returned address, or null when the result is not one. */
    private final AddressLayout returned;

    DowncallHandle(MethodType type, Region function, AddressLayout returned) {
        super(type);
        this.key = type.descriptorString();
        // Chosen first: a store after a branch in the constructor would make the field look mutable.
        Region held = function == null ? (Region) MemorySegment.NULL : function;
        this.function = held;
        this.passed = function == null;
        this.returned = returned;
    }

    /**
     * Returns {@code handle} as the downcall handle it is, having checked that its type is the one
     * the call site has: {@code key} as a descriptor, {@code found} as a message writes it. Both
     * are literals of the call site.
     */
    @Inline
    public static DowncallHandle enter(MethodHandle handle, String key, String found) {
        DowncallHandle call = (DowncallHandle) handle;
        if (call.key != key) {
            throw wrongType(call, found);
        }
        return call;
    }

    /**
     * {@link #enter} for a program that also has handles of Java methods, one of which may reach
     * a call site of a type it does not have.
     */
    @Inline
    public static DowncallHandle enterAmong(MethodHandle handle, String key, String found) {
        if (handle != null && !(handle instanceof DowncallHandle)) {
            throw wrongType(handle, found);
        }
        return enter(handle, key, found);
    }

    private static WrongMethodTypeException wrongType(MethodHandle handle, String found) {
        throw new WrongMethodTypeException("handle's method type " + handle.type() + " but found " + found);
    }

    // Out of line, as in {@link Region}.
    private static WrongMethodTypeException wrongType(DowncallHandle call, String found) {
        throw new WrongMethodTypeException("handle's method type " + call.type() + " but found " + found);
    }

    /** Whether a call passes the function as its first argument. */
    @Inline
    public boolean takesFunction() {
        return passed;
    }

    /**
     * The function's address, after checking that it is still usable. A call site asks every
     * handle, and one that takes the function as an argument answers 0.
     */
    @Inline
    public long function() {
        return Region.argument(function);
    }

    /** Keeps the library of the function the handle holds until {@link #releaseFunction}. */
    @Inline
    public void acquireFunction() {
        Region.acquire(function);
    }

    @Inline
    public void releaseFunction() {
        Region.release(function);
    }

    /** Refuses a call's first argument as the function when it is null or at address 0. */
    @Inline
    public static void requireSymbol(MemorySegment passed) {
        if (passed.address() == 0) {
            throw NativeLinker.nullSymbol(passed);
        }
    }

    @Override
    protected MethodHandle __jrtBound(Object x) {
        if (!passed || type().parameterCount() == 0 || type().parameterType(0) != MemorySegment.class) {
            throw unbindable();
        }
        return new BoundDowncallHandle(type().dropParameterTypes(0, 1), (MemorySegment) x, returned);
    }

    static UnsupportedOperationException unbindable() {
        return new UnsupportedOperationException(
                "bindTo of a downcall handle binds only the address of the function it takes as its first argument");
    }

    /** The segment for an address that C returned. */
    public MemorySegment returned(long address) {
        return Region.returned(returned, address);
    }
}
