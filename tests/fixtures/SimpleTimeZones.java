import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.Map;
import java.util.SimpleTimeZone;
import java.util.TimeZone;

/**
 * SimpleTimeZone: its rules for every kind of day and time mode, northern and southern
 * hemispheres, the setters, the argument checks, and use as the default zone and in a calendar.
 * Transitions print as the instants where the offset changes, found by stepping a quarter hour.
 */
public class SimpleTimeZones {
    interface Step {
        Object run() throws Exception;
    }

    static void show(String label, Step step) {
        try {
            System.out.println(label + ": " + step.run());
        } catch (Exception e) {
            // The JDK's helpful messages for implicit null dereferences are not part of the behaviour under test.
            boolean implicit = e instanceof NullPointerException;
            System.out.println(label + ": " + e.getClass().getName() + (implicit ? "" : ": " + e.getMessage()));
        }
    }

    static final int HOUR = 3_600_000;
    static final long DAY = 86_400_000L;

    static String hours(long millis) {
        return String.valueOf(millis / 3_600_000.0);
    }

    /** The instants in [fromYear, toYear) where the offset changes. */
    static void transitions(String label, TimeZone zone, int fromYear, int toYear) {
        long from = utc(fromYear, 0, 1);
        long to = utc(toYear, 0, 1);
        StringBuilder sb = new StringBuilder(label + ":");
        int previous = zone.getOffset(from);
        sb.append(" start=").append(hours(previous));
        for (long t = from + 900_000; t < to; t += 900_000) {
            int offset = zone.getOffset(t);
            if (offset != previous) {
                sb.append(' ').append(new Date(t).toGMTString()).append("->").append(hours(offset));
                previous = offset;
            }
        }
        System.out.println(sb);
    }

    static long utc(int year, int month, int day) {
        return Date.UTC(year - 1900, month, day, 0, 0, 0);
    }

    static SimpleTimeZone la() {
        return new SimpleTimeZone(-28800000, "LA", Calendar.MARCH, 8, -Calendar.SUNDAY, 7200000,
                Calendar.NOVEMBER, 1, -Calendar.SUNDAY, 7200000, HOUR);
    }

    static SimpleTimeZone paris() {
        return new SimpleTimeZone(HOUR, "Paris", Calendar.MARCH, -1, Calendar.SUNDAY, HOUR,
                SimpleTimeZone.UTC_TIME, Calendar.OCTOBER, -1, Calendar.SUNDAY, HOUR,
                SimpleTimeZone.UTC_TIME, HOUR);
    }

    static SimpleTimeZone sydney() {
        return new SimpleTimeZone(10 * HOUR, "Sydney", Calendar.OCTOBER, 1, Calendar.SUNDAY,
                2 * HOUR, SimpleTimeZone.STANDARD_TIME, Calendar.APRIL, 1, Calendar.SUNDAY,
                2 * HOUR, SimpleTimeZone.STANDARD_TIME, HOUR);
    }

    /** raw, then month, day, weekday, time and mode of the start and of the end, then the saving. */
    static final int[] RULES = {1234, 2, -8, -3, 100, 1, 10, -5, -4, 200, 2, 1_800_000};

    static int[] rules(int... changes) {
        int[] a = RULES.clone();
        for (int i = 0; i < changes.length; i += 2) {
            a[changes[i]] = changes[i + 1];
        }
        return a;
    }

    static SimpleTimeZone kept;

    /** A zone that keeps itself when its constructor first calls it. */
    static final class Kept extends SimpleTimeZone {
        Kept(int[] a) {
            super(a[0], "kept", a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[8], a[9], a[10], a[11]);
        }

        Kept(int raw) {
            super(raw, "two");
        }

        @Override
        public void setID(String id) {
            kept = this;
            System.out.println("  at setID " + state(this));
            super.setID(id);
        }
    }

    static String state(SimpleTimeZone zone) {
        String s = zone.toString();
        return s.substring(s.indexOf('['));
    }

    static void constructed(String label, int... changes) {
        kept = null;
        show(label, () -> {
            new Kept(rules(changes));
            return "ok";
        });
        System.out.println("  left " + state(kept));
    }

