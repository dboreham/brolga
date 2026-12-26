import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;
import java.util.function.Consumer;

/**
 * What setWeekDate does with fields set before it, with a day that a change of offset skips, with
 * week years outside the calendar year or the era AD, and what it leaves behind when it throws.
 */
public class CalendarWeekDatePending {
    static GregorianCalendar calendar(String zone, boolean lenient) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.setFirstDayOfWeek(Calendar.MONDAY);
        c.setMinimalDaysInFirstWeek(4);
        c.clear();
        c.setLenient(lenient);
        return c;
    }

    static String state(Calendar c) {
        StringBuilder s = new StringBuilder("set=");
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(c.isSet(f) ? '1' : '0');
        }
        String text = c.toString();
        s.append(text.substring(text.indexOf("[time="), text.indexOf(",lenient")));
        Calendar copy = (Calendar) c.clone();
        copy.setLenient(true);
        try {
            s.append(" ->");
            for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
                s.append(' ').append(copy.get(f));
            }
        } catch (IllegalArgumentException e) {
            s.append(" !").append(e.getMessage());
        }
        return s.toString();
    }

    static void run(String label, String zone, Consumer<GregorianCalendar> before, int year, int week, int day) {
        for (boolean lenient : new boolean[] {true, false}) {
            GregorianCalendar c = calendar(zone, lenient);
            before.accept(c);
            String result = "ok";
            try {
                c.setWeekDate(year, week, day);
            } catch (IllegalArgumentException e) {
                result = "IAE " + e.getMessage();
            }
            System.out.println(label + (lenient ? "" : " strict") + " " + year + "/" + week + "/" + day + ": "
                    + result + " | " + state(c));
        }
    }

    public static void main(String[] args) {
        // 2020 week 10 Monday is 2020-03-02, day 62 of the year, the first Monday of March.
        int[][] right = {{0, 1}, {1, 2020}, {2, 2}, {3, 10}, {4, 1}, {5, 2}, {6, 62}, {7, 2}, {8, 1},
                {9, 0}, {10, 0}, {11, 0}, {12, 0}, {13, 0}, {14, 0}, {15, 0}, {16, 0}};
        int[][] wrong = {{0, 0}, {0, 7}, {1, 2024}, {2, 6}, {3, 30}, {4, 3}, {5, 20}, {6, 20}, {7, 6}, {8, 3},
                {9, 1}, {10, 3}, {11, 5}, {11, 30}, {12, 70}, {15, 3_600_000}, {16, 3_600_000}};
        for (int[] pair : right) {
            run("right " + pair[0] + "=" + pair[1], "UTC", c -> c.set(pair[0], pair[1]), 2020, 10, 2);
        }
        for (int[] pair : wrong) {
            run("wrong " + pair[0] + "=" + pair[1], "UTC", c -> c.set(pair[0], pair[1]), 2020, 10, 2);
        }
        run("cleared", "UTC", c -> { }, 2020, 10, 2);
        run("computed time", "UTC", c -> c.setTimeInMillis(1_234_567_890_123L), 2020, 10, 2);
        run("millis read", "UTC", c -> {
            c.set(2001, 4, 5, 6, 7);
            c.getTimeInMillis();
        }, 2020, 10, 2);
        // Week 1 of 2020 starts in calendar year 2019.
        run("across", "UTC", c -> { }, 2020, 1, 2);
        run("across year=2020", "UTC", c -> c.set(Calendar.YEAR, 2020), 2020, 1, 2);
        run("across year=2019", "UTC", c -> c.set(Calendar.YEAR, 2019), 2020, 1, 2);
        run("across month=0", "UTC", c -> c.set(Calendar.MONTH, 0), 2020, 1, 2);
        for (int week : new int[] {0, 53, 54, 1000, -1000}) {
            run("week range", "UTC", c -> c.set(Calendar.HOUR_OF_DAY, 5), 2021, week, 2);
        }
        for (int day : new int[] {0, 8}) {
            run("bad day", "UTC", c -> c.set(Calendar.HOUR_OF_DAY, 5), 2021, 3, day);
        }
        // 2024-03-10 is the Sunday of week 10 with weeks from Monday; 02:30 does not exist then.
        run("gap pending", "America/Los_Angeles", c -> {
            c.set(Calendar.HOUR_OF_DAY, 2);
            c.set(Calendar.MINUTE, 30);
        }, 2024, 10, 1);
        run("gap computed", "America/Los_Angeles", c -> {
            c.set(2024, 0, 7, 2, 30);
            c.getTimeInMillis();
            c.get(Calendar.YEAR);
        }, 2024, 10, 1);
        run("summer", "America/Los_Angeles", c -> {
            c.set(2024, 0, 7, 12, 0);
            c.get(Calendar.YEAR);
        }, 2024, 30, 1);
        run("zone changed", "UTC", c -> {
            c.set(2001, 2, 4, 23, 30);
            c.get(Calendar.YEAR);
            c.setTimeZone(TimeZone.getTimeZone("Asia/Kolkata"));
        }, 2020, 10, 2);
        for (int[] w : new int[][] {{1, 1, 2}, {0, 2, 5}, {-5, 10, 3}}) {
            run("bc plain", "UTC", c -> { }, w[0], w[1], w[2]);
            run("bc shown", "UTC", c -> {
                c.set(Calendar.ERA, GregorianCalendar.BC);
                c.set(3, 5, 1);
                c.get(Calendar.YEAR);
            }, w[0], w[1], w[2]);
        }
        run("cutover", "UTC", c -> { }, 1582, 40, 5);
        run("cutover", "UTC", c -> { }, 1582, 40, 6);
        run("cutover hour=-1", "UTC", c -> c.set(Calendar.HOUR_OF_DAY, -1), 1582, 40, 6);
        run("julian", "UTC", c -> c.setGregorianChange(new Date(Long.MAX_VALUE)), 1900, 9, 4);
    }
}
