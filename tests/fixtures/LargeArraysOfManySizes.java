/** Drops 399 arrays of up to 40 MiB, each larger than the one before, and writes to every page. */
public class LargeArraysOfManySizes {
    static byte[] kept;

    public static void main(String[] args) {
        long sum = 0;
        for (int i = 1; i < 400; i++) {
            kept = new byte[(40 << 20) / 400 * i + 100];
            for (int at = 0; at < kept.length; at += 4096) {
                kept[at] = 1;
            }
            sum += kept.length;
        }
        System.out.println(sum);
    }
}
