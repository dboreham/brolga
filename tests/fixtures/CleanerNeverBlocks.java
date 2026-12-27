import java.lang.ref.Cleaner;

/**
 * Loops that register dropped objects and never block or yield themselves: the actions run
 * meanwhile, so the heap stays bounded. An action may register too, from the cleaner's thread. A
 * JVM's cleaner falls behind in such a loop, so this runs natively only. The argument divides the
 * number of rounds, for runs that collect at every allocation.
 */
public class CleanerNeverBlocks {
    static int total = 4_000_000;
    static int chain = 2_000;
    static volatile int ran;
    static volatile int links;

    static void link(Cleaner cleaner) {
        cleaner.register(new byte[1024], () -> {
            if (++links < chain) {
                // Twice, so that the second finds the cleaner with something to take.
                System.gc();
                link(cleaner);
                cleaner.register(new byte[64], () -> { });
            }
        });
    }

    public static void main(String[] args) throws InterruptedException {
        if (args.length > 0) {
            total /= Integer.parseInt(args[0]);
            chain /= Integer.parseInt(args[0]);
        }
        Cleaner cleaner = Cleaner.create();
        long most = 0;
        for (int i = 0; i < total; i++) {
            cleaner.register(new byte[64], () -> ran++);
            if (i % 100_000 == 0) {
                most = Math.max(most, Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
            }
        }
        // How many have run by now is the collector's affair; that most have is what counts.
        System.out.println("most ran in the loop " + (ran > total / 2));
        System.out.println("heap stayed small " + (most < 64 << 20));

        link(cleaner);
        while (links < chain) {
            System.gc();
            Thread.sleep(1);
        }
        System.out.println("chain complete " + (links == chain));
    }
}
