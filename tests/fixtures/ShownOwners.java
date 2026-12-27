import java.lang.invoke.MethodHandles;

/**
 * A walk that reports classes, in a program that calls each library method which traces name
 * after another class than its own: {@code MethodHandles.lookup()}.
 */
public class ShownOwners {
    static Object sink;

    static void walk() {
        StackWalker walker = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
        walker.walk(frames -> frames.limit(2).toList()).forEach(f -> System.out.println(
                f.getDeclaringClass().getName() + "." + f.getMethodName() + f.getDescriptor()));
        System.out.println(walker.getCallerClass().getName());
    }

    public static void main(String[] args) {
        sink = MethodHandles.lookup();
        System.out.println(sink);
        walk();
    }
}
