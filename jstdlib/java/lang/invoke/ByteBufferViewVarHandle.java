package java.lang.invoke;

import java.nio.ByteBuffer;

/**
 * A handle of {@code MethodHandles.byteBufferViewVarHandle}: a number at an index of a
 * {@code ByteBuffer}. The compiler generates a class of these for each type and byte order.
 */
abstract class ByteBufferViewVarHandle extends IndexedVarHandle {
    ByteBufferViewVarHandle(Class<?> varType, boolean exact) {
        super(varType, ByteBuffer.class, exact);
    }

    @Override
    public boolean isAccessModeSupported(AccessMode accessMode) {
        return switch (accessMode) {
            case GET, SET, GET_VOLATILE, SET_VOLATILE, GET_ACQUIRE, SET_RELEASE, GET_OPAQUE, SET_OPAQUE -> true;
            case GET_AND_ADD, GET_AND_ADD_ACQUIRE, GET_AND_ADD_RELEASE,
                    GET_AND_BITWISE_OR, GET_AND_BITWISE_OR_RELEASE, GET_AND_BITWISE_OR_ACQUIRE,
                    GET_AND_BITWISE_AND, GET_AND_BITWISE_AND_RELEASE, GET_AND_BITWISE_AND_ACQUIRE,
                    GET_AND_BITWISE_XOR, GET_AND_BITWISE_XOR_RELEASE, GET_AND_BITWISE_XOR_ACQUIRE ->
                    varType() == int.class || varType() == long.class;
            default -> varType() != short.class && varType() != char.class;
        };
    }
}
