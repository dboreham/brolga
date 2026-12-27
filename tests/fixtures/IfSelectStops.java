/**
 * Small ifs beside what must stay a jump: a signal check at a back edge and a throw. The hook makes
 * loops check for signals. Without `MODE` every loop ends and prints its result. Each mode is a loop
 * that only a signal ends.
 */
public class IfSelectStops {
    static boolean forever = true;
    static int sink;

    static int besideBackEdge(int[] a, int k, int step) {
        int n = 0;
        for (int i = 0; i < a.length; i += step) {
            if (a[i] < k) {
                n++;
            }
        }
        return n;
    }

    static int continuing(int[] a, int k, int step) {
        int n = 0;
        int m = 0;
        for (int i = 0; i < a.length; i += step) {
            if (a[i] < k) {
                n++;
                continue;
            }
            m++;
        }
        return n * 1000 + m;
    }

    /** The inner side throws, so both ifs around it stay. The one after them converts. */
    static int nestedThrow(int[] a, int limit, int step) {
        int n = 0;
        int m = 0;
        for (int i = 0; i < a.length; i += step) {
            if (a[i] > 0) {
                if (a[i] > limit) {
                    throw new IllegalStateException("over at " + i);
                }
                n++;
            }
            if (a[i] < 0) {
                m++;
            }
        }
        return n * 1000 + m;
    }

    static void spinBesideBackEdge() {
        int n = 0;
        int i = 0;
        while (forever) {
            i++;
            if ((i & 1) == 0) {
                n++;
            }
        }
        sink = n;
    }

    static void spinContinuing() {
        int n = 0;
        int m = 0;
        int i = 0;
        while (forever) {
            if ((i++ & 1) == 0) {
                n++;
                continue;
            }
            m++;
        }
        sink = n + m;
    }

    static void spinNestedThrow(int never) {
        int n = 0;
        int i = 0;
        while (forever) {
            i++;
            if (i > 0) {
                if (i == never) {
                    throw new IllegalStateException();
                }
                n++;
            }
        }
        sink = n;
    }

    static void ready() {
        System.out.println("ready");
        System.out.flush();
    }

    public static void main(String[] args) {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
        String mode = System.getenv("MODE");
        if (mode != null) {
            ready();
            switch (mode) {
                case "besideBackEdge" -> spinBesideBackEdge();
                case "continuing" -> spinContinuing();
                case "nestedThrow" -> spinNestedThrow(args.length);
                default -> throw new IllegalArgumentException(mode);
            }
            return;
        }
        int[] a = new int[100];
        for (int i = 0; i < a.length; i++) {
            a[i] = (i * 37) % 101 - 50;
        }
        for (int step = 1; step <= 3; step++) {
            System.out.println(besideBackEdge(a, 0, step) + " " + continuing(a, 7, step) + " "
                    + nestedThrow(a, 50, step));
            try {
                System.out.println(nestedThrow(a, 20, step));
            } catch (IllegalStateException e) {
                System.out.println(e.getMessage());
            }
        }
    }
}