    static void constructorOrder() {
        constructed("good");
        constructed("start month", 1, 12);
        constructed("start month and time", 1, -1, 4, -1);
        constructed("start time and weekday", 4, -1, 3, -9);
        constructed("start weekday and day", 3, -9, 2, -40);
        constructed("start day", 2, -40);
        constructed("start and end", 2, 40, 6, 12);
        constructed("end month", 6, -1);
        constructed("end time", 9, 86_400_001);
        constructed("end weekday", 8, -9);
        constructed("end day", 7, -40);
        constructed("end and saving", 7, -40, 11, 0);
        constructed("saving", 11, -7);
        constructed("start day 0", 1, 20, 2, 0, 4, -1, 5, 7);
        constructed("end day 0", 6, 20, 7, 0, 8, -9, 9, -1, 10, 9);
        constructed("both days 0 and no saving", 2, 0, 7, 0, 11, 0);
        constructed("modes that name none", 5, 7, 10, -1);
        constructed("weekday of the smallest int", 3, Integer.MIN_VALUE, 8, Integer.MIN_VALUE);
        constructed("start day of the smallest int", 2, Integer.MIN_VALUE, 3, -1);
        constructed("start week of the smallest int", 2, Integer.MIN_VALUE, 3, 1);
        show("two arguments", () -> state(new Kept(1234)));

        // What a setter that throws leaves behind, on a zone with both rules.
        int[][] bad = {{12, 1, 1, 0}, {3, 8, -1, -1}, {3, 8, 9, 0}, {3, 8, -9, 0}, {3, -8, -9, 0}, {3, 99, 0, 0},
                {3, -99, -1, 0}, {3, 9, 1, 0}, {3, 0, 9, -1}, {3, 8, Integer.MIN_VALUE, 0}};
        for (int[] r : bad) {
            for (int zone = 0; zone < 2; zone++) {
                SimpleTimeZone start = zone == 0 ? new SimpleTimeZone(0, "f") : la();
                SimpleTimeZone end = zone == 0 ? new SimpleTimeZone(0, "f") : la();
                show("set start " + r[0] + " " + r[1] + " " + r[2] + " " + r[3], () -> {
                    start.setStartRule(r[0], r[1], r[2], r[3]);
                    return "ok";
                });
                System.out.println("  " + state(start));
                show("set end " + r[0] + " " + r[1] + " " + r[2] + " " + r[3], () -> {
                    end.setEndRule(r[0], r[1], r[2], r[3]);
                    return "ok";
                });
                System.out.println("  " + state(end));
            }
        }
    }

    static SimpleTimeZone plain() {
        return new SimpleTimeZone(HOUR, "Plain");
    }

    static SimpleTimeZone daylight() {
        return new SimpleTimeZone(HOUR, "Plain", Calendar.MARCH, -1, Calendar.SUNDAY, 2 * HOUR,
                Calendar.OCTOBER, -1, Calendar.SUNDAY, 2 * HOUR);
    }

    static void hashed(String label, SimpleTimeZone a, SimpleTimeZone b) {
        System.out.println(label + ": equals " + a.equals(b) + " same hash " + (a.hashCode() == b.hashCode())
                + " found " + new HashMap<>(Map.of(b, "it")).containsKey(a));
    }

    /**
     * Equal zones have the same hash code, whatever is left of a rule in one without daylight
     * saving time. The number itself is not printed, and of unequal zones only those are
     * compared whose numbers differ on the JVM too (tests/probes/rewrite/ZoneHashProbe.java).
     */
    static void hashCodes() {
        hashed("two zones alike", daylight(), daylight());
        hashed("a clone", daylight(), (SimpleTimeZone) daylight().clone());

        SimpleTimeZone zone = plain();
        zone.setStartRule(Calendar.MARCH, 1, 0, 0);
        hashed("a start rule alone", zone, plain());

        zone = daylight();
        zone.setEndRule(Calendar.OCTOBER, 0, 0, 0);
        hashed("a cleared end rule", zone, plain());

        zone = daylight();
        zone.setStartRule(Calendar.MARCH, 0, 0, 0);
        hashed("a cleared start rule", zone, plain());

        zone = plain();
        zone.setEndRule(Calendar.OCTOBER, 1, 0, 0);
        hashed("an end rule alone", zone, plain());

        zone = plain();
        zone.setDSTSavings(1000);
        hashed("a saving without rules", zone, plain());

        zone = plain();
        zone.setStartYear(1990);
        hashed("a start year without rules", zone, plain());

        SimpleTimeZone march = new SimpleTimeZone(0, "Z", Calendar.MARCH, 1, 0, 0, Calendar.OCTOBER, 1, 0, 0);
        SimpleTimeZone october = new SimpleTimeZone(0, "Z", Calendar.OCTOBER, 1, 0, 0, Calendar.MARCH, 1, 0, 0);
        hashed("rules swapped", march, october);
        zone = plain();
        zone.setID("Other");
        hashed("another ID", zone, plain());
        zone = plain();
        zone.setRawOffset(0);
        hashed("another raw offset", zone, plain());
    }

