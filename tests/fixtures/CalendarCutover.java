import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * How each date combination of GregorianCalendar reads fields that land around and before the
 * Gregorian change, and a day of the week in the month of zero.
 */
public class CalendarCutover {
    static final long[] CHANGES = {Long.MIN_VALUE, -12_219_292_800_000L, Long.MAX_VALUE};

    static String run(long change, boolean lenient, int year, int[] fields, int[] values) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        c.setGregorianChange(new Date(change));
        c.setLenient(lenient);
        c.clear();
        c.set(Calendar.YEAR, year);
        for (int i = 0; i < fields.length; i++) {
            c.set(fields[i], values[i]);
        }
        try {
            return "" + c.getTimeInMillis() / 86_400_000L;
        } catch (IllegalArgumentException e) {
            return "[" + e.getMessage() + "]";
        }
    }

    static long weekdayOf(int first, int weekday, int[] fields, int[] values) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        c.setFirstDayOfWeek(first);
        c.clear();
        c.set(Calendar.YEAR, 2021);
        for (int i = 0; i < fields.length; i++) {
            c.set(fields[i], values[i]);
        }
        c.set(Calendar.DAY_OF_WEEK, weekday);
        return c.getTimeInMillis() / 86_400_000L;
    }

    /**
     * After a new Gregorian change later than the time, a read computes the fields again and a set
     * keeps the old ones. After one earlier than the time, the fields stay.
     */
    static void changesOfFields() {
        for (long time : new long[] {0, -20_000_000_000_000L}) {
            for (long first : CHANGES) {
                for (long second : CHANGES) {
                    for (long third : CHANGES) {
                        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
                        c.setGregorianChange(new Date(first));
                        c.clear();
                        c.setTimeInMillis(time);
                        c.setGregorianChange(new Date(second));
                        StringBuilder s = new StringBuilder("change " + time + " " + first + " " + second + " " + third + ": ");
                        s.append(c.get(Calendar.YEAR)).append('/').append(c.get(Calendar.DAY_OF_YEAR));
                        c.setGregorianChange(new Date(third));
                        GregorianCalendar copy = (GregorianCalendar) c.clone();
                        s.append(' ').append(copy.get(Calendar.YEAR)).append('/').append(copy.get(Calendar.DAY_OF_YEAR));
                        c.set(Calendar.MINUTE, 5);
                        System.out.println(s.append(' ').append(c.getTimeInMillis()));
                    }
                }
            }
        }
    }

    static void show(String label, int[] years, int[] fields, int[]... values) {
        for (long change : CHANGES) {
            for (boolean lenient : new boolean[] {true, false}) {
                for (int year : years) {
                    StringBuilder s = new StringBuilder(label + " " + change + (lenient ? " " : " strict ") + year + ":");
                    for (int[] v : values) {
                        s.append(' ').append(run(change, lenient, year, fields, v));
                    }
                    System.out.println(s);
                }
            }
        }
    }

    public static void main(String[] args) {
        // Years before the first the millisecond count reaches, where the time wraps.
        int[] early = {-2_147_482_068, -300_000_000, -292_000_000};
        show("early day of year", early, new int[] {Calendar.DAY_OF_YEAR}, new int[] {1}, new int[] {283});
        show("early week of year", early, new int[] {Calendar.WEEK_OF_YEAR, Calendar.DAY_OF_WEEK}, new int[] {42, 3});
        show("early day of month", early, new int[] {Calendar.MONTH, Calendar.DAY_OF_MONTH}, new int[] {9, 24});
        show("early week of month", early, new int[] {Calendar.MONTH, Calendar.WEEK_OF_MONTH, Calendar.DAY_OF_WEEK},
                new int[] {9, 4, 3});
        show("early day of week in month", early, new int[] {Calendar.MONTH, Calendar.DAY_OF_WEEK_IN_MONTH, Calendar.DAY_OF_WEEK},
                new int[] {9, 4, 3});
        // Hours that carry the date across the change count before it is decided which calendar reads it.
        int[] carried = {1571, 1581, 1582, 1583, 1593};
        show("carried week of year", carried, new int[] {Calendar.WEEK_OF_YEAR, Calendar.HOUR_OF_DAY},
                new int[] {60, -100_000}, new int[] {10, 100_000}, new int[] {39, 400});
        show("carried day of year", carried, new int[] {Calendar.DAY_OF_YEAR, Calendar.HOUR_OF_DAY},
                new int[] {300, -100_000}, new int[] {1, 100_000}, new int[] {270, 400});
        show("carried week of month", carried, new int[] {Calendar.MONTH, Calendar.WEEK_OF_MONTH, Calendar.HOUR_OF_DAY},
                new int[] {0, 0, 100_000}, new int[] {9, 1, 400}, new int[] {10, 2, -1_000});
        show("carried day of week in month", carried, new int[] {Calendar.MONTH, Calendar.DAY_OF_WEEK_IN_MONTH, Calendar.HOUR_OF_DAY},
                new int[] {0, 0, 100_000}, new int[] {9, 1, 400}, new int[] {10, 2, -1_000});
        show("carried day of month", carried, new int[] {Calendar.MONTH, Calendar.DAY_OF_MONTH, Calendar.HOUR_OF_DAY},
                new int[] {0, 1, 100_000}, new int[] {9, 1, 400}, new int[] {10, 2, -1_000});
        int[] huge = {Integer.MIN_VALUE, -306_783_379, 306_783_379, Integer.MAX_VALUE};
        for (int value : huge) {
            show("huge week of year " + value, new int[] {2021}, new int[] {Calendar.WEEK_OF_YEAR, Calendar.DAY_OF_WEEK}, new int[] {value, 3});
            show("huge day of year " + value, new int[] {2021}, new int[] {Calendar.DAY_OF_YEAR}, new int[] {value});
            show("huge week of month " + value, new int[] {2021}, new int[] {Calendar.MONTH, Calendar.WEEK_OF_MONTH, Calendar.DAY_OF_WEEK},
                    new int[] {3, value, 3});
            show("huge day of week in month " + value, new int[] {2021},
                    new int[] {Calendar.MONTH, Calendar.DAY_OF_WEEK_IN_MONTH, Calendar.DAY_OF_WEEK}, new int[] {3, value, 3});
        }
        // Weekdays far out of range, under weeks that start on each of three days.
        for (int first : new int[] {Calendar.SUNDAY, Calendar.MONDAY, Calendar.SATURDAY}) {
            for (int weekday : new int[] {Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -1_000_000_000, -8, 0, 8, Integer.MAX_VALUE}) {
                StringBuilder s = new StringBuilder("weekday " + first + " " + weekday + ":");
                s.append(' ').append(weekdayOf(first, weekday, new int[] {Calendar.WEEK_OF_YEAR}, new int[] {10}));
                s.append(' ').append(weekdayOf(first, weekday, new int[] {Calendar.MONTH, Calendar.WEEK_OF_MONTH}, new int[] {3, 2}));
                s.append(' ').append(weekdayOf(first, weekday, new int[] {Calendar.MONTH, Calendar.DAY_OF_WEEK_IN_MONTH}, new int[] {3, 2}));
                System.out.println(s);
            }
        }
        changesOfFields();
        int[] years = {1, 4, 1500, 1581, 1582, 1583, 2021};
        show("BC year near the int limits", new int[] {Integer.MIN_VALUE, Integer.MIN_VALUE + 1, Integer.MAX_VALUE},
                new int[] {Calendar.ERA, Calendar.MONTH, Calendar.DAY_OF_MONTH}, new int[] {0, 9, 3});
        show("day of year", years, new int[] {Calendar.DAY_OF_YEAR},
                new int[] {-400}, new int[] {0}, new int[] {1}, new int[] {277}, new int[] {278}, new int[] {287},
                new int[] {288}, new int[] {356}, new int[] {400}, new int[] {100_000});
        show("week of year", years, new int[] {Calendar.WEEK_OF_YEAR, Calendar.DAY_OF_WEEK},
                new int[] {-60, 2}, new int[] {0, 1}, new int[] {1, 1}, new int[] {40, 6}, new int[] {41, 2},
                new int[] {41, 6}, new int[] {52, 7}, new int[] {60, 4}, new int[] {20_000, 4});
        show("day of month", years, new int[] {Calendar.MONTH, Calendar.DAY_OF_MONTH},
                new int[] {9, 4}, new int[] {9, 5}, new int[] {9, 14}, new int[] {9, 15}, new int[] {8, 40},
                new int[] {10, -30}, new int[] {21, 10}, new int[] {-3, 10}, new int[] {0, 100_000}, new int[] {3, -100_000});
        show("week of month", years, new int[] {Calendar.MONTH, Calendar.WEEK_OF_MONTH, Calendar.DAY_OF_WEEK},
                new int[] {9, 1, 2}, new int[] {9, 1, 6}, new int[] {9, 2, 2}, new int[] {9, 3, 2}, new int[] {8, 7, 6},
                new int[] {10, 0, 1}, new int[] {9, -2, 4}, new int[] {21, 2, 3}, new int[] {0, 9_000, 3});
        show("day of week in month", years, new int[] {Calendar.MONTH, Calendar.DAY_OF_WEEK_IN_MONTH, Calendar.DAY_OF_WEEK},
                new int[] {9, 0, 5}, new int[] {9, 0, 6}, new int[] {9, 1, 2}, new int[] {9, 1, 6}, new int[] {9, -1, 1},
                new int[] {9, -3, 2}, new int[] {8, 5, 6}, new int[] {10, -5, 1}, new int[] {21, 2, 3}, new int[] {0, -9_000, 3});
    }
}
