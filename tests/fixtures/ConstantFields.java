import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/** Fields of the object a static holds, where they are constants and where they only look so. */
public class ConstantFields {
    static class Base {
        final int width;
        final long mask;

        Base(int width, long mask) {
            this.width = width;
            this.mask = mask;
        }
    }

    /** One constructor passes constants on to another, which passes them to the superclass. */
    static final class Shape extends Base {
        static final Shape SQUARE = new Shape(4);
        final boolean closed;

        Shape(int sides) {
            this(sides, true);
        }

        Shape(int sides, boolean closed) {
            super(sides, 0xffL);
            this.closed = closed;
        }
    }

    static final class Gauge {
        static final Gauge ONE = new Gauge(10, 3);
        /** A second object of the class, with other values. */
        static Gauge other = new Gauge(20, 5);

        final int limit;
        /** Written again after construction. */
        int level;

        Gauge(int limit, int level) {
            this.limit = limit;
            this.level = level;
        }

        void raise() {
            level++;
        }
    }

    /** What a constructor computes, or writes on one path only, is not a constant. */
    static final class Computed {
        static final Computed EVEN = new Computed(6);
        final int half;
        int parity;

        Computed(int n) {
            half = n / 2;
            if ((n & 1) == 0) {
                parity = 1;
            }
        }
    }

    enum Planet {
        NEAR(3),
        FAR(9);

        final int moons;

        Planet(int moons) {
            this.moons = moons;
        }
    }

    /** Only the constructor writes these by name; handles write them later. */
    static final class Dial {
        static final Dial MAIN = new Dial(7, 11);
        static Dial spare = new Dial(8, 12);

        int turn;
        int notch;

        Dial(int turn, int notch) {
            this.turn = turn;
            this.notch = notch;
        }
    }

    /** A constructor writes the field of another object of its class. */
    static final class Peer {
        static final Peer FIRST = new Peer();

        int rank;

        Peer() {
            rank = 1;
        }

        Peer(Peer older) {
            older.rank = 5;
        }
    }

    /** A constructor writes one field twice. */
    static final class Twice {
        static final Twice ONE = new Twice();

        int rank;

        Twice() {
            rank = 1;
            rank = 2;
        }
    }

    static final class Settings {
        final int size;

        Settings(int size) {
            this.size = size;
        }
    }

    /** Reads its static before the initializer has stored it. */
    static final class Early {
        static final int SEEN;
        static final Settings SETTINGS;

        static {
            SEEN = peek();
            SETTINGS = new Settings(5);
        }

        static int peek() {
            try {
                return SETTINGS.size;
            } catch (NullPointerException e) {
                return -1;
            }
        }
    }

    static int square() {
        return Shape.SQUARE.width * 100 + (int) Shape.SQUARE.mask + (Shape.SQUARE.closed ? 1000 : 0);
    }

    static int gauges() {
        return Gauge.ONE.limit * 1000 + Gauge.ONE.level * 100 + Gauge.other.limit;
    }

    static int computed() {
        return Computed.EVEN.half * 10 + Computed.EVEN.parity;
    }

    static int moons() {
        return Planet.NEAR.moons * 10 + Planet.FAR.moons + Planet.FAR.ordinal();
    }

    static int peers() {
        return Peer.FIRST.rank;
    }

    static int twice() {
        return Twice.ONE.rank;
    }

    static int size() {
        return Early.SETTINGS.size;
    }

    static int dials() {
        return Dial.MAIN.turn * 10000 + Dial.MAIN.notch * 100 + Dial.spare.turn;
    }

    /** One handle of a field named by a constant, one by a name made here, and one of a static. */
    static void turnDials(String fieldName) throws ReflectiveOperationException {
        System.out.println("dials " + dials());
        VarHandle turn = MethodHandles.lookup().findVarHandle(Dial.class, "turn", int.class);
        turn.set(Dial.MAIN, 21);
        System.out.println("dials " + dials());
        VarHandle notch = MethodHandles.lookup().findVarHandle(Dial.class, fieldName, int.class);
        System.out.println("was " + (int) notch.getAndAdd(Dial.MAIN, 4));
        System.out.println("dials " + dials());
        VarHandle spare = MethodHandles.lookup().findStaticVarHandle(Dial.class, "spare", Dial.class);
        spare.set(new Dial(9, 13));
        System.out.println("dials " + dials());
    }

    static long layouts(MemorySegment segment) {
        ValueLayout.OfInt big = ValueLayout.JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN);
        long sum = 0;
        for (int i = 0; i < 4; i++) {
            segment.set(ValueLayout.JAVA_INT, 4L * i, i + 1);
            sum += segment.get(ValueLayout.JAVA_INT, 4L * i);
            sum += segment.get(big, 4L * i);
            sum += segment.get(ValueLayout.JAVA_INT_UNALIGNED, 4L * i);
        }
        try {
            segment.get(ValueLayout.JAVA_INT, 2);
        } catch (IllegalArgumentException e) {
            System.out.println("misaligned");
        }
        sum += segment.get(ValueLayout.JAVA_INT_UNALIGNED, 2);
        return sum;
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        System.out.println("square " + square());
        for (int i = 0; i < 3; i++) {
            System.out.println("gauges " + gauges());
            Gauge.ONE.raise();
        }
        Gauge.other = new Gauge(30, 7);
        System.out.println("replaced " + gauges());
        System.out.println("peer " + peers());
        new Peer(Peer.FIRST);
        System.out.println("peer " + peers());
        System.out.println("twice " + twice());
        System.out.println("computed " + computed());
        System.out.println("moons " + moons());
        System.out.println("early " + Early.SEEN + " then " + size());
        turnDials(args.length == 0 ? "not".concat("ch") : args[0]);
        try (Arena arena = Arena.ofConfined()) {
            System.out.println("layouts " + layouts(arena.allocate(16, 8)));
        }
    }
}
