package java.lang.invoke;

import java.lang.constant.Constable;
import java.util.List;
import java.util.Objects;

/**
 * A field that a {@code Lookup} found. The compiler turns each access, such as {@code get} or
 * {@code compareAndSet}, into code of the site's own types, so this class declares none of them.
 * Every handle is an object of a class the compiler generates for its field.
 */
public abstract class VarHandle implements Constable {
    /** The access modes, each named after the method that performs it. */
    public enum AccessMode {
        GET("get"),
        SET("set"),
        GET_VOLATILE("getVolatile"),
        SET_VOLATILE("setVolatile"),
        GET_ACQUIRE("getAcquire"),
        SET_RELEASE("setRelease"),
        GET_OPAQUE("getOpaque"),
        SET_OPAQUE("setOpaque"),
        COMPARE_AND_SET("compareAndSet"),
        COMPARE_AND_EXCHANGE("compareAndExchange"),
        COMPARE_AND_EXCHANGE_ACQUIRE("compareAndExchangeAcquire"),
        COMPARE_AND_EXCHANGE_RELEASE("compareAndExchangeRelease"),
        WEAK_COMPARE_AND_SET_PLAIN("weakCompareAndSetPlain"),
        WEAK_COMPARE_AND_SET("weakCompareAndSet"),
        WEAK_COMPARE_AND_SET_ACQUIRE("weakCompareAndSetAcquire"),
        WEAK_COMPARE_AND_SET_RELEASE("weakCompareAndSetRelease"),
        GET_AND_SET("getAndSet"),
        GET_AND_SET_ACQUIRE("getAndSetAcquire"),
        GET_AND_SET_RELEASE("getAndSetRelease"),
        GET_AND_ADD("getAndAdd"),
        GET_AND_ADD_ACQUIRE("getAndAddAcquire"),
        GET_AND_ADD_RELEASE("getAndAddRelease"),
        GET_AND_BITWISE_OR("getAndBitwiseOr"),
        GET_AND_BITWISE_OR_RELEASE("getAndBitwiseOrRelease"),
        GET_AND_BITWISE_OR_ACQUIRE("getAndBitwiseOrAcquire"),
        GET_AND_BITWISE_AND("getAndBitwiseAnd"),
        GET_AND_BITWISE_AND_RELEASE("getAndBitwiseAndRelease"),
        GET_AND_BITWISE_AND_ACQUIRE("getAndBitwiseAndAcquire"),
        GET_AND_BITWISE_XOR("getAndBitwiseXor"),
        GET_AND_BITWISE_XOR_RELEASE("getAndBitwiseXorRelease"),
        GET_AND_BITWISE_XOR_ACQUIRE("getAndBitwiseXorAcquire");

        private final String methodName;

        AccessMode(String methodName) {
            this.methodName = methodName;
        }

        public String methodName() {
            return methodName;
        }

        public static AccessMode valueFromMethodName(String methodName) {
            Objects.requireNonNull(methodName);
            for (AccessMode mode : values()) {
                if (mode.methodName.equals(methodName)) {
                    return mode;
                }
            }
            throw new IllegalArgumentException("No AccessMode value for method name " + methodName);
        }
    }

    private final Class<?> varType;
    /** The class of the object that holds the field, or null for a static field. */
    private final Class<?> coordinate;
    private final boolean isFinal;
    private final boolean exact;

    VarHandle(Class<?> varType, Class<?> coordinate, boolean isFinal, boolean exact) {
        this.varType = varType;
        this.coordinate = coordinate;
        this.isFinal = isFinal;
        this.exact = exact;
    }

    /** For the compiler: the class of the object that an indexed handle's index is into. */
    public Class<?> __jrtSource() {
        return null;
    }

    public Class<?> varType() {
        return varType;
    }

    public List<Class<?>> coordinateTypes() {
        return coordinate == null ? List.of() : List.of(coordinate);
    }

    public MethodType accessModeType(AccessMode accessMode) {
        Class<?> result = varType;
        int values = 0;
        switch (accessMode) {
            case GET, GET_VOLATILE, GET_ACQUIRE, GET_OPAQUE -> {
            }
            case SET, SET_VOLATILE, SET_RELEASE, SET_OPAQUE -> {
                result = void.class;
                values = 1;
            }
            case COMPARE_AND_SET, WEAK_COMPARE_AND_SET_PLAIN, WEAK_COMPARE_AND_SET,
                    WEAK_COMPARE_AND_SET_ACQUIRE, WEAK_COMPARE_AND_SET_RELEASE -> {
                result = boolean.class;
                values = 2;
            }
            case COMPARE_AND_EXCHANGE, COMPARE_AND_EXCHANGE_ACQUIRE, COMPARE_AND_EXCHANGE_RELEASE -> values = 2;
            default -> values = 1;
        }
        int first = coordinate == null ? 0 : 1;
        Class<?>[] parameters = new Class<?>[first + values];
        if (coordinate != null) {
            parameters[0] = coordinate;
        }
        for (int i = first; i < parameters.length; i++) {
            parameters[i] = varType;
        }
        return MethodType.methodType(result, parameters);
    }

    public boolean isAccessModeSupported(AccessMode accessMode) {
        return switch (accessMode) {
            case GET, GET_VOLATILE, GET_ACQUIRE, GET_OPAQUE -> true;
            case GET_AND_ADD, GET_AND_ADD_ACQUIRE, GET_AND_ADD_RELEASE ->
                    !isFinal && varType.isPrimitive() && varType != boolean.class;
            case GET_AND_BITWISE_OR, GET_AND_BITWISE_OR_RELEASE, GET_AND_BITWISE_OR_ACQUIRE,
                    GET_AND_BITWISE_AND, GET_AND_BITWISE_AND_RELEASE, GET_AND_BITWISE_AND_ACQUIRE,
                    GET_AND_BITWISE_XOR, GET_AND_BITWISE_XOR_RELEASE, GET_AND_BITWISE_XOR_ACQUIRE ->
                    !isFinal && varType.isPrimitive() && varType != float.class && varType != double.class;
            default -> !isFinal;
        };
    }

    public boolean hasInvokeExactBehavior() {
        return exact;
    }

    public VarHandle withInvokeExactBehavior() {
        return exact ? this : __jrtWith(true);
    }

    public VarHandle withInvokeBehavior() {
        return exact ? __jrtWith(false) : this;
    }

    /** A new handle of the same field, exact or not. */
    protected abstract VarHandle __jrtWith(boolean exact);

    @Override
    public String toString() {
        return "VarHandle[varType=" + varType.getName() + ", coord=" + coordinateTypes() + "]";
    }
}
