/** Collects a few times, then ends by returning or by {@code System.exit}. */
public class PauseReport {
    static Object kept;

    public static void main(String[] args) {
        for (int i = 0; i < 5; i++) {
            kept = new int[1000];
            System.gc();
        }
        System.out.println("done");
        if (args.length > 0) {
            System.exit(0);
        }
    }
}
