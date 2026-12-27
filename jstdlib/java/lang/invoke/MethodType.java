package java.lang.invoke;

import java.lang.constant.Constable;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/**
 * The return type and parameter types of a method handle. Equal types are one object, as the
 * documentation of {@code methodType} promises.
 */
public final class MethodType implements Constable, TypeDescriptor.OfMethod<Class<?>, MethodType>,
        java.io.Serializable {
    /** The most argument slots the parameters of a type may take, a long or double taking two. */
    private static final int MOST_SLOTS = 255;

    /** Every type made so far, under its descriptor. */
    private static final HashMap<String, MethodType> MADE = new HashMap<>();

    private final Class<?> result;
    private final Class<?>[] parameters;
    private final String descriptor;

    private MethodType(Class<?> result, Class<?>[] parameters, String descriptor) {
        this.result = result;
        this.parameters = parameters;
        this.descriptor = descriptor;
    }

    /** The type for {@code result} and {@code parameters}, which the caller does not keep. */
    private static MethodType of(Class<?> result, Class<?>[] parameters) {
        Objects.requireNonNull(result);
        StringBuilder text = new StringBuilder("(");
        int slots = parameters.length;
        for (Class<?> parameter : parameters) {
            if (Objects.requireNonNull(parameter) == void.class) {
                throw new IllegalArgumentException("parameter type cannot be void");
            }
            append(text, parameter);
            if (parameter == long.class || parameter == double.class) {
                slots++;
            }
        }
        if (slots > MOST_SLOTS) {
            throw new IllegalArgumentException("bad parameter count " + slots);
        }
        text.append(')');
        append(text, result);
        // A literal in compiled code is the interned string, so a call site compares references.
        String descriptor = text.toString().intern();
        MethodType made = MADE.get(descriptor);
        if (made == null) {
            made = new MethodType(result, parameters, descriptor);
            MADE.put(descriptor, made);
        }
        return made;
    }

    private static void append(StringBuilder text, Class<?> type) {
        if (type.isArray()) {
            text.append('[');
            append(text, type.getComponentType());
        } else if (!type.isPrimitive()) {
            text.append('L').append(type.getName().replace('.', '/')).append(';');
        } else if (type == boolean.class) {
            text.append('Z');
        } else if (type == long.class) {
            text.append('J');
        } else if (type == void.class) {
            text.append('V');
        } else {
            // The other primitives are named for the first letter of their name.
            text.append((char) (type.getName().charAt(0) - 'a' + 'A'));
        }
    }

    public static MethodType methodType(Class<?> rtype) {
        return of(rtype, new Class<?>[0]);
    }

    public static MethodType methodType(Class<?> rtype, Class<?> ptype0) {
        return of(rtype, new Class<?>[] {ptype0});
    }

    public static MethodType methodType(Class<?> rtype, Class<?>[] ptypes) {
        return of(rtype, ptypes.clone());
    }

    public static MethodType methodType(Class<?> rtype, List<Class<?>> ptypes) {
        Class<?>[] parameters = new Class<?>[ptypes.size()];
        int at = 0;
        for (Class<?> parameter : ptypes) {
            parameters[at++] = parameter;
        }
        return of(rtype, parameters);
    }

    public static MethodType methodType(Class<?> rtype, Class<?> ptype0, Class<?>... ptypes) {
        Class<?>[] parameters = new Class<?>[ptypes.length + 1];
        parameters[0] = ptype0;
        System.arraycopy(ptypes, 0, parameters, 1, ptypes.length);
        return of(rtype, parameters);
    }

    public static MethodType methodType(Class<?> rtype, MethodType ptypes) {
        return of(rtype, ptypes.parameters);
    }

    public MethodType dropParameterTypes(int start, int end) {
        // The message is the JVM's (MethodTypeDrop).
        if (start < 0 || start > end || end > parameters.length) {
            throw new IndexOutOfBoundsException("start=" + start + " end=" + end);
        }
        Class<?>[] kept = new Class<?>[parameters.length - (end - start)];
        System.arraycopy(parameters, 0, kept, 0, start);
        System.arraycopy(parameters, end, kept, start, parameters.length - end);
        return of(result, kept);
    }

    public Class<?> returnType() {
        return result;
    }

    public int parameterCount() {
        return parameters.length;
    }

    public Class<?> parameterType(int num) {
        return parameters[num];
    }

    public List<Class<?>> parameterList() {
        return List.of(parameters);
    }

    public Class<?>[] parameterArray() {
        return parameters.clone();
    }

    public String descriptorString() {
        return descriptor;
    }

    public String toMethodDescriptorString() {
        return descriptor;
    }

    @Override
    public String toString() {
        StringBuilder text = new StringBuilder("(");
        for (int i = 0; i < parameters.length; i++) {
            if (i > 0) {
                text.append(',');
            }
            text.append(parameters[i].getSimpleName());
        }
        return text.append(')').append(result.getSimpleName()).toString();
    }
}
