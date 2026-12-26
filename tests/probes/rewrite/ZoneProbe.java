import java.util.*;

/** SimpleTimeZone's argument checks, what a subclass sees, and what a failing setter leaves. */
public class ZoneProbe {
    static String of(Runnable r) {
        try {
            r.run();
            return "ok";
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    // rawOffset, startMonth, startDay, startDow, startTime, startMode, endMonth, endDay, endDow, endTime, endMode, savings
    static final int[] GOOD = {0, 2, 8, -1, 100, 0, 10, 1, -1, 100, 0, 3600000};

    static SimpleTimeZone make(int[] a) {
        return new SimpleTimeZone(a[0], "z", a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[8], a[9], a[10], a[11]);
    }

    static final String[] FAULT_NAMES = {"sMonth", "sDay", "sDow", "sTime", "sMode", "eMonth", "eDay", "eDow", "eTime",
            "eMode", "savings", "sWeek", "eWeek"};
    static final int[][] FAULTS = {{1, 12}, {2, 99}, {3, 9}, {4, -1}, {5, 7}, {6, -1}, {7, 98}, {8, 10}, {9, -2}, {10, 8},
            {11, -5}, {2, 9, 3, 1}, {7, -9, 8, 1}};

    static int[] with(int[] base, int fault) {
        int[] a = base.clone();
        for (int i = 0; i < FAULTS[fault].length; i += 2) {
            a[FAULTS[fault][i]] = FAULTS[fault][i + 1];
        }
        return a;
    }

    static class Spy extends SimpleTimeZone {
        Spy(int[] a) {
            super(a[0], "spy", a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[8], a[9], a[10], a[11]);
        }

        void seen(String what) {
            System.out.println("    " + what + " | " + super.toString().replaceFirst(".*?\\[", "["));
        }

        @Override public void setID(String id) { seen("setID " + id); super.setID(id); }
        @Override public void setRawOffset(int o) { seen("setRawOffset"); super.setRawOffset(o); }
        @Override public void setDSTSavings(int o) { seen("setDSTSavings " + o); super.setDSTSavings(o); }
        @Override public void setStartYear(int o) { seen("setStartYear"); super.setStartYear(o); }
        @Override public void setStartRule(int a, int b, int c, int d) { seen("setStartRule4"); super.setStartRule(a, b, c, d); }
        @Override public void setStartRule(int a, int b, int c) { seen("setStartRule3"); super.setStartRule(a, b, c); }
        @Override public void setStartRule(int a, int b, int c, int d, boolean e) { seen("setStartRule5"); super.setStartRule(a, b, c, d, e); }
        @Override public void setEndRule(int a, int b, int c, int d) { seen("setEndRule4"); super.setEndRule(a, b, c, d); }
        @Override public void setEndRule(int a, int b, int c) { seen("setEndRule3"); super.setEndRule(a, b, c); }
        @Override public void setEndRule(int a, int b, int c, int d, boolean e) { seen("setEndRule5"); super.setEndRule(a, b, c, d, e); }
        @Override public boolean useDaylightTime() { seen("useDaylightTime"); return super.useDaylightTime(); }
        @Override public int getRawOffset() { seen("getRawOffset"); return super.getRawOffset(); }
        @Override public int getDSTSavings() { seen("getDSTSavings"); return super.getDSTSavings(); }
    }

    static String state(SimpleTimeZone z) {
        return z.toString().replaceFirst(".*?,offset=", "offset=") + " hash=" + z.hashCode();
    }

    public static void main(String[] args) {
        System.out.println("== single faults");
        for (int i = 0; i < FAULTS.length; i++) {
            int[] a = with(GOOD, i);
            System.out.println(FAULT_NAMES[i] + ": " + of(() -> make(a)));
        }
        System.out.println("== pairs of faults");
        for (int i = 0; i < FAULTS.length; i++) {
            for (int j = i + 1; j < FAULTS.length; j++) {
                if (FAULTS[i][0] == FAULTS[j][0] || FAULTS[i].length > 2 && (FAULTS[j][0] == FAULTS[i][2])
                        || FAULTS[j].length > 2 && (FAULTS[i][0] == FAULTS[j][2] || FAULTS[i][0] == FAULTS[j][0])) {
                    continue;
                }
                int[] a = with(with(GOOD, i), j);
                System.out.println(FAULT_NAMES[i] + "+" + FAULT_NAMES[j] + ": " + of(() -> make(a)));
            }
        }
        System.out.println("== a day of 0 on one side, faults elsewhere");
        for (int side : new int[] {2, 7}) {
            int[] z = GOOD.clone();
            z[side] = 0;
            System.out.println("day0@" + side + " alone: " + of(() -> System.out.println("    " + state(make(z)))));
            for (int i = 0; i < FAULTS.length; i++) {
                if (FAULTS[i][0] == side || FAULTS[i].length > 2 && FAULTS[i][0] == side) {
                    continue;
                }
                int[] a = with(z, i);
                System.out.println("day0@" + side + " " + FAULT_NAMES[i] + ": " + of(() -> make(a)));
            }
        }
        int[] both = GOOD.clone();
        both[2] = 0;
        both[7] = 0;
        both[1] = 50;
        both[9] = -7;
        System.out.println("day0 both: " + of(() -> System.out.println("    " + state(make(both)))));
        both[10] = 9;
        System.out.println("day0 both bad mode: " + of(() -> make(both)));
        both[10] = 0;
        both[11] = 0;
        System.out.println("day0 both savings 0: " + of(() -> make(both)));

        System.out.println("== forms");
        int[][] forms = {{15, 0}, {1, 1}, {-1, 1}, {5, 7}, {-5, 7}, {8, -1}, {-8, -1}, {31, -7}, {-31, -7}, {0, 5}, {0, -5},
                {0, 99}, {-5, 0}, {6, 1}, {-6, 1}, {99, -1}, {-99, -1}, {5, -8}, {-5, -8}, {5, -99}, {5, Integer.MIN_VALUE},
                {-5, Integer.MIN_VALUE}, {40, Integer.MIN_VALUE}, {Integer.MIN_VALUE, -1}, {Integer.MIN_VALUE, 1},
                {Integer.MIN_VALUE, 0}, {Integer.MIN_VALUE, Integer.MIN_VALUE}, {-3, Integer.MIN_VALUE}};
        for (int[] f : forms) {
            int[] a = GOOD.clone();
            a[2] = f[0];
            a[3] = f[1];
            System.out.println("start " + f[0] + "," + f[1] + ": " + of(() -> System.out.println("    " + state(make(a)))));
            int[] b = GOOD.clone();
            b[7] = f[0];
            b[8] = f[1];
            System.out.println("end " + f[0] + "," + f[1] + ": " + of(() -> System.out.println("    " + state(make(b)))));
        }
        System.out.println("feb: " + of(() -> {
            int[] a = GOOD.clone();
            a[1] = 1;
            for (int day : new int[] {29, 30, -29, -30}) {
                a[2] = day;
                for (int dow : new int[] {0, -1}) {
                    a[3] = dow;
                    System.out.println("    " + day + "," + dow + " " + of(() -> make(a)));
                }
            }
        }));
        System.out.println("time bounds: " + of(() -> {
            for (int t : new int[] {0, 86_400_000, 86_400_001}) {
                int[] a = GOOD.clone();
                a[4] = t;
                System.out.println("    " + t + " " + of(() -> make(a)));
            }
        }));

        System.out.println("== subclass, good arguments");
        System.out.println(of(() -> new Spy(GOOD)));
        for (int i : new int[] {0, 4, 5, 9, 10}) {
            System.out.println("== subclass, " + FAULT_NAMES[i]);
            int[] a = with(GOOD, i);
            System.out.println(of(() -> new Spy(a)));
        }
        System.out.println("== subclass, day 0 start");
        int[] z = GOOD.clone();
        z[2] = 0;
        System.out.println(of(() -> new Spy(z)));
        System.out.println("== subclass, short constructors");
        System.out.println(of(() -> new SimpleTimeZone(0, "a", 2, 8, -1, 0, 10, 1, -1, 0) {
            @Override public void setID(String id) { System.out.println("    setID " + super.toString().replaceFirst(".*?\\[", "[")); super.setID(id); }
        }));

        System.out.println("== setters that fail");
        int[][] rules = {
                {12, 1, 1, 0}, {-1, 8, -1, 0}, {3, 99, 0, 0}, {3, 99, -1, 0}, {3, -99, -1, 0}, {3, 9, 1, 0}, {3, -9, 1, 0},
                {3, 8, 9, 0}, {3, 8, -9, 0}, {3, -8, -9, 0}, {3, 8, -1, -1}, {3, -8, -1, -1}, {12, -8, -1, -1}, {3, -8, -9, -1},
                {12, 99, 9, -1}, {3, 99, 9, -1}, {3, 99, 9, 0}, {3, 99, 1, 0}, {3, 0, 9, -1}, {12, 0, 1, 0}, {3, -1, 0, 0},
                {3, 5, 0, -1}, {3, 8, Integer.MIN_VALUE, 0}, {12, 8, -1, 0}, {3, 8, 8, -1},
        };
        for (int[] r : rules) {
            for (boolean end : new boolean[] {false, true}) {
                for (int before = 0; before < 3; before++) {
                    SimpleTimeZone t = before == 0 ? new SimpleTimeZone(0, "f") : make(GOOD);
                    if (before == 2) {
                        t = new SimpleTimeZone(0, "f");
                        if (end) {
                            t.setStartRule(5, 2, 3, 7);
                        } else {
                            t.setEndRule(5, 2, 3, 7);
                        }
                    }
                    SimpleTimeZone zone = t;
                    String out = of(() -> {
                        if (end) {
                            zone.setEndRule(r[0], r[1], r[2], r[3]);
                        } else {
                            zone.setStartRule(r[0], r[1], r[2], r[3]);
                        }
                    });
                    System.out.println((end ? "end " : "start ") + Arrays.toString(r) + " on " + before + ": " + out);
                    System.out.println("    " + state(zone));
                }
            }
        }
        System.out.println("== a day of 0 given to a setter");
        SimpleTimeZone t = make(GOOD);
        t.setStartRule(20, 0, -3, -9);
        System.out.println(state(t));
        t.setStartRule(2, 8, -1, 100);
        System.out.println(state(t));
        t.setEndRule(20, 0, -3, -9);
        System.out.println(state(t));
    }
}
