import java.util.ArrayList;
import java.util.List;

/** Static fields of another class read in a loop and on every way out of it (JLS 12.4.1). */
public class ClassInitLoopExits {
    static int[] missing;
    static int runs;

    static class Names {
        static final List<String> LIST = new ArrayList<>(List.of("a", "b"));
        static { runs++; }
    }

    static class Late {
        static int size = 3;
        static { System.out.println("Late starts"); }
    }

    static class Failing {
        static int size = 10;
        static { size += missing.length; }
    }

    static class Either {
        static int size = 5;
        static { System.out.println("Either starts"); }
    }

    static class EitherFails {
        static int size = 5;
        static { size += missing.length; }
    }

    static void returnsFromTry(int limit) {
        for (int i = 0; i < 4; i++) {
            try {
                if (Names.LIST.size() == i + limit) return;
                System.out.println(Integer.parseInt("x" + i));
            } catch (NumberFormatException e) {
                System.out.println(e.getMessage());
            } finally {
                System.out.println("finally " + i + " " + Names.LIST.size());
            }
        }
    }

    static int breaksOut(int stop) {
        int sum = 0;
        while (true) {
            sum += Late.size;
            if (sum > stop) break;
            if (sum == 6) return sum + Late.size;
        }
        return sum - Late.size;
    }

    static void fails() {
        for (int i = 0; i < 3; i++) {
            try {
                if (i + 1 == Failing.size) return;
            } catch (Error e) {
                System.out.println(e.getClass().getName());
            } finally {
                try {
                    System.out.println(Failing.size);
                } catch (Error e) {
                    System.out.println("again " + e.getClass().getName());
                }
            }
        }
    }

    // Each branch makes the class ready, and neither dominates what follows.
    static int either(boolean left) {
        int size = left ? Either.size : Either.size * 2;
        return size + Either.size;
    }

    // One branch goes on after the initializer failed, so the last read has to throw.
    static int eitherFails(boolean left) {
        int size = 0;
        if (left) {
            size = EitherFails.size;
        } else {
            try {
                size = EitherFails.size * 2;
            } catch (Error e) {
                System.out.println("caught " + e.getClass().getName());
            }
        }
        return size + EitherFails.size;
    }

    static int nested(int rows, int stop) {
        int seen = 0;
        outer:
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < rows; c++) {
                seen += Names.LIST.size();
                if (seen == stop) break outer;
                if (seen > 100) throw new IllegalStateException("seen " + Names.LIST.size());
            }
        }
        return seen + Names.LIST.size();
    }

    static class Lazy {
        static int count;
        static { count = 7; System.out.println("Lazy starts"); }
    }

    // No iteration may run, so the read behind the loop needs its own check.
    static int maybeNone(int n) {
        int sum = 0;
        for (int i = 0; i < n; i++) sum += Lazy.count;
        return sum + Lazy.count;
    }

    public static void main(String[] args) {
        returnsFromTry(9);
        returnsFromTry(1);
        System.out.println("runs " + runs);
        System.out.println(breaksOut(4) + " " + breaksOut(100));
        fails();
        System.out.println(either(args.length == 0) + " " + either(args.length != 0));
        for (boolean left : new boolean[] {false, true}) {
            try {
                System.out.println(eitherFails(left));
            } catch (Error e) {
                System.out.println("thrown " + e.getClass().getName());
            }
        }
        System.out.println(nested(3, 8) + " " + nested(3, 99));
        try {
            nested(9, 1);
        } catch (IllegalStateException e) {
            System.out.println(e.getMessage());
        }
        System.out.println(maybeNone(args.length) + " " + maybeNone(2));
    }
}
