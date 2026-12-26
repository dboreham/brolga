import java.lang.ref.SoftReference;

/** Missing: soft references, {@code Cleaner} and {@code WeakHashMap}. */
public class SoftReferences {
    public static void main(String[] args) {
        SoftReference<String> ref = new SoftReference<>("value");
        System.out.println(ref.get());
    }
}
