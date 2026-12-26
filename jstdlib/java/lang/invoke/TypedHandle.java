package java.lang.invoke;

/**
 * A handle whose type no {@code invokeExact} of the program has, so that it has a type and no
 * code.
 */
final class TypedHandle extends MethodHandle {
    TypedHandle(MethodType type) {
        super(type);
    }
}
