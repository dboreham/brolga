import java.util.SimpleTimeZone;

/**
 * SimpleTimeZone.hashCode on the JVM: whether two runs see the same number for the same zone, and
 * whether zones that are equal, or that differ in one thing, get the same number.
 */
public class ZoneHashProbe {
    static SimpleTimeZone plain() {
        return new SimpleTimeZone(3_600_000, "Z");
    }

    static SimpleTimeZone dst() {
        return new SimpleTimeZone(3_600_000, "Z", 2, -1, 1, 7_200_000, 9, -1, 1, 7_200_000);
    }

    static void pair(String label, SimpleTimeZone a, SimpleTimeZone b) {
        System.out.println(label + ": equals " + a.equals(b) + " sameRules " + a.hasSameRules(b)
                + " sameHash " + (a.hashCode() == b.hashCode()));
    }

    public static void main(String[] args) {
        System.out.println("numbers (compare two runs)");
        System.out.println("  plain " + plain().hashCode());
        System.out.println("  dst " + dst().hashCode());
        SimpleTimeZone a = plain();
        pair("two plain", plain(), plain());
        pair("two dst", dst(), dst());
        pair("clone", dst(), (SimpleTimeZone) dst().clone());

        a = plain();
        a.setStartRule(2, 1, 0, 0);
        pair("start rule only", a, plain());

        a = plain();
        a.setStartRule(2, 1, 0, 0);
        a.setEndRule(9, 1, 0, 0);
        a.setEndRule(9, 0, 0, 0);
        System.out.println("  cleared useDaylight " + a.useDaylightTime());
        pair("start set, end cleared", a, plain());

        a = dst();
        a.setStartRule(2, 0, 0, 0);
        pair("dst, start cleared", a, plain());

        a = plain();
        a.setEndRule(9, 1, 0, 0);
        pair("end rule only", a, plain());

        a = plain();
        a.setDSTSavings(1000);
        pair("savings without dst", a, plain());

        a = plain();
        a.setStartYear(1990);
        pair("start year without dst", a, plain());

        a = dst();
        a.setDSTSavings(1000);
        pair("savings with dst", a, dst());

        a = dst();
        a.setStartYear(1990);
        pair("start year with dst", a, dst());

        pair("time mode", new SimpleTimeZone(0, "Z", 2, 1, 0, 0, 0, 9, 1, 0, 0, 0, 3_600_000),
                new SimpleTimeZone(0, "Z", 2, 1, 0, 0, 2, 9, 1, 0, 0, 0, 3_600_000));

        pair("months swapped", new SimpleTimeZone(0, "Z", 2, 1, 0, 0, 9, 1, 0, 0),
                new SimpleTimeZone(0, "Z", 9, 1, 0, 0, 2, 1, 0, 0));

        a = plain();
        a.setID("Y");
        pair("other id", a, plain());

        a = plain();
        a.setRawOffset(0);
        pair("other raw offset", a, plain());

        a = dst();
        int before = a.hashCode();
        a.setEndRule(9, 0, 0, 0);
        System.out.println("number changes when a rule is cleared " + (before != a.hashCode()));
        pair("after clearing", a, plain());
    }
}
