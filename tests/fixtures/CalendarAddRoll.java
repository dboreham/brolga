import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * What GregorianCalendar.add and roll leave set, told apart by a set or a clear before the next
 * computation.
 */
public class CalendarAddRoll {
    static final int[] FIELDS = {
        Calendar.ERA, Calendar.YEAR, Calendar.MONTH, Calendar.WEEK_OF_YEAR, Calendar.WEEK_OF_MONTH,
        Calendar.DAY_OF_MONTH, Calendar.DAY_OF_YEAR, Calendar.DAY_OF_WEEK, Calendar.DAY_OF_WEEK_IN_MONTH,
        Calendar.AM_PM, Calendar.HOUR, Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND,
    };

    static String state(GregorianCalendar c) {
        GregorianCalendar copy = (GregorianCalendar) c.clone();
        StringBuilder s = new StringBuilder("[");
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(copy.isSet(f) ? '1' : '0');
        }
        s.append(']');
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

    /** The state after the change, and after each later set or clear that shows what it left set. */
    static void show(String label, GregorianCalendar c) {
        System.out.println(label + ": " + state(c));
        int[][] later = {
            {Calendar.YEAR, 2001}, {Calendar.MONTH, 1}, {Calendar.DAY_OF_MONTH, 3}, {Calendar.DAY_OF_WEEK, 3},
            {Calendar.WEEK_OF_MONTH, 2}, {Calendar.DAY_OF_YEAR, 33}, {Calendar.HOUR_OF_DAY, 5},
        };
        for (int[] l : later) {
            GregorianCalendar copy = (GregorianCalendar) c.clone();
            copy.set(l[0], l[1]);
            System.out.println("  set " + l[0] + ": " + state(copy));
        }
        for (int f : new int[] {Calendar.MONTH, Calendar.DAY_OF_MONTH, Calendar.DAY_OF_WEEK, Calendar.WEEK_OF_YEAR}) {
            GregorianCalendar copy = (GregorianCalendar) c.clone();
            copy.clear(f);
            System.out.println("  clear " + f + ": " + state(copy));
        }
    }

