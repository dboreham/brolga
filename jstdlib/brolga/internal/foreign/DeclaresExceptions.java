package brolga.internal.foreign;

/**
 * A method handle whose method declares exceptions, which {@code upcallStub} refuses. In a program
 * that makes stubs, the compiler gives it to each handle that a lookup gives of such a method.
 */
public interface DeclaresExceptions {
    /** The list of the classes as a JVM prints it, such as {@code [class java.lang.Exception]}. */
    String __jrtExceptions();
}
