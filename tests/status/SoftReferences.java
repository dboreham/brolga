import java.lang.ref.SoftReference;

/** Missing: soft references. */
public class SoftReferences {
    public static void main(String[] args) {
        SoftReference<String> ref = new SoftReference<>("value");
        System.out.println(ref.get());
    }
}
