import java.lang.reflect.Proxy;
import java.util.stream.Stream;

/** JVM only: which methods concat calls on an input that is not one of the JDK's streams. */
public class ConcatAsksInputs {
    @SuppressWarnings("unchecked")
    static Stream<Object> spy(String name, boolean parallel) {
        Stream<Object> real = Stream.of((Object) name);
        if (parallel) {
            real.parallel();
        }
        return (Stream<Object>) Proxy.newProxyInstance(Stream.class.getClassLoader(), new Class<?>[] {Stream.class},
                (proxy, method, args) -> {
                    System.out.println("  " + name + "." + method.getName());
                    return method.invoke(real, args);
                });
    }

    public static void main(String[] args) {
        for (int m = 0; m < 4; m++) {
            System.out.println("case " + m);
            Stream<Object> c = Stream.concat(spy("a", (m & 1) != 0), spy("b", (m & 2) != 0));
            System.out.println(" built");
            System.out.println(" isParallel " + c.isParallel());
        }
    }
}
