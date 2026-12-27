import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;

// Fields of JDK classes that a JVM refuses as inaccessible. The library has no list of them.
public class FieldUpdaterJdkClass {
    public static void main(String[] args) {
        try {
            AtomicIntegerFieldUpdater.newUpdater(AtomicInteger.class, "value");
        } catch (RuntimeException e) {
            System.out.println(e.getMessage());
        }
        try {
            AtomicIntegerFieldUpdater.newUpdater(new AtomicInteger().getClass(), "value");
        } catch (Error e) {
            System.out.println(e.getMessage());
        }
    }
}