    // A start rule refused before its form is read leaves the zone with daylight saving time and a start
    // that has none. getOffset still answers, and takes the month's first day.
    static void refusedStarts() {
        for (int month : new int[] {Calendar.APRIL, Calendar.JULY}) {
            SimpleTimeZone zone = new SimpleTimeZone(0, "Refused");
            show("refused start " + month, () -> {
                zone.setStartRule(month, 15, -1);
                return "set";
            });
            zone.setEndRule(Calendar.OCTOBER, 10, HOUR);
            for (int at = Calendar.JANUARY; at <= Calendar.DECEMBER; at++) {
                int m = at;
                show("refused start " + month + " month " + at, () -> zone.getOffset(1, 2020, m, 1, 1, 2 * HOUR)
                        + " " + zone.getOffset(1, 2021, m, 28, 1, 2 * HOUR));
            }
            show("refused start " + month + " instant", () -> zone.getOffset(1_595_000_000_000L));
        }
    }

    public static void main(String[] args) {
        refusedStarts();
        hashCodes();
        constructorOrder();
        SimpleTimeZone la = la();
        SimpleTimeZone paris = paris();
        SimpleTimeZone sydney = sydney();
        SimpleTimeZone exact = new SimpleTimeZone(0, "Exact", Calendar.MARCH, 15, 0, 3 * HOUR,
                Calendar.SEPTEMBER, 20, 0, 4 * HOUR);
        SimpleTimeZone before = new SimpleTimeZone(2 * HOUR, "Before", Calendar.MARCH, -21,
                -Calendar.WEDNESDAY, 0, Calendar.OCTOBER, -31, -Calendar.FRIDAY, 5 * HOUR);
        SimpleTimeZone lordHowe = new SimpleTimeZone(10 * HOUR + 1_800_000, "LordHowe",
                Calendar.OCTOBER, 1, Calendar.SUNDAY, 2 * HOUR, Calendar.APRIL, 1, Calendar.SUNDAY,
                2 * HOUR, 1_800_000);
        SimpleTimeZone wall = new SimpleTimeZone(-5 * HOUR, "Wall", Calendar.MARCH, 8,
                -Calendar.SUNDAY, 2 * HOUR, SimpleTimeZone.WALL_TIME, Calendar.NOVEMBER, 1,
                -Calendar.SUNDAY, 2 * HOUR, SimpleTimeZone.WALL_TIME, HOUR);
        SimpleTimeZone standard = new SimpleTimeZone(-5 * HOUR, "Standard", Calendar.MARCH, 8,
                -Calendar.SUNDAY, 2 * HOUR, SimpleTimeZone.STANDARD_TIME, Calendar.NOVEMBER, 1,
                -Calendar.SUNDAY, 2 * HOUR, SimpleTimeZone.STANDARD_TIME, HOUR);
        SimpleTimeZone utcMode = new SimpleTimeZone(-5 * HOUR, "UtcMode", Calendar.MARCH, 8,
                -Calendar.SUNDAY, 2 * HOUR, SimpleTimeZone.UTC_TIME, Calendar.NOVEMBER, 1,
                -Calendar.SUNDAY, 2 * HOUR, SimpleTimeZone.UTC_TIME, HOUR);
        SimpleTimeZone late = new SimpleTimeZone(HOUR, "Late", Calendar.MARCH, 10, 0, 86_399_999,
                Calendar.OCTOBER, 10, 0, 0);
        SimpleTimeZone plain = new SimpleTimeZone(19_800_000, "Plain");

        TimeZone[] zones = {la, paris, sydney, exact, before, lordHowe, wall, standard, utcMode, late, plain};
        for (TimeZone zone : zones) {
            System.out.println(zone);
            transitions(zone.getID() + " 1969-1972", zone, 1969, 1972);
            transitions(zone.getID() + " 2023-2026", zone, 2023, 2026);
            transitions(zone.getID() + " 2100", zone, 2100, 2101);
            SimpleTimeZone s = (SimpleTimeZone) zone;
            System.out.println(zone.getID() + ": raw=" + s.getRawOffset() + " saving=" + s.getDSTSavings()
                    + " use=" + s.useDaylightTime() + " observes=" + s.observesDaylightTime());
        }

        // The six-argument offset, which takes local standard fields.
        for (TimeZone zone : new TimeZone[] {la, paris, sydney}) {
            for (int[] day : new int[][] {{3, 15}, {6, 1}, {9, 31}, {10, 7}, {0, 1}}) {
                int month = day[0];
                int date = day[1];
                for (int millis : new int[] {0, HOUR, 3 * HOUR, 12 * HOUR, 86_399_999}) {
                    int dow = (int) ((Date.UTC(2024 - 1900, month, date, 0, 0, 0) / DAY + 4) % 7) + 1;
                    System.out.println(zone.getID() + " " + month + "/" + date + " " + millis + ": "
                            + zone.getOffset(GregorianCalendar.AD, 2024, month, date, dow, millis));
                }
            }
        }
        show("offset bc", () -> la.getOffset(GregorianCalendar.BC, 2024, 5, 5, 3, 0));
        show("offset era 2", () -> la.getOffset(2, 2024, 5, 5, 3, 0));
        show("offset month 12", () -> la.getOffset(1, 2024, 12, 5, 3, 0));
        show("offset month -1", () -> la.getOffset(1, 2024, -1, 5, 3, 0));
        show("offset day 0", () -> la.getOffset(1, 2024, 5, 0, 3, 0));
        show("offset day 32", () -> la.getOffset(1, 2024, 5, 32, 3, 0));
        show("offset feb 30", () -> la.getOffset(1, 2024, 1, 30, 3, 0));
        show("offset feb 29 2023", () -> la.getOffset(1, 2023, 1, 29, 3, 0));
        show("offset dow 0", () -> la.getOffset(1, 2024, 5, 5, 0, 0));
        show("offset dow 8", () -> la.getOffset(1, 2024, 5, 5, 8, 0));
        show("offset millis -1", () -> la.getOffset(1, 2024, 5, 5, 3, -1));
        show("offset millis day", () -> la.getOffset(1, 2024, 5, 5, 3, 86_400_000));
        show("offset wrong dow", () -> la.getOffset(1, 2024, 5, 5, 1, 0));

        // Argument checks.
        show("month 12", () -> new SimpleTimeZone(0, "x", 12, 1, 0, 0, 1, 1, 0, 0));
        show("month -1", () -> new SimpleTimeZone(0, "x", -1, 1, 0, 0, 1, 1, 0, 0));
        show("end month 12", () -> new SimpleTimeZone(0, "x", 1, 1, 0, 0, 12, 1, 0, 0));
        show("day 0", () -> new SimpleTimeZone(0, "x", 1, 0, 0, 0, 2, 1, 0, 0));
        show("day 32", () -> new SimpleTimeZone(0, "x", 0, 32, 0, 0, 2, 1, 0, 0));
        show("day 32 april", () -> new SimpleTimeZone(0, "x", 3, 31, 0, 0, 5, 1, 0, 0));
        show("day -32", () -> new SimpleTimeZone(0, "x", 0, -32, -1, 0, 2, 1, 0, 0));
        show("day -1 dow 0", () -> new SimpleTimeZone(0, "x", 0, -1, 0, 0, 2, 1, 0, 0));
        show("day 5 dow 8", () -> new SimpleTimeZone(0, "x", 0, 5, 8, 0, 2, 1, 0, 0));
        show("day 5 dow -8", () -> new SimpleTimeZone(0, "x", 0, 5, -8, 0, 2, 1, 0, 0));
        show("day -5 dow 1", () -> new SimpleTimeZone(0, "x", 3, -5, 1, 0, 5, 1, 0, 0));
        show("day -5 dow -1", () -> new SimpleTimeZone(0, "x", 3, -5, -1, 0, 5, 1, 0, 0));
        show("day -1 dow 3", () -> new SimpleTimeZone(0, "x", 0, -1, 3, 0, 2, 1, 0, 0));
        show("day 29 feb", () -> new SimpleTimeZone(0, "x", 1, 29, 0, 0, 2, 1, 0, 0));
        show("day 30 feb", () -> new SimpleTimeZone(0, "x", 1, 30, 0, 0, 2, 1, 0, 0));
        show("time -1", () -> new SimpleTimeZone(0, "x", 0, 1, 0, -1, 2, 1, 0, 0));
        show("time day", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 86_400_000, 2, 1, 0, 0));
        show("time two days", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 172_800_000, 2, 1, 0, 0));
        show("time 100 hours", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 100 * HOUR, 2, 1, 0, 0));
        show("end time -1", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 2, 1, 0, -1));
        show("end time day", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 2, 1, 0, 86_400_000));
        show("mode 3", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 3, 2, 1, 0, 0, 0, 0));
        show("mode -1", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, -1, 2, 1, 0, 0, 0, 0));
        show("end mode 3", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 0, 2, 1, 0, 0, 3, 0));
        show("savings 0", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 2, 1, 0, 0, 0));
        show("savings -1", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 2, 1, 0, 0, -HOUR));
        show("savings big", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 2, 1, 0, 0, 30 * HOUR).getDSTSavings());
        show("null id", () -> new SimpleTimeZone(0, null));
        show("null id rules", () -> new SimpleTimeZone(0, null, 0, 1, 0, 0, 2, 1, 0, 0));
        show("raw big", () -> new SimpleTimeZone(Integer.MAX_VALUE, "x").getRawOffset());
        show("start rule 3 bad month", () -> { new SimpleTimeZone(0, "x").setStartRule(12, 1, 0); return "ok"; });
        show("start rule 3 bad day", () -> { new SimpleTimeZone(0, "x").setStartRule(0, 32, 0); return "ok"; });
        show("start rule 4 bad dow", () -> { new SimpleTimeZone(0, "x").setStartRule(0, 1, 9, 0); return "ok"; });
        show("start rule 5 bad time", () -> { new SimpleTimeZone(0, "x").setStartRule(0, 1, 1, -1, true); return "ok"; });
        show("end rule 3 bad month", () -> { new SimpleTimeZone(0, "x").setEndRule(-1, 1, 0); return "ok"; });
        show("end rule 4 bad dow", () -> { new SimpleTimeZone(0, "x").setEndRule(0, 1, -9, 0); return "ok"; });
        show("end rule 5 bad dow", () -> { new SimpleTimeZone(0, "x").setEndRule(0, 1, 0, 0, true); return "ok"; });
        show("end rule 5 dow -1", () -> { new SimpleTimeZone(0, "x").setEndRule(0, 1, -1, 0, true); return "ok"; });
        show("start rule 5 dow 9", () -> { new SimpleTimeZone(0, "x").setStartRule(0, 1, 9, 0, true); return "ok"; });
        show("negative day with after", () -> { new SimpleTimeZone(0, "x").setStartRule(3, -1, 2, 0, true); return "ok"; });

        // Setters change what the offset is and what use means.
        SimpleTimeZone s = new SimpleTimeZone(HOUR, "Set");
        show("fresh use", () -> s.useDaylightTime() + " " + s.getDSTSavings() + " " + s.observesDaylightTime());
        s.setStartRule(Calendar.APRIL, 1, Calendar.SUNDAY, 2 * HOUR, true);
        show("start only use", () -> s.useDaylightTime() + " " + s.getDSTSavings());
        show("start only in daylight", () -> s.inDaylightTime(new Date(utc(2024, 6, 1))) + " " + s.getOffset(utc(2024, 6, 1)));
        s.setEndRule(Calendar.OCTOBER, 5, Calendar.SUNDAY, 2 * HOUR, false);
        transitions("set after before", s, 2024, 2026);
        show("set use", () -> s.useDaylightTime() + " " + s.getDSTSavings());
        s.setDSTSavings(7_200_000);
        transitions("set savings", s, 2024, 2025);
        show("set savings 0", () -> { s.setDSTSavings(0); return s.useDaylightTime() + " " + s.getDSTSavings() + " " + s.getOffset(utc(2024, 6, 1)); });
        show("set savings -1", () -> { s.setDSTSavings(-1); return "ok"; });
        s.setDSTSavings(HOUR);
        s.setStartYear(2025);
        transitions("start year 2025", s, 2023, 2027);
        show("start year in daylight", () -> s.inDaylightTime(new Date(utc(2024, 6, 1))) + " " + s.inDaylightTime(new Date(utc(2025, 6, 1))));
        s.setStartYear(-5);
        transitions("start year -5", s, 2024, 2025);
        s.setRawOffset(-3 * HOUR);
        show("set raw", () -> s.getRawOffset() + " " + s.getOffset(utc(2024, 0, 1)) + " " + s.getOffset(utc(2024, 6, 1)));
        s.setStartRule(Calendar.MARCH, 10, 0, 3 * HOUR);
        s.setEndRule(Calendar.NOVEMBER, 3, 0, 3 * HOUR);
        transitions("exact set", s, 2024, 2026);
        s.setStartRule(Calendar.JUNE, 4, 6 * HOUR);
        s.setEndRule(Calendar.JULY, 5, 6 * HOUR);
        transitions("fixed date set", s, 2024, 2026);
        s.setStartRule(Calendar.JUNE, -1, Calendar.MONDAY, 2 * HOUR);
        s.setEndRule(Calendar.JULY, -1, Calendar.MONDAY, 2 * HOUR);
        transitions("last monday", s, 2024, 2026);
        s.setStartRule(Calendar.JUNE, 15, Calendar.MONDAY, 2 * HOUR, false);
        s.setEndRule(Calendar.JULY, 15, Calendar.MONDAY, 2 * HOUR, false);
        transitions("monday on or before", s, 2024, 2026);
        s.setStartRule(Calendar.JUNE, 15, Calendar.MONDAY, 2 * HOUR, true);
        s.setEndRule(Calendar.JULY, 15, Calendar.MONDAY, 2 * HOUR, true);
        transitions("monday on or after", s, 2024, 2026);
        s.setStartRule(Calendar.FEBRUARY, 28, 0, 2 * HOUR);
        s.setEndRule(Calendar.FEBRUARY, -28, -Calendar.THURSDAY, 2 * HOUR);
        transitions("feb 28", s, 2023, 2029);
        s.setStartRule(Calendar.FEBRUARY, -1, Calendar.SUNDAY, 2 * HOUR);
        s.setEndRule(Calendar.MARCH, 1, Calendar.SUNDAY, 2 * HOUR);
        transitions("last sunday of february", s, 2023, 2029);
        s.setStartRule(Calendar.JUNE, -5, Calendar.FRIDAY, 2 * HOUR);
        s.setEndRule(Calendar.JULY, 5, Calendar.FRIDAY, 2 * HOUR);
        transitions("fifth friday", s, 2023, 2029);
        s.setStartRule(Calendar.JUNE, -3, Calendar.FRIDAY, 2 * HOUR);
        s.setEndRule(Calendar.JULY, 4, Calendar.THURSDAY, 2 * HOUR);
        transitions("third from last friday", s, 2023, 2029);
        s.setStartRule(Calendar.MARCH, 20, 0, 2 * HOUR);
        s.setEndRule(Calendar.MARCH, 10, 0, 2 * HOUR);
        transitions("end before start", s, 2024, 2026);
        s.setStartRule(Calendar.MARCH, 10, 0, 2 * HOUR);
        s.setEndRule(Calendar.MARCH, 10, 0, 2 * HOUR);
        transitions("end equals start", s, 2024, 2026);
        s.setStartRule(Calendar.MARCH, 10, 0, 86_400_000);
        s.setEndRule(Calendar.APRIL, 10, 0, 86_400_000);
        transitions("time is a whole day", s, 2024, 2026);
        SimpleTimeZone modes = new SimpleTimeZone(-5 * HOUR, "Modes", Calendar.MARCH, 8, -Calendar.SUNDAY,
                2 * HOUR, 5, Calendar.NOVEMBER, 1, -Calendar.SUNDAY, 2 * HOUR, -1, HOUR);
        transitions("other modes", modes, 2024, 2026);
        show("modes toString", () -> modes.toString());
        show("start day 99 dow 9", () -> new SimpleTimeZone(0, "x", 0, 99, 9, 0, 5, 1, 0, 0));
        show("start day 6 dow 1", () -> new SimpleTimeZone(0, "x", 0, 6, 1, 0, 5, 1, 0, 0));
        show("start day -6 dow 1", () -> new SimpleTimeZone(0, "x", 0, -6, 1, 0, 5, 1, 0, 0));
        show("end day -6 dow 1", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 5, -6, 1, 0));
        show("end day 99 dow 0", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 5, 99, 0, 0));
        show("end day 31 june", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 5, 31, 0, 0));
        show("end day 0 dow 9", () -> new SimpleTimeZone(0, "x", 0, 1, 0, 0, 5, 0, 9, 0));
        show("start day 0 time -1", () -> new SimpleTimeZone(0, "x", 0, 0, 0, -1, 5, 1, 0, 0));
        s.setStartRule(Calendar.JANUARY, 1, 0, 0);
        s.setEndRule(Calendar.DECEMBER, 31, 0, 0);
        transitions("year round", s, 2024, 2026);
        s.setStartRule(Calendar.JANUARY, 31, Calendar.SUNDAY, 0, true);
        s.setEndRule(Calendar.DECEMBER, 20, Calendar.MONDAY, 0, true);
        transitions("after the end of the month", s, 2024, 2030);

        // Times that carry a rule across the year end, with day rules that stay inside the year.
        SimpleTimeZone dayLong = new SimpleTimeZone(0, "DayLong");
        dayLong.setStartRule(Calendar.MARCH, 1, 0, 0);
        dayLong.setEndRule(Calendar.DECEMBER, 31, 0, 86_400_000);
        transitions("end of the year plus a day", dayLong, 2024, 2030);
        SimpleTimeZone utcEnd = new SimpleTimeZone(3 * HOUR, "UtcEnd", Calendar.MARCH, 1, 0, 0,
                SimpleTimeZone.UTC_TIME, Calendar.DECEMBER, 31, 0, 23 * HOUR, SimpleTimeZone.UTC_TIME, HOUR);
        transitions("utc end on the last evening", utcEnd, 2024, 2030);
        SimpleTimeZone utcStart = new SimpleTimeZone(-3 * HOUR, "UtcStart", Calendar.DECEMBER, 31, 0,
                22 * HOUR, SimpleTimeZone.UTC_TIME, Calendar.JUNE, 1, 0, 0, SimpleTimeZone.UTC_TIME, HOUR);
        transitions("utc start on the last evening", utcStart, 2024, 2030);
        SimpleTimeZone wallEnd = new SimpleTimeZone(0, "WallEnd");
        wallEnd.setStartRule(Calendar.MARCH, 1, 0, 0);
        wallEnd.setEndRule(Calendar.DECEMBER, 31, 0, 3 * HOUR);
        transitions("wall end on the last day", wallEnd, 2024, 2030);

        // Identity.
        SimpleTimeZone twin = la();
        show("equals twin", () -> la.equals(twin) + " " + (la.hashCode() == twin.hashCode()) + " " + la.hasSameRules(twin));
        SimpleTimeZone renamed = la();
        renamed.setID("Other");
        show("equals renamed", () -> la.equals(renamed) + " " + la.hasSameRules(renamed));
        SimpleTimeZone shifted = la();
        shifted.setRawOffset(-25_200_000);
        show("equals shifted", () -> la.equals(shifted) + " " + la.hasSameRules(shifted));
        SimpleTimeZone yeared = la();
        yeared.setStartYear(1990);
        show("equals start year", () -> la.equals(yeared) + " " + la.hasSameRules(yeared));
        show("equals plain", () -> la.equals(plain) + " " + la.hasSameRules(plain) + " " + plain.hasSameRules(plain));
        show("equals null", () -> la.equals(null) + " " + la.hasSameRules(null));
        show("equals object", () -> la.equals("x"));
        show("same rules as a region zone", () -> la.hasSameRules(TimeZone.getTimeZone("America/Los_Angeles")) + " " + TimeZone.getTimeZone("America/Los_Angeles").hasSameRules(la));
        show("same rules as plain GMT", () -> new SimpleTimeZone(0, "x").hasSameRules(TimeZone.getTimeZone("GMT")) + " " + TimeZone.getTimeZone("GMT").hasSameRules(new SimpleTimeZone(0, "x")));
        SimpleTimeZone copy = (SimpleTimeZone) la.clone();
        copy.setRawOffset(0);
        show("clone", () -> copy.equals(la) + " " + la.getRawOffset() + " " + copy.getRawOffset() + " " + copy.getClass().getName());
        show("toString", () -> la.toString());
        show("toString paris", () -> paris.toString());
        show("toString plain", () -> plain.toString());
        show("toString with year", () -> yeared.toString());
        show("display name", () -> la.getDisplayName() + " | " + la.getDisplayName(true, TimeZone.SHORT) + " | " + paris.getDisplayName());
        show("id", () -> la.getID() + " " + TimeZone.getTimeZone("LA").getID());
        show("to zone id", () -> la.toZoneId().toString());
        show("in daylight now", () -> plain.inDaylightTime(new Date()));
        show("in daylight null", () -> la.inDaylightTime(null));

        // As the default zone and in calendars.
        TimeZone.setDefault(la);
        show("date in summer", () -> new Date(utc(2024, 6, 1)).toString());
        show("date in winter", () -> new Date(utc(2024, 0, 1)).toString());
        show("date fields", () -> new Date(124, 6, 1, 12, 0, 0).getTime() + " " + new Date(124, 2, 10, 2, 30, 0).getTime() + " " + new Date(124, 10, 3, 1, 30, 0).getTime());
        show("date offset", () -> new Date(utc(2024, 6, 1)).getTimezoneOffset());
        GregorianCalendar calendar = new GregorianCalendar(la);
        calendar.setTimeInMillis(utc(2024, 6, 1));
        show("calendar summer", () -> calendar.get(Calendar.HOUR_OF_DAY) + " " + calendar.get(Calendar.ZONE_OFFSET) + " " + calendar.get(Calendar.DST_OFFSET));
        calendar.set(2024, Calendar.MARCH, 9, 12, 0, 0);
        calendar.add(Calendar.DAY_OF_MONTH, 1);
        show("calendar across the start", () -> calendar.get(Calendar.HOUR_OF_DAY) + " " + calendar.get(Calendar.DST_OFFSET) + " " + calendar.getTimeInMillis());
        calendar.set(2024, Calendar.NOVEMBER, 3, 1, 30, 0);
        show("calendar in the overlap", () -> calendar.get(Calendar.DST_OFFSET) + " " + calendar.getTimeInMillis());
        calendar.set(2024, Calendar.MARCH, 10, 2, 30, 0);
        show("calendar in the gap", () -> calendar.get(Calendar.HOUR_OF_DAY) + " " + calendar.get(Calendar.DST_OFFSET));
        show("paris calendar", () -> {
            GregorianCalendar c = new GregorianCalendar(paris);
            c.setTimeInMillis(utc(2024, 6, 1));
            return c.get(Calendar.HOUR_OF_DAY) + " " + c.get(Calendar.ZONE_OFFSET) + " " + c.get(Calendar.DST_OFFSET) + " " + c.getTimeZone().getDisplayName(true, TimeZone.LONG);
        });
        show("sydney calendar", () -> {
            GregorianCalendar c = new GregorianCalendar(sydney);
            c.setTimeInMillis(utc(2024, 0, 1));
            return c.get(Calendar.HOUR_OF_DAY) + " " + c.get(Calendar.ZONE_OFFSET) + " " + c.get(Calendar.DST_OFFSET);
        });
        show("get time zone returns a copy", () -> TimeZone.getDefault().equals(la) + " " + (TimeZone.getDefault() != la));
    }
}
