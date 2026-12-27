package java.lang.invoke;

import brolga.internal.foreign.Region;
import java.lang.foreign.AddressLayout;
import java.lang.foreign.MemorySegment;

/**
 * A downcall handle with the function that {@code bindTo} gave it. Each call checks the segment
 * as it would as an argument, so a null or zero address fails at the call and not at the binding.
 */
final class BoundDowncallHandle extends DowncallHandle {
    private final MemorySegment given;

    BoundDowncallHandle(MethodType type, MemorySegment given, AddressLayout returned) {
        super(type, null, returned);
        this.given = given;
    }

    @Override
    public boolean takesFunction() {
        return false;
    }

    @Override
    public long function() {
        if (given == null) {
            throw new NullPointerException();
        }
        requireSymbol(given);
        return Region.argument(given);
    }

    // A call asks for the address first, so the segment is one here.
    @Override
    public void acquireFunction() {
        Region.acquire(given);
    }

    @Override
    public void releaseFunction() {
        Region.release(given);
    }

    @Override
    protected MethodHandle __jrtBound(Object x) {
        throw unbindable();
    }
}
