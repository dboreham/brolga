package java.lang.invoke;

import brolga.internal.foreign.DeclaresExceptions;

/** A {@link TypedHandle} of a method that declares exceptions, for {@code upcallStub} to refuse. */
final class ThrowingHandle extends MethodHandle implements DeclaresExceptions {
    private final String exceptions;

    ThrowingHandle(MethodType type, String exceptions) {
        super(type);
        this.exceptions = exceptions;
    }

    @Override
    public String __jrtExceptions() {
        return exceptions;
    }
}
