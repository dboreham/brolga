package brolga.internal.foreign;

/**
 * A method handle that C can call: the compiler gives it to each handle of a Java method whose
 * type has only primitives and segments, in a program that makes stubs.
 */
public interface Upcallable {
    /**
     * Calls the handle with the arguments in the words at {@code words}, one for each parameter,
     * and returns the result as a word. {@code signature} is the stub's {@link Signature}.
     */
    long __jrtUpcall(long words, Object signature);
}
