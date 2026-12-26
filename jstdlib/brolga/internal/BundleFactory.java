package brolga.internal;

/**
 * The factory of a bundle class, which can initialize the class before it constructs it. When a
 * program class calls {@code ResourceBundle.Control.newBundle}, the compiler replaces this
 * interface with one whose {@link #declared} lists the program's classes.
 */
public interface BundleFactory extends ServiceFactory {
    void initialize();

    /**
     * Every class a direct {@code newBundle} call can name; this copy lists none. A factory for
     * each bundle class that can be created, and Strings that list the other classes as
     * {@code \n<kind><binary name>\n}: kind {@code c} is no bundle, {@code i} cannot be
     * instantiated, {@code a} has a constructor that is not public.
     */
    static Object[] declared() {
        return new Object[0];
    }
}
