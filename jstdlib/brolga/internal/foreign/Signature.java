package brolga.internal.foreign;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.PaddingLayout;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** The one {@code FunctionDescriptor}: a result layout or none, and the argument layouts. */
public final class Signature implements FunctionDescriptor {
    private final MemoryLayout result;
    private final MemoryLayout[] arguments;

    /** Keeps {@code arguments}, which nothing else may hold. */
    private Signature(MemoryLayout result, MemoryLayout[] arguments) {
        this.result = result;
        this.arguments = arguments;
    }

    public static Signature of(MemoryLayout result, MemoryLayout[] arguments) {
        return new Signature(checkResult(result), checkArguments(arguments));
    }

    public static Signature ofVoid(MemoryLayout[] arguments) {
        return new Signature(null, checkArguments(arguments));
    }

    private static MemoryLayout checkResult(MemoryLayout result) {
        if (Objects.requireNonNull(result) instanceof PaddingLayout) {
            throw new IllegalArgumentException("Unsupported padding layout return in function descriptor: " + result);
        }
        return result;
    }

    /** A copy of {@code arguments} in which each is a layout that may describe an argument. */
    private static MemoryLayout[] checkArguments(MemoryLayout[] arguments) {
        MemoryLayout[] copy = arguments.clone();
        for (MemoryLayout argument : copy) {
            if (Objects.requireNonNull(argument) instanceof PaddingLayout) {
                throw new IllegalArgumentException(
                        "Unsupported padding layout argument in function descriptor: " + argument);
            }
        }
        return copy;
    }

    /** The result layout, or null. */
    MemoryLayout result() {
        return result;
    }

    int arity() {
        return arguments.length;
    }

    MemoryLayout argument(int index) {
        return arguments[index];
    }

    @Override
    public Optional<MemoryLayout> returnLayout() {
        return Optional.ofNullable(result);
    }

    @Override
    public List<MemoryLayout> argumentLayouts() {
        return List.of(arguments);
    }

    @Override
    public Signature appendArgumentLayouts(MemoryLayout... addedLayouts) {
        return inserted(arguments.length, addedLayouts);
    }

    @Override
    public Signature insertArgumentLayouts(int index, MemoryLayout... addedLayouts) {
        if (index < 0 || index > arguments.length) {
            throw new IllegalArgumentException("Index out of bounds: " + index);
        }
        return inserted(index, addedLayouts);
    }

    private Signature inserted(int index, MemoryLayout[] addedLayouts) {
        MemoryLayout[] added = checkArguments(addedLayouts);
        MemoryLayout[] all = new MemoryLayout[arguments.length + added.length];
        System.arraycopy(arguments, 0, all, 0, index);
        System.arraycopy(added, 0, all, index, added.length);
        System.arraycopy(arguments, index, all, index + added.length, arguments.length - index);
        return new Signature(result, all);
    }

    @Override
    public Signature changeReturnLayout(MemoryLayout newReturn) {
        return new Signature(checkResult(newReturn), arguments);
    }

    @Override
    public Signature dropReturnLayout() {
        return new Signature(null, arguments);
    }

    /** The Java type that stands for {@code layout}: structs, unions and arrays travel as segments. */
    private static Class<?> carrier(MemoryLayout layout) {
        return layout instanceof ValueLayout value ? value.carrier() : MemorySegment.class;
    }

    @Override
    public MethodType toMethodType() {
        Class<?>[] parameters = new Class<?>[arguments.length];
        for (int i = 0; i < parameters.length; i++) {
            parameters[i] = carrier(arguments[i]);
        }
        Class<?> returned = result == null ? void.class : carrier(result);
        return MethodType.methodType(returned, parameters);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof Signature signature) || !Objects.equals(signature.result, result)
                || signature.arguments.length != arguments.length) {
            return false;
        }
        for (int i = 0; i < arguments.length; i++) {
            if (!arguments[i].equals(signature.arguments[i])) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(result);
        for (MemoryLayout argument : arguments) {
            hash = 31 * hash + argument.hashCode();
        }
        return hash;
    }

    @Override
    public String toString() {
        StringBuilder text = new StringBuilder("(");
        for (MemoryLayout argument : arguments) {
            text.append(argument);
        }
        text.append(')');
        return (result == null ? text.append('v') : text.append(result)).toString();
    }
}
