import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/**
 * A program with threads that sleeps and allocates in a loop, with a {@code WeakHashMap} and no
 * thread in {@code remove}: the sleeps collect nothing, which a dropped referent that is still
 * there afterwards shows.
 */
public class ReferenceRemoveIdle {
    public static void main(String[] args) throws InterruptedException {
        WeakHashMap<Object, String> map = new WeakHashMap<>();
        Object key = new Object();
        map.put(key, "kept");
        Thread worker = new Thread(() -> { });
        worker.start();
        worker.join();
        Reference<Object> canary = new WeakReference<>(new Object());
        int length = 0;
        for (int i = 0; i < 50; i++) {
            Thread.sleep(1);
            length += String.valueOf(i).length();
        }
        System.out.println("not collected " + !canary.refersTo(null) + " " + length + " " + map.get(key));
    }
}
