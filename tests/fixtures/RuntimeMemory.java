/**
 * Runtime's memory methods. The sizes differ between implementations, so the output states only
 * what the JVM also guarantees. With an argument it prints the maximum itself.
 */
public class RuntimeMemory {
    static final long MAX_IN_INITIALIZER = Runtime.getRuntime().maxMemory();

    public static void main(String[] args) {
        Runtime runtime = Runtime.getRuntime();
        if (args.length > 0) {
            System.out.println(MAX_IN_INITIALIZER + " " + runtime.maxMemory());
            return;
        }
        report("at start", runtime);
        byte[] held = new byte[16 << 20];
        report("holding 16 MiB", runtime);
        System.out.println("total covers it " + (runtime.totalMemory() >= held.length));

        int sum = 0;
        for (int i = 0; i < 4000; i++) {
            byte[] garbage = new byte[16 << 10];
            garbage[i % garbage.length] = 1;
            sum += garbage[i % garbage.length];
            if (i % 1000 == 0) {
                report("allocating " + i, runtime);
            }
        }
        System.gc();
        report("after a collection", runtime);

        long max = runtime.maxMemory();
        System.out.println("allocations " + sum + " " + held.length);
        System.out.println("max unchanged " + (max == MAX_IN_INITIALIZER));
        System.out.println("max is a real size " + (max > 0 && max < Long.MAX_VALUE));
        System.out.println("max near 64 MiB " + (max > 32 << 20 && max <= 64 << 20));
    }

    static void report(String when, Runtime runtime) {
        long free = runtime.freeMemory();
        long total = runtime.totalMemory();
        long max = runtime.maxMemory();
        long headroom = max - total + free;
        System.out.println("headroom ordered " + (headroom >= 0 && headroom <= max));
        System.out.println(when + ": " + (free >= 0) + " " + (free <= total) + " "
                + (total <= max) + " " + (total > 0));
    }
}
