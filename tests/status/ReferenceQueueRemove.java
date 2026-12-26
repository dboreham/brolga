import java.lang.ref.ReferenceQueue;

/** Missing: waiting for a reference. */
public class ReferenceQueueRemove {
    public static void main(String[] args) throws InterruptedException {
        System.out.println(new ReferenceQueue<>().remove(1));
    }
}
