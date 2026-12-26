package java.lang.invoke;

import java.util.List;
import java.util.Objects;

/**
 * A handle of {@code MethodHandles.byteArrayViewVarHandle}: a number at an index of a
 * {@code byte[]}. It has a plain read and a plain write and no other access mode. The compiler
 * generates a class of these for each type and byte order.
 */
abstract class ByteViewVarHandle extends VarHandle {
    ByteViewVarHandle(Class<?> varType, boolean exact) {
        super(varType, null, false, exact);
    }

    @Override
    public List<Class<?>> coordinateTypes() {
        return List.of(byte[].class, int.class);
    }

    @Override
    public MethodType accessModeType(AccessMode accessMode) {
        // The type without coordinates has the values alone.
        MethodType values = super.accessModeType(accessMode);
        Class<?>[] parameters = new Class<?>[2 + values.parameterCount()];
        parameters[0] = byte[].class;
        parameters[1] = int.class;
        for (int i = 2; i < parameters.length; i++) {
            parameters[i] = values.parameterType(i - 2);
        }
        return MethodType.methodType(values.returnType(), parameters);
    }

    @Override
    public boolean isAccessModeSupported(AccessMode accessMode) {
        Objects.requireNonNull(accessMode);
        return accessMode == AccessMode.GET || accessMode == AccessMode.SET;
    }
}
