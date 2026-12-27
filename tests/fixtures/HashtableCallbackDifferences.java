import java.util.*;

/**
 * Where Hashtable and Properties differ from the JVM under a callback: after a hashCode that threw,
 * the JVM's Hashtable answers 0 for good; it runs out of memory when the table grows during
 * hashCode; its Properties counts mappings cleared out from under it when they share a place; and
 * its clone compares the keys of any number that share a hash code.
 */
public class HashtableCallbackDifferences {
    static Runnable onHash;
    static int hashes;
    static int equalsCalls;

    static final class V {
        @Override
        public int hashCode() {
            run();
            return 5;
        }
    }

    static final class K {
        @Override
        public int hashCode() {
            hashes++;
            run();
            return 1;
        }

        @Override
        public boolean equals(Object other) {
            equalsCalls++;
            return this == other;
        }
    }

    static void run() {
        Runnable run = onHash;
        if (run != null) {
            onHash = null;
            run.run();
        }
    }

    public static void main(String[] args) {
        Hashtable<Object, Object> table = new Hashtable<>();
        table.put("k", new V());
        onHash = () -> {
            throw new IllegalStateException();
        };
        try {
            table.hashCode();
        } catch (IllegalStateException e) {
            System.out.println("threw");
        }
        System.out.println("after the throw: " + table.hashCode());

        onHash = () -> {
            for (int i = 0; i < 40; i++) {
                table.put(i, i);
            }
        };
        System.out.println("grown during: " + table.hashCode() + ", after: " + (table.hashCode() != 0));

        Properties shared = new Properties();
        for (int i = 0; i < 3; i++) {
            shared.put(new K(), "v");
        }
        onHash = shared::clear;
        System.out.println("cleared during, one place: " + (shared.hashCode() == (1 ^ "v".hashCode())));

        for (int size : new int[] {8, 9, 20000}) {
            Properties many = new Properties();
            for (int i = 0; i < size; i++) {
                many.put(new K(), "v");
            }
            hashes = 0;
            equalsCalls = 0;
            Properties copy = (Properties) many.clone();
            System.out.println("clone of " + size + ": " + copy.size() + " keys, " + hashes + " hashCode, "
                    + equalsCalls + " equals");
        }
    }
}
