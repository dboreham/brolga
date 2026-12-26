package brolga.internal.foreign;

/**
 * A method handle that C can call: the compiler gives it to each handle of a Java method whose
 * type has primitives only, in a program that makes stubs.
 */
public interface Upcallable {
    /**
     * Calls the handle with the arguments in the words at {@code words}, one for each parameter,
     * and returns the result as a word.
     */
    long __jrtUpcall(long words);
}
