import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;
import java.util.function.Consumer;

/**
 * GregorianCalendar.setWeekDate with fields set before it, getWeekYear, getWeeksInWeekYear, an era
 * that does not exist, and Calendar.Builder with a week date.
 */
public class CalendarWeekDates {
    static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    static GregorianCalendar calendar(int firstDay, int minimalDays) {
        GregorianCalendar c = new GregorianCalendar(UTC, Locale.US);
        c.setFirstDayOfWeek(firstDay);
        c.setMinimalDaysInFirstWeek(minimalDays);
        c.clear();
        return c;
    }

    /** Which fields are set and what they hold, read from a copy so the calendar stays as it is. */
    static String state(Calendar c) {
        Calendar copy = (Calendar) c.clone();
        StringBuilder s = new StringBuilder("[");
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(copy.isSet(f) ? '1' : '0');
        }
        s.append(']');
        copy.setLenient(true);
        try {
            s.append(" t=").append(copy.getTimeInMillis());
            for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
                s.append(' ').append(copy.get(f));
            }
        } catch (IllegalArgumentException e) {
            s.append(" !").append(e.getMessage());
        }
        return s.toString();
    }

    static void run(String label, GregorianCalendar c, Consumer<GregorianCalendar> step) {
        String result = "ok";
        try {
            step.accept(c);
        } catch (IllegalArgumentException e) {
            result = e.getMessage();
        }
        String weekYear;
        try {
            weekYear = "" + ((GregorianCalendar) c.clone()).getWeekYear();
        } catch (IllegalArgumentException e) {
            weekYear = e.getMessage();
        }
        System.out.println(label + ": " + result + " wy=" + weekYear + " " + state(c));
    }

    interface Value {
        Object get();
    }

    static void show(String label, Value value) {
        try {
            System.out.println(label + ": " + value.get());
        } catch (IllegalArgumentException e) {
            System.out.println(label + ": IAE " + e.getMessage());
        }
    }

    /** Fields set before the week date, each kind of which the week date treats differently. */
    static final String[] BEFORE = {
        "none", "hour", "zone", "offsets", "doy", "dom", "dow", "month", "week", "weekOfMonth", "dayInMonth",
        "bc", "era7", "yearZero", "yearHuge", "zoneChange", "computed", "cleared",
    };

    static void before(GregorianCalendar c, String what) {
        switch (what) {
            case "hour" -> c.set(Calendar.HOUR_OF_DAY, 30);
            case "zone" -> c.set(Calendar.ZONE_OFFSET, 3_600_000);
            case "offsets" -> c.set(Calendar.DST_OFFSET, 7_200_000);
            case "doy" -> c.set(Calendar.DAY_OF_YEAR, 100);
            case "dom" -> c.set(Calendar.DAY_OF_MONTH, 45);
            case "dow" -> c.set(Calendar.DAY_OF_WEEK, 3);
            case "month" -> c.set(Calendar.MONTH, 13);
            case "week" -> c.set(Calendar.WEEK_OF_YEAR, 9);
            case "weekOfMonth" -> c.set(Calendar.WEEK_OF_MONTH, 2);
            case "dayInMonth" -> c.set(Calendar.DAY_OF_WEEK_IN_MONTH, 1);
            case "bc" -> c.set(Calendar.ERA, GregorianCalendar.BC);
            case "era7" -> c.set(Calendar.ERA, 7);
            case "yearZero" -> c.set(Calendar.YEAR, 0);
            case "yearHuge" -> c.set(Calendar.YEAR, 400_000_000);
            case "zoneChange" -> {
                c.set(2001, Calendar.MARCH, 4, 23, 30);
                c.getTimeInMillis();
                c.setTimeZone(TimeZone.getTimeZone("Asia/Kolkata"));
            }
            case "computed" -> c.setTimeInMillis(1_234_567_890_123L);
            case "cleared" -> {
                c.setTimeInMillis(1_234_567_890_123L);
                c.clear(Calendar.HOUR_OF_DAY);
                c.clear(Calendar.DAY_OF_WEEK);
            }
            default -> {
            }
        }
    }

    public static void main(String[] args) {
        int[][] weekDates = {
            {2020, 1, 1}, {2021, 53, 6}, {2021, 0, 3}, {2021, 54, 3}, {2021, 15, 6}, {2021, -60, 2},
            {1, 1, 1}, {1, 1, 7}, {0, 2, 4}, {-5, 10, 2}, {1582, 40, 6}, {1582, 41, 2}, {1582, 52, 1},
            {1500, 20, 5}, {2021, 3, 0}, {2021, 3, 8},
        };
        for (String what : BEFORE) {
            for (boolean lenient : new boolean[] {true, false}) {
                for (int[] w : weekDates) {
                    GregorianCalendar c = calendar(Calendar.SUNDAY, 1);
                    c.setLenient(lenient);
                    before(c, what);
                    run(what + (lenient ? " " : " strict ") + w[0] + "/" + w[1] + "/" + w[2], c,
                            g -> g.setWeekDate(w[0], w[1], w[2]));
                }
            }
        }
        for (String what : new String[] {"none", "bc", "computed"}) {
            for (long change : new long[] {Long.MIN_VALUE, Long.MAX_VALUE}) {
                for (int[] w : weekDates) {
                    GregorianCalendar c = calendar(Calendar.MONDAY, 4);
                    c.setGregorianChange(new Date(change));
                    c.setLenient(false);
                    before(c, what);
                    run(what + " change=" + change + " " + w[0] + "/" + w[1] + "/" + w[2], c,
                            g -> g.setWeekDate(w[0], w[1], w[2]));
                }
            }
        }
        pendingPairs();
        eraOfAKnownTime();
        skippedHour();
        weekCounts();
        strictWeekCounts();
        eras();
        builders();
    }

    /**
     * A week of the year pending beside another field, so that a strict calendar refuses after it
     * has taken the date, on a cleared and on a computed calendar.
     */
    static void pendingPairs() {
        for (boolean computed : new boolean[] {false, true}) {
            for (boolean lenient : new boolean[] {true, false}) {
                for (int other : new int[] {Calendar.HOUR_OF_DAY, Calendar.DAY_OF_YEAR, Calendar.DAY_OF_WEEK, Calendar.MINUTE}) {
                    for (int week : new int[] {10, 30, 99}) {
                        GregorianCalendar c = calendar(Calendar.MONDAY, 4);
                        if (computed) {
                            c.setTimeInMillis(1_234_567_890_123L);
                        }
                        c.setLenient(lenient);
                        c.set(Calendar.WEEK_OF_YEAR, week);
                        c.set(other, 70);
                        String label = "pending " + computed + (lenient ? " " : " strict ") + other + " " + week;
                        run(label, c, g -> g.setWeekDate(2020, 10, Calendar.MONDAY));
                        c.setLenient(true);
                        c.set(Calendar.MONTH, Calendar.JULY);
                        System.out.println(label + " then July: " + state(c));
                    }
                }
            }
        }
    }

    /** The era of a time that is known while the stored fields are behind it, at the turn of the eras. */
    static void eraOfAKnownTime() {
        for (boolean lenient : new boolean[] {true, false}) {
            GregorianCalendar c = calendar(Calendar.MONDAY, 4);
            c.set(Calendar.MONTH, -100_000);
            c.getTimeInMillis();
            c.setLenient(lenient);
            run("after millis " + lenient, c, g -> g.setWeekDate(-1, 54, Calendar.THURSDAY));
            for (String[] zones : new String[][] {{"GMT+05:30", "UTC"}, {"UTC", "GMT+05:30"}}) {
                GregorianCalendar z = calendar(Calendar.MONDAY, 4);
                z.setTimeZone(TimeZone.getTimeZone(zones[0]));
                z.setTimeInMillis(-62_135_769_600_001L);
                z.setTimeZone(TimeZone.getTimeZone(zones[1]));
                z.setLenient(lenient);
                run("zone " + zones[1] + " " + lenient, z, g -> g.setWeekDate(2020, 40, Calendar.THURSDAY));
            }
        }
    }

    /** A time of day that the new day skips, pending and computed, and one an hour before the cutover. */
    static void skippedHour() {
        for (boolean computed : new boolean[] {false, true}) {
            for (boolean lenient : new boolean[] {true, false}) {
                GregorianCalendar c = calendar(Calendar.MONDAY, 4);
                c.setTimeZone(TimeZone.getTimeZone("America/Los_Angeles"));
                c.set(2024, Calendar.JANUARY, 7, 2, 30);
                if (computed) {
                    c.get(Calendar.YEAR);
                }
                c.setLenient(lenient);
                run("skipped " + computed + " " + lenient, c, g -> g.setWeekDate(2024, 10, Calendar.SUNDAY));
            }
        }
        GregorianCalendar c = calendar(Calendar.MONDAY, 4);
        c.set(Calendar.HOUR_OF_DAY, -1);
        run("before cutover", c, g -> g.setWeekDate(1582, 40, Calendar.FRIDAY));
    }

    /** getWeeksInWeekYear from days of week years other than their own, and BC ones. */
    static void weekCounts() {
        for (int first = 1; first <= 7; first++) {
            for (int minimal = 1; minimal <= 7; minimal++) {
                StringBuilder s = new StringBuilder("weeks " + first + "/" + minimal);
                for (int year : new int[] {1970, 2021, 2022, 2024}) {
                    for (int month : new int[] {Calendar.JANUARY, Calendar.JUNE, Calendar.DECEMBER}) {
                        GregorianCalendar c = calendar(first, minimal);
                        c.set(year, month, month == Calendar.DECEMBER ? 31 : 1);
                        s.append(' ').append(weeks(c));
                        c.get(Calendar.DAY_OF_WEEK);
                        s.append(' ').append(weeks(c));
                    }
                }
                System.out.println(s);
            }
        }
        for (long change : new long[] {Long.MIN_VALUE, -12_219_292_800_000L, Long.MAX_VALUE}) {
            for (int[] rules : new int[][] {{1, 1}, {1, 4}, {2, 4}, {7, 6}, {5, 7}}) {
                StringBuilder s = new StringBuilder("BC weeks " + change + " " + rules[0] + "/" + rules[1]);
                for (int year : new int[] {1, 2, 5, 101, 801, 1582, 1583, 1700, 2000, 2023, 100_000}) {
                    for (int month : new int[] {Calendar.JANUARY, Calendar.DECEMBER}) {
                        GregorianCalendar c = calendar(rules[0], rules[1]);
                        c.setGregorianChange(new Date(change));
                        c.set(Calendar.ERA, GregorianCalendar.BC);
                        c.set(year, month, month == Calendar.DECEMBER ? 31 : 1);
                        c.get(Calendar.DAY_OF_WEEK);
                        s.append(' ').append(weeks(c));
                    }
                }
                System.out.println(s);
            }
        }
        for (int stored : new int[] {0, 3, 8}) {
            GregorianCalendar c = calendar(Calendar.SUNDAY, 4);
            c.set(2021, Calendar.JANUARY, 1);
            c.set(Calendar.DAY_OF_WEEK, stored);
            System.out.println("weeks with day of week " + stored + ": " + weeks(c) + " " + state(c));
        }
    }

    /** A strict calendar refuses a week count in BC only while nothing is pending. */
    static void strictWeekCounts() {
        String[] after = {"nothing", "minute", "hour", "dow", "clear hour", "clear dow", "time", "zone", "first day", "add", "roll", "millis"};
        for (String what : after) {
            for (int era : new int[] {GregorianCalendar.BC, GregorianCalendar.AD}) {
                GregorianCalendar c = calendar(Calendar.SUNDAY, 1);
                c.set(Calendar.ERA, era);
                c.set(era == GregorianCalendar.BC ? 5 : 2021, Calendar.DECEMBER, 31, 12, 0);
                c.get(Calendar.DAY_OF_WEEK);
                c.setLenient(false);
                switch (what) {
                    case "minute" -> c.set(Calendar.MINUTE, 0);
                    case "hour" -> c.set(Calendar.HOUR_OF_DAY, -1);
                    case "dow" -> c.set(Calendar.DAY_OF_WEEK, 3);
                    case "clear hour" -> c.clear(Calendar.HOUR_OF_DAY);
                    case "clear dow" -> c.clear(Calendar.DAY_OF_WEEK);
                    case "time" -> {
                        c.set(Calendar.MINUTE, 5);
                        c.getTimeInMillis();
                    }
                    case "zone" -> c.setTimeZone(TimeZone.getTimeZone("GMT+1"));
                    case "first day" -> c.setFirstDayOfWeek(Calendar.TUESDAY);
                    case "add" -> c.add(Calendar.YEAR, 1);
                    case "roll" -> c.roll(Calendar.MONTH, 1);
                    case "millis" -> c.setTimeInMillis(c.getTimeInMillis() - 86_400_000L);
                    default -> {
                    }
                }
                System.out.println("strict weeks era " + era + " after " + what + ": " + weeks(c));
            }
        }
    }

    static String weeks(GregorianCalendar c) {
        try {
            return "" + c.getWeeksInWeekYear();
        } catch (IllegalArgumentException e) {
            return "[" + e.getMessage() + "]";
        }
    }

    static void eras() {
        for (boolean lenient : new boolean[] {true, false}) {
            for (int era : new int[] {-1, 2, 7}) {
                GregorianCalendar c = calendar(Calendar.SUNDAY, 1);
                c.setLenient(lenient);
                c.set(Calendar.ERA, era);
                String label = "era " + era + (lenient ? "" : " strict") + " ";
                show(label + "time", () -> ((Calendar) c.clone()).getTimeInMillis());
                show(label + "weeks", () -> c.getWeeksInWeekYear());
                show(label + "weekYear", () -> ((GregorianCalendar) c.clone()).getWeekYear());
                for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
                    int field = f;
                    show(label + "minimum " + f, () -> c.getActualMinimum(field));
                    show(label + "maximum " + f, () -> c.getActualMaximum(field));
                }
                run(label + "setWeekDate", c, g -> g.setWeekDate(2021, 99, 2));
                run(label + "add 0", c, g -> g.add(99, 0));
                run(label + "roll 0", c, g -> g.roll(-1, 0));
            }
        }
    }

    static void builders() {
        int[] years = {1, 0, -3, 1582, 2021};
        for (int year : years) {
            for (boolean lenient : new boolean[] {true, false}) {
                for (int extra : new int[] {-1, Calendar.ERA, Calendar.YEAR, Calendar.HOUR, Calendar.DAY_OF_YEAR, Calendar.WEEK_OF_YEAR, Calendar.DAY_OF_WEEK}) {
                    Calendar.Builder b = new Calendar.Builder().setTimeZone(UTC).setLocale(Locale.US).setLenient(lenient);
                    String label = "builder " + year + " " + extra + (lenient ? "" : " strict");
                    try {
                        if (extra >= 0) {
                            b.set(extra, extra == Calendar.ERA ? 0 : extra == Calendar.YEAR ? 2020 : extra == Calendar.DAY_OF_YEAR ? 40 : 3);
                        }
                        b.setWeekDate(year, 10, 4);
                        System.out.println(label + ": " + state(b.build()));
                    } catch (IllegalArgumentException | IllegalStateException e) {
                        System.out.println(label + ": " + e.getClass().getSimpleName() + " " + e.getMessage());
                    }
                }
            }
        }
    }
}
