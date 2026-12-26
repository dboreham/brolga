import java.util.*;

/** The half-built zone a subclass keeps from setID, and what the 2-argument constructor shows. */
public class ZonePartialProbe {
    static SimpleTimeZone kept;

    static String state(SimpleTimeZone z) {
        return z == null ? "none" : z.toString().replaceFirst(".*?\\[", "[");
    }

    static class Spy extends SimpleTimeZone {
        Spy(int[] a) {
            super(a[0], "spy", a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[8], a[9], a[10], a[11]);
        }

        Spy(int raw) {
            super(raw, "two");
        }

        @Override public void setID(String id) {
            kept = this;
            System.out.println("    at setID " + state(this));
            super.setID(id);
        }
    }

    static void run(String label, int... a) {
        System.out.println(label);
        kept = null;
        try {
            new Spy(a);
            System.out.println("  ok " + state(kept));
        } catch (Exception e) {
            System.out.println("  " + e.getMessage() + " | " + state(kept));
        }
    }

    public static void main(String[] args) {
        // raw, sMonth, sDay, sDow, sTime, sMode, eMonth, eDay, eDow, eTime, eMode, savings
        run("good", 1234, 2, -8, -3, 100, 1, 10, -5, -4, 200, 2, 1800000);
        run("start month", 1234, 12, -8, -3, 100, 1, 10, -5, -4, 200, 2, 1800000);
        run("start time", 1234, 2, -8, -3, -1, 1, 10, -5, -4, 200, 2, 1800000);
        run("start dow", 1234, 2, -8, -9, 100, 1, 10, -5, -4, 200, 2, 1800000);
        run("start day", 1234, 2, -40, -3, 100, 1, 10, -5, -4, 200, 2, 1800000);
        run("end month", 1234, 2, -8, -3, 100, 1, 12, -5, -4, 200, 2, 1800000);
        run("end time", 1234, 2, -8, -3, 100, 1, 10, -5, -4, -1, 2, 1800000);
        run("end dow", 1234, 2, -8, -3, 100, 1, 10, -5, -9, 200, 2, 1800000);
        run("end day", 1234, 2, -8, -3, 100, 1, 10, -40, -4, 200, 2, 1800000);
        run("savings", 1234, 2, -8, -3, 100, 1, 10, -5, -4, 200, 2, -7);
        run("start day 0", 1234, 20, 0, -3, -1, 7, 10, -5, -4, 200, 2, 1800000);
        run("end day 0", 1234, 2, -8, -3, 100, 1, 20, 0, -9, -1, 9, 1800000);
        run("savings, day 0", 1234, 2, 0, -3, 100, 1, 10, 0, -4, 200, 2, 0);
        kept = null;
        new Spy(1234);
        System.out.println("  two-argument " + state(kept));

        System.out.println("offsets after a setter failed");
        for (int[] r : new int[][] {{12, 1, 1, 0}, {3, 1, 1, -1}, {3, 8, 9, 0}, {3, 99, 0, 0}}) {
            SimpleTimeZone z = new SimpleTimeZone(0, "f");
            z.setEndRule(9, 1, 1, 0);
            try {
                z.setStartRule(r[0], r[1], r[2], r[3]);
            } catch (Exception e) {
                System.out.println("  " + e.getMessage());
            }
            try {
                System.out.println("  use " + z.useDaylightTime() + " offsets " + z.getOffset(0L) + " "
                        + z.getOffset(1_720_000_000_000L));
            } catch (Exception e) {
                System.out.println("  getOffset " + e.getClass().getName() + " " + e.getMessage());
            }
        }
    }
}
