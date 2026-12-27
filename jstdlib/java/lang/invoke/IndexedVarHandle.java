package java.lang.invoke;

import java.util.List;

/**
 * A handle of a variable that an object and an {@code int} index name together: an element of an
 * array, or a number in a {@code byte[]}.
 */
abstract class IndexedVarHandle extends VarHandle {
    /** The class of the object that the index is into. */
    private final Class<?> source;

    IndexedVarHandle(Class<?> varType, Class<?> source, boolean exact) {
        super(varType, null, false, exact);
        this.source = source;
    }

    @Override
    public Class<?> __jrtSource() {
        return source;
    }

    @Override
    public List<Class<?>> coordinateTypes() {
        return List.of(source, int.class);
    }

    @Override
    public MethodType accessModeType(AccessMode accessMode) {
        // The type without coordinates has the values alone.
        var values = super.accessModeType(accessMode);
        var parameters = new Class<?>[2 + values.parameterCount()];
        parameters[0] = source;
        parameters[1] = int.class;
        for (int i = 2; i < parameters.length; i++) {
            parameters[i] = values.parameterType(i - 2);
        }
        return MethodType.methodType(values.returnType(), parameters);
    }
}
