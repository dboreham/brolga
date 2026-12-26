// The receiver check an inlined call leaves behind, where the proof of the receiver is only there
// after inlining: once two loads of a field are one value, or a loop's first iteration stands
// before it. Where an access on every path proved the receiver it needs no second test; where
// only one path did, the test stays and throws where the JVM throws.
public class ProvenReceivers {
    static final class Box {
        int value;

        Box(int value) {
            this.value = value;
        }

        int peek() {
            return value;
        }

        int one() {
            return 1;
        }
    }

    static final class Holder {
        final Box box;

        Holder(Box box) {
            this.box = box;
        }
    }

    // A class whose initializer is seen to run, so a loop that reads it holds a guard and has its
    // first iteration peeled off.
    static final class Step {
        static int by = announce();

        static int announce() {
            System.out.println("step ready");
            return 1;
        }
    }

    static int twice(Holder holder) {
        return holder.box.one() + holder.box.one();
    }

    static int onOnePath(Holder holder, boolean first) {
        int sum = 0;
        if (first) {
            sum += holder.box.one();
        }
        return sum + holder.box.one();
    }

    static int inLoop(Box box, int count) {
        int sum = 0;
        for (int i = 0; i < count; i++) {
            sum += box.peek() + Step.by;
        }
        return sum;
    }

    public static void main(String[] args) {
        for (Box box : new Box[] {new Box(7), null}) {
            Holder holder = new Holder(box);
            try {
                System.out.println(twice(holder));
            } catch (NullPointerException e) {
                System.out.println("twice threw");
            }
            for (boolean first : new boolean[] {true, false}) {
                try {
                    System.out.println(onOnePath(holder, first));
                } catch (NullPointerException e) {
                    System.out.println("onOnePath threw");
                }
            }
            for (int count : new int[] {5, 0}) {
                try {
                    System.out.println(inLoop(box, count));
                } catch (NullPointerException e) {
                    System.out.println("inLoop threw");
                }
            }
        }
    }
}