    static GregorianCalendar at(long change, boolean lenient, int era, int year, int month, int day) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        c.setGregorianChange(new Date(change));
        c.clear();
        c.set(Calendar.ERA, era);
        c.set(year, month, day, 13, 14, 15);
        c.getTimeInMillis();
        c.setLenient(lenient);
        return c;
    }

    /**
     * Rolls that tests/status/features.toml lists as different: of the week of the year in BC and from
     * the end of 1582, and of the year in a Julian calendar from year 1 back to the last year.
     */
    static boolean unmatched(long change, int[] date, int field, int amount) {
        if (field == Calendar.WEEK_OF_YEAR) {
            return date[0] == GregorianCalendar.BC || date[1] == 1582 && date[2] == Calendar.DECEMBER;
        }
        return field == Calendar.YEAR && change == Long.MAX_VALUE && date[1] == 1 && date[0] == GregorianCalendar.AD && amount < 0;
    }

    /** Rolls of the hour into gaps of an hour and of half an hour, and twice over a set offset. */
    static void hours() {
        Object[][] gaps = {
            {"Australia/Lord_Howe", 2021, Calendar.OCTOBER, 3, 1}, {"Australia/Lord_Howe", 2021, Calendar.OCTOBER, 3, 3},
            {"America/Los_Angeles", 2021, Calendar.MARCH, 14, 1}, {"America/Los_Angeles", 2021, Calendar.MARCH, 14, 3},
        };
        for (Object[] g : gaps) {
            for (int field : new int[] {Calendar.HOUR, Calendar.HOUR_OF_DAY}) {
                for (int amount : new int[] {-25, -13, -2, -1, 0, 1, 2, 12}) {
                    GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone((String) g[0]), Locale.US);
                    c.clear();
                    c.set((int) g[1], (int) g[2], (int) g[3], (int) g[4], 15);
                    c.getTimeInMillis();
                    c.roll(field, amount);
                    System.out.println("gap " + g[0] + " " + g[4] + " " + field + " " + amount + ": " + state(c));
                    c.roll(field, -amount);
                    System.out.println("  back: " + state(c));
                }
            }
        }
        for (int[] rolls : new int[][] {{400, 12}, {1, 13}, {5, -5}, {0, 1}}) {
            for (int offset : new int[] {-28_800_000, 19_800_000}) {
                GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("GMT+05:30"), Locale.US);
                c.clear();
                c.set(Calendar.ZONE_OFFSET, offset);
                c.roll(Calendar.HOUR, rolls[0]);
                System.out.println("offset " + offset + " " + rolls[0] + ": " + state(c));
                c.roll(Calendar.HOUR, rolls[1]);
                System.out.println("  then " + rolls[1] + ": " + state(c));
                c.roll(Calendar.HOUR_OF_DAY, 1);
                System.out.println("  other: " + state(c));
            }
        }
    }

    /** Days, half days and weeks added over skipped days, gaps and overlaps. */
    static void days() {
        Object[][] around = {
            {"Pacific/Apia", 2011, Calendar.DECEMBER, 28}, {"Pacific/Kiritimati", 1994, Calendar.DECEMBER, 29},
            {"America/Los_Angeles", 2021, Calendar.MARCH, 13}, {"America/Los_Angeles", 2021, Calendar.NOVEMBER, 6},
            {"Australia/Lord_Howe", 2021, Calendar.OCTOBER, 2}, {"America/Havana", 2021, Calendar.MARCH, 13},
        };
        int[][] changes = {
            {Calendar.DAY_OF_MONTH, -2}, {Calendar.DAY_OF_MONTH, -1}, {Calendar.DAY_OF_MONTH, 1}, {Calendar.DAY_OF_MONTH, 2},
            {Calendar.AM_PM, -3}, {Calendar.AM_PM, -1}, {Calendar.AM_PM, 1}, {Calendar.AM_PM, 3},
            {Calendar.WEEK_OF_YEAR, -1}, {Calendar.WEEK_OF_YEAR, 1},
        };
        int[][] times = {{0, 0}, {0, 30}, {2, 15}, {12, 0}, {14, 15}, {23, 30}};
        for (Object[] a : around) {
            for (int[] time : times) {
                StringBuilder s = new StringBuilder("days " + a[0] + " " + a[3] + " " + time[0] + ":" + time[1] + ":");
                for (int day = 0; day < 4; day++) {
                    for (int[] change : changes) {
                        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone((String) a[0]), Locale.US);
                        c.clear();
                        c.set((int) a[1], (int) a[2], (int) a[3] + day - 1, time[0], time[1]);
                        c.getTimeInMillis();
                        c.add(change[0], change[1]);
                        s.append(' ').append(c.getTimeInMillis() / 60_000);
                    }
                }
                System.out.println(s);
            }
        }
    }

    public static void main(String[] args) {
        int[][] dates = {
            {1, 2021, 0, 1}, {1, 2021, 0, 31}, {1, 2020, 1, 29}, {1, 2021, 5, 16}, {1, 2021, 11, 31},
            {1, 1582, 9, 4}, {1, 1582, 9, 15}, {1, 1582, 0, 3}, {1, 1582, 11, 30}, {1, 1, 0, 1},
            {0, 1, 11, 31}, {0, 5, 0, 1}, {0, 7, 0, 1},
        };
        long gregorian = -12_219_292_800_000L;
        for (long change : new long[] {gregorian, Long.MIN_VALUE, Long.MAX_VALUE}) {
            boolean usual = change == gregorian;
            for (int[] d : dates) {
                for (int field : FIELDS) {
                    for (int amount : usual ? new int[] {1, -1, 13} : new int[] {-1}) {
                        String label = change + " " + d[0] + "-" + d[1] + "-" + d[2] + "-" + d[3] + " " + field + " " + amount;
                        for (boolean roll : new boolean[] {false, true}) {
                            if (roll && unmatched(change, d, field, amount)) {
                                continue;
                            }
                            if (usual && d[1] != 1582 && d[1] != 2021 && amount == 13) {
                                continue;
                            }
                            GregorianCalendar c = at(change, amount != -1, d[0], d[1], d[2], d[3]);
                            String result = roll ? "roll " : "add ";
                            try {
                                if (roll) {
                                    c.roll(field, amount);
                                } else {
                                    c.add(field, amount);
                                }
                            } catch (IllegalArgumentException e) {
                                result += e.getMessage() + " ";
                            }
                            if (usual && amount == 1) {
                                show(result + label, c);
                            } else {
                                System.out.println(result + label + ": " + state(c));
                            }
                        }
                    }
                }
            }
        }
        for (int amount : new int[] {Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            for (int field : FIELDS) {
                for (int era : new int[] {0, 1}) {
                    GregorianCalendar c = at(gregorian, true, era, 2021, 5, 16);
                    c.add(field, amount);
                    System.out.println("add " + era + " " + field + " " + amount + ": " + state(c));
                    if (!unmatched(gregorian, new int[] {era, 2021, 5}, field, amount)) {
                        c = at(gregorian, true, era, 2021, 5, 16);
                        c.roll(field, amount);
                        System.out.println("roll " + era + " " + field + " " + amount + ": " + state(c));
                    }
                }
            }
        }
        // A year of months from year 1 BC crosses into AD with the year's number unchanged.
        for (int amount : new int[] {12, -12}) {
            GregorianCalendar c = at(Long.MIN_VALUE, false, amount > 0 ? 0 : 1, 1, 10, 29);
            c.add(Calendar.MONTH, amount);
            c.set(Calendar.DAY_OF_YEAR, 366);
            System.out.println("eras " + amount + ": " + state(c));
        }
        hours();
        days();
        for (int field : new int[] {-1, 15, 16, 99}) {
            GregorianCalendar c = at(gregorian, true, 1, 2021, 5, 16);
            for (int amount : new int[] {0, 1}) {
                try {
                    c.add(field, amount);
                    System.out.println("add field " + field + " " + amount + ": " + state(c));
                } catch (IllegalArgumentException e) {
                    System.out.println("add field " + field + " " + amount + ": " + e.getMessage());
                }
                try {
                    c.roll(field, amount);
                    System.out.println("roll field " + field + " " + amount + ": " + state(c));
                } catch (IllegalArgumentException e) {
                    System.out.println("roll field " + field + " " + amount + ": " + e.getMessage());
                }
            }
        }
    }
}
