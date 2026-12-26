/**
 * Class initialization guards that arrive with inlined bodies. The methods of {@code Reads} are
 * small and need no initialization of their own, so each call of one brings a guard of the class
 * it reads into its caller.
 */
public class InlinedClassInitGuards {
    static class Branch {
        static int value;

        static {
            System.out.println("Branch initialized");
            value = 3;
        }
    }

    static class Late {
        static int value;

        static {
            System.out.println("Late initialized");
            value = 5;
        }
    }

    static class Failing {
        static int value;

        static {
            System.out.println("Failing initializes");
            if (System.nanoTime() != Long.MIN_VALUE + 1) {
                throw new IllegalStateException("refused");
            }
        }
    }

    static class TryFailing {
        static int value;

        static {
            System.out.println("TryFailing initializes");
            if (System.nanoTime() != Long.MIN_VALUE + 1) {
                throw new IllegalStateException("refused");
            }
        }
    }

    static class Parent {
        static int value;

        static {
            System.out.println("Parent initialized");
            value = 7;
        }
    }

    static class Child extends Parent {
        static int own;

        static {
            System.out.println("Child initialized");
            own = 11;
        }
    }

    static class First {
        static int value;

        static {
            System.out.println("First starts");
            value = Reads.second() + Reads.second() + 1;
            System.out.println("First ends " + value);
        }
    }

    static class Second {
        static int value;

        static {
            System.out.println("Second starts");
            value = Reads.first() + Reads.first() + 100;
            System.out.println("Second ends " + value);
        }
    }

    static class Reads {
        static int branch() {
            return Branch.value;
        }

        static int late() {
            return Late.value;
        }

        static int failing() {
            return Failing.value;
        }

        static int tryFailing() {
            return TryFailing.value;
        }

        static int parent() {
            return Parent.value;
        }

        static int child() {
            return Child.own;
        }

        static int first() {
            return First.value;
        }

        static int second() {
            return Second.value;
        }
    }

    /** The first call's guard stands for the other two. */
    static int straight() {
        return Reads.late() + Reads.late() + Reads.late();
    }

    /** The caller's own guard stands for the inlined one. */
    static int callerFirst() {
        return Late.value + Reads.late();
    }

    /** The inlined guard stands for the caller's own. */
    static int calleeFirst() {
        return Reads.late() + Late.value;
    }

    /** The guard in the branch does not stand for the one after it. */
    static int oneBranch(boolean first) {
        int sum = 0;
        if (first) {
            sum += Reads.branch();
        }
        sum += Reads.branch();
        return sum;
    }

    /** A guard of a subclass says nothing of the superclass. */
    static int subclassThenParent() {
        return Reads.child() + Reads.parent();
    }

    /** The second guard goes, and the first still throws what the initializer's failure calls for. */
    static int failing() {
        return Reads.failing() + Reads.failing();
    }

    /**
     * A guard inside a {@code try} fails into the handler, so the one after the block has no
     * guard over it on that path and stays.
     */
    static int afterTry() {
        int sum = 0;
        try {
            sum += TryFailing.value;
        } catch (ExceptionInInitializerError e) {
            System.out.println("caught " + e.getCause().getMessage());
        }
        sum += Reads.tryFailing();
        return sum;
    }

    /**
     * The inlined guard covers the one inside the {@code try}, which goes with its check of the
     * exception, while the division keeps the handler.
     */
    static int insideTry(int divisor) {
        int sum = Reads.late();
        try {
            sum += Late.value / divisor;
        } catch (ArithmeticException e) {
            sum += 1000;
        }
        return sum;
    }

    public static void main(String[] args) {
        System.out.println("branch " + oneBranch(false) + " " + oneBranch(true));
        System.out.println("straight " + straight());
        System.out.println("callerFirst " + callerFirst());
        System.out.println("calleeFirst " + calleeFirst());
        System.out.println("insideTry " + insideTry(1) + " " + insideTry(0));
        System.out.println("subclass " + subclassThenParent());
        for (int i = 0; i < 2; i++) {
            try {
                System.out.println(failing());
            } catch (ExceptionInInitializerError e) {
                System.out.println("error " + e.getCause().getMessage());
            } catch (NoClassDefFoundError e) {
                System.out.println("no class");
            }
        }
        try {
            System.out.println(afterTry());
        } catch (NoClassDefFoundError e) {
            System.out.println("no class after the block");
        }
        System.out.println("cycle " + First.value + " " + Second.value);
    }
}
