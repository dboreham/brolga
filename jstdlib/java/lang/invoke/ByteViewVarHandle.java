package java.lang.invoke;

import java.util.Objects;

/**
 * A handle of {@code MethodHandles.byteArrayViewVarHandle}: a number at an index of a
 * {@code byte[]}. It has a plain read and a plain write and no other access mode. The compiler
 * generates a class of these for each type and byte order.
 */
abstract class ByteViewVarHandle extends IndexedVarHandle {
    ByteViewVarHandle(Class<?> varType, boolean exact) {
        super(varType, byte[].class, exact);
    }

    @Override
    public boolean isAccessModeSupported(AccessMode accessMode) {
        Objects.requireNonNull(accessMode);
        return accessMode == AccessMode.GET || accessMode == AccessMode.SET;
    }
}
